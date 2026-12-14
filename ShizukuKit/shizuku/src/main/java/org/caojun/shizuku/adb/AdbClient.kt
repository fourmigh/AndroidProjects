package org.caojun.shizuku.adb

import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

/** 设备拒绝了签名，且不接受我们的公钥：需要先走无线调试配对。 */
internal class AdbPairingRequiredException(message: String) : IOException(message)

/**
 * 连到本机 adbd 的最小 ADB 客户端。
 *
 * 流程与 Shizuku 的 `AdbClient`（Apache-2.0）一致：
 * CNXN → STLS + TLS 握手 → A_AUTH（签名 / 公钥）→ CNXN，然后开 `shell:` 流执行命令。
 */
internal class AdbClient(
    private val host: String,
    private val port: Int,
    private val key: AdbKey,
) : Closeable {

    private lateinit var socket: Socket
    private lateinit var plainInput: DataInputStream
    private lateinit var plainOutput: DataOutputStream

    private var useTls = false
    private lateinit var tlsSocket: SSLSocket
    private lateinit var tlsInput: DataInputStream
    private lateinit var tlsOutput: DataOutputStream

    private val input: DataInputStream get() = if (useTls) tlsInput else plainInput
    private val output: DataOutputStream get() = if (useTls) tlsOutput else plainOutput

    private val nextLocalId = AtomicInteger(1)

    /** 建立连接；未配对时抛 [AdbPairingRequiredException]。 */
    fun connect(connectTimeoutMs: Int = CONNECT_TIMEOUT_MS) {
        socket = Socket()
        socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        socket.tcpNoDelay = true
        socket.soTimeout = READ_TIMEOUT_MS

        plainInput = DataInputStream(socket.getInputStream())
        plainOutput = DataOutputStream(socket.getOutputStream())

        write(AdbProtocol.connectMessage())

        var message = read()
        if (message.command == AdbProtocol.A_STLS) {
            write(AdbProtocol.stlsMessage())

            tlsSocket = key.sslContext.socketFactory
                .createSocket(socket, host, port, true) as SSLSocket
            tlsSocket.soTimeout = READ_TIMEOUT_MS
            try {
                tlsSocket.startHandshake()
                Log.d(TAG, "tls handshake done")

                tlsInput = DataInputStream(tlsSocket.inputStream)
                tlsOutput = DataOutputStream(tlsSocket.outputStream)
                useTls = true

                message = read()
            } catch (error: SSLException) {
                // adbd 在 TLS 层就校验客户端证书；没配对过的密钥会收到
                // certificate_unknown 警报（可能延迟到第一次读才抛），
                // 等价于“需要先配对”。
                throw AdbPairingRequiredException("tls rejected: ${error.message}")
            }
        }

        if (message.command == AdbProtocol.A_AUTH) {
            if (message.arg0 != AdbProtocol.ADB_AUTH_TOKEN) {
                throw IOException("unexpected auth type ${message.arg0}")
            }
            val token = message.data ?: throw IOException("auth token is empty")
            write(AdbProtocol.authMessage(AdbProtocol.ADB_AUTH_SIGNATURE, key.sign(token)))

            message = runCatching {
                read()
            }.getOrElse { error ->
                // 签名不被接受时，adbd 会直接断开（未授权设备）。
                throw AdbPairingRequiredException("device rejected our signature: ${error.message}")
            }

            if (message.command != AdbProtocol.A_CNXN) {
                // 把公钥交上去；已配对过的设备这时会直接放行，否则断开连接。
                write(AdbProtocol.authMessage(AdbProtocol.ADB_AUTH_RSAPUBLICKEY, key.adbPublicKeyWithName))
                message = runCatching {
                    read()
                }.getOrElse { error ->
                    throw AdbPairingRequiredException("device is not paired with this app: ${error.message}")
                }
            }
        }

        if (message.command != AdbProtocol.A_CNXN) {
            throw IOException("unexpected adb message: ${message.toStringShort()}")
        }
        Log.d(TAG, "connected to adbd ${host}:$port")
    }

    /**
     * 启动一个长期运行的 shell 命令，只等到 adbd 返回 A_OKAY 就返回。
     *
     * 用于 `app_process` 这类不会退出的服务：调用方必须保留这个 [AdbClient]，
     * 连接一旦关闭，adbd 会结束 shell 会话并杀掉服务进程。
     */
    fun openShell(command: String) {
        socket.soTimeout = READ_TIMEOUT_MS
        val localId = nextLocalId.getAndIncrement()
        write(AdbProtocol.openMessage(localId, "shell:$command"))
        val message = read()
        if (message.command != AdbProtocol.A_OKAY) {
            throw IOException("cannot open shell stream: ${message.toStringShort()}")
        }
    }

    /** 在 `shell:` 服务里执行命令，返回合并后的 stdout/stderr。 */
    fun execute(command: String, timeoutMs: Int = COMMAND_TIMEOUT_MS): String {
        socket.soTimeout = timeoutMs
        val localId = nextLocalId.getAndIncrement()
        write(AdbProtocol.openMessage(localId, "shell:$command"))

        val output = ByteArrayOutputStream()
        var message = read()
        when (message.command) {
            AdbProtocol.A_OKAY -> {
                var remoteId = message.arg0
                while (true) {
                    message = read()
                    remoteId = message.arg0
                    when (message.command) {
                        AdbProtocol.A_WRTE -> {
                            message.data?.let { output.write(it) }
                            write(AdbProtocol.okayMessage(localId, remoteId))
                        }
                        AdbProtocol.A_CLSE -> {
                            write(AdbProtocol.closeMessage(localId, remoteId))
                            break
                        }
                        else -> throw IOException("unexpected stream message: ${message.toStringShort()}")
                    }
                }
            }
            AdbProtocol.A_CLSE -> write(AdbProtocol.closeMessage(localId, message.arg0))
            else -> throw IOException("cannot open shell stream: ${message.toStringShort()}")
        }
        return output.toString(Charsets.UTF_8.name())
    }

    override fun close() {
        runCatching { plainInput.close() }
        runCatching { plainOutput.close() }
        runCatching { socket.close() }
        if (useTls) {
            runCatching { tlsInput.close() }
            runCatching { tlsOutput.close() }
            runCatching { tlsSocket.close() }
        }
    }

    private fun write(data: ByteArray) {
        output.write(data)
        output.flush()
    }

    private fun read(): AdbProtocol.Message = try {
        AdbProtocol.readMessage(input).also { it.validate() }
    } catch (e: EOFException) {
        throw e
    }

    private companion object {
        const val TAG = "ShellBridge"
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 15_000
        const val COMMAND_TIMEOUT_MS = 20_000
    }
}

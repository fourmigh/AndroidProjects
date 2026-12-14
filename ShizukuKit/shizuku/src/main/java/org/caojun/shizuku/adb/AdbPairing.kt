package org.caojun.shizuku.adb

import android.util.Log
import io.github.muntashirakon.crypto.spake2.Spake2Context
import io.github.muntashirakon.crypto.spake2.Spake2Role
import org.conscrypt.Conscrypt
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket

/**
 * ADB 无线调试配对（等价于 `adb pair`）。
 *
 * 协议：
 * 1. TLS 连接（用同一个 adb 密钥做客户端证书，服务端证书不校验）；
 * 2. 用 TLS exporter 派生的通道绑定数据 + 6 位配对码做 SPAKE2；
 * 3. 用 HKDF(SPAKE2 结果) 得到 AES-128-GCM 密钥，交换加密的 PeerInfo（我们的公钥）。
 *
 * 实现参考 `system/core/adb/pairing_connection` 与 Shizuku 的 `AdbPairingClient`（Apache-2.0）。
 * 配对成功后设备就按公钥信任我们，之后普通连接不再需要配对码。
 */
internal object AdbPairing {

    private const val TAG = "ShellBridge"

    private val CLIENT_NAME = "adb pair client\u0000".toByteArray(Charsets.UTF_8)
    private val SERVER_NAME = "adb pair server\u0000".toByteArray(Charsets.UTF_8)
    private val HKDF_INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.UTF_8)
    private const val HKDF_KEY_LENGTH = 16

    private const val EXPORTED_KEY_LABEL = "adb-label\u0000"
    private const val EXPORTED_KEY_LENGTH = 64

    private const val HEADER_VERSION = 1.toByte()
    private const val TYPE_SPAKE2_MSG = 0.toByte()
    private const val TYPE_PEER_INFO = 1.toByte()

    private const val PEER_INFO_SIZE = 8192
    private const val TYPE_ADB_RSA_PUB_KEY = 0.toByte()

    private const val GCM_IV_SIZE = 12
    private const val GCM_TAG_BITS = 128

    fun pair(host: String, port: Int, code: String, key: AdbKey, timeoutMs: Int = 10_000) {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.tcpNoDelay = true
            socket.soTimeout = timeoutMs

            val tls = key.sslContext.socketFactory
                .createSocket(socket, host, port, true) as SSLSocket
            tls.soTimeout = timeoutMs
            tls.startHandshake()
            Log.d(TAG, "pairing tls handshake done")

            Connection(tls).use { it.exchange(code, key) }
        } finally {
            runCatching { socket.close() }
        }
    }

    private class Connection(private val sslSocket: SSLSocket) : Closeable {

        private val input = DataInputStream(sslSocket.inputStream)
        private val output = DataOutputStream(sslSocket.outputStream)

        fun exchange(code: String, key: AdbKey) {
            // 通道绑定：防止中间人替换 TLS 连接。
            val exported = Conscrypt.exportKeyingMaterial(
                sslSocket,
                EXPORTED_KEY_LABEL,
                null,
                EXPORTED_KEY_LENGTH,
            )
            val password = code.toByteArray(Charsets.UTF_8) + exported

            val spake = Spake2Context(Spake2Role.Alice, CLIENT_NAME, SERVER_NAME)
            try {
                val message = spake.generateMessage(password)
                writePacket(TYPE_SPAKE2_MSG, message)

                val header = readHeader()
                require(header.type == TYPE_SPAKE2_MSG) { "expected SPAKE2 header, got ${header.type}" }
                val theirMessage = readPayload(header.payload)

                val keyMaterial = spake.processMessage(theirMessage)
                    ?: throw IOException("spake2 processMessage failed")
                val aesKey = hkdfSha256(keyMaterial, HKDF_INFO, HKDF_KEY_LENGTH)

                val peerInfo = ByteArray(PEER_INFO_SIZE)
                peerInfo[0] = TYPE_ADB_RSA_PUB_KEY
                key.adbPublicKeyWithName.copyInto(peerInfo, 1)

                writePacket(TYPE_PEER_INFO, aesGcm(true, 0, aesKey, peerInfo))

                val theirHeader = readHeader()
                require(theirHeader.type == TYPE_PEER_INFO) {
                    "expected PEER_INFO header, got ${theirHeader.type}"
                }
                val theirEncrypted = readPayload(theirHeader.payload)
                val decrypted = aesGcm(false, 0, aesKey, theirEncrypted)
                if (decrypted.size != PEER_INFO_SIZE) {
                    throw IOException("unexpected peer info size ${decrypted.size}")
                }
                Log.i(TAG, "paired with device, peer info type=${decrypted[0]}")
            } finally {
                runCatching { spake.destroy() }
            }
        }

        override fun close() {
            runCatching { input.close() }
            runCatching { output.close() }
            runCatching { sslSocket.close() }
        }

        private fun writePacket(type: Byte, payload: ByteArray) {
            val header = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
                .put(HEADER_VERSION)
                .put(type)
                .putInt(payload.size)
            output.write(header.array())
            output.write(payload)
            output.flush()
        }

        private fun readHeader(): Header {
            val bytes = ByteArray(6)
            input.readFully(bytes)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            val version = buffer.get()
            val type = buffer.get()
            val payload = buffer.int
            if (version != HEADER_VERSION) throw IOException("unsupported pairing header version $version")
            if (payload <= 0 || payload > PEER_INFO_SIZE * 2) throw IOException("bad payload size $payload")
            return Header(type, payload)
        }

        private fun readPayload(size: Int): ByteArray = ByteArray(size).also { input.readFully(it) }
    }

    private data class Header(val type: Byte, val payload: Int)

    private fun hkdfSha256(ikm: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        // salt 为 null 时用全 0（HKDF 默认行为）。
        mac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(ikm)

        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val output = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            val copy = minOf(previous.size, length - offset)
            previous.copyInto(output, offset, 0, copy)
            offset += copy
            counter++
        }
        return output
    }

    private fun aesGcm(encrypt: Boolean, sequence: Long, key: ByteArray, data: ByteArray): ByteArray {
        // IV = 8 字节小端计数器 + 4 字节 0
        val iv = ByteBuffer.allocate(GCM_IV_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(sequence)
            .array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, iv),
        )
        return cipher.doFinal(data)
    }
}

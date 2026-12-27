package org.caojun.lanlink

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * 基于 TCP Socket 的长度前缀帧连接：4 字节大端长度 + 负载。
 * 读必须串行调用（一次握手只读一条）。
 */
internal class FrameConnection private constructor(private val socket: Socket) {

    private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
    private val outputLock = Any()
    private val stateLock = Any()
    private var timeoutTask: ScheduledFuture<*>? = null
    private var timedOutFlag = false
    private var closedFlag = false

    val remoteAddress: String
        get() = socket.remoteSocketAddress?.toString()?.removePrefix("/") ?: ""

    val isTimedOut: Boolean
        get() = synchronized(stateLock) { timedOutFlag }

    val isClosed: Boolean
        get() = synchronized(stateLock) { closedFlag }

    /** 给当前阶段设置超时：到点关闭连接，阻塞中的收发会立刻失败。 */
    fun armTimeout(seconds: Long) {
        synchronized(stateLock) {
            timeoutTask?.cancel(false)
            timedOutFlag = false
            timeoutTask = timer.schedule(
                {
                    synchronized(stateLock) {
                        if (!closedFlag) timedOutFlag = true
                    }
                    closeSocket()
                },
                seconds,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    fun disarmTimeout() {
        synchronized(stateLock) {
            timeoutTask?.cancel(false)
            timeoutTask = null
        }
    }

    fun close() {
        synchronized(stateLock) {
            closedFlag = true
            timeoutTask?.cancel(false)
            timeoutTask = null
        }
        closeSocket()
    }

    private fun closeSocket() {
        runCatching { socket.close() }
    }

    /** 把底层错误映射成通道错误；超时优先。 */
    fun mapError(error: Throwable): LanLinkException {
        if (isTimedOut) return LanLinkException(LanLinkReason.TIMEOUT, "连接超时")
        if (error is LanLinkException) return error
        if (error is SocketTimeoutException) return LanLinkException(LanLinkReason.TIMEOUT, "连接超时")
        if (error is ConnectException || error is NoRouteToHostException || error is UnknownHostException) {
            return LanLinkException(LanLinkReason.UNREACHABLE, "无法连接对方设备")
        }
        return LanLinkException(LanLinkReason.CONNECTION_CLOSED, error.message ?: "连接已断开")
    }

    fun sendFrame(payload: ByteArray) {
        if (payload.size > Wire.MAX_FRAME) {
            throw LanLinkException(LanLinkReason.PAYLOAD_TOO_LARGE, "数据过大")
        }
        synchronized(outputLock) {
            output.writeInt(payload.size)
            output.write(payload)
            output.flush()
        }
    }

    fun receiveFrame(): ByteArray {
        val length = try {
            input.readInt()
        } catch (error: EOFException) {
            throw LanLinkException(LanLinkReason.CONNECTION_CLOSED, "对方已断开")
        }
        if (length < 0 || length > Wire.MAX_FRAME) {
            throw LanLinkException(LanLinkReason.PAYLOAD_TOO_LARGE, "数据帧过大")
        }
        val data = ByteArray(length)
        input.readFully(data)
        return data
    }

    companion object {
        private val timer = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "lanlink-timer").apply { isDaemon = true }
        }

        fun connect(host: String, port: Int, timeoutMs: Int): FrameConnection {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            } catch (error: Exception) {
                runCatching { socket.close() }
                if (error is SocketTimeoutException) {
                    throw LanLinkException(LanLinkReason.TIMEOUT, "连接超时")
                }
                throw LanLinkException(LanLinkReason.UNREACHABLE, error.message ?: "无法连接对方设备")
            }
            return FrameConnection(socket)
        }

        fun accept(socket: Socket): FrameConnection {
            runCatching { socket.tcpNoDelay = true }
            return FrameConnection(socket)
        }
    }
}

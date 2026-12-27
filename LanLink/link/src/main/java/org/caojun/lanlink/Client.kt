package org.caojun.lanlink

import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 局域网通道客户端：对已配对设备发起加密路由请求，或发起数字比对配对。
 * [callbackExecutor] 决定配对回调在哪个线程执行；Android 界面传主线程 Executor。
 */
class LanLinkClient(
    private val store: LanLinkStore,
    private val callbackExecutor: Executor = Executor { it.run() },
) {

    /**
     * 同步发送一个业务请求并等待响应，route 与 payload 对通道模块不透明。
     * 阻塞调用，Android 上请在 IO 线程调用。
     */
    @Throws(LanLinkException::class)
    fun request(
        host: String,
        port: Int,
        route: String,
        payload: ByteArray,
        timeoutMs: Long = 20_000L,
    ): ByteArray {
        if (route.isEmpty() || route.toByteArray(Charsets.UTF_8).size > Wire.MAX_STRING) {
            throw LanLinkException(LanLinkReason.BAD_REQUEST, "路由名不正确")
        }
        val conn = FrameConnection.connect(host, port, minOf(timeoutMs, 10_000L).toInt())
        try {
            conn.armTimeout(10_000L)
            val identity = store.identity
            val ephemeral = LinkCrypto.generateKeyPair()
            val ephemeralPrivate = ephemeral.private as ECPrivateKey
            val ephemeralPub = LinkCrypto.publicRaw(ephemeral.public as ECPublicKey)
            val hello = Wire.helloPayload(Wire.INTENT_SESSION, identity, ephemeralPub)
            conn.sendFrame(hello)
            val reply = receiveOrThrow(conn)
            val ack = Wire.parseHelloAck(reply)
            val keys = Handshake.derive(
                role = HandshakeRole.INITIATOR,
                hello = hello,
                helloAck = reply,
                staticKey = identity.privateKey,
                peerStaticPub = ack.staticPub,
                ephemeralKey = ephemeralPrivate,
                peerEphemeralPub = ack.ephemeralPub,
            )
            conn.sendFrame(Wire.macPayload(Wire.TYPE_CLIENT_AUTH, Handshake.clientAuth(keys)))
            val serverAuth = receiveOrThrow(conn)
            val mac = Wire.parseMac(serverAuth, Wire.TYPE_SERVER_AUTH)
            if (!LinkCrypto.constantTimeEquals(mac, Handshake.serverAuth(keys))) {
                throw LanLinkException(LanLinkReason.AUTH_FAILED, "身份校验失败")
            }
            // 对方的长期公钥必须和本机保存的已配对记录一致
            if (!store.isTrusted(ack.deviceId, ack.staticPub)) {
                throw LanLinkException(LanLinkReason.NOT_PAIRED, "对方设备未配对")
            }
            conn.disarmTimeout()

            val channel = EncryptedChannel(conn, keys, isInitiator = true)
            conn.armTimeout(timeoutMs)
            channel.send(Wire.requestPayload(route, payload))
            val responseFrame = channel.receive()
            val (status, responsePayload) = Wire.parseResponse(responseFrame)
            conn.disarmTimeout()
            if (status == 0) return responsePayload
            throw LanLinkException(
                LanLinkReason.HANDLER_ERROR,
                String(responsePayload, Charsets.UTF_8).ifBlank { "对方处理失败" },
            )
        } catch (error: Throwable) {
            throw conn.mapError(error)
        } finally {
            conn.close()
        }
    }

    /**
     * 发起配对。返回会话对象，收到 SAS 后由界面调用 `approve()` / `reject()`。
     * 回调通过构造时的 [callbackExecutor] 执行。
     */
    fun startPairing(
        host: String,
        port: Int,
        peerName: String = "",
        timeoutMs: Long = 120_000L,
        listener: PairingListener,
    ): PairingSession {
        val gate = CompletableFuture<GateOutcome>()
        val session = PairingSession(peerName, host, port, gate)
        Thread(
            { runPairing(host, port, peerName, timeoutMs, gate, listener, session) },
            "lanlink-pair",
        ).apply {
            isDaemon = true
            start()
        }
        return session
    }

    private fun runPairing(
        host: String,
        port: Int,
        peerName: String,
        timeoutMs: Long,
        gate: CompletableFuture<GateOutcome>,
        listener: PairingListener,
        session: PairingSession,
    ) {
        fun notify(block: () -> Unit) {
            callbackExecutor.execute { runCatching(block) }
        }
        var opened: FrameConnection? = null
        try {
            val conn = FrameConnection.connect(host, port, 10_000)
            opened = conn
            try {
                conn.armTimeout(10_000L)
                val identity = store.identity
                val ephemeral = LinkCrypto.generateKeyPair()
                val ephemeralPrivate = ephemeral.private as ECPrivateKey
                val ephemeralPub = LinkCrypto.publicRaw(ephemeral.public as ECPublicKey)
                val hello = Wire.helloPayload(Wire.INTENT_PAIR, identity, ephemeralPub)
                conn.sendFrame(hello)
                val reply = receiveOrThrow(conn)
                val ack = Wire.parseHelloAck(reply)
                val keys = Handshake.derive(
                    role = HandshakeRole.INITIATOR,
                    hello = hello,
                    helloAck = reply,
                    staticKey = identity.privateKey,
                    peerStaticPub = ack.staticPub,
                    ephemeralKey = ephemeralPrivate,
                    peerEphemeralPub = ack.ephemeralPub,
                )
                conn.sendFrame(Wire.macPayload(Wire.TYPE_CLIENT_AUTH, Handshake.clientAuth(keys)))
                val serverAuth = receiveOrThrow(conn)
                val mac = Wire.parseMac(serverAuth, Wire.TYPE_SERVER_AUTH)
                if (!LinkCrypto.constantTimeEquals(mac, Handshake.serverAuth(keys))) {
                    throw LanLinkException(LanLinkReason.AUTH_FAILED, "身份校验失败")
                }
                conn.disarmTimeout()

                val acceptMac = Handshake.acceptMac(keys)
                conn.armTimeout(timeoutMs)
                // 读任务只读一次，结果同时交给闸门
                val readFuture = readers.submit(Callable {
                    val result: GateOutcome = try {
                        val frame = conn.receiveFrame()
                        val type = frame.firstOrNull()?.toInt()?.and(0xff)
                        when {
                            frame.size == 33 && type == Wire.TYPE_PAIR_ACCEPT -> {
                                if (LinkCrypto.constantTimeEquals(frame.copyOfRange(1, 33), acceptMac)) {
                                    GateOutcome.REMOTE_ACCEPT
                                } else {
                                    GateOutcome.RemoteReject("握手校验失败")
                                }
                            }
                            frame.size >= 2 && type == Wire.TYPE_PAIR_REJECT -> {
                                GateOutcome.RemoteReject(Wire.parsePairReject(frame))
                            }
                            type == Wire.TYPE_ERROR -> {
                                val (_, message) = Wire.parseError(frame)
                                GateOutcome.RemoteReject(message)
                            }
                            else -> GateOutcome.RemoteReject("未知响应")
                        }
                    } catch (error: Exception) {
                        if (conn.isTimedOut) GateOutcome.TIMEOUT else GateOutcome.CLOSED
                    }
                    gate.complete(result)
                    result
                })

                // 握手完成后两端显示同一组 SAS，由用户比对
                notify { listener.onSas(session, keys.sas) }
                fun saveServer(): TrustedDevice = store.addTrusted(
                    ack.deviceId,
                    ack.deviceName.ifBlank { peerName },
                    ack.staticPub,
                )
                val outcome = gate.get()
                when (outcome) {
                    GateOutcome.REMOTE_ACCEPT -> {
                        val trusted = saveServer()
                        conn.armTimeout(2_000L)
                        runCatching { conn.sendFrame(Wire.macPayload(Wire.TYPE_PAIR_ACCEPT, acceptMac)) }
                        notify { listener.onPaired(session, trusted) }
                    }
                    GateOutcome.LOCAL_APPROVE -> {
                        conn.armTimeout(2_000L)
                        runCatching { conn.sendFrame(Wire.macPayload(Wire.TYPE_PAIR_ACCEPT, acceptMac)) }
                        conn.armTimeout(10_000L)
                        val follow = runCatching { readFuture.get(11, TimeUnit.SECONDS) }
                            .getOrNull() ?: GateOutcome.CLOSED
                        when (follow) {
                            GateOutcome.REMOTE_ACCEPT -> {
                                val trusted = saveServer()
                                notify { listener.onPaired(session, trusted) }
                            }
                            is GateOutcome.RemoteReject -> notify {
                                listener.onRejected(session, follow.reason.ifBlank { "对方拒绝配对" })
                            }
                            GateOutcome.TIMEOUT -> notify {
                                listener.onFailed(
                                    session,
                                    LanLinkException(LanLinkReason.TIMEOUT, "等待对方确认超时"),
                                )
                            }
                            else -> notify {
                                listener.onFailed(
                                    session,
                                    LanLinkException(LanLinkReason.CONNECTION_CLOSED, "对方已断开"),
                                )
                            }
                        }
                    }
                    GateOutcome.LOCAL_REJECT -> {
                        conn.armTimeout(2_000L)
                        runCatching { conn.sendFrame(Wire.pairRejectPayload(7, "")) }
                        readFuture.cancel(true)
                        notify { listener.onRejected(session, "已取消") }
                    }
                    is GateOutcome.RemoteReject -> {
                        readFuture.cancel(true)
                        notify { listener.onRejected(session, outcome.reason.ifBlank { "对方拒绝配对" }) }
                    }
                    GateOutcome.TIMEOUT -> {
                        readFuture.cancel(true)
                        notify { listener.onFailed(session, LanLinkException(LanLinkReason.TIMEOUT, "配对超时")) }
                    }
                    else -> {
                        readFuture.cancel(true)
                        notify {
                            listener.onFailed(
                                session,
                                LanLinkException(LanLinkReason.CONNECTION_CLOSED, "对方已断开"),
                            )
                        }
                    }
                }
            } finally {
                conn.close()
            }
        } catch (error: Throwable) {
            val mapped = opened?.mapError(error)
                ?: (error as? LanLinkException
                    ?: LanLinkException(LanLinkReason.INTERNAL, error.message ?: "配对失败"))
            notify { listener.onFailed(session, mapped) }
        }
    }

    /** 读一帧；如果是对端发来的明文 ERROR 帧，直接抛出对应错误。 */
    private fun receiveOrThrow(conn: FrameConnection): ByteArray {
        val frame = conn.receiveFrame()
        if (frame.isNotEmpty() && (frame[0].toInt() and 0xff) == Wire.TYPE_ERROR) {
            val (code, message) = Wire.parseError(frame)
            throw LanLinkException.fromCode(code, message)
        }
        return frame
    }

    private companion object {
        val readers = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "lanlink-pair-read").apply { isDaemon = true }
        }
    }
}

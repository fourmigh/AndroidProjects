package org.caojun.lanlink

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 局域网服务广播（Android 用 NSD/Bonjour 实现；单元测试可传 null）。 */
interface ServiceAdvertiser {
    fun start(serviceName: String, port: Int, deviceId: String): Boolean
    fun stop()
}

/**
 * 局域网通道服务端：监听 TCP 端口并广播服务；
 * 处理配对（数字比对）和已配对设备的加密路由请求。
 * 业务负载由宿主通过 [register] 注册的处理器处理，通道模块不关心内容。
 */
class LanLinkServer(
    private val store: LanLinkStore,
    private val serviceType: String,
    private val advertiser: ServiceAdvertiser? = null,
    private val callbackExecutor: Executor = Executor { it.run() },
) {
    /** 状态与配对回调都在 [callbackExecutor]（Android 界面层传主线程 Executor）。 */
    var listener: ServerListener? = null

    /** 是否允许新设备发起配对（默认允许）。 */
    @Volatile
    var pairingEnabled: Boolean = true

    private val lock = Any()
    private val io: Executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "lanlink-io").apply { isDaemon = true }
    }
    private val readers = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "lanlink-pair-read").apply { isDaemon = true }
    }
    private val handlers = ConcurrentHashMap<String, (LinkRequest) -> ByteArray>()
    private val notifiers = ConcurrentHashMap<String, (LinkRequest) -> Unit>()
    private val pending = ConcurrentHashMap<String, PendingPairing>()
    private val connections = ConcurrentHashMap.newKeySet<FrameConnection>()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var currentPort = 0

    val port: Int
        get() = synchronized(lock) { currentPort }

    val isRunning: Boolean
        get() = synchronized(lock) { serverSocket != null }

    val pendingPairings: List<PendingPairing>
        get() = pending.values.toList()

    /** 注册业务路由：负载对通道模块是不透明字节，由宿主处理。 */
    fun register(route: String, handler: (LinkRequest) -> ByteArray) {
        handlers[route] = handler
    }

    /**
     * 注册单向通知路由：客户端单次请求/响应，或在持久会话里连续发 NOTIFY 帧，
     * 服务端只回调 [handler]，不发送响应；处理异常也不会断开连接。
     */
    fun registerNotify(route: String, handler: (LinkRequest) -> Unit) {
        notifiers[route] = handler
    }

    /**
     * 从 [preferredPort] 开始尝试，端口被占用时顺延；返回实际监听端口。
     * 阻塞操作，Android 上请在 IO 线程调用。
     */
    @Throws(LanLinkException::class)
    fun start(preferredPort: Int = DEFAULT_PORT): Int {
        stopInternal(notify = false)
        var bound: ServerSocket? = null
        var actualPort = 0
        var lastError: Exception? = null
        for (offset in 0 until MAX_PORT_ATTEMPTS) {
            val candidate = preferredPort + offset
            if (candidate !in 1..65535) break
            try {
                val socket = ServerSocket()
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(candidate))
                bound = socket
                actualPort = candidate
                break
            } catch (error: Exception) {
                lastError = error
                if (error !is java.net.BindException) break
            }
        }
        val socket = bound
            ?: throw LanLinkException(LanLinkReason.INTERNAL, lastError?.message ?: "无法启动服务")
        synchronized(lock) {
            serverSocket = socket
            currentPort = actualPort
            acceptThread = Thread({ acceptLoop(socket) }, "lanlink-accept").apply {
                isDaemon = true
                start()
            }
        }
        val identity = store.identity
        runCatching { advertiser?.start(identity.deviceName, actualPort, identity.deviceId) }
        callbackExecutor.execute { listener?.onStarted(actualPort) }
        return actualPort
    }

    fun stop() {
        stopInternal(notify = true)
    }

    private fun stopInternal(notify: Boolean) {
        val wasRunning: Boolean
        val toReject: List<PendingPairing>
        synchronized(lock) {
            wasRunning = serverSocket != null
            serverSocket?.let { runCatching { it.close() } }
            serverSocket = null
            acceptThread = null
            currentPort = 0
            toReject = pending.values.toList()
            pending.clear()
        }
        runCatching { advertiser?.stop() }
        // 关闭所有活动连接，包括持久会话
        connections.forEach { runCatching { it.close() } }
        toReject.forEach { runCatching { it.reject() } }
        if (notify && wasRunning) {
            callbackExecutor.execute { listener?.onStopped(null) }
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client: Socket = try {
                socket.accept()
            } catch (error: IOException) {
                break
            }
            io.execute {
                val frame = FrameConnection.accept(client)
                handleConnection(frame)
            }
        }
    }

    private fun handleConnection(conn: FrameConnection) {
        connections.add(conn)
        var errorAllowed = true
        try {
            conn.armTimeout(10_000L)
            val helloFrame = conn.receiveFrame()
            val hello = Wire.parseHello(helloFrame)
            val identity = store.identity

            if (hello.intent != Wire.INTENT_SESSION && hello.intent != Wire.INTENT_PAIR) {
                throw LanLinkException(LanLinkReason.BAD_REQUEST, "未知的连接意图")
            }
            if (hello.intent == Wire.INTENT_SESSION) {
                if (!store.isTrusted(hello.deviceId, hello.staticPub)) {
                    throw LanLinkException(LanLinkReason.NOT_PAIRED, "对方设备未配对")
                }
            } else if (!pairingEnabled) {
                throw LanLinkException(LanLinkReason.PAIRING_CLOSED, "未开启配对")
            }

            val ephemeral = LinkCrypto.generateKeyPair()
            val ephemeralPrivate = ephemeral.private as ECPrivateKey
            val ephemeralPub = LinkCrypto.publicRaw(ephemeral.public as ECPublicKey)
            val ackFrame = Wire.helloAckPayload(identity, ephemeralPub)
            conn.sendFrame(ackFrame)
            val keys = Handshake.derive(
                role = HandshakeRole.RESPONDER,
                hello = helloFrame,
                helloAck = ackFrame,
                staticKey = identity.privateKey,
                peerStaticPub = hello.staticPub,
                ephemeralKey = ephemeralPrivate,
                peerEphemeralPub = hello.ephemeralPub,
            )

            // 客户端认证：证明它持有 HELLO 里长期公钥对应的私钥
            val authFrame = conn.receiveFrame()
            val clientMac = Wire.parseMac(authFrame, Wire.TYPE_CLIENT_AUTH)
            if (!LinkCrypto.constantTimeEquals(clientMac, Handshake.clientAuth(keys))) {
                throw LanLinkException(LanLinkReason.AUTH_FAILED, "身份校验失败")
            }
            conn.sendFrame(Wire.macPayload(Wire.TYPE_SERVER_AUTH, Handshake.serverAuth(keys)))
            errorAllowed = false
            conn.disarmTimeout()

            if (hello.intent == Wire.INTENT_PAIR) {
                handlePairing(conn, hello, keys)
            } else {
                handleSession(conn, hello, keys)
            }
        } catch (error: Throwable) {
            val mapped = conn.mapError(error)
            if (errorAllowed && !conn.isClosed) {
                conn.armTimeout(1_000L)
                runCatching {
                    conn.sendFrame(Wire.errorPayload(mapped.code, mapped.message ?: ""))
                }
            }
        } finally {
            connections.remove(conn)
            conn.close()
        }
    }

    private fun handleSession(conn: FrameConnection, hello: Wire.Hello, keys: HandshakeKeys) {
        try {
            val channel = EncryptedChannel(conn, keys, isInitiator = false)
            // 首帧沿用 20 秒超时；收到首帧后解除，持久会话可长时间空闲等待后续动作
            conn.armTimeout(20_000L)
            var firstFrame = true
            while (true) {
                val requestFrame = channel.receive()
                if (firstFrame) {
                    firstFrame = false
                    conn.disarmTimeout()
                }
                val type = requestFrame.firstOrNull()?.toInt()?.and(0xff)
                if (type == Wire.TYPE_NOTIFY) {
                    val (route, payload) = Wire.parseNotify(requestFrame)
                    val handler = notifiers[route] ?: continue
                    runCatching {
                        handler(LinkRequest(hello.deviceId, hello.deviceName, route, payload))
                    }
                    continue
                }
                val (route, payload) = Wire.parseRequest(requestFrame)
                val handler = handlers[route]
                val response: ByteArray = if (handler != null) {
                    try {
                        val result = handler(LinkRequest(hello.deviceId, hello.deviceName, route, payload))
                        Wire.responsePayload(0, result)
                    } catch (error: Throwable) {
                        Wire.responsePayload(
                            1,
                            (error.message ?: "处理失败").toByteArray(Charsets.UTF_8),
                        )
                    }
                } else {
                    Wire.responsePayload(1, "没有注册路由：$route".toByteArray(Charsets.UTF_8))
                }
                channel.send(response)
            }
        } catch (error: Throwable) {
            // 加密通道建立后的错误直接关闭连接，客户端会得到连接已断开
        }
    }

    private fun handlePairing(conn: FrameConnection, hello: Wire.Hello, keys: HandshakeKeys) {
        val gate = CompletableFuture<GateOutcome>()
        val pendingId = UUID.randomUUID().toString()
        val item = PendingPairing(
            id = pendingId,
            deviceId = hello.deviceId,
            deviceName = hello.deviceName,
            host = conn.remoteAddress,
            sas = keys.sas,
            onResolved = { pending.remove(pendingId) },
            approveAction = { gate.complete(GateOutcome.LOCAL_APPROVE) },
            rejectAction = { gate.complete(GateOutcome.LOCAL_REJECT) },
        )
        pending[pendingId] = item
        callbackExecutor.execute { listener?.onPendingPairing(item) }

        val acceptMac = Handshake.acceptMac(keys)
        conn.armTimeout(120_000L)
        // 只启动一个读任务，避免和后续读取并发；结果同时交给闸门
        val readFuture = readers.submit(Callable {
            val result: GateOutcome = try {
                val frame = conn.receiveFrame()
                val type = frame.firstOrNull()?.toInt()?.and(0xff)
                when {
                    frame.size == 33 && type == Wire.TYPE_PAIR_ACCEPT -> {
                        if (LinkCrypto.constantTimeEquals(frame.copyOfRange(1, 33), acceptMac)) {
                            GateOutcome.REMOTE_ACCEPT
                        } else {
                            GateOutcome.RemoteReject("校验失败")
                        }
                    }
                    frame.size >= 2 && type == Wire.TYPE_PAIR_REJECT -> {
                        GateOutcome.RemoteReject(Wire.parsePairReject(frame))
                    }
                    type == Wire.TYPE_ERROR -> {
                        val (_, message) = Wire.parseError(frame)
                        GateOutcome.RemoteReject(message)
                    }
                    else -> GateOutcome.RemoteReject("未知消息")
                }
            } catch (error: Exception) {
                if (conn.isTimedOut) GateOutcome.TIMEOUT else GateOutcome.CLOSED
            }
            gate.complete(result)
            result
        })

        fun finish() {
            pending.remove(pendingId)
            callbackExecutor.execute { listener?.onPairingFinished(item) }
        }
        fun notifyPaired(device: TrustedDevice) {
            callbackExecutor.execute { listener?.onPaired(device) }
        }

        val outcome = gate.get()
        when (outcome) {
            GateOutcome.REMOTE_ACCEPT -> {
                val trusted = store.addTrusted(hello.deviceId, hello.deviceName, hello.staticPub)
                conn.armTimeout(5_000L)
                runCatching { conn.sendFrame(Wire.macPayload(Wire.TYPE_PAIR_ACCEPT, acceptMac)) }
                finish()
                notifyPaired(trusted)
            }
            GateOutcome.LOCAL_APPROVE -> {
                val trusted = store.addTrusted(hello.deviceId, hello.deviceName, hello.staticPub)
                conn.armTimeout(5_000L)
                runCatching { conn.sendFrame(Wire.macPayload(Wire.TYPE_PAIR_ACCEPT, acceptMac)) }
                conn.armTimeout(10_000L)
                val follow = runCatching { readFuture.get(11, TimeUnit.SECONDS) }
                    .getOrNull() ?: GateOutcome.CLOSED
                if (follow is GateOutcome.RemoteReject) {
                    // 客户端在最后一刻拒绝了：回滚服务端信任
                    store.removeTrusted(hello.deviceId)
                    finish()
                } else {
                    finish()
                    notifyPaired(trusted)
                }
            }
            is GateOutcome.RemoteReject -> {
                conn.armTimeout(2_000L)
                runCatching { conn.sendFrame(Wire.pairRejectPayload(7, outcome.reason)) }
                readFuture.cancel(true)
                finish()
            }
            GateOutcome.LOCAL_REJECT -> {
                conn.armTimeout(2_000L)
                runCatching { conn.sendFrame(Wire.pairRejectPayload(7, "")) }
                readFuture.cancel(true)
                finish()
            }
            else -> {
                readFuture.cancel(true)
                finish()
            }
        }
    }

    companion object {
        const val DEFAULT_PORT = 51888
        const val MAX_PORT_ATTEMPTS = 20
    }
}

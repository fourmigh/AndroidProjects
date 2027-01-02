package org.caojun.touchpad.transport

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.caojun.lanlink.FileLanLinkStorage
import org.caojun.lanlink.LanLinkClient
import org.caojun.lanlink.LanLinkException
import org.caojun.lanlink.LanLinkServer
import org.caojun.lanlink.LanLinkStore
import org.caojun.lanlink.PairingListener
import org.caojun.lanlink.PairingSession
import org.caojun.lanlink.ServerListener
import org.caojun.lanlink.TrustedDevice
import org.caojun.touchpad.core.TouchpadAction
import org.caojun.touchpad.protocol.TouchpadCodec
import org.caojun.touchpad.protocol.TouchpadConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanLinkTouchpadTransportTest {
    private val direct = Executor { it.run() }

    private fun tempDir(prefix: String): File =
        Files.createTempDirectory(prefix).toFile()

    private fun pair(clientStore: LanLinkStore, port: Int): LanLinkClient {
        val client = LanLinkClient(clientStore, direct)
        val paired = CountDownLatch(1)
        val errors = LinkedBlockingQueue<String>()
        client.startPairing(
            host = "127.0.0.1",
            port = port,
            peerName = "测试 Mac",
            timeoutMs = 10_000L,
            listener = object : PairingListener {
                override fun onSas(session: PairingSession, sas: String) {
                    session.approve()
                }

                override fun onPaired(session: PairingSession, device: TrustedDevice) {
                    paired.countDown()
                }

                override fun onRejected(session: PairingSession, reason: String) {
                    errors.offer("rejected:$reason")
                }

                override fun onFailed(session: PairingSession, error: LanLinkException) {
                    errors.offer("failed:${error.reason}:${error.message}")
                }
            },
        )
        assertTrue(
            "配对失败：${errors.poll(100, TimeUnit.MILLISECONDS)}",
            paired.await(10, TimeUnit.SECONDS),
        )
        return client
    }

    @Test
    fun sendsActionsOverPersistentSessionAndReconnects() {
        val serverDir = tempDir("touchpad-server")
        val clientDir = tempDir("touchpad-client")
        try {
            val serverStore = LanLinkStore(FileLanLinkStorage(File(serverDir, "lanlink.json")), "测试 Mac")
            val clientStore = LanLinkStore(FileLanLinkStorage(File(clientDir, "lanlink.json")), "测试手机")
            val received = LinkedBlockingQueue<TouchpadAction>()

            fun newServer(): LanLinkServer {
                val server = LanLinkServer(serverStore, "_webfilm-sync._tcp", null, direct)
                server.register(TouchpadConfig.ROUTE) {
                    """{"protocolVersion":1,"seekRangeSeconds":90,"supportedActions":["brightnessDelta","leftClick"]}"""
                        .toByteArray()
                }
                server.registerNotify(TouchpadCodec.ROUTE) { request ->
                    received.offer(TouchpadCodec.decode(request.payload))
                }
                server.listener = object : ServerListener {
                    override fun onPendingPairing(pairing: org.caojun.lanlink.PendingPairing) {
                        pairing.approve()
                    }
                }
                return server
            }

            var server = newServer()
            val port = server.start(preferredPort = 52988)
            val client = pair(clientStore, port)
            val transport = LanLinkTouchpadTransport(
                client = client,
                callbackExecutor = direct,
                connectTimeoutMs = 5_000L,
                reconnectDelayMs = 80L,
                maxReconnectAttempts = 3,
            )
            try {
                val connected = CountDownLatch(1)
                val disconnected = CountDownLatch(1)
                val reconnected = CountDownLatch(1)
                val failed = LinkedBlockingQueue<String>()
                val connectCount = AtomicInteger(0)
                transport.connect(
                    TouchpadTarget(
                        deviceId = serverStore.id,
                        deviceName = "测试 Mac",
                        host = "127.0.0.1",
                        port = port,
                    ),
                    object : TouchpadTransport.Listener {
                        override fun onConnected() {
                            connected.countDown()
                            if (connectCount.incrementAndGet() > 1) reconnected.countDown()
                        }

                        override fun onDisconnected(reason: String?) {
                            disconnected.countDown()
                        }

                        override fun onError(message: String) {
                            failed.offer(message)
                        }
                    },
                )
                assertTrue("连接超时", connected.await(5, TimeUnit.SECONDS))
                assertEquals(90f, transport.config().seekRangeSeconds, 0f)
                assertTrue(transport.config().supports(TouchpadAction.BrightnessDelta(0.1f)))
                assertFalse(transport.config().supports(TouchpadAction.RightClick))

                transport.send(TouchpadAction.BrightnessDelta(0.25f))
                transport.send(TouchpadAction.LeftClick)
                transport.send(TouchpadAction.MouseMove(0.1f, -0.2f))

                val first = received.poll(5, TimeUnit.SECONDS)
                val second = received.poll(5, TimeUnit.SECONDS)
                val third = received.poll(5, TimeUnit.SECONDS)
                assertEquals(TouchpadAction.BrightnessDelta(0.25f), first)
                assertEquals(TouchpadAction.LeftClick, second)
                assertTrue(third is TouchpadAction.MouseMove)
                third as TouchpadAction.MouseMove
                assertEquals(0.1f, third.dx, 1e-4f)
                assertEquals(-0.2f, third.dy, 1e-4f)

                // 服务端停掉：通知断开并自动重连；起新服务后恢复发送
                server.stop()
                assertTrue("未收到断开通知", disconnected.await(5, TimeUnit.SECONDS))
                server = newServer()
                assertEquals(port, server.start(preferredPort = port))
                assertTrue("重连超时", reconnected.await(5, TimeUnit.SECONDS))
                transport.send(TouchpadAction.RightClick)
                assertEquals(TouchpadAction.RightClick, received.poll(5, TimeUnit.SECONDS))

                // 主动断开不回调 onDisconnected / onError
                transport.disconnect()
                assertTrue(failed.isEmpty())
                assertEquals("一次重连后共两次连接回调", 2, connectCount.get())
            } finally {
                transport.shutdown()
                server.stop()
            }
        } finally {
            serverDir.deleteRecursively()
            clientDir.deleteRecursively()
        }
    }

    @Test
    fun configFallsBackWhenRouteMissing() {
        val serverDir = tempDir("touchpad-server-noconfig")
        val clientDir = tempDir("touchpad-client-noconfig")
        try {
            val serverStore = LanLinkStore(FileLanLinkStorage(File(serverDir, "lanlink.json")), "旧版 Mac")
            val clientStore = LanLinkStore(FileLanLinkStorage(File(clientDir, "lanlink.json")), "测试手机")
            val server = LanLinkServer(serverStore, "_webfilm-sync._tcp", null, direct)
            val port = server.start(preferredPort = 52989)
            val client = pair(clientStore, port)
            val transport = LanLinkTouchpadTransport(
                client = client,
                callbackExecutor = direct,
                connectTimeoutMs = 2_000L,
                reconnectDelayMs = 50L,
                maxReconnectAttempts = 1,
            )
            try {
                val connected = CountDownLatch(1)
                transport.connect(
                    TouchpadTarget(
                        deviceId = serverStore.id,
                        deviceName = "旧版 Mac",
                        host = "127.0.0.1",
                        port = port,
                    ),
                    object : TouchpadTransport.Listener {
                        override fun onConnected() {
                            connected.countDown()
                        }

                        override fun onDisconnected(reason: String?) {}

                        override fun onError(message: String) {}
                    },
                )
                assertTrue("连接超时", connected.await(5, TimeUnit.SECONDS))
                assertEquals(TouchpadConfig.DEFAULT, transport.config())
                assertTrue(transport.config().supports(TouchpadAction.CloseWindow))
            } finally {
                transport.shutdown()
                server.stop()
            }
        } finally {
            serverDir.deleteRecursively()
            clientDir.deleteRecursively()
        }
    }

    @Test
    fun connectFailureReportsError() {
        val clientDir = tempDir("touchpad-client-fail")
        try {
            val clientStore = LanLinkStore(FileLanLinkStorage(File(clientDir, "lanlink.json")), "测试手机")
            val client = LanLinkClient(clientStore, direct)
            val transport = LanLinkTouchpadTransport(
                client = client,
                callbackExecutor = direct,
                connectTimeoutMs = 1_000L,
                reconnectDelayMs = 50L,
                maxReconnectAttempts = 1,
            )
            val errors = LinkedBlockingQueue<String>()
            val connected = CountDownLatch(1)
            try {
                // 没有服务监听，握手/连接会失败
                transport.connect(
                    TouchpadTarget(
                        deviceId = "mac",
                        deviceName = "测试 Mac",
                        host = "127.0.0.1",
                        port = 1,
                    ),
                    object : TouchpadTransport.Listener {
                        override fun onConnected() {
                            connected.countDown()
                        }

                        override fun onDisconnected(reason: String?) {}

                        override fun onError(message: String) {
                            errors.offer(message)
                        }
                    },
                )
                assertNotNull(errors.poll(5, TimeUnit.SECONDS))
                assertEquals(1L, connected.count)
            } finally {
                transport.shutdown()
            }
        } finally {
            clientDir.deleteRecursively()
        }
    }
}

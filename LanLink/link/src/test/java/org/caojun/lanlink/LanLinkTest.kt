package org.caojun.lanlink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.interfaces.ECPrivateKey
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LanLinkTest {

    private class Events {
        val queue = LinkedBlockingQueue<String>()
        fun put(event: String) { queue.offer(event) }
        fun next(timeoutSec: Long = 10): String =
            queue.poll(timeoutSec, TimeUnit.SECONDS) ?: error("等待事件超时")
    }

    private class PairListener(
        val autoApprove: Boolean = false,
        val autoReject: Boolean = false,
    ) : PairingListener {
        val events = Events()
        override fun onSas(session: PairingSession, sas: String) {
            events.put("SAS:$sas")
            if (autoApprove) session.approve()
            if (autoReject) session.reject()
        }
        override fun onPaired(session: PairingSession, device: TrustedDevice) { events.put("PAIRED:${device.deviceId}") }
        override fun onRejected(session: PairingSession, reason: String) { events.put("REJECTED:$reason") }
        override fun onFailed(session: PairingSession, error: LanLinkException) { events.put("FAILED:${error.reason}") }
    }

    private class ServerEvents : ServerListener {
        val events = Events()
        var onPending: ((PendingPairing) -> Unit)? = null
        override fun onPendingPairing(pairing: PendingPairing) {
            events.put("PENDING:${pairing.sas}")
            onPending?.invoke(pairing)
        }
        override fun onPaired(device: TrustedDevice) { events.put("PAIRED:${device.deviceId}") }
        override fun onPairingFinished(pairing: PendingPairing) { events.put("FINISHED:${pairing.id}") }
        override fun onStarted(port: Int) { events.put("STARTED:$port") }
    }

    private fun tempDir(name: String): File =
        Files.createTempDirectory("lanlink-test-$name").toFile()

    private fun keyPairPub(store: LanLinkStore): ByteArray = store.identity.publicRaw

    @Test
    fun cryptoBasics() {
        val prk = LinkCrypto.hkdfExtract("salt".toByteArray(), "ikm".toByteArray())
        val okm = LinkCrypto.hkdfExpand(prk, "info".toByteArray(), 42)
        assertEquals(42, okm.size)
        assertArrayEquals(okm, LinkCrypto.hkdfExpand(prk, "info".toByteArray(), 42))
        assertEquals("000000", LinkCrypto.sas(byteArrayOf(0, 0, 0, 0)))
        assertEquals("000000", LinkCrypto.sas(byteArrayOf(0x00, 0x0f, 0x42, 0x40)))
        assertEquals("000001", LinkCrypto.sas(byteArrayOf(0x00, 0x0f, 0x42, 0x41)))
        val key = ByteArray(32) { it.toByte() }
        val nonce = ByteArray(12)
        val sealed = LinkCrypto.seal(key, nonce, "hello".toByteArray())
        assertArrayEquals("hello".toByteArray(), LinkCrypto.open(key, nonce, sealed))
        val tampered = sealed.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        try {
            LinkCrypto.open(key, nonce, tampered)
            fail("tampered ciphertext should fail")
        } catch (expected: LanLinkException) {
            assertEquals(LanLinkReason.AUTHENTICATION_FAILED, expected.reason)
        }
        val wrongNonce = nonce.copyOf().also { it[11] = 1 }
        try {
            LinkCrypto.open(key, wrongNonce, sealed)
            fail("wrong nonce should fail")
        } catch (expected: LanLinkException) {
            assertEquals(LanLinkReason.AUTHENTICATION_FAILED, expected.reason)
        }
    }

    @Test
    fun handshakeAgreesAndMitmSasDiffers() {
        val cStatic = LinkCrypto.generateKeyPair()
        val cEph = LinkCrypto.generateKeyPair()
        val sStatic = LinkCrypto.generateKeyPair()
        val sEph = LinkCrypto.generateKeyPair()
        val mStatic = LinkCrypto.generateKeyPair()
        val mEph = LinkCrypto.generateKeyPair()
        fun identity(id: String, name: String, key: java.security.KeyPair) = LinkIdentity(id, name, key)

        val cleanHello = Wire.helloPayload(Wire.INTENT_SESSION, identity("client", "手机", cStatic), LinkCrypto.publicRaw(cEph.public as java.security.interfaces.ECPublicKey))
        val cleanAck = Wire.helloAckPayload(identity("server", "Mac", sStatic), LinkCrypto.publicRaw(sEph.public as java.security.interfaces.ECPublicKey))
        val a = Handshake.derive(
            HandshakeRole.INITIATOR, cleanHello, cleanAck,
            cStatic.private as ECPrivateKey, LinkCrypto.publicRaw(sStatic.public as java.security.interfaces.ECPublicKey),
            cEph.private as ECPrivateKey, LinkCrypto.publicRaw(sEph.public as java.security.interfaces.ECPublicKey),
        )
        val b = Handshake.derive(
            HandshakeRole.RESPONDER, cleanHello, cleanAck,
            sStatic.private as ECPrivateKey, LinkCrypto.publicRaw(cStatic.public as java.security.interfaces.ECPublicKey),
            sEph.private as ECPrivateKey, LinkCrypto.publicRaw(cEph.public as java.security.interfaces.ECPublicKey),
        )
        assertEquals(a.sas, b.sas)
        assertArrayEquals(a.c2sKey, b.c2sKey)
        assertArrayEquals(a.s2cKey, b.s2cKey)
        assertArrayEquals(Handshake.clientAuth(a), Handshake.clientAuth(b))

        // 中间人：客户端看到攻击者的 ACK，服务端看到攻击者伪造的 HELLO
        val fakeAck = Wire.helloAckPayload(identity("server", "Mac", mStatic), LinkCrypto.publicRaw(mEph.public as java.security.interfaces.ECPublicKey))
        val clientKeys = Handshake.derive(
            HandshakeRole.INITIATOR, cleanHello, fakeAck,
            cStatic.private as ECPrivateKey, LinkCrypto.publicRaw(mStatic.public as java.security.interfaces.ECPublicKey),
            cEph.private as ECPrivateKey, LinkCrypto.publicRaw(mEph.public as java.security.interfaces.ECPublicKey),
        )
        val fakeHello = Wire.helloPayload(Wire.INTENT_PAIR, identity("client", "手机", mStatic), LinkCrypto.publicRaw(mEph.public as java.security.interfaces.ECPublicKey))
        val serverKeys = Handshake.derive(
            HandshakeRole.RESPONDER, fakeHello, cleanAck,
            sStatic.private as ECPrivateKey, LinkCrypto.publicRaw(mStatic.public as java.security.interfaces.ECPublicKey),
            sEph.private as ECPrivateKey, LinkCrypto.publicRaw(mEph.public as java.security.interfaces.ECPublicKey),
        )
        assertTrue(a.sas != clientKeys.sas)
        assertTrue(a.sas != serverKeys.sas)
    }

    @Test
    fun pairingRequestAndUntrustedRejection() {
        val serverDir = tempDir("server")
        val clientDir = tempDir("client")
        val serverStore = LanLinkStore(FileLanLinkStorage(File(serverDir, "lanlink.json")), "测试 Mac")
        val clientStore = LanLinkStore(FileLanLinkStorage(File(clientDir, "lanlink.json")), "测试手机")
        val server = LanLinkServer(serverStore, "_webfilm-sync._tcp")
        val serverEvents = ServerEvents()
        server.listener = serverEvents
        server.register("history/sync") { request -> "echo:".toByteArray() + request.payload }
        val port = server.start(52888)
        assertTrue(port >= 52888)
        val client = LanLinkClient(clientStore)

        // 未配对直接请求 → 被拒
        try {
            client.request("127.0.0.1", port, "history/sync", "x".toByteArray(), 5000)
            fail("untrusted request should fail")
        } catch (expected: LanLinkException) {
            assertEquals(LanLinkReason.NOT_PAIRED, expected.reason)
        }

        // 拒绝配对
        val rejectListener = PairListener()
        val rejectSession = client.startPairing("127.0.0.1", port, "测试 Mac", 30_000, rejectListener)
        val sasEvent = rejectListener.events.next()
        assertTrue(sasEvent.startsWith("SAS:"))
        rejectSession.reject()
        assertTrue(rejectListener.events.next().startsWith("REJECTED:"))
        assertTrue(clientStore.trustedDevices.isEmpty())
        Thread.sleep(300)
        assertTrue(serverStore.trustedDevices.isEmpty())

        // 手机端确认配对
        val pairListener = PairListener(autoApprove = true)
        client.startPairing("127.0.0.1", port, "测试 Mac", 30_000, pairListener)
        val sas2 = pairListener.events.next()
        assertTrue(sas2.startsWith("SAS:"))
        val paired = pairListener.events.next()
        assertEquals("PAIRED:${serverStore.id}", paired)
        assertTrue(clientStore.isTrusted(serverStore.id, keyPairPub(serverStore)))
        var waited = 0
        while (!serverStore.isTrusted(clientStore.id, keyPairPub(clientStore)) && waited < 3000) {
            Thread.sleep(50)
            waited += 50
        }
        assertTrue(serverStore.isTrusted(clientStore.id, keyPairPub(clientStore)))

        // 已配对：加密路由往返
        val response = client.request("127.0.0.1", port, "history/sync", "合集".toByteArray(Charsets.UTF_8))
        assertArrayEquals("echo:合集".toByteArray(Charsets.UTF_8), response)

        // 未知路由
        try {
            client.request("127.0.0.1", port, "nope", ByteArray(0))
            fail("unknown route should fail")
        } catch (expected: LanLinkException) {
            assertEquals(LanLinkReason.HANDLER_ERROR, expected.reason)
        }

        // 第二台手机由 Mac 端确认配对
        val secondStore = LanLinkStore(FileLanLinkStorage(File(tempDir("client2"), "lanlink.json")), "测试手机2")
        val secondClient = LanLinkClient(secondStore)
        val serverApprove = PairListener()
        val latch = CountDownLatch(1)
        serverEvents.onPending = { pairing -> latch.countDown(); pairing.approve() }
        secondClient.startPairing("127.0.0.1", port, "测试 Mac", 30_000, serverApprove)
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        assertTrue(serverApprove.events.next().startsWith("SAS:"))
        assertEquals("PAIRED:${serverStore.id}", serverApprove.events.next())
        assertTrue(serverStore.isTrusted(secondStore.id, keyPairPub(secondStore)))
        assertArrayEquals(
            "echo:ok".toByteArray(),
            secondClient.request("127.0.0.1", port, "history/sync", "ok".toByteArray()),
        )
        serverEvents.onPending = null

        // 持久加密会话：一次握手后连续发送单向 NOTIFY 帧，连接保持打开
        val notifyQueue = LinkedBlockingQueue<String>()
        server.registerNotify("touchpad/control") { request ->
            notifyQueue.offer(request.payload.toString(Charsets.UTF_8))
        }
        val sessionEvents = LinkedBlockingQueue<String>()
        val session = client.openSession(
            host = "127.0.0.1",
            port = port,
            timeoutMs = 5000,
            listener = object : SessionListener {
                override fun onClosed(error: LanLinkException?) {
                    sessionEvents.offer("CLOSED:${error?.reason}")
                }
            },
        )
        session.send("touchpad/control", "one".toByteArray())
        session.send("touchpad/control", "two".toByteArray())
        assertEquals("one", notifyQueue.poll(5, TimeUnit.SECONDS))
        assertEquals("two", notifyQueue.poll(5, TimeUnit.SECONDS))
        assertFalse(session.isClosed)
        // 持久会话存在时普通请求/响应仍可正常使用
        assertArrayEquals(
            "echo:ok".toByteArray(),
            client.request("127.0.0.1", port, "history/sync", "ok".toByteArray()),
        )
        session.close()
        assertTrue(session.isClosed)
        assertNull(sessionEvents.poll(300, TimeUnit.MILLISECONDS))

        // 对端断开时持久会话通过监听回调通知
        val closeEvents = LinkedBlockingQueue<String>()
        val closeSession = client.openSession(
            host = "127.0.0.1",
            port = port,
            timeoutMs = 5000,
            listener = object : SessionListener {
                override fun onClosed(error: LanLinkException?) {
                    closeEvents.offer("CLOSED:${error?.reason}")
                }
            },
        )
        closeSession.send("touchpad/control", "three".toByteArray())
        assertEquals("three", notifyQueue.poll(5, TimeUnit.SECONDS))
        server.stop()
        assertTrue(closeEvents.poll(5, TimeUnit.SECONDS)?.startsWith("CLOSED:") == true)
        closeSession.close()

        // 持久化
        val reloaded = LanLinkStore(FileLanLinkStorage(File(serverDir, "lanlink.json")), "别的名字")
        assertEquals(serverStore.id, reloaded.id)
        assertEquals(serverStore.trustedDevices.size, reloaded.trustedDevices.size)
        assertTrue(reloaded.isTrusted(clientStore.id, keyPairPub(clientStore)))
        reloaded.removeTrusted(clientStore.id)
        assertFalse(reloaded.isTrusted(clientStore.id, keyPairPub(clientStore)))

        // 服务端已移除设备后请求被拒
        server.stop()
        val freshStore = LanLinkStore(FileLanLinkStorage(File(serverDir, "lanlink.json")), "测试 Mac")
        val freshServer = LanLinkServer(freshStore, "_webfilm-sync._tcp")
        freshServer.register("history/sync") { it.payload }
        val newPort = freshServer.start(port)
        try {
            client.request("127.0.0.1", newPort, "history/sync", "x".toByteArray(), 5000)
            fail("removed device should be rejected")
        } catch (expected: LanLinkException) {
            assertEquals(LanLinkReason.NOT_PAIRED, expected.reason)
        }
        freshServer.stop()
        serverDir.deleteRecursively()
        clientDir.deleteRecursively()
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    /**
     * 跨端互操作向量：固定密钥由 macOS 版实现算出期望值，
     * 任何一端改动协议、密钥派生或编码都会在这里失败。
     */
    @Test
    fun interopVectorMatchesMacImplementation() {
        val cS = LinkCrypto.restoreKeyPair(
            LinkCrypto.unbase64("MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg7NEHyE4zPeRRz7Jo1+Of8b8BMELizudtLGpDdFc7QvmhRANCAARp2VoKOyd9+UEefUEqLeBoqfhv8pwq8sGyVefT1xIlx9XmHYOUSuGFseMGkERgJzC4xhNR2BcIaw1ozTOekQMK"),
            LinkCrypto.unbase64("BGnZWgo7J335QR59QSot4Gip+G/ynCrywbJV59PXEiXH1eYdg5RK4YWx4waQRGAnMLjGE1HYFwhrDWjNM56RAwo="),
        )
        val cEPriv = LinkCrypto.unbase64("IdLerlexchd6x/LSo/flgnQVCo9JdnhQ7LywwTeTNSw=")
        val cEPub = LinkCrypto.unbase64("BK2uS4JmOsf5LwJF+lvdYOuBVUAGl1Yp1id+surIEHA3oVO09iRMpx7A3emgaS2ieprxKthP10aXOfmLhKpMOrM=")
        val sS = LinkCrypto.restoreKeyPair(
            LinkCrypto.unbase64("MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgK2Q1L20xBb/Oq4gyrinxWghMBJv0w3C/ce4lQPAuo0ahRANCAASNG1p5HGAARK/8u8SRsgCKt6Rz068eqcpAdH0LCQ/CnnQM2M3tr0ix4rqtHMSmfZF2sNVCKKk9FkZpqXOxv5Ld"),
            LinkCrypto.unbase64("BI0bWnkcYABEr/y7xJGyAIq3pHPTrx6pykB0fQsJD8KedAzYze2vSLHiuq0cxKZ9kXaw1UIoqT0WRmmpc7G/kt0="),
        )
        val sEPriv = LinkCrypto.unbase64("3f1gpyD2e/gphyIoR/OiYsFt6fZ2VF2YtsuMVxUKtl4=")
        val sEPub = LinkCrypto.unbase64("BBGSPAnhMQYfk7iK7neJa/RO2ks7AjRw8leEmnHSrBmnAMXLiQ9MHMYNXIz4wwxbnn3MnxUbPVk1FeCbUFKW1Tk=")
        val cE = LinkCrypto.restoreKeyPair(
            LinkCrypto.unbase64("MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgIdLerlexchd6x/LSo/flgnQVCo9JdnhQ7LywwTeTNSyhRANCAAStrkuCZjrH+S8CRfpb3WDrgVVABpdWKdYnfrLqyBBwN6FTtPYkTKcewN3poGktonqa8SrYT9dGlzn5i4SqTDqz"),
            cEPub,
        )
        val hello = Wire.helloPayload(Wire.INTENT_PAIR, LinkIdentity("client", "手机", cS), cEPub)
        val ack = Wire.helloAckPayload(LinkIdentity("server", "Mac", sS), sEPub)
        val keys = Handshake.derive(
            HandshakeRole.INITIATOR, hello, ack,
            cS.private as ECPrivateKey,
            LinkCrypto.publicRaw(sS.public as java.security.interfaces.ECPublicKey),
            cE.private as ECPrivateKey,
            sEPub,
        )
        assertEquals("363329", keys.sas)
        assertEquals("32d2a7ad4f77c54405d34c1cfb9bd1b21617c8bb9e62726658eba01752a1bd5d", hex(keys.authKey))
        assertEquals("f6fb504cec4bfe8dec114904601c8632f3e034d4fc4e82f793f89b34902e8147", hex(keys.c2sKey))
        assertEquals("d117186a1d5df36c8c13f4d6cbeedc6b8fce29229a329f37c1576b5257236c42", hex(keys.s2cKey))
        assertEquals("c4bcdc2871fa0684edbc61809250adec4142553c2eb6bb609beef35c7e1e928d", hex(Handshake.clientAuth(keys)))
        assertEquals("893e7cc22555a055c73b608dc503c3edaca5b026e66ae56b697e73a73d859189", hex(Handshake.serverAuth(keys)))
        assertEquals("2a2f86046d2a171e838775ce901ad498cf10bfea7de8a88c284f48a47f8c934f", hex(Handshake.acceptMac(keys)))
        // 服务端侧用同样的固定密钥派生应得到完全相同的值
        val serverKeys = Handshake.derive(
            HandshakeRole.RESPONDER, hello, ack,
            sS.private as ECPrivateKey,
            LinkCrypto.publicRaw(cS.public as java.security.interfaces.ECPublicKey),
            LinkCrypto.restoreKeyPair(LinkCrypto.unbase64("MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg3f1gpyD2e/gphyIoR/OiYsFt6fZ2VF2YtsuMVxUKtl6hRANCAAQRkjwJ4TEGH5O4iu53iWv0TtpLOwI0cPJXhJpx0qwZpwDFy4kPTBzGDVyM+MMMW559zJ8VGz1ZNRXgm1BSltU5"), sEPub).private as ECPrivateKey,            cEPub,
        )
        assertEquals(keys.sas, serverKeys.sas)
        assertArrayEquals(keys.c2sKey, serverKeys.c2sKey)
        assertArrayEquals(keys.s2cKey, serverKeys.s2cKey)
    }
}

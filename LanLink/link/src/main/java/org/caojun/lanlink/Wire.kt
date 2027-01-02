package org.caojun.lanlink

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.security.KeyPair
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey

/** 本机通道身份：设备 id、名称和长期 ECDH 密钥。 */
internal class LinkIdentity(
    val deviceId: String,
    val deviceName: String,
    val keyPair: KeyPair,
) {
    val publicRaw: ByteArray
        get() = LinkCrypto.publicRaw(keyPair.public as ECPublicKey)
    val privateKey: ECPrivateKey
        get() = keyPair.private as ECPrivateKey
}

/** 握手派生出的密钥与 SAS。 */
internal class HandshakeKeys(
    val authKey: ByteArray,
    val c2sKey: ByteArray,
    val s2cKey: ByteArray,
    val sas: String,
    val transcript: ByteArray,
)

/**
 * 线上协议编解码。所有整数为大端；字符串是 u16 长度 + UTF-8。
 * 与 macOS 版 `Wire` 逐字节一致。
 */
internal object Wire {
    const val VERSION = 1
    val DOMAIN = "webfilm-lanlink-v1".toByteArray(Charsets.UTF_8)
    const val MAX_FRAME = 16 * 1024 * 1024
    const val MAX_STRING = 512
    const val PUBLIC_KEY_LENGTH = 65

    const val TYPE_HELLO = 0x01
    const val TYPE_HELLO_ACK = 0x02
    const val TYPE_CLIENT_AUTH = 0x03
    const val TYPE_SERVER_AUTH = 0x04
    const val TYPE_PAIR_ACCEPT = 0x05
    const val TYPE_PAIR_REJECT = 0x06
    const val TYPE_REQUEST = 0x20
    const val TYPE_RESPONSE = 0x21
    const val TYPE_NOTIFY = 0x22
    const val TYPE_ERROR = 0x7f

    const val INTENT_SESSION = 0
    const val INTENT_PAIR = 1

    class Hello(
        val intent: Int,
        val deviceId: String,
        val deviceName: String,
        val staticPub: ByteArray,
        val ephemeralPub: ByteArray,
    )

    class HelloAck(
        val deviceId: String,
        val deviceName: String,
        val staticPub: ByteArray,
        val ephemeralPub: ByteArray,
    )

    private fun bad(message: String): LanLinkException =
        LanLinkException(LanLinkReason.BAD_REQUEST, message)

    private fun writeString(out: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_STRING) throw bad("字符串过长")
        out.writeShort(bytes.size)
        out.write(bytes)
    }

    private fun readString(buffer: ByteBuffer): String {
        if (buffer.remaining() < 2) throw bad("消息过短")
        val length = buffer.short.toInt() and 0xffff
        if (length > MAX_STRING || buffer.remaining() < length) throw bad("字符串长度不正确")
        val bytes = ByteArray(length)
        buffer.get(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    fun validPublicKey(data: ByteArray): Boolean =
        data.size == PUBLIC_KEY_LENGTH && (data[0].toInt() and 0xff) == 0x04

    private inline fun build(block: (DataOutputStream) -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        block(out)
        out.flush()
        return bytes.toByteArray()
    }

    fun helloPayload(intent: Int, identity: LinkIdentity, ephemeralPub: ByteArray): ByteArray = build { out ->
        out.writeByte(TYPE_HELLO)
        out.writeByte(VERSION)
        out.writeByte(intent)
        writeString(out, identity.deviceId)
        writeString(out, identity.deviceName)
        out.write(identity.publicRaw)
        out.write(ephemeralPub)
    }

    fun parseHello(payload: ByteArray): Hello {
        if (payload.size < 3) throw bad("消息过短")
        val buffer = ByteBuffer.wrap(payload)
        if (buffer.get().toInt() and 0xff != TYPE_HELLO) throw bad("不是 HELLO")
        if (buffer.get().toInt() and 0xff != VERSION) {
            throw LanLinkException(LanLinkReason.BAD_VERSION, "协议版本不一致")
        }
        val intent = buffer.get().toInt() and 0xff
        val deviceId = readString(buffer)
        val deviceName = readString(buffer)
        if (buffer.remaining() < PUBLIC_KEY_LENGTH * 2) throw bad("公钥长度不正确")
        val staticPub = ByteArray(PUBLIC_KEY_LENGTH)
        val ephemeralPub = ByteArray(PUBLIC_KEY_LENGTH)
        buffer.get(staticPub)
        buffer.get(ephemeralPub)
        if (!validPublicKey(staticPub) || !validPublicKey(ephemeralPub)) throw bad("公钥格式不正确")
        return Hello(intent, deviceId, deviceName, staticPub, ephemeralPub)
    }

    fun helloAckPayload(identity: LinkIdentity, ephemeralPub: ByteArray): ByteArray = build { out ->
        out.writeByte(TYPE_HELLO_ACK)
        out.writeByte(VERSION)
        writeString(out, identity.deviceId)
        writeString(out, identity.deviceName)
        out.write(identity.publicRaw)
        out.write(ephemeralPub)
    }

    fun parseHelloAck(payload: ByteArray): HelloAck {
        if (payload.size < 2) throw bad("消息过短")
        val buffer = ByteBuffer.wrap(payload)
        if (buffer.get().toInt() and 0xff != TYPE_HELLO_ACK) throw bad("不是 HELLO_ACK")
        if (buffer.get().toInt() and 0xff != VERSION) {
            throw LanLinkException(LanLinkReason.BAD_VERSION, "协议版本不一致")
        }
        val deviceId = readString(buffer)
        val deviceName = readString(buffer)
        if (buffer.remaining() < PUBLIC_KEY_LENGTH * 2) throw bad("公钥长度不正确")
        val staticPub = ByteArray(PUBLIC_KEY_LENGTH)
        val ephemeralPub = ByteArray(PUBLIC_KEY_LENGTH)
        buffer.get(staticPub)
        buffer.get(ephemeralPub)
        if (!validPublicKey(staticPub) || !validPublicKey(ephemeralPub)) throw bad("公钥格式不正确")
        return HelloAck(deviceId, deviceName, staticPub, ephemeralPub)
    }

    fun macPayload(type: Int, mac: ByteArray): ByteArray {
        val out = ByteArray(1 + mac.size)
        out[0] = type.toByte()
        System.arraycopy(mac, 0, out, 1, mac.size)
        return out
    }

    fun parseMac(payload: ByteArray, expectedType: Int): ByteArray {
        if (payload.size != 33 || (payload[0].toInt() and 0xff) != expectedType) {
            throw LanLinkException(LanLinkReason.AUTH_FAILED, "身份校验失败")
        }
        return payload.copyOfRange(1, 33)
    }

    private fun messageWithText(type: Int, code: Int, message: String): ByteArray = build { out ->
        out.writeByte(type)
        out.writeByte(code)
        val bytes = message.take(160).toByteArray(Charsets.UTF_8)
        val clipped = if (bytes.size > MAX_STRING) bytes.copyOf(MAX_STRING) else bytes
        out.writeShort(clipped.size)
        out.write(clipped)
    }

    fun errorPayload(code: Int, message: String): ByteArray = messageWithText(TYPE_ERROR, code, message)

    fun pairRejectPayload(code: Int, message: String): ByteArray = messageWithText(TYPE_PAIR_REJECT, code, message)

    fun parseError(payload: ByteArray): Pair<Int, String> {
        if (payload.size < 2 || (payload[0].toInt() and 0xff) != TYPE_ERROR) throw bad("不是 ERROR")
        val buffer = ByteBuffer.wrap(payload)
        buffer.get()
        val code = buffer.get().toInt() and 0xff
        val message = runCatching { readString(buffer) }.getOrDefault("")
        return code to message
    }

    fun parsePairReject(payload: ByteArray): String {
        if (payload.size < 2) return ""
        return runCatching {
            val buffer = ByteBuffer.wrap(payload)
            buffer.get()
            buffer.get()
            readString(buffer)
        }.getOrDefault("")
    }

    fun requestPayload(route: String, payload: ByteArray): ByteArray = routeMessage(TYPE_REQUEST, route, payload)

    fun parseRequest(payload: ByteArray): Pair<String, ByteArray> =
        parseRouteMessage(payload, TYPE_REQUEST, "REQUEST")

    /** 单向通知帧：同样携带 route + 不透明负载，但服务端不返回 RESPONSE，用于持久会话里的连续动作。 */
    fun notifyPayload(route: String, payload: ByteArray): ByteArray = routeMessage(TYPE_NOTIFY, route, payload)

    fun parseNotify(payload: ByteArray): Pair<String, ByteArray> =
        parseRouteMessage(payload, TYPE_NOTIFY, "NOTIFY")

    private fun routeMessage(type: Int, route: String, payload: ByteArray): ByteArray = build { out ->
        out.writeByte(type)
        writeString(out, route)
        out.write(payload)
    }

    private fun parseRouteMessage(payload: ByteArray, type: Int, label: String): Pair<String, ByteArray> {
        if (payload.isEmpty() || (payload[0].toInt() and 0xff) != type) throw bad("不是 $label")
        val buffer = ByteBuffer.wrap(payload)
        buffer.get()
        val route = readString(buffer)
        val rest = ByteArray(buffer.remaining())
        buffer.get(rest)
        return route to rest
    }

    fun responsePayload(status: Int, payload: ByteArray): ByteArray {
        val out = ByteArray(2 + payload.size)
        out[0] = TYPE_RESPONSE.toByte()
        out[1] = status.toByte()
        System.arraycopy(payload, 0, out, 2, payload.size)
        return out
    }

    fun parseResponse(payload: ByteArray): Pair<Int, ByteArray> {
        if (payload.size < 2 || (payload[0].toInt() and 0xff) != TYPE_RESPONSE) throw bad("不是 RESPONSE")
        return (payload[1].toInt() and 0xff) to payload.copyOfRange(2, payload.size)
    }
}

internal enum class HandshakeRole {
    INITIATOR,
    RESPONDER,
}

/**
 * 握手密钥派生，两端计算顺序固定：
 * ikm = ee || ss || es || se，th = SHA256(domain || hello || helloAck)，
 * prk = HKDF-Extract(salt = th, ikm)，再分别派生 auth / c2s / s2c / sas。
 */
internal object Handshake {
    fun derive(
        role: HandshakeRole,
        hello: ByteArray,
        helloAck: ByteArray,
        staticKey: ECPrivateKey,
        peerStaticPub: ByteArray,
        ephemeralKey: ECPrivateKey,
        peerEphemeralPub: ByteArray,
    ): HandshakeKeys {
        val ee = LinkCrypto.ecdh(ephemeralKey, peerEphemeralPub)
        val ss = LinkCrypto.ecdh(staticKey, peerStaticPub)
        val es: ByteArray
        val se: ByteArray
        if (role == HandshakeRole.INITIATOR) {
            es = LinkCrypto.ecdh(ephemeralKey, peerStaticPub)
            se = LinkCrypto.ecdh(staticKey, peerEphemeralPub)
        } else {
            es = LinkCrypto.ecdh(staticKey, peerEphemeralPub)
            se = LinkCrypto.ecdh(ephemeralKey, peerStaticPub)
        }
        val ikm = ee + ss + es + se
        val transcript = LinkCrypto.sha256(Wire.DOMAIN + hello + helloAck)
        val prk = LinkCrypto.hkdfExtract(transcript, ikm)
        return HandshakeKeys(
            authKey = LinkCrypto.hkdfExpand(prk, "lanlink auth".toByteArray(Charsets.UTF_8), 32),
            c2sKey = LinkCrypto.hkdfExpand(prk, "lanlink c2s".toByteArray(Charsets.UTF_8), 32),
            s2cKey = LinkCrypto.hkdfExpand(prk, "lanlink s2c".toByteArray(Charsets.UTF_8), 32),
            sas = LinkCrypto.sas(LinkCrypto.hkdfExpand(prk, "lanlink sas".toByteArray(Charsets.UTF_8), 4)),
            transcript = transcript,
        )
    }

    fun clientAuth(keys: HandshakeKeys): ByteArray =
        LinkCrypto.hmac(keys.authKey, "client".toByteArray(Charsets.UTF_8) + keys.transcript)

    fun serverAuth(keys: HandshakeKeys): ByteArray =
        LinkCrypto.hmac(keys.authKey, "server".toByteArray(Charsets.UTF_8) + keys.transcript)

    fun acceptMac(keys: HandshakeKeys): ByteArray =
        LinkCrypto.hmac(keys.authKey, "accept".toByteArray(Charsets.UTF_8) + keys.transcript)
}

/** 握手完成后的加密帧通道：AES-256-GCM，双向各自计数 nonce（4 字节 0 + 8 字节计数器）。 */
internal class EncryptedChannel(
    private val connection: FrameConnection,
    keys: HandshakeKeys,
    isInitiator: Boolean,
) {
    private val sendKey = if (isInitiator) keys.c2sKey else keys.s2cKey
    private val receiveKey = if (isInitiator) keys.s2cKey else keys.c2sKey
    private var sendCounter = 0L
    private var receiveCounter = 0L

    private fun nonce(counter: Long): ByteArray {
        val data = ByteArray(12)
        for (i in 0 until 8) {
            data[11 - i] = ((counter ushr (8 * i)) and 0xff).toByte()
        }
        return data
    }

    fun send(plaintext: ByteArray) {
        val nonce = nonce(sendCounter)
        sendCounter++
        val sealed = LinkCrypto.seal(sendKey, nonce, plaintext)
        connection.sendFrame(nonce + sealed)
    }

    fun receive(): ByteArray {
        val frame = connection.receiveFrame()
        if (frame.size < 12 + 16) {
            throw LanLinkException(LanLinkReason.AUTHENTICATION_FAILED, "密文过短")
        }
        val nonce = frame.copyOfRange(0, 12)
        if (!LinkCrypto.constantTimeEquals(nonce, nonce(receiveCounter))) {
            throw LanLinkException(LanLinkReason.AUTHENTICATION_FAILED, "加密校验失败")
        }
        receiveCounter++
        return LinkCrypto.open(receiveKey, nonce, frame.copyOfRange(12, frame.size))
    }
}

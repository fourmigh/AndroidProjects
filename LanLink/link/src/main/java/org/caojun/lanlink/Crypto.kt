package org.caojun.lanlink

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 通道用到的密码学原语：ECDH P-256、HKDF-SHA256、HMAC-SHA256、AES-256-GCM。
 * 全部基于 javax.crypto 和 JDK 标准库，与 macOS 版（CryptoKit）逐字节兼容。
 */
internal object LinkCrypto {

    private val ecParams: ECParameterSpec by lazy {
        val params = java.security.AlgorithmParameters.getInstance("EC")
        params.init(ECGenParameterSpec("secp256r1"))
        params.getParameterSpec(ECParameterSpec::class.java)
    }

    private val secureRandom = SecureRandom()

    fun generateKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        }.generateKeyPair()

    fun restoreKeyPair(privatePkcs8: ByteArray, publicRaw: ByteArray): KeyPair {
        val priv = KeyFactory.getInstance("EC")
            .generatePrivate(PKCS8EncodedKeySpec(privatePkcs8)) as ECPrivateKey
        val pub = publicFromRaw(publicRaw)
        return KeyPair(pub, priv)
    }

    /** 未压缩公钥点：0x04 || X(32) || Y(32)，共 65 字节。 */
    fun publicRaw(pub: ECPublicKey): ByteArray {
        val out = ByteArray(65)
        out[0] = 0x04
        val x = toFixed32(pub.w.affineX)
        val y = toFixed32(pub.w.affineY)
        System.arraycopy(x, 0, out, 1, 32)
        System.arraycopy(y, 0, out, 33, 32)
        return out
    }

    fun publicFromRaw(raw: ByteArray): ECPublicKey {
        if (raw.size != 65 || raw[0].toInt() and 0xff != 0x04) {
            throw LanLinkException(LanLinkReason.BAD_REQUEST, "公钥格式不正确")
        }
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        return KeyFactory.getInstance("EC")
            .generatePublic(ECPublicKeySpec(ECPoint(x, y), ecParams)) as ECPublicKey
    }

    private fun toFixed32(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        val out = ByteArray(32)
        when {
            bytes.size == 32 -> return bytes
            bytes.size > 32 -> System.arraycopy(bytes, bytes.size - 32, out, 0, 32)
            else -> System.arraycopy(bytes, 0, out, 32 - bytes.size, bytes.size)
        }
        return out
    }

    /** ECDH，返回 32 字节共享密钥（X 坐标）。 */
    fun ecdh(privateKey: ECPrivateKey, peerPublicRaw: ByteArray): ByteArray {
        val pub = try {
            publicFromRaw(peerPublicRaw)
        } catch (error: LanLinkException) {
            throw error
        } catch (error: Exception) {
            throw LanLinkException(LanLinkReason.BAD_REQUEST, "公钥格式不正确")
        }
        return try {
            val agreement = KeyAgreement.getInstance("ECDH")
            agreement.init(privateKey)
            agreement.doPhase(pub, true)
            val secret = agreement.generateSecret()
            if (secret.size == 32) secret else toFixed32(BigInteger(1, secret))
        } catch (error: Exception) {
            throw LanLinkException(LanLinkReason.AUTH_FAILED, "密钥协商失败")
        }
    }

    fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun hkdfExtract(salt: ByteArray, ikm: ByteArray): ByteArray =
        hmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)

    fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var block = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            val input = java.io.ByteArrayOutputStream()
            input.write(block)
            input.write(info)
            input.write(counter and 0xff)
            block = hmac(prk, input.toByteArray())
            out.write(block)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, length: Int): ByteArray =
        hkdfExpand(hkdfExtract(salt, ikm), info.toByteArray(Charsets.UTF_8), length)

    /** 6 位数字（SAS）：取 4 字节大端整数对 1_000_000 取模，左侧补零。 */
    fun sas(from: ByteArray): String {
        var value = 0L
        for (i in 0 until minOf(4, from.size)) {
            value = (value shl 8) or (from[i].toLong() and 0xff)
        }
        return String.format(Locale.US, "%06d", value % 1_000_000L)
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }

    /** AES-256-GCM 加密，返回 密文 || 16 字节 tag。 */
    fun seal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray): ByteArray = try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, nonce),
        )
        cipher.doFinal(plaintext)
    } catch (error: Exception) {
        throw LanLinkException(LanLinkReason.AUTHENTICATION_FAILED, "加密失败")
    }

    /** 解密 密文 || 16 字节 tag。 */
    fun open(key: ByteArray, nonce: ByteArray, combined: ByteArray): ByteArray {
        if (combined.size < 16) {
            throw LanLinkException(LanLinkReason.AUTHENTICATION_FAILED, "密文过短")
        }
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(128, nonce),
            )
            cipher.doFinal(combined)
        } catch (error: Exception) {
            throw LanLinkException(LanLinkReason.AUTHENTICATION_FAILED, "加密校验失败")
        }
    }

    fun base64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

    fun unbase64(text: String): ByteArray = java.util.Base64.getDecoder().decode(text)
}

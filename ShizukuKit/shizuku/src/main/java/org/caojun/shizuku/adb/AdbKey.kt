package org.caojun.shizuku.adb

import android.content.Context
import android.util.Base64
import android.util.Log
import org.conscrypt.Conscrypt
import java.io.File
import java.math.BigInteger
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Locale
import javax.crypto.Cipher
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/**
 * ADB 客户端身份：一对 RSA 密钥 + 自签名证书。
 *
 * - 连接 adbd 时用证书做 TLS 客户端认证，再用 [sign] 回应 A_AUTH 挑战；
 * - 配对时把 [adbPublicKeyWithName] 通过 SPAKE2 加密通道发给设备。
 *
 * 配对记录由设备侧按公钥保存，所以密钥必须持久化，重启 App 不能重新生成。
 */
class AdbKey internal constructor(
    val privateKey: RSAPrivateKey,
    val certificate: X509Certificate,
    private val deviceName: String,
) {

    val publicKey: RSAPublicKey = certificate.publicKey as RSAPublicKey

    /** ADB 私有格式公钥 + " name\0"，配对和 A_AUTH 都用这个字节串。 */
    val adbPublicKeyWithName: ByteArray by lazy { encodePublicKeyWithName(deviceName) }

    /** TLS 上下文（客户端证书 + 信任所有服务端证书）。 */
    val sslContext: SSLContext by lazy { createSslContext() }

    fun sign(token: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, privateKey)
        cipher.update(RSA_SHA1_PADDING)
        return cipher.doFinal(token)
    }

    fun encodePublicKeyWithName(name: String): ByteArray {
        val encoded = Base64.encodeToString(encodePublicKey(), Base64.NO_WRAP).toByteArray()
        val suffix = " $name\u0000".toByteArray(Charsets.UTF_8)
        return encoded + suffix
    }

    /**
     * Android 专用公钥格式（`system/core/libcrypto_utils/android_pubkey.c`）。
     *
     * struct RSAPublicKey {
     *   uint32_t modulus_size_words;  // 256 / 4
     *   uint32_t n0inv;               // -1 / N[0] mod 2^32
     *   uint8_t  modulus[256];        // little-endian
     *   uint8_t  rr[256];             // (2^2048)^2 mod N，little-endian
     *   uint32_t exponent;
     * }
     */
    private fun encodePublicKey(): ByteArray {
        val modulus = publicKey.modulus
        val r32 = BigInteger.ZERO.setBit(32)
        val n0inv = modulus.remainder(r32).modInverse(r32).negate()
        val rr = BigInteger.ZERO.setBit(MODULUS_SIZE * 8).modPow(BigInteger.valueOf(2), modulus)

        val buffer = ByteBuffer.allocate(PUBLIC_KEY_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(MODULUS_SIZE / 4)
        buffer.putInt(n0inv.toInt())
        modulus.toLittleEndianWords().forEach { buffer.putInt(it) }
        rr.toLittleEndianWords().forEach { buffer.putInt(it) }
        buffer.putInt(publicKey.publicExponent.toInt())
        return buffer.array()
    }

    private fun BigInteger.toLittleEndianWords(): IntArray {
        val words = IntArray(MODULUS_SIZE / 4)
        var value = this
        for (i in words.indices) {
            val (quotient, remainder) = value.divideAndRemainder(BigInteger.ZERO.setBit(32))
            value = quotient
            words[i] = remainder.toInt()
        }
        return words
    }

    private fun createSslContext(): SSLContext {
        val provider = runCatching { Conscrypt.newProvider() }
            .onFailure { Log.w(TAG, "conscrypt provider unavailable", it) }
            .getOrNull()

        val context = listOf("TLSv1.3", "TLS").firstNotNullOfOrNull { protocol ->
            runCatching {
                if (provider != null) SSLContext.getInstance(protocol, provider)
                else SSLContext.getInstance(protocol)
            }.onFailure { Log.w(TAG, "SSLContext $protocol unavailable", it) }.getOrNull()
        } ?: throw IllegalStateException("no TLS provider available")

        context.init(arrayOf(keyManager), arrayOf(trustManager), SecureRandom())
        return context
    }

    private val keyManager: X509ExtendedKeyManager = object : X509ExtendedKeyManager() {
        private val alias = "adbkey"

        override fun chooseClientAlias(
            keyTypes: Array<out String>,
            issuers: Array<out Principal>?,
            socket: Socket?,
        ): String? = if (keyTypes.any { it == "RSA" }) alias else null

        override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
            if (alias == this.alias) arrayOf(certificate) else null

        override fun getPrivateKey(alias: String?): PrivateKey? =
            if (alias == this.alias) privateKey else null

        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

        override fun chooseServerAlias(
            keyType: String?,
            issuers: Array<out Principal>?,
            socket: Socket?,
        ): String? = null
    }

    private val trustManager: X509ExtendedTrustManager = object : X509ExtendedTrustManager() {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {

        private const val TAG = "ShellBridge"

        private const val MODULUS_SIZE = 2048 / 8
        private const val PUBLIC_KEY_SIZE = 3 * 4 + 2 * MODULUS_SIZE

        private const val DIR_NAME = "shellbridge"
        private const val KEY_FILE = "adbkey.pk8"
        private const val CERT_FILE = "adbkey.crt"

        private const val TOKEN_SIZE = 20

        /**
         * SHA-1 DigestInfo：`30 21 30 09 06 05 2b 0e 03 02 1a 05 00 04 14`。
         *
         * 最后的 `04 14` 表示后面紧跟 20 字节摘要，而 adbd 发来的 token 本身就是摘要，
         * 所以填充串只写 DigestInfo 头，token 单独 doFinal 拼接。
         */
        private val SHA1_DIGEST_INFO = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E, 0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14,
        )

        private val RSA_SHA1_PADDING: ByteArray = run {
            val paddingSize = MODULUS_SIZE - 3 - SHA1_DIGEST_INFO.size - TOKEN_SIZE
            byteArrayOf(0x00, 0x01) +
                ByteArray(paddingSize) { 0xFF.toByte() } +
                byteArrayOf(0x00) +
                SHA1_DIGEST_INFO
        }

        @Volatile
        private var cached: AdbKey? = null

        fun loadOrCreate(context: Context): AdbKey {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
                // 已配对设备列表里按这个名字显示，带上包名最后一段便于区分不同 App。
                val deviceName = "shellbridge@" + context.packageName.substringAfterLast('.')
                val key = load(dir, deviceName) ?: create(dir, deviceName)
                cached = key
                return key
            }
        }

        /** 供“忘记配对”使用：删除本地密钥，下次会重新生成。 */
        fun reset(context: Context) {
            synchronized(this) {
                cached = null
                File(context.filesDir, DIR_NAME).deleteRecursively()
            }
        }

        private fun load(dir: File, deviceName: String): AdbKey? {
            val keyFile = File(dir, KEY_FILE)
            val certFile = File(dir, CERT_FILE)
            if (!keyFile.isFile || !certFile.isFile) return null
            return runCatching {
                val privateKey = KeyFactory.getInstance("RSA")
                    .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes())) as RSAPrivateKey
                val certificate = CertificateFactory.getInstance("X.509")
                    .generateCertificate(certFile.inputStream()) as X509Certificate
                val certKey = certificate.publicKey as RSAPublicKey
                check(certKey.modulus == privateKey.modulus) {
                    "certificate does not match private key"
                }
                AdbKey(privateKey, certificate, deviceName)
            }.onFailure {
                Log.w(TAG, "load adb key failed, regenerating", it)
            }.getOrNull()
        }

        private fun create(dir: File, deviceName: String): AdbKey {
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(MODULUS_SIZE * 8)
            val keyPair = generator.generateKeyPair()

            val certDer = SelfSignedCertificate.generate(
                keyPair = keyPair,
                commonName = "shellbridge-${System.currentTimeMillis().toString(16).uppercase(Locale.ROOT)}",
            )
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(certDer.inputStream()) as X509Certificate

            runCatching {
                File(dir, KEY_FILE).writeBytes(keyPair.private.encoded)
                File(dir, CERT_FILE).writeBytes(certDer)
            }.onFailure { Log.w(TAG, "save adb key failed", it) }

            Log.i(TAG, "generated adb key, cn=${certificate.subjectDN}")
            return AdbKey(keyPair.private as RSAPrivateKey, certificate, deviceName)
        }
    }
}

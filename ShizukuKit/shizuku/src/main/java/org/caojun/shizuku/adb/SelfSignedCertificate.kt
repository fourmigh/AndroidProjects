package org.caojun.shizuku.adb

import java.math.BigInteger
import java.security.KeyPair
import java.security.SecureRandom
import java.security.Signature
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 自签名 X.509 证书的最小 DER 构造器。
 *
 * adbd 只校验证书里的公钥是否与签名密钥匹配，证书内容本身不参与信任判断，
 * 所以这里手写 DER，避免为了几行代码引入 bcpkix（约 6 MB）。
 */
internal object SelfSignedCertificate {

    /**
     * @return DER 编码的证书
     */
    fun generate(
        keyPair: KeyPair,
        commonName: String,
        validityDays: Int = 3650,
        serial: BigInteger = BigInteger(64, SecureRandom()).abs(),
    ): ByteArray {
        val now = System.currentTimeMillis()
        // 往前挪一天，容忍设备时钟的小偏差。
        val notBefore = Date(now - 24L * 60 * 60 * 1000)
        val notAfter = Date(now + validityDays * 24L * 60 * 60 * 1000)

        val algorithm = sha256WithRsaEncryption()
        val name = sequence(set(sequence(oid(2, 5, 4, 3), utf8String(commonName))))

        val tbs = sequence(
            // version: [0] EXPLICIT INTEGER 2 (v3)
            explicit(0, integer(BigInteger.valueOf(2))),
            integer(serial),
            algorithm,
            name,
            sequence(utcTime(notBefore), utcTime(notAfter)),
            name,
            // SubjectPublicKeyInfo
            keyPair.public.encoded,
        )

        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(keyPair.private)
            update(tbs)
            sign()
        }

        return sequence(tbs, algorithm, bitString(byteArrayOf(0) + signature))
    }

    private fun sha256WithRsaEncryption(): ByteArray =
        sequence(oid(1, 2, 840, 113549, 1, 1, 11), byteArrayOf(0x05, 0x00))

    private fun utcTime(date: Date): ByteArray {
        val format = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return tlv(0x17, format.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun oid(vararg arcs: Int): ByteArray {
        require(arcs.size >= 2) { "oid needs at least two arcs" }
        val body = ArrayList<Byte>(8)
        body.add((arcs[0] * 40 + arcs[1]).toByte())
        for (i in 2 until arcs.size) {
            var value = arcs[i]
            val encoded = ArrayDeque<Int>()
            encoded.addFirst(value and 0x7F)
            value = value shr 7
            while (value > 0) {
                encoded.addFirst((value and 0x7F) or 0x80)
                value = value shr 7
            }
            encoded.forEach { body.add(it.toByte()) }
        }
        return tlv(0x06, body.toByteArray())
    }

    private fun integer(value: BigInteger): ByteArray = tlv(0x02, value.toByteArray())

    private fun utf8String(value: String): ByteArray = tlv(0x0C, value.toByteArray(Charsets.UTF_8))

    private fun bitString(value: ByteArray): ByteArray = tlv(0x03, value)

    private fun sequence(vararg items: ByteArray): ByteArray = tlv(0x30, concat(items))

    private fun set(vararg items: ByteArray): ByteArray = tlv(0x31, concat(items))

    /** context-specific constructed，用于 [n] EXPLICIT 包装。 */
    private fun explicit(tagNumber: Int, content: ByteArray): ByteArray =
        tlv(0xA0 or tagNumber, content)

    private fun tlv(tag: Int, content: ByteArray): ByteArray =
        byteArrayOf(tag.toByte()) + encodeLength(content.size) + content

    private fun encodeLength(length: Int): ByteArray {
        if (length < 0x80) return byteArrayOf(length.toByte())
        var value = length
        val bytes = ArrayList<Byte>(4)
        while (value > 0) {
            bytes.add(0, (value and 0xFF).toByte())
            value = value shr 8
        }
        return byteArrayOf((0x80 or bytes.size).toByte()) + bytes.toByteArray()
    }

    private fun concat(items: Array<out ByteArray>): ByteArray {
        val size = items.sumOf { it.size }
        val out = ByteArray(size)
        var offset = 0
        for (item in items) {
            item.copyInto(out, offset)
            offset += item.size
        }
        return out
    }
}

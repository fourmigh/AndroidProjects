package org.caojun.nudgelane.core

import org.caojun.nudgelane.core.outline.OutlineError
import org.caojun.nudgelane.core.outline.OutlineKeyParser
import org.caojun.nudgelane.core.outline.OutlineParseResult
import org.caojun.nudgelane.core.outline.OutlineWarning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineKeyParserTest {

    private fun success(raw: String) =
        (OutlineKeyParser.parse(raw) as? OutlineParseResult.Success)?.key
            ?: error("expected success but was ${OutlineKeyParser.parse(raw)}")

    private fun failure(raw: String) =
        (OutlineKeyParser.parse(raw) as? OutlineParseResult.Failure)
            ?: error("expected failure but was ${OutlineKeyParser.parse(raw)}")

    @Test
    fun parsesSip002Base64UserInfo() {
        val key = success("ss://YWVzLTI1Ni1nY206c2VjcmV0@example.com:8388/?outline=1#Node%20A")
        assertEquals("example.com", key.host)
        assertEquals(8388, key.port)
        assertEquals("aes-256-gcm", key.method)
        assertEquals("secret", key.password)
        assertEquals("Node A", key.name)
        assertTrue(key.hasName)
        assertTrue(key.warnings.isEmpty())
    }

    @Test
    fun parsesPlainUserInfoWithEncodedPasswordAndWarnings() {
        val key = success("ss://chacha20-ietf-poly1305:pa%3Ass@1.2.3.4:443?prefix=abc&plugin=obfs#")
        assertEquals("1.2.3.4", key.host)
        assertEquals(443, key.port)
        assertEquals("chacha20-ietf-poly1305", key.method)
        assertEquals("pa:ss", key.password)
        assertFalse(key.hasName)
        assertEquals("1.2.3.4:443", key.name)
        assertEquals(
            listOf(OutlineWarning.PREFIX_IGNORED, OutlineWarning.PLUGIN_IGNORED),
            key.warnings,
        )
    }

    @Test
    fun parsesIpv6Host() {
        val key = success("ss://MjAyMi1ibGFrZTMtYWVzLTEyOC1nY206a2V5@[2001:db8::1]:8443#v6")
        assertEquals("2001:db8::1", key.host)
        assertEquals(8443, key.port)
        assertEquals("2022-blake3-aes-128-gcm", key.method)
        assertEquals("key", key.password)
        assertEquals("v6", key.name)
    }

    @Test
    fun parsesLegacyBase64Key() {
        val key = success("ss://YWVzLTEyOC1nY206cHdAaG9zdC5leGFtcGxlOjEwMDA=#Legacy")
        assertEquals("host.example", key.host)
        assertEquals(1000, key.port)
        assertEquals("aes-128-gcm", key.method)
        assertEquals("pw", key.password)
        assertEquals("Legacy", key.name)
    }

    @Test
    fun parsesUrlSafeBase64WithoutPadding() {
        val key = success("ss://YWVzLTE5Mi1nY206cGFzcw@host:443")
        assertEquals("aes-192-gcm", key.method)
        assertEquals("pass", key.password)
    }

    @Test
    fun lowercasesMethodAndKeepsPlusInName() {
        val key = success("ss://AES-256-GCM:pass@h:1#A+B")
        assertEquals("aes-256-gcm", key.method)
        assertEquals("A+B", key.name)
        assertTrue(key.hasName)
    }

    @Test
    fun rejectsUnsupportedAndMalformedInput() {
        assertEquals(OutlineError.EMPTY_INPUT, failure("  ").error)
        assertEquals(OutlineError.NOT_SS, failure("https://example.com").error)
        assertEquals(OutlineError.DYNAMIC_KEY_UNSUPPORTED, failure("ssconf://key@example.com").error)
        assertEquals(OutlineError.INVALID_ENDPOINT, failure("ss://").error)
        assertEquals(OutlineError.INVALID_ENDPOINT, failure("ss://YWVzLTI1Ni1nY206cGFzcw==").error)
        assertEquals(OutlineError.INVALID_ENDPOINT, failure("ss://YWVzLTI1Ni1nY206cGFzcw==@host:70000").error)
        assertEquals(OutlineError.MISSING_CREDENTIALS, failure("ss://@host:83").error)
        assertEquals(OutlineError.MISSING_CREDENTIALS, failure("ss://YWVzLTI1Ni1nY206@host:83").error)
        assertEquals(OutlineError.INVALID_ENCODING, failure("ss://!!!not-base64!!!").error)
        val unsupported = failure("ss://cmM0LW1kNTpwYXNz@host:443")
        assertEquals(OutlineError.UNSUPPORTED_METHOD, unsupported.error)
        assertEquals("rc4-md5", unsupported.detail)
    }
}

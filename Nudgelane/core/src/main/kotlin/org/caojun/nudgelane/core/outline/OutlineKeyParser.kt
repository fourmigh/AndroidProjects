package org.caojun.nudgelane.core.outline

import java.net.URLDecoder
import java.util.Base64

/**
 * 静态 `ss://`（Outline 访问密钥 / SIP002）解析器。
 *
 * 仅支持静态密钥：`ssconf://`、`ssd://` 等动态密钥会返回 [OutlineError.DYNAMIC_KEY_UNSUPPORTED]。
 * 支持两种静态格式：
 * 1. SIP002：`ss://<base64(method:password) | method:password>@host:port/?outline=1#name`
 * 2. 旧格式：`ss://base64(method:password@host:port)#name`
 */
object OutlineKeyParser {

    val SUPPORTED_METHODS: Set<String> = setOf(
        "aes-128-gcm",
        "aes-192-gcm",
        "aes-256-gcm",
        "chacha20-ietf-poly1305",
        "xchacha20-ietf-poly1305",
        "2022-blake3-aes-128-gcm",
        "2022-blake3-aes-256-gcm",
        "2022-blake3-chacha20-poly1305",
    )

    private val UNSUPPORTED_SCHEMES = listOf(
        "ssconf://", "ssd://", "ssr://", "vmess://", "vless://", "trojan://", "hysteria2://", "hy2://",
    )

    fun parse(raw: String): OutlineParseResult {
        val input = raw.trim()
        if (input.isEmpty()) {
            return OutlineParseResult.Failure(OutlineError.EMPTY_INPUT)
        }
        if (!input.startsWith("ss://", ignoreCase = true)) {
            val lower = input.lowercase()
            return if (UNSUPPORTED_SCHEMES.any { lower.startsWith(it) }) {
                OutlineParseResult.Failure(OutlineError.DYNAMIC_KEY_UNSUPPORTED)
            } else {
                OutlineParseResult.Failure(OutlineError.NOT_SS)
            }
        }

        val body = input.substring("ss://".length)
        val hashIndex = body.indexOf('#')
        val fragment = if (hashIndex >= 0) body.substring(hashIndex + 1) else null
        val beforeFragment = if (hashIndex >= 0) body.substring(0, hashIndex) else body

        val queryIndex = beforeFragment.indexOf('?')
        val query = if (queryIndex >= 0) beforeFragment.substring(queryIndex + 1) else ""
        // SIP002 在 host:port 与 ? 之间可能带一个 "/"
        val main = (if (queryIndex >= 0) beforeFragment.substring(0, queryIndex) else beforeFragment).trimEnd('/')
        if (main.isEmpty()) {
            return OutlineParseResult.Failure(OutlineError.INVALID_ENDPOINT)
        }

        val atIndex = main.lastIndexOf('@')
        val userInfoRaw: String
        val hostPortRaw: String
        if (atIndex >= 0) {
            userInfoRaw = main.substring(0, atIndex)
            hostPortRaw = main.substring(atIndex + 1)
        } else {
            // 旧格式：整段是 base64(method:password@host:port)
            val decoded = decodeBase64Flexible(main)
                ?: return OutlineParseResult.Failure(OutlineError.INVALID_ENCODING)
            val legacyAt = decoded.lastIndexOf('@')
            if (legacyAt <= 0 || legacyAt == decoded.lastIndex) {
                return OutlineParseResult.Failure(OutlineError.INVALID_ENDPOINT)
            }
            userInfoRaw = decoded.substring(0, legacyAt)
            hostPortRaw = decoded.substring(legacyAt + 1)
        }

        val endpoint = parseHostPort(hostPortRaw)
            ?: return OutlineParseResult.Failure(OutlineError.INVALID_ENDPOINT)
        val credentials = parseCredentials(userInfoRaw)
            ?: return OutlineParseResult.Failure(OutlineError.MISSING_CREDENTIALS)

        val method = credentials.first.lowercase()
        val password = credentials.second
        if (method !in SUPPORTED_METHODS) {
            return OutlineParseResult.Failure(OutlineError.UNSUPPORTED_METHOD, method)
        }
        if (password.isEmpty()) {
            return OutlineParseResult.Failure(OutlineError.MISSING_CREDENTIALS)
        }

        val warnings = parseWarnings(query)
        val decodedFragment = decodeFragment(fragment)
        val hasName = decodedFragment.isNotBlank()
        val name = if (hasName) decodedFragment else "${endpoint.first}:${endpoint.second}"
        return OutlineParseResult.Success(
            OutlineKey(
                host = endpoint.first,
                port = endpoint.second,
                method = method,
                password = password,
                name = name,
                hasName = hasName,
                warnings = warnings,
            ),
        )
    }

    private fun parseHostPort(value: String): Pair<String, Int>? {
        val host: String
        val portText: String
        if (value.startsWith("[")) {
            val end = value.indexOf(']')
            if (end <= 1 || end + 2 > value.length || value[end + 1] != ':') return null
            host = value.substring(1, end)
            portText = value.substring(end + 2)
        } else {
            val colon = value.lastIndexOf(':')
            if (colon <= 0) return null
            host = value.substring(0, colon)
            portText = value.substring(colon + 1)
        }
        val port = portText.toIntOrNull() ?: return null
        if (host.isBlank() || host.any { it.isWhitespace() } || port !in 1..65535) return null
        return host to port
    }

    private fun parseCredentials(raw: String): Pair<String, String>? {
        if (raw.isEmpty()) return null
        // SIP002 明文 userinfo：method:password，需 percent-decoding
        if (raw.contains(':')) {
            val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull() ?: return null
            val colon = decoded.indexOf(':')
            if (colon <= 0 || colon == decoded.lastIndex) return null
            return decoded.substring(0, colon) to decoded.substring(colon + 1)
        }
        // base64(method:password)
        val decoded = decodeBase64Flexible(raw) ?: return null
        val colon = decoded.indexOf(':')
        if (colon <= 0 || colon == decoded.lastIndex) return null
        return decoded.substring(0, colon) to decoded.substring(colon + 1)
    }

    private fun parseWarnings(query: String): List<OutlineWarning> {
        if (query.isEmpty()) return emptyList()
        val warnings = LinkedHashSet<OutlineWarning>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            val key = decodeQueryPart(if (eq >= 0) part.substring(0, eq) else part, plusAsSpace = true)
            val value = decodeQueryPart(if (eq >= 0) part.substring(eq + 1) else "", plusAsSpace = true)
            when (key.lowercase()) {
                "prefix" -> if (value.isNotEmpty()) warnings += OutlineWarning.PREFIX_IGNORED
                "plugin" -> if (value.isNotEmpty()) warnings += OutlineWarning.PLUGIN_IGNORED
                // outline=1 等标记直接忽略
            }
        }
        return warnings.toList()
    }

    private fun decodeFragment(fragment: String?): String {
        if (fragment.isNullOrEmpty()) return ""
        return decodeQueryPart(fragment, plusAsSpace = false).trim()
    }

    private fun decodeQueryPart(value: String, plusAsSpace: Boolean): String {
        val prepared = if (plusAsSpace) value else value.replace("+", "%2B")
        return runCatching { URLDecoder.decode(prepared, "UTF-8") }.getOrDefault(value)
    }

    /** 兼容标准/URL-safe base64、缺省 padding 与夹杂空白。 */
    internal fun decodeBase64Flexible(value: String): String? {
        val cleaned = value.trim().replace("-", "+").replace("_", "/").filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) return null
        val padded = cleaned.padEnd((cleaned.length + 3) / 4 * 4, '=')
        val bytes = runCatching { Base64.getDecoder().decode(padded) }.getOrNull() ?: return null
        return runCatching { String(bytes, Charsets.UTF_8) }.getOrNull()
    }
}

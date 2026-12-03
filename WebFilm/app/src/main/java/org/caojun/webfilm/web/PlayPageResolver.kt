package org.caojun.webfilm.web

import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * 不经过 WebView，直接请求播放页 HTML，从 `temLineList` 里解析 m3u8。
 *
 * 页面里的 `file` 字段形如 `58jaHR0cHM6...`：
 * 随机前缀 + Base64(URL 编码后的地址)，与 [PageInjector.EXTRACT_LINES_JS] 的解码方式一致。
 */
object PlayPageResolver {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    /** 由 videoId + sid 拼出默认播放页 `/p/{videoId}/{sid}/0` 并解析。 */
    fun resolve(baseUrl: String, videoId: String, sid: String): String? {
        if (videoId.isBlank() || sid.isBlank()) return null
        return resolve("${baseUrl.trimEnd('/')}/p/$videoId/$sid/0")
    }

    /** 请求播放页并解析 m3u8。 */
    fun resolve(pageUrl: String): String? {
        if (pageUrl.isBlank()) return null
        val html = fetch(pageUrl) ?: return null
        return parse(html)
    }

    /** 快速验证 m3u8 是否可访问：状态 200/206，且内容是 HLS 清单。 */
    fun isPlayable(url: String, referer: String): Boolean = runCatching {
        if (url.isBlank()) return@runCatching false
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 5000
        conn.readTimeout = 5000
        conn.setRequestProperty("User-Agent", UA)
        if (referer.isNotBlank()) conn.setRequestProperty("Referer", referer)
        conn.setRequestProperty("Range", "bytes=0-31")
        try {
            if (conn.responseCode !in 200..299) return@runCatching false
            val buffer = ByteArray(32)
            val read = conn.inputStream.use { it.read(buffer) }
            if (read <= 0) return@runCatching false
            String(buffer, 0, read, Charsets.UTF_8)
                .trimStart('\uFEFF', ' ', '\r', '\n')
                .startsWith("#EXTM3U")
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)

    internal fun parse(html: String): String? {
        val start = html.indexOf("temLineList")
        if (start >= 0) {
            val end = html.indexOf("];", start).let { if (it < 0) html.length else it }
            val block = html.substring(start, end)
            Regex(""""file"\s*:\s*"([^"]+)"""")
                .find(block)
                ?.groupValues
                ?.getOrNull(1)
                ?.let { decode(it) }
                ?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?.let { return it }
        }
        // 兜底：temPlayRenderCode 里的 iframe url 参数。
        Regex("""url=([^'"&\s]+)""")
            .find(html)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { raw ->
                val url = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull()
                if (!url.isNullOrBlank() && url.startsWith("http", ignoreCase = true)) {
                    return url
                }
            }
        return null
    }

    private fun decode(raw: String): String {
        if (raw.isBlank()) return ""
        // 前缀长度不固定，从 URL 编码后的 https 开头找起（aHR0cHM6...）。
        val start = raw.indexOf("aHR0")
        val body = if (start >= 0) raw.substring(start) else raw
        return runCatching {
            val bytes = Base64.decode(body, Base64.DEFAULT)
            URLDecoder.decode(String(bytes, Charsets.UTF_8), "UTF-8")
        }.getOrDefault("")
    }

    private fun fetch(pageUrl: String): String? = runCatching {
        val conn = URL(pageUrl).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", UA)
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}

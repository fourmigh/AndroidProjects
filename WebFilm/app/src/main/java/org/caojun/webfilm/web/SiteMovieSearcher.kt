package org.caojun.webfilm.web

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 通过站点搜索接口，用标题查出影片的 videoId 和 sid。 */
object SiteMovieSearcher {

    data class MovieLink(val videoId: String, val sid: String, val title: String)

    fun search(baseUrl: String, title: String): MovieLink? {
        val url = URL(
            "${baseUrl.trimEnd('/')}/public/auto/search1.html?keyword=" +
                URLEncoder.encode(title, "UTF-8")
        )
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
        )
        try {
            if (conn.responseCode !in 200..299) return null
            val html = conn.inputStream.bufferedReader().use { it.readText() }
            return parse(html, title)
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(html: String, queryTitle: String): MovieLink? {
        val linkRe = Regex("""<a href="/v/(\d+)/(\d+)"[^>]*>([\s\S]*?)</a>""")
        val candidates = mutableListOf<MovieLink>()
        val generic = Regex(
            """^(HD|4K|1080[Pp]|720[Pp]|蓝光|超清|高清|中字|完结|已完结|查看详情|更新至.*|全\d+集.*)$""",
        )
        for (match in linkRe.findAll(html)) {
            val videoId = match.groupValues[1]
            val sid = match.groupValues[2]
            val text = match.groupValues[3]
                .replace(Regex("""<[^>]+>"""), "")
                .replace("&nbsp;", " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (text.isBlank()) continue
            if (generic.matches(text)) continue
            if (Regex("""(?i)(解说|预告|花絮)""").containsMatchIn(text)) continue
            candidates.add(MovieLink(videoId, sid, text))
        }
        val cleaned = normalize(queryTitle)
        if (cleaned.isBlank()) return null
        return candidates.firstOrNull { normalize(it.title) == cleaned }
            ?: candidates.firstOrNull {
                val title = normalize(it.title)
                title.contains(cleaned) || cleaned.contains(title)
            }
            ?: candidates.firstOrNull()
    }

    private fun normalize(text: String): String =
        text.replace(Regex("""\s+"""), "")
            .replace(Regex("""[\[【(（].*?[\]】)）]"""), "")
            .replace(Regex("""^(HD|4K|1080[Pp]|720[Pp]|蓝光|超清|高清|中字)"""), "")
            .trim()
}

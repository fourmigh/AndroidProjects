package org.caojun.webfilm.web

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 站点搜索结果里的一个候选影片。 */
data class SiteCandidate(
    val videoId: String,
    val sid: String,
    val title: String,
    val quality: String,
    val qualityRank: Int,
    val pageUrl: String,
)

/** 选源结果：candidate 是画质最高的候选；playable=false 时 videoUrl 为空。 */
data class SitePick(
    val candidate: SiteCandidate,
    val videoUrl: String?,
    val playable: Boolean,
)

/** 通过站点搜索接口，用标题查出影片，并验证 m3u8 是否可访问。 */
object SiteMovieSearcher {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val generic = Regex(
        """^(HD|HD中字|4K|1080[Pp]|720[Pp]|蓝光|超清|高清|中字|国语|完结|已完结|查看详情|更新至.*|全\d+集.*)$""",
    )
    private val skipTitle = Regex("""(?i)(解说|预告|花絮)""")

    /**
     * 选中一部电影：按画质从高到低验证，返回第一个可播放的源。
     * 全部不可播放时返回画质最高的候选，playable=false，交给历史标记失效。
     */
    fun pick(baseUrl: String, vararg titles: String): SitePick? {
        val merged = LinkedHashMap<String, SiteCandidate>()
        titles.filter { it.isNotBlank() }.forEach { title ->
            searchCandidates(baseUrl, title).forEach { candidate ->
                val key = "${candidate.videoId}/${candidate.sid}"
                val existing = merged[key]
                if (existing == null || candidate.qualityRank > existing.qualityRank) {
                    merged[key] = candidate
                }
            }
        }
        if (merged.isEmpty()) return null
        val sorted = merged.values.sortedByDescending { it.qualityRank }
        for (candidate in sorted) {
            val videoUrl = PlayPageResolver.resolve(candidate.pageUrl) ?: continue
            if (PlayPageResolver.isPlayable(videoUrl, baseUrl)) {
                return SitePick(candidate, videoUrl, playable = true)
            }
        }
        return SitePick(sorted.first(), null, playable = false)
    }

    fun searchCandidates(baseUrl: String, title: String): List<SiteCandidate> {
        if (title.isBlank()) return emptyList()
        val url = URL(
            "${baseUrl.trimEnd('/')}/public/auto/search1.html?keyword=" +
                URLEncoder.encode(title, "UTF-8")
        )
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", UA)
        try {
            if (conn.responseCode !in 200..299) return emptyList()
            val html = conn.inputStream.bufferedReader().use { it.readText() }
            return parse(html, baseUrl).filter { matches(it.title, title) }
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(html: String, baseUrl: String): List<SiteCandidate> {
        val result = LinkedHashMap<String, SiteCandidate>()
        // 卡片布局：每个 li 里有缩略图角标 + h3 标题
        Regex("""<li[^>]*>([\s\S]*?)</li>""").findAll(html).forEach { li ->
            val block = li.groupValues[1]
            val href = Regex("""href="/v/(\d+)/(\d+)"""")
                .find(block)
                ?: return@forEach
            val videoId = href.groupValues[1]
            val sid = href.groupValues[2]
            val title = Regex(
                """<h3[^>]*class="[^"]*title[^"]*"[^>]*>[\s\S]*?<a[^>]*>([^<]+)</a>""",
            ).find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (title.isBlank()) return@forEach
            if (skipTitle.containsMatchIn(title)) return@forEach
            val quality = Regex(
                """class="[^"]*pic-text[^"]*"[^>]*>\s*([^<]+)""",
            ).find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            add(result, baseUrl, videoId, sid, title, quality)
        }
        // 兼容简版布局：a 标签直接带标题
        Regex("""<a href="/v/(\d+)/(\d+)"[^>]*>([\s\S]*?)</a>""").findAll(html).forEach { match ->
            val videoId = match.groupValues[1]
            val sid = match.groupValues[2]
            val text = match.groupValues[3]
                .replace(Regex("""<[^>]+>"""), "")
                .replace("&nbsp;", " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (text.isBlank() || generic.matches(text) || skipTitle.containsMatchIn(text)) {
                return@forEach
            }
            add(result, baseUrl, videoId, sid, text, text)
        }
        return result.values.toList()
    }

    private fun add(
        result: MutableMap<String, SiteCandidate>,
        baseUrl: String,
        videoId: String,
        sid: String,
        title: String,
        quality: String,
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return
        val key = "$videoId/$sid"
        val candidate = SiteCandidate(
            videoId = videoId,
            sid = sid,
            title = cleanTitle,
            quality = quality,
            qualityRank = qualityRank(quality.ifBlank { cleanTitle }),
            pageUrl = "${baseUrl.trimEnd('/')}/p/$videoId/$sid/0",
        )
        val existing = result[key]
        if (existing == null || candidate.qualityRank > existing.qualityRank) {
            result[key] = candidate
        }
    }

    private fun matches(title: String, query: String): Boolean {
        val q = normalize(query)
        val t = normalize(title)
        if (q.isBlank() || t.isBlank()) return false
        return t == q || t.contains(q) || q.contains(t)
    }

    private fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("""[\s:：·\-—_\[\]【】()（）]"""), "")
            .replace(Regex("""^(hd|4k|1080p|720p|蓝光|超清|高清|中字)"""), "")
            .trim()

    /** 画质排序：4K > 1080P/蓝光 > HD > 720P > 标清 > 未知。 */
    fun qualityRank(text: String): Int {        val value = text.uppercase()
        return when {
            value.contains("4K") ||
                value.contains("2160") ||
                value.contains("UHD") -> 40
            value.contains("1080") ||
                value.contains("蓝光") ||
                value.contains("BD") -> 30
            value.contains("HD") ||
                value.contains("高清") -> 20
            value.contains("720") -> 15
            value.contains("标清") ||
                value.contains("SD") -> 10
            else -> 0
        }
    }
}

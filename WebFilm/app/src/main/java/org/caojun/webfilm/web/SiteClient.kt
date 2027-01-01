package org.caojun.webfilm.web

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.caojun.webfilm.model.NavItem
import org.caojun.webfilm.model.VideoLine
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 原生站点数据层：只通过 HTTP 获取 HTML 并解析需要的字段。
 * 解析规则与 Mac 版 SiteClient 保持一致。
 */
object SiteClient {
    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    // ---------------------------------------------------------------- 请求

    suspend fun fetchHTML(urlString: String): String? = withContext(Dispatchers.IO) {
        requestHTML(urlString, MOBILE_UA) ?: requestHTML(urlString, DESKTOP_UA)
    }

    private fun requestHTML(url: String, userAgent: String): String? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 12_000
        conn.readTimeout = 12_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", userAgent)
        conn.setRequestProperty(
            "Accept",
            "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        )
        conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                .takeIf { it.isNotEmpty() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    suspend fun fetchHTML(baseUrl: String, path: String): String? {
        val root = baseUrl.trimEnd('/')
        val target = if (path.startsWith("http://", true) || path.startsWith("https://", true)) {
            path
        } else if (path.startsWith("/")) {
            root + path
        } else {
            "$root/$path"
        }
        return fetchHTML(target)
    }

    // ---------------------------------------------------------------- 栏目

    suspend fun navItems(baseUrl: String): List<NavItem> {
        val html = fetchHTML(baseUrl, "/index.html") ?: return emptyList()
        val candidates = parseNav(html, baseUrl)
        return validateNavItems(candidates, baseUrl)
    }

    /** 并发检测栏目页是否真的能解析出影片；打不开/无影片的栏目直接隐藏。 */
    private suspend fun validateNavItems(
        items: List<NavItem>,
        baseUrl: String,
    ): List<NavItem> = coroutineScope {
        if (items.isEmpty()) return@coroutineScope emptyList()
        items.map { item ->
            async {
                if (item.path == "/index.html") return@async item to true
                val page = categoryPage(baseUrl, item.path)
                item to page.first.isNotEmpty()
            }
        }.awaitAll().filter { it.second }.map { it.first }
    }

    fun parseNav(html: String, baseUrl: String): List<NavItem> {
        val rootHost = runCatching { URL(baseUrl).host.lowercase() }.getOrDefault("")
        val menuBlocks = html.allMatches(
            "<ul[^>]*class=[\"'][^\"']*myci-header__menu[^\"']*[\"'][^>]*>([\\s\\S]*?)</ul>"
        )
        val menuHTML = menuBlocks.joinToString("\n") { it.getOrNull(1).orEmpty() }
        val sourceHTML = if (menuHTML.isEmpty()) html else menuHTML
        val matches = sourceHTML.allMatches(
            "<a[^>]*href=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</a>"
        )
        val result = mutableListOf<Pair<String, String>>()
        val seen = mutableSetOf<String>()

        for (match in matches) {
            val href = match.getOrNull(1).orEmpty().htmlUnescaped().trim()
            val label = match.getOrNull(2).orEmpty().strippingHTML().htmlUnescaped().trim()
            if (href.isEmpty() || label.isEmpty() || label.length > 12) continue
            val lower = href.lowercase()
            if (lower.startsWith("javascript") || lower.startsWith("#") ||
                lower.startsWith("mailto")
            ) continue
            if (lower.contains("/v/") || lower.contains("/p/") ||
                lower.contains("/search/") || lower.contains("/public/") ||
                lower.contains("javascript")
            ) continue
            if (lower.endsWith(".css") || lower.endsWith(".js") ||
                lower.contains("login") || lower.contains("register") ||
                lower.contains("app") || lower.contains("download")
            ) continue
            if (listOf("公告", "留言", "登录", "注册", "下载", "APP", "客户端", "广告", "更多")
                    .any { label.contains(it) }
            ) continue
            var path = href
            if (lower.startsWith("http://") || lower.startsWith("https://")) {
                val url = runCatching { URL(href) }.getOrNull() ?: continue
                val host = url.host.lowercase()
                if (rootHost.isNotEmpty() && host != rootHost && !host.endsWith(".$rootHost")) {
                    continue
                }
                path = url.path + (url.query?.let { "?$it" } ?: "")
            }
            if (!path.startsWith("/") || !seen.add(path)) continue
            result.add(label to path)
        }
        return result.take(12).map { (label, path) ->
            NavItem(label, path, iconKeyFor(label))
        }
    }

    private fun iconKeyFor(label: String): String = when {
        label.contains("首页") || label.contains("主页") -> "home"
        label.contains("电影") -> "movie"
        label.contains("电视剧") || label.contains("剧集") || label.contains("连续剧") -> "tv"
        label.contains("综艺") -> "variety"
        label.contains("动漫") || label.contains("动画") -> "anime"
        label.contains("短剧") -> "short"
        label.contains("资讯") || label.contains("新闻") -> "news"
        label.contains("专题") -> "star"
        else -> "default"
    }

    // -------------------------------------------------------- 分类/搜索结果

    suspend fun search(baseUrl: String, keyword: String): List<SiteVideoCard> {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return emptyList()
        val url = baseUrl.trimEnd('/') +
            "/public/auto/search1.html?keyword=" +
            URLEncoder.encode(trimmed, "UTF-8")
        val html = fetchHTML(url) ?: return emptyList()
        return parseCards(html, baseUrl)
    }

    suspend fun category(baseUrl: String, path: String): List<SiteVideoCard> =
        categoryPage(baseUrl, path).first

    suspend fun categoryPage(
        baseUrl: String,
        path: String,
    ): Pair<List<SiteVideoCard>, String?> {
        val html = fetchHTML(baseUrl, path) ?: return emptyList<SiteVideoCard>() to null
        return parseCards(html, baseUrl) to parseNextPath(html, baseUrl, path)
    }

    private fun parseNextPath(html: String, baseUrl: String, currentPath: String): String? {
        val matches = html.allMatches(
            "<a[^>]*href=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</a>"
        )
        val rootHost = runCatching { URL(baseUrl).host.lowercase() }.getOrDefault("")
        for (match in matches) {
            val href = match.getOrNull(1).orEmpty().htmlUnescaped().trim()
            val text = match.getOrNull(2).orEmpty().strippingHTML()
            val lower = href.lowercase()
            if (href.isEmpty() || !(lower.startsWith("http") || lower.startsWith("/"))) continue
            val isNext = text.contains("下一页") || text.contains("下页") ||
                lower.contains("next") || lower.contains("page=") ||
                lower.contains("page/") || lower.contains("-2.html") ||
                lower.contains("_2.html")
            if (!isNext) continue
            if (lower.startsWith("http")) {
                val url = runCatching { URL(href) }.getOrNull() ?: continue
                val host = url.host.lowercase()
                if (host != rootHost && !host.endsWith(".$rootHost")) continue
                var path = url.path
                if (url.query != null) path += "?" + url.query
                if (path != currentPath) return path
            } else if (href != currentPath) {
                return href
            }
        }
        return null
    }

    fun parseCards(html: String, baseUrl: String): List<SiteVideoCard> {
        data class Draft(
            val videoId: String,
            val sid: String,
            var title: String,
            var poster: String?,
            var quality: String,
        )

        val records = LinkedHashMap<String, Draft>()
        fun merge(
            videoId: String,
            sid: String,
            rawTitle: String,
            poster: String?,
            quality: String,
        ) {
            val key = "$videoId/$sid"
            val title = cleanCardTitle(rawTitle)
            val cleanQuality = quality.trim()
            val existing = records[key]
            if (existing != null) {
                if (existing.title.isEmpty() && title.isNotEmpty()) existing.title = title
                if (existing.poster == null && poster != null) existing.poster = poster
                if (existing.quality.isEmpty() && cleanQuality.isNotEmpty()) {
                    existing.quality = cleanQuality
                }
            } else {
                records[key] = Draft(videoId, sid, title, poster, cleanQuality)
            }
        }

        // 1) 搜索结果常见的 <li> 卡片（包含 h3.title、pic-text 等结构）
        for (match in html.allMatches("<li[^>]*>([\\s\\S]*?)</li>")) {
            val block = match.getOrNull(1).orEmpty()
            val href = block.firstMatch("href=[\"'][^\"']*/v/(\\d+)/(\\d+)") ?: continue
            val videoId = href[1]
            val sid = href[2]
            val title = block.firstMatch("<h[1-6][^>]*>[\\s\\S]*?<a[^>]*>([\\s\\S]*?)</a>")?.get(1)
                ?: block.firstMatch("title=[\"']([^\"']+)[\"']")?.get(1)
                ?: block.firstMatch("alt=[\"']([^\"']+)[\"']")?.get(1)
                ?: ""
            val quality = block.firstMatch(
                "class=[\"'][^\"']*pic-text[^\"']*[\"'][^>]*>\\s*([^<]+)"
            )?.get(1) ?: ""
            val poster = extractPoster(block, baseUrl)
            merge(videoId, sid, title, poster, quality)
        }

        // 2) 通用卡片：以 /v/{id}/{sid} 链接为中心，从链接本身与附近内容提取字段，同一影片合并字段。
        val pattern = "<a[^>]*href=[\"']([^\"']*/v/(\\d+)/(\\d+)[^\"']*)[\"'][^>]*>([\\s\\S]*?)</a>"
        val regex = Regex(pattern)
        for (match in regex.findAll(html)) {
            val videoId = match.groupValues[2]
            val sid = match.groupValues[3]
            val full = match.value
            val inner = match.groupValues[4]
            val regionEnd = (match.range.last + 1 + 1200).coerceAtMost(html.length)
            val around = html.substring(match.range.first, regionEnd)

            var title = full.firstMatch("<a[^>]*>")?.get(0)?.let {
                it.firstMatch("title=[\"']([^\"']+)[\"']")?.get(1) ?: ""
            } ?: ""
            if (title.isEmpty()) {
                val innerText = inner.strippingHTML().htmlUnescaped().trim()
                if (!isGenericCardText(innerText)) title = innerText
            }
            if (title.isEmpty()) {
                title = inner.firstMatch("alt=[\"']([^\"']+)[\"']")?.get(1) ?: ""
            }
            if (title.isEmpty()) {
                val sameLink = around.firstMatch(
                    "<a[^>]*href=[\"'][^\"']*/v/$videoId/$sid[^\"']*[\"'][^>]*>([\\s\\S]*?)</a>"
                )?.get(1).orEmpty()
                val sameText = sameLink.strippingHTML().htmlUnescaped().trim()
                if (!isGenericCardText(sameText)) title = sameText
            }
            if (title.isEmpty()) {
                title = around.firstMatch("<h3[^>]*>[\\s\\S]*?<a[^>]*>([\\s\\S]*?)</a>")?.get(1)
                    ?: around.firstMatch(
                        "class=[\"'][^\"']*(?:title|name)[^\"']*[\"'][^>]*>\\s*([^<]+)"
                    )?.get(1)
                    ?: ""
            }
            val quality = around.firstMatch(
                "class=[\"'][^\"']*pic-text[^\"']*[\"'][^>]*>\\s*([^<]+)"
            )?.get(1)
                ?: around.firstMatch(
                    "<span[^>]*>\\s*((?:HD|4K|1080[Pp]|720[Pp]|蓝光|超清|高清|中字|完结)[^<]*)</span>"
                )?.get(1)
                ?: ""
            val poster = extractPoster(inner, baseUrl) ?: extractPoster(around, baseUrl)
            merge(videoId, sid, title, poster, quality)
        }

        return records.values.mapNotNull { draft ->
            // 没有海报的条目通常来自热播榜/文字列表，不作为影片卡片展示，避免空白占位。
            if (draft.title.isEmpty() || draft.poster == null) {
                null
            } else {
                SiteVideoCard(
                    videoId = draft.videoId,
                    sid = draft.sid,
                    title = draft.title,
                    posterUrl = draft.poster,
                    quality = draft.quality,
                    baseUrl = baseUrl,
                )
            }
        }
    }

    private fun isGenericCardText(text: String): Boolean {
        if (text.isEmpty() || text.length > 40) return true
        val generic = setOf(
            "查看详情", "播放", "立即播放", "详情", "HD", "4K", "高清", "超清", "蓝光", "中字", "更新"
        )
        if (text in generic) return true
        return Regex(
            "^(HD|4K|1080[Pp]|720[Pp]|蓝光|超清|高清|中字|国语|完结|已完结|查看详情|全\\d+集.*|更新至.*)$"
        ).matches(text)
    }

    private fun cleanCardTitle(raw: String): String {
        var text = raw.strippingHTML().htmlUnescaped()
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.isEmpty()) return ""
        if (text.startsWith("《") && text.endsWith("》") && text.length > 2) {
            text = text.drop(1).dropLast(1)
        }
        return text.take(80)
    }

    private fun extractPoster(html: String, baseUrl: String): String? {
        // 海报既可能在 <img src/data-original>，也可能是 <div class="...lazyload" data-original="...">。
        for (tagMatch in html.allMatches("<[a-zA-Z][^>]*>")) {
            val tag = tagMatch.firstOrNull() ?: continue
            val raw = tag.firstMatch("data-original=[\"']([^\"']+)[\"']")?.get(1)
                ?: tag.firstMatch("data-src=[\"']([^\"']+)[\"']")?.get(1)
                ?: tag.firstMatch("data-lazy=[\"']([^\"']+)[\"']")?.get(1)
                ?: tag.firstMatch("src=[\"']([^\"']+)[\"']")?.get(1)
            var value = raw?.htmlUnescaped()?.trim().orEmpty()
            if (value.isEmpty()) continue
            val lower = value.lowercase()
            if (lower.startsWith("data:") || lower.endsWith(".gif") ||
                lower.contains("load.gif") || lower.contains("loading") ||
                lower.contains("placeholder") || lower.contains("spacer") ||
                lower.contains("/static/") || lower.contains("/data/uploadfile/") ||
                lower.contains("logo") || lower.contains("icon_") ||
                lower.endsWith(".ico") || lower.contains("ads") || lower.contains("avatar")
            ) continue
            if (value.startsWith("//")) value = "https:$value"
            if (value.startsWith("/")) value = baseUrl.trimEnd('/') + value
            if (value.startsWith("http://") || value.startsWith("https://")) return value
        }
        return null
    }

    // ------------------------------------------------------------ 详情/线路

    suspend fun detail(card: SiteVideoCard, baseUrl: String): SiteDetail? = coroutineScope {
        val root = baseUrl.trimEnd('/')
        val detailURL = "$root/v/${card.videoId}/${card.sid}"
        val detailDeferred = async { fetchHTML(detailURL) }
        val playDeferred = async { fetchHTML(card.pageUrl) }
        val detailHTML = detailDeferred.await()
        val playHTML = playDeferred.await()
        val html = detailHTML ?: playHTML ?: return@coroutineScope null
        parseDetail(html, playHTML ?: html, card, baseUrl)
    }

    fun parseDetail(
        html: String,
        playHTML: String,
        card: SiteVideoCard,
        baseUrl: String,
    ): SiteDetail {
        val title = parseDetailTitle(html, card.title)
        val poster = parseDetailPoster(html, baseUrl) ?: card.posterUrl
        val summary = parseSummary(html)
        val score = html.firstMatch(
            "<span[^>]*class=[\"'][^\"']*score[^\"']*[\"'][^>]*>\\s*([^<]+)"
        )?.get(1)?.trim().orEmpty()
        val meta = parseMetadata(html)
        var lines = parseLines(playHTML)
        if (lines.isEmpty() && playHTML != html) {
            lines = parseLines(html)
        }
        if (lines.isEmpty()) {
            val url = PlayPageResolver.parse(playHTML) ?: PlayPageResolver.parse(html)
            if (url != null) {
                lines = listOf(VideoLine(name = "默认线路", url = url, id = "0", current = true))
            }
        }
        return SiteDetail(
            pageUrl = card.pageUrl,
            videoId = card.videoId,
            sid = card.sid,
            title = title,
            posterUrl = poster,
            summary = summary,
            score = score,
            type = meta.type,
            region = meta.region,
            year = meta.year,
            actors = meta.actors,
            director = meta.director,
            updated = meta.updated,
            popularity = meta.popularity,
            lines = lines,
        )
    }

    private fun parseDetailTitle(html: String, fallback: String): String {
        val h1 = html.firstMatch("<h1[^>]*>([\\s\\S]*?)</h1>")?.get(1)
        if (h1 != null) {
            val withoutScore = Regex(
                "<span[^>]*class=[\"'][^\"']*score[^\"']*[\"'][^>]*>[\\s\\S]*?</span>"
            ).replace(h1, "")
            val title = cleanDetailTitle(withoutScore, fallback)
            if (title.isNotEmpty()) return title
        }
        val raw = metaContent(html, "og:title")
            ?: firstTagContent(html, "title")
            ?: fallback
        return cleanDetailTitle(raw, fallback)
    }

    private fun parseDetailPoster(html: String, baseUrl: String): String? {
        val thumbRange = html.indexOf("myci-content__thumb")
        if (thumbRange >= 0) {
            val after = html.substring(thumbRange).take(1600)
            val poster = extractPoster(after, baseUrl)
            if (poster != null) return poster
        }
        return metaContent(html, "og:image")
    }

    private fun parseSummary(html: String): String {
        var raw = ""
        val patterns = listOf(
            "<span[^>]*class=[\"'][^\"']*desc_info[^\"']*[\"'][^>]*>([\\s\\S]*?)</span>",
            "剧情简介[\\s\\S]{0,600}?<p[^>]*>([\\s\\S]*?)</p>",
            "<p[^>]*class=[\"'][^\"']*desc[^\"']*[\"'][^>]*>([\\s\\S]*?)</p>",
        )
        for (pattern in patterns) {
            val match = html.firstMatch(pattern)
            val text = match?.getOrNull(1)?.let { cleanSummary(it) }.orEmpty()
            if (text.isNotEmpty()) {
                raw = text
                break
            }
        }
        if (raw.isEmpty()) {
            raw = cleanSummary(
                metaContent(html, "description")
                    ?: metaContent(html, "og:description")
                    ?: ""
            )
        }
        if (raw.length > 1200) raw = raw.take(1200) + "…"
        return raw
    }

    private fun cleanSummary(raw: String): String {
        var text = raw.strippingHTML().htmlUnescaped()
            .replace(Regex("\\s+"), " ")
            .trim()
        for (prefix in listOf("简介：", "简介:", "剧情简介：", "剧情简介:")) {
            if (text.startsWith(prefix)) {
                text = text.removePrefix(prefix).trim()
            }
        }
        // meta description 模板前缀：茶杯狐为您提供...
        val marker = text.indexOf("简介：").takeIf { it >= 0 }
            ?: text.indexOf("简介:").takeIf { it >= 0 }
        if (marker != null) {
            val candidate = text.substring(marker).substringAfter("简介").trimStart(':', '：', ' ')
            if (candidate.length > 12) text = candidate
        }
        return text
    }

    private data class SiteMeta(
        val type: String,
        val region: String,
        val year: String,
        val actors: String,
        val director: String,
        val updated: String,
        val popularity: String,
    )

    private fun parseMetadata(html: String): SiteMeta {
        val type = html.firstMatch("类型[：:][\\s\\S]{0,160}?<a[^>]*>\\s*([^<]+)</a>")
            ?.get(1)?.trim().orEmpty()
        val region = html.firstMatch("地区[：:][\\s\\S]{0,160}?<a[^>]*>\\s*([^<]+)</a>")
            ?.get(1)?.trim().orEmpty()
        val year = html.firstMatch("年份[：:][\\s\\S]{0,160}?<a[^>]*>\\s*([^<]+)</a>")
            ?.get(1)?.trim().orEmpty()
        val pBlocks = html.allMatches(
            "<p[^>]*class=[\"'][^\"']*data[^\"']*[\"'][^>]*>([\\s\\S]*?)</p>"
        )
        fun blockValue(label: String): String {
            val escaped = Regex.escape(label)
            for (block in pBlocks) {
                val body = block.getOrNull(1).orEmpty()
                if (body.contains(label)) {
                    val match = Regex("$escaped[：:]([\\s\\S]*)").find(body) ?: continue
                    var text = match.groupValues[1].strippingHTML().htmlUnescaped()
                        .replace(Regex("\\s+"), " ")
                        .trim()
                    val idx = text.indexOf("简介")
                    if (idx >= 0) text = text.take(idx).trim()
                    return text
                }
            }
            return ""
        }
        return SiteMeta(
            type = type,
            region = region,
            year = year,
            actors = blockValue("主演"),
            director = blockValue("导演"),
            updated = blockValue("更新"),
            popularity = blockValue("人气"),
        )
    }

    fun parseLines(html: String): List<VideoLine> {
        val result = mutableListOf<VideoLine>()
        val seen = mutableSetOf<String>()
        var currentId = ""
        html.firstMatch("Iyplayer\\s*=\\s*\\{[^}]*?id\\s*:\\s*[\"']?(\\d+)")?.let {
            currentId = it[1]
        }
        if (currentId.isEmpty()) {
            html.firstMatch("Iyplayer\\.id\\s*=\\s*[\"']?(\\d+)")?.let {
                currentId = it[1]
            }
        }

        val start = html.indexOf("temLineList")
        if (start >= 0) {
            val rest = html.substring(start)
            val arrayStart = rest.indexOf('[')
            val arrayEnd = rest.indexOf("];")
            if (arrayStart >= 0 && arrayEnd > arrayStart) {
                val body = rest.substring(arrayStart, arrayEnd) + "]"
                runCatching {
                    val array = org.json.JSONArray(body)
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        val rawFile = item.optString("file")
                        val decoded = PlayPageResolver.decode(rawFile)
                        if (!decoded.startsWith("http", true) || !seen.add(decoded)) continue
                        val id = item.opt("id")?.toString().orEmpty()
                        var name = item.optString("name").ifBlank { item.optString("subTitle") }
                        name = name.htmlUnescaped().trim()
                        if (name.isEmpty()) name = "第 ${result.size + 1} 集"
                        result.add(
                            VideoLine(
                                name = name,
                                url = decoded,
                                id = id,
                                current = currentId.isNotEmpty() && id == currentId,
                            )
                        )
                    }
                }
            }
        }

        if (result.isEmpty() && start >= 0) {
            // 兼容旧式简单数组或外部渲染代码
            val rest = html.substring(start)
            val end = rest.indexOf("];").let { if (it < 0) rest.length else it }
            val block = rest.substring(0, end)
            for (match in block.allMatches("\\{([^{}]*)\\}")) {
                val item = match.getOrNull(1).orEmpty()
                val file = item.firstMatch("[\"']?file[\"']?\\s*:\\s*[\"']([^\"']+)[\"']")
                    ?.get(1).orEmpty()
                val decoded = PlayPageResolver.decode(file)
                if (!decoded.startsWith("http", true) || !seen.add(decoded)) continue
                val id = item.firstMatch(
                    "[\"']?id[\"']?\\s*:\\s*[\"']?([^,\"'}\\s]+)"
                )?.get(1).orEmpty()
                var name = item.firstMatch(
                    "[\"']?(?:name|subTitle)[\"']?\\s*:\\s*[\"']([^\"']*)[\"']"
                )?.get(1).orEmpty()
                name = name.htmlUnescaped().trim()
                if (name.isEmpty()) name = "第 ${result.size + 1} 集"
                result.add(
                    VideoLine(
                        name = name,
                        url = decoded,
                        id = id,
                        current = currentId.isNotEmpty() && id == currentId,
                    )
                )
            }
        }
        if (result.isEmpty()) {
            html.firstMatch("temPlayRenderCode[\\s\\S]{0,300}?url=([^'\"&\\s]+)")?.get(1)?.let { raw ->
                val decoded = PlayPageResolver.decode(raw)
                if (decoded.startsWith("http", true)) {
                    result.add(
                        VideoLine(name = "默认线路", url = decoded, id = "0", current = true)
                    )
                }
            }
        }
        if (result.none { it.current } && result.isNotEmpty()) {
            result[0] = result[0].copy(current = true)
        }
        return result
    }

    private fun metaContent(html: String, key: String): String? {
        val escaped = Regex.escape(key)
        html.firstMatch("<meta[^>]*(?:property|name)=[\"']$escaped[\"'][^>]*content=[\"']([^\"']+)[\"']")
            ?.let { return it[1].htmlUnescaped() }
        html.firstMatch("<meta[^>]*content=[\"']([^\"']+)[\"'][^>]*(?:property|name)=[\"']$escaped[\"']")
            ?.let { return it[1].htmlUnescaped() }
        return null
    }

    private fun firstTagContent(html: String, tag: String): String? =
        html.firstMatch("<$tag[^>]*>([\\s\\S]*?)</$tag>")
            ?.get(1)?.strippingHTML()?.htmlUnescaped()?.trim()

    private fun cleanDetailTitle(raw: String, fallback: String): String {
        var title = raw.strippingHTML().htmlUnescaped().trim()
        title.firstMatch("正在播放《(.+?)》")?.get(1)?.let {
            title = it.trim()
        }
        for (marker in listOf(
            " - 茶杯狐", "-茶杯狐", "_茶杯狐", "-免费高清", "免费高清在线", " - 1cbh", " - 最新"
        )) {
            val idx = title.indexOf(marker)
            if (idx >= 0) title = title.take(idx)
        }
        title = title.trim()
        return if (title.isEmpty()) fallback else title.take(80)
    }
}

// ---------------------------------------------------------------- 文本工具

private fun <T> Result<T>.getOrDefault(default: T): T = getOrNull() ?: default

private fun String.firstMatch(pattern: String): List<String>? =
    runCatching { Regex(pattern).find(this)?.groupValues }.getOrNull()

private fun String.allMatches(pattern: String): List<List<String>> =
    runCatching { Regex(pattern).findAll(this).map { it.groupValues }.toList() }
        .getOrDefault(emptyList())

private fun String.htmlUnescaped(): String {
    var text = this
    val entities = listOf(
        "&amp;" to "&", "&lt;" to "<", "&gt;" to ">",
        "&quot;" to "\"", "&#39;" to "'", "&apos;" to "'", "&nbsp;" to " ",
    )
    for ((entity, value) in entities) {
        text = text.replace(entity, value)
    }
    val regex = Regex("&#(x?)([0-9a-fA-F]+);")
    if (regex.containsMatchIn(text)) {
        text = regex.replace(text) { match ->
            val hex = match.groupValues[1].lowercase() == "x"
            val number = match.groupValues[2]
            val code = number.toLongOrNull(if (hex) 16 else 10)
            if (code != null && code in 0..0x10FFFF) {
                String(Character.toChars(code.toInt()))
            } else {
                match.value
            }
        }
    }
    return text
}

private fun String.strippingHTML(): String =
    replace(Regex("<[^>]+>"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

package org.caojun.series

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** TMDb API 客户端，使用国内可直连的短域名 api.tmdb.org。 */
internal class TmdbClient(
    private val apiKey: String,
    private val baseUrl: String = "https://api.tmdb.org",
) {

    fun searchMovie(title: String): Int? {
        val json = get("/3/search/movie", mapOf("query" to title, "language" to "zh-CN"))
        val results = json.optJSONArray("results") ?: return null
        if (results.length() == 0) return null
        return results.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }
    }

    /** 返回 (合集 id, 合集名)，电影不属于任何系列时返回 null。 */
    fun collectionId(movieId: Int): Pair<Int, String>? {
        val json = get("/3/movie/$movieId", mapOf("language" to "zh-CN"))
        val col = json.optJSONObject("belongs_to_collection") ?: return null
        val id = col.optInt("id")
        val name = col.optString("name")
        return if (id > 0) id to name else null
    }

    fun collection(id: Int): List<SeriesMovie> {
        val json = get("/3/collection/$id", mapOf("language" to "zh-CN"))
        val parts = json.optJSONArray("parts") ?: return emptyList()
        return buildList {
            for (i in 0 until parts.length()) {
                val item = parts.optJSONObject(i) ?: continue
                add(
                    SeriesMovie(
                        tmdbId = item.optInt("id"),
                        title = item.optString("title"),
                        originalTitle = item.optString("original_title"),
                        year = item.optString("release_date").take(4),
                    )
                )
            }
        }
    }

    private fun get(path: String, query: Map<String, String>): JSONObject {
        val params = query.entries.joinToString("&") { (k, v) ->
            "$k=${URLEncoder.encode(v, "UTF-8")}"
        }
        val sep = if (path.contains('?')) '&' else '?'
        val url = URL("$baseUrl$path$sep$params&api_key=$apiKey")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "MovieDb/1.0")
        try {
            val code = conn.responseCode
            if (code !in 200..299) return JSONObject()
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            return runCatching { JSONObject(text) }.getOrDefault(JSONObject())
        } finally {
            conn.disconnect()
        }
    }
}

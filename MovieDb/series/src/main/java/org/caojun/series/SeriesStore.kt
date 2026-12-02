package org.caojun.series

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 标题 -> 系列的本地缓存，用 SharedPreferences + JSON。 */
internal class SeriesStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(title: String): Series? {
        val raw = prefs.getString(title, null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val movies = mutableListOf<SeriesMovie>()
            val arr = json.optJSONArray("movies") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                movies.add(
                    SeriesMovie(
                        tmdbId = item.optInt("tmdbId"),
                        title = item.optString("title"),
                        originalTitle = item.optString("originalTitle"),
                        year = item.optString("year"),
                    )
                )
            }
            Series(json.optInt("tmdbId"), json.optString("name"), movies)
        }.getOrNull()
    }

    fun save(title: String, series: Series) {
        val json = JSONObject().apply {
            put("tmdbId", series.tmdbId)
            put("name", series.name)
            put(
                "movies",
                JSONArray().apply {
                    series.movies.forEach { m ->
                        put(
                            JSONObject().apply {
                                put("tmdbId", m.tmdbId)
                                put("title", m.title)
                                put("originalTitle", m.originalTitle)
                                put("year", m.year)
                            }
                        )
                    }
                },
            )
        }
        prefs.edit().putString(title, json.toString()).apply()
    }

    companion object {
        private const val PREFS = "movie_series"
    }
}

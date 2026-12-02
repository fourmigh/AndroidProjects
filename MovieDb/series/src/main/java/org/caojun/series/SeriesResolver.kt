package org.caojun.series

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 标题 -> 系列：本地缓存优先，未命中查 TMDb 并缓存。 */
class SeriesResolver(
    context: Context,
    private val apiKey: String,
) {

    private val store = SeriesStore(context)
    private val client = TmdbClient(apiKey)

    suspend fun resolve(title: String): Series? = withContext(Dispatchers.IO) {
        val cleaned = cleanTitle(title)
        if (cleaned.isBlank()) return@withContext null
        store.load(cleaned)?.let { return@withContext it }
        runCatching {
            val movieId = client.searchMovie(cleaned) ?: return@runCatching null
            val (collectionId, collectionName) =
                client.collectionId(movieId) ?: return@runCatching null
            val movies = client.collection(collectionId)
            if (movies.size < 2) return@runCatching null
            Series(collectionId, collectionName, movies)
        }.getOrNull()?.also { store.save(cleaned, it) }
    }

    /** 去掉括号、分辨率、画质、解说等噪声，保留主片名。 */
    private fun cleanTitle(title: String): String =
        title.trim()
            .replace(Regex("\\s*（[^）]*）"), "")
            .replace(Regex("\\s*\\([^)]*\\)"), "")
            .replace(
                Regex("(?i)(高清|超清|蓝光|HD中字|HD|中字|无删减|未删减|完整版|4K|1080[Pp]|720[Pp]).*$"),
                "",
            )
            .replace(Regex("(?i)(解说|预告|花絮).*$"), "")
            .trim()
}

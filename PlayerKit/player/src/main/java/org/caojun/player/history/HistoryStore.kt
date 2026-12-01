package org.caojun.player.history

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 预填某部剧时的一条集信息。 */
data class EpisodeSeed(
    val id: String,
    val name: String,
    val videoUrl: String,
)

/** 观看历史，JSON 存在 SharedPreferences 中，最多 [MAX_ENTRIES] 条。 */
class HistoryStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): List<HistoryEntry> {
        val raw = prefs.getString(KEY_ENTRIES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val url = item.optString("url")
                    if (url.isBlank()) continue
                    val episodes = normalizeEpisodes(parseEpisodes(item.optJSONObject("episodes")))
                    var episodeKey = item.optString("episodeKey", "")
                    if (episodeKey == "0") {
                        val episodeName = item.optString("episode", "")
                        episodeKey = episodes.entries.firstOrNull {
                            it.key != "0" &&
                                episodeName.isNotBlank() &&
                                it.value.episodeName == episodeName
                        }?.key ?: episodes.keys
                            .filter { it != "0" }
                            .minByOrNull { it.toLongOrNull() ?: Long.MAX_VALUE }
                            ?: episodeKey
                    }
                    add(
                        HistoryEntry(
                            key = item.optString("key", url),
                            title = item.optString("title", "未命名"),
                            url = url,
                            updatedAt = item.optLong("at", 0L),
                            episodeName = item.optString("episode", ""),
                            positionMs = item.optLong("position", 0L),
                            durationMs = item.optLong("duration", 0L),
                            episodeKey = episodeKey,
                            episodes = episodes,
                            videoUrl = item.optString("videoUrl", ""),
                            lastPlayer = item.optString("lastPlayer", "web"),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun record(entry: HistoryEntry) {
        val list = load().toMutableList()
        list.removeAll { it.key == entry.key }
        list.add(0, entry)
        save(list.take(MAX_ENTRIES))
    }

    /** 只更新进度，保留标题、URL 等已有信息。 */
    fun updateProgress(
        key: String,
        episodeKey: String,
        episodeName: String,
        positionMs: Long,
        durationMs: Long,
        videoUrl: String = "",
        url: String = "",
    ) {
        val list = load().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0) return

        val current = list[index]
        val targetKey = resolveEpisodeKey(current, episodeKey, episodeName)
        val existing = current.episodes[targetKey]
            ?: current.episodes[episodeKey]
        val nextEpisode = episodeName.ifBlank {
            existing?.episodeName?.ifBlank {
                if (current.episodeKey == targetKey) current.episodeName else ""
            }.orEmpty()
        }
        if (current.episodeKey == targetKey &&
            current.positionMs == positionMs &&
            current.durationMs == durationMs &&
            current.episodeName == nextEpisode &&
            (videoUrl.isBlank() || current.videoUrl == videoUrl)
        ) {
            return
        }

        val now = System.currentTimeMillis()
        val progress = EpisodeProgress(
            positionMs = positionMs,
            durationMs = durationMs,
            updatedAt = now,
            episodeName = nextEpisode,
            url = url.ifBlank { existing?.url.orEmpty() },
            videoUrl = videoUrl.ifBlank { existing?.videoUrl.orEmpty() },
            lastPlayer = current.lastPlayer,
            sources = existing?.sources.orEmpty(),
        )
        val episodes = current.episodes.toMutableMap()
        if (targetKey != episodeKey) episodes.remove(episodeKey)
        episodes[targetKey] = progress
        list[index] = current.copy(
            episodeName = nextEpisode,
            episodeKey = targetKey,
            positionMs = positionMs,
            durationMs = durationMs,
            updatedAt = now,
            episodes = episodes,
            videoUrl = videoUrl.ifBlank { current.videoUrl },
        )
        save(list)
    }

    /** 把旧的默认选集 `0` 合并到实际的第一集，避免出现两条「第01集」。 */
    private fun normalizeEpisodes(
        episodes: Map<String, EpisodeProgress>,
    ): Map<String, EpisodeProgress> {
        val zero = episodes["0"] ?: return episodes
        val targetKey = episodes.entries.firstOrNull {
            it.key != "0" &&
                zero.episodeName.isNotBlank() &&
                it.value.episodeName == zero.episodeName
        }?.key ?: episodes.keys
            .filter { it != "0" }
            .minByOrNull { it.toLongOrNull() ?: Long.MAX_VALUE }
            ?: return episodes
        val target = episodes[targetKey] ?: return episodes
        val zeroIsNewer = zero.updatedAt > target.updatedAt
        val merged = target.copy(
            positionMs = if (zeroIsNewer) zero.positionMs else target.positionMs,
            durationMs = if (zeroIsNewer) zero.durationMs else target.durationMs,
            updatedAt = maxOf(zero.updatedAt, target.updatedAt),
            url = target.url.ifBlank { zero.url },
            videoUrl = target.videoUrl.ifBlank { zero.videoUrl },
            lastPlayer = if (zeroIsNewer) zero.lastPlayer else target.lastPlayer,
        )
        return episodes - "0" + (targetKey to merged)
    }

    /** `0` 是站点默认选集，映射到实际的第一集，避免出现两个「第01集」。 */
    private fun resolveEpisodeKey(
        entry: HistoryEntry,
        episodeKey: String,
        episodeName: String,
    ): String {
        if (episodeKey != "0") return episodeKey
        val byName = entry.episodes.entries.firstOrNull {
            it.key != "0" &&
                episodeName.isNotBlank() &&
                it.value.episodeName == episodeName
        }?.key
        if (byName != null) return byName
        return entry.episodes.keys
            .filter { it != "0" }
            .minByOrNull { it.toLongOrNull() ?: Long.MAX_VALUE }
            ?: episodeKey
    }

    /**
     * 预填整部剧的集。当前线路的每一条都会写入，
     * 已存在的集保留进度，只更新集名、URL 和视频源。
     */
    fun seedEpisodes(
        key: String,
        title: String,
        pageUrl: String,
        sid: String,
        seeds: List<EpisodeSeed>,
    ) {
        if (seeds.isEmpty()) return
        val list = load().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        val now = System.currentTimeMillis()
        val current = if (index >= 0) {
            list[index]
        } else {
            HistoryEntry(
                key = key,
                title = title.ifBlank { "未命名" },
                url = pageUrl,
                updatedAt = now,
            )
        }
        val episodes = current.episodes.toMutableMap()

        seeds.forEach { seed ->
            val byNameKey = episodes.entries
                .firstOrNull { it.value.episodeName == seed.name && it.key != seed.id }
                ?.key
            val existing = episodes[seed.id] ?: byNameKey?.let { oldKey ->
                episodes.remove(oldKey)
            }
            val source = EpisodeSource(sid = sid, videoUrl = seed.videoUrl)
            val sources = ((existing?.sources ?: emptyList()) + source)
                .filter { it.videoUrl.isNotBlank() }
                .distinctBy { it.sid }
            episodes[seed.id] = (existing ?: EpisodeProgress(
                positionMs = 0L,
                durationMs = 0L,
                updatedAt = now,
            )).copy(
                episodeName = seed.name,
                url = buildEpisodeUrl(pageUrl, seed.id),
                videoUrl = seed.videoUrl.ifBlank { existing?.videoUrl.orEmpty() },
                sources = sources,
            )
        }

        val updated = current.copy(
            title = title.ifBlank { current.title },
            url = pageUrl.ifBlank { current.url },
            episodes = episodes,
        )
        if (index >= 0) list[index] = updated else list.add(0, updated)
        save(list.take(MAX_ENTRIES))
    }

    /** 取某部剧某一集已保存的进度。 */
    fun progressOf(key: String, episodeKey: String): EpisodeProgress? =
        load().firstOrNull { it.key == key }?.episodes?.get(episodeKey)

    /** 更新上次播放页地址、集名和集标识，保留已有进度。 */
    fun updatePage(key: String, url: String, episodeKey: String, episodeName: String) {
        val list = load().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0) return
        val current = list[index]
        val targetKey = resolveEpisodeKey(current, episodeKey, episodeName)
        val existing = current.episodes[targetKey] ?: current.episodes[episodeKey]
        val episode = (existing ?: EpisodeProgress(0L, 0L, 0L)).copy(
            episodeName = episodeName,
            url = url,
        )
        if (current.url == url &&
            current.episodeKey == targetKey &&
            current.episodeName == episodeName &&
            existing?.url == url
        ) {
            return
        }
        val episodes = current.episodes.toMutableMap()
        if (targetKey != episodeKey) episodes.remove(episodeKey)
        episodes[targetKey] = episode
        list[index] = current.copy(
            url = url,
            episodeKey = targetKey,
            episodeName = episodeName,
            updatedAt = System.currentTimeMillis(),
            episodes = episodes,
        )
        save(list)
    }

    /** 记住这部剧上次使用的播放器：web / media3 / external。 */
    fun setLastPlayer(key: String, player: String) {
        val list = load().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0) return
        val current = list[index]
        if (current.lastPlayer == player) return
        val targetKey = resolveEpisodeKey(current, current.episodeKey, current.episodeName)
        list[index] = current.copy(
            lastPlayer = player,
            episodes = current.episodes.mapValues { (episodeKey, progress) ->
                if (episodeKey == targetKey) {
                    progress.copy(lastPlayer = player)
                } else {
                    progress
                }
            },
        )
        save(list)
    }

    /** 保存某集的 m3u8，供历史直接用 Media3 / 外部播放器打开。 */
    fun setVideoUrl(key: String, videoUrl: String, episodeKey: String = "") {
        if (videoUrl.isBlank()) return
        val list = load().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0) return
        val current = list[index]
        val targetKey = if (episodeKey.isBlank()) {
            resolveEpisodeKey(current, current.episodeKey, current.episodeName)
        } else {
            resolveEpisodeKey(current, episodeKey, "")
        }
        val episode = current.episodes[targetKey]?.copy(videoUrl = videoUrl)
        if (current.videoUrl == videoUrl &&
            (targetKey != current.episodeKey || episode?.videoUrl == videoUrl)
        ) {
            return
        }
        list[index] = current.copy(
            videoUrl = videoUrl,
            episodes = if (episode != null) {
                current.episodes + (targetKey to episode)
            } else {
                current.episodes
            },
        )
        save(list)
    }

    fun remove(key: String) {
        save(load().filterNot { it.key == key })
    }

    /** 删除某一集；删到最后一集时整部剧一起删除。 */
    fun removeEpisode(key: String, episodeKey: String) {
        val list = load().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0) return
        val current = list[index]
        val episodes = current.episodes - episodeKey
        if (episodes.isEmpty()) {
            list.removeAt(index)
            save(list)
            return
        }
        val nextCurrentKey = if (current.episodeKey == episodeKey) {
            episodes.maxByOrNull { it.value.updatedAt }?.key.orEmpty()
        } else {
            current.episodeKey
        }
        val next = episodes[nextCurrentKey]
        list[index] = current.copy(
            episodes = episodes,
            episodeKey = nextCurrentKey,
            episodeName = next?.episodeName.orEmpty(),
            positionMs = next?.positionMs ?: 0L,
            durationMs = next?.durationMs ?: 0L,
            videoUrl = next?.videoUrl.orEmpty(),
            updatedAt = next?.updatedAt ?: current.updatedAt,
        )
        save(list)
    }

    fun clear() {
        prefs.edit().remove(KEY_ENTRIES).apply()
    }

    private fun buildEpisodeUrl(pageUrl: String, episodeId: String): String =
        pageUrl.replace(
            Regex("/p/(\\d+)/(\\d+)/(\\d+)"),
            "/p/$1/$2/$episodeId",
        )

    private fun parseEpisodes(json: JSONObject?): Map<String, EpisodeProgress> {
        if (json == null) return emptyMap()
        val result = mutableMapOf<String, EpisodeProgress>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val item = json.optJSONObject(key) ?: continue
            result[key] = EpisodeProgress(
                positionMs = item.optLong("p", 0L),
                durationMs = item.optLong("d", 0L),
                updatedAt = item.optLong("t", 0L),
                episodeName = item.optString("name", ""),
                url = item.optString("url", ""),
                videoUrl = item.optString("video", ""),
                lastPlayer = item.optString("player", "web"),
                sources = parseSources(item.optJSONArray("sources")),
            )
        }
        return result
    }

    private fun parseSources(json: JSONArray?): List<EpisodeSource> {
        if (json == null) return emptyList()
        return buildList {
            for (i in 0 until json.length()) {
                val item = json.optJSONObject(i) ?: continue
                val videoUrl = item.optString("video")
                if (videoUrl.isBlank()) continue
                add(
                    EpisodeSource(
                        sid = item.optString("sid", ""),
                        videoUrl = videoUrl,
                    )
                )
            }
        }
    }

    private fun episodesToJson(episodes: Map<String, EpisodeProgress>): JSONObject {
        val json = JSONObject()
        episodes.forEach { (key, progress) ->
            json.put(
                key,
                JSONObject().apply {
                    put("p", progress.positionMs)
                    put("d", progress.durationMs)
                    put("t", progress.updatedAt)
                    put("name", progress.episodeName)
                    put("url", progress.url)
                    put("video", progress.videoUrl)
                    put("player", progress.lastPlayer)
                    if (progress.sources.isNotEmpty()) {
                        put(
                            "sources",
                            JSONArray().apply {
                                progress.sources.forEach { source ->
                                    put(
                                        JSONObject().apply {
                                            put("sid", source.sid)
                                            put("video", source.videoUrl)
                                        }
                                    )
                                }
                            },
                        )
                    }
                }
            )
        }
        return json
    }

    private fun save(entries: List<HistoryEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("key", entry.key)
                    put("title", entry.title)
                    put("url", entry.url)
                    put("at", entry.updatedAt)
                    put("episode", entry.episodeName)
                    put("position", entry.positionMs)
                    put("duration", entry.durationMs)
                    put("episodeKey", entry.episodeKey)
                    put("episodes", episodesToJson(entry.episodes))
                    put("videoUrl", entry.videoUrl)
                    put("lastPlayer", entry.lastPlayer)
                }
            )
        }
        prefs.edit().putString(KEY_ENTRIES, array.toString()).apply()
    }

    companion object {
        private const val PREFS = "player_history"
        private const val KEY_ENTRIES = "entries"
        private const val MAX_ENTRIES = 100
    }
}

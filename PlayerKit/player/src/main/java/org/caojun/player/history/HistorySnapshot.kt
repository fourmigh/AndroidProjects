package org.caojun.player.history

import org.json.JSONArray
import org.json.JSONObject

/**
 * 跨设备同步的一份历史快照。
 *
 * [deleted] 是删除标记：条目 key（如 `p:123`）或 `条目key|集key`，
 * 值为删除时间（毫秒）。合并时会丢弃比标记旧的内容，
 * 之后重新观看产生更新的时间会自动恢复，不需要迁移旧数据。
 */
data class HistorySnapshot(
    val entries: List<HistoryEntry> = emptyList(),
    val deleted: Map<String, Long> = emptyMap(),
    val clearedAt: Long = 0L,
)

/**
 * 历史 JSON 编解码。本地存储和同步快照共用一套字段，
 * 与 macOS 版 PlayerKit 的 HistoryStore 保持一致。
 */
internal object HistoryJson {

    private const val FORMAT = "webfilm-history"
    private const val VERSION = 1

    fun parseEntries(raw: String?): List<HistoryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    parseEntry(item)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun entriesToJsonString(entries: List<HistoryEntry>): String =
        entriesToJson(entries).toString()

    fun parseSnapshot(raw: String): HistorySnapshot {
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: return HistorySnapshot(entries = parseEntries(raw))
        val entries = parseEntries(root.optJSONArray("history")?.toString() ?: "[]")
        val deletedJson = root.optJSONObject("deleted")
        val deleted = LinkedHashMap<String, Long>()
        deletedJson?.let { json ->
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                deleted[key] = json.optLong(key, 0L)
            }
        }
        return HistorySnapshot(
            entries = entries,
            deleted = deleted,
            clearedAt = root.optLong("clearedAt", 0L),
        )
    }

    fun snapshotToJson(snapshot: HistorySnapshot): String =
        JSONObject().apply {
            put("format", FORMAT)
            put("version", VERSION)
            put("clearedAt", snapshot.clearedAt)
            put(
                "deleted",
                JSONObject().apply {
                    snapshot.deleted.forEach { (key, value) -> put(key, value) }
                },
            )
            put("history", entriesToJson(snapshot.entries))
        }.toString()

    fun parseTombstones(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            val result = LinkedHashMap<String, Long>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                result[key] = json.optLong(key, 0L)
            }
            result
        }.getOrDefault(emptyMap())
    }

    fun tombstonesToJson(deleted: Map<String, Long>): String =
        JSONObject().apply {
            deleted.forEach { (key, value) -> put(key, value) }
        }.toString()

    private fun parseEntry(item: JSONObject): HistoryEntry? {
        val url = item.optString("url")
        if (url.isBlank()) return null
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
        return HistoryEntry(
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
            seriesId = item.optInt("seriesId", 0),
            seriesName = item.optString("seriesName", ""),
            seriesOrder = item.optInt("seriesOrder", 0),
        )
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

    fun parseEpisodes(json: JSONObject?): Map<String, EpisodeProgress> {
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
                order = item.optInt("o", 0),
                sourceInvalid = item.optBoolean("bad", false),
                qualityRank = item.optInt("q", 0),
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

    fun episodesToJson(episodes: Map<String, EpisodeProgress>): JSONObject {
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
                    put("o", progress.order)
                    put("bad", progress.sourceInvalid)
                    put("q", progress.qualityRank)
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

    fun entriesToJson(entries: List<HistoryEntry>): JSONArray {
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
                    put("seriesId", entry.seriesId)
                    put("seriesName", entry.seriesName)
                    put("seriesOrder", entry.seriesOrder)
                }
            )
        }
        return array
    }
}

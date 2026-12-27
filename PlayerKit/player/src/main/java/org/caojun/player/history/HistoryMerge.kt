package org.caojun.player.history

/**
 * 两端观看历史的合并规则。纯函数：合并结果与 A/B 先后顺序无关，重复合并结果不变。
 *
 * - 条目按 key、集按集 key 取并集；
 * - 每集进度只认真正看过的记录（`p > 0` 或 `d > 0`），按 `t` 新者胜，预填但没看过的集不覆盖进度；
 *   集名、URL、m3u8 空值互补，`sources` 按 sid 并集；
 * - 条目当前集、标题、播放器跟随 `at` 较新的一端；
 * - 已有 `series:{id}` 时，另一端残留的 `p:{videoId}` 并进对应集后丢弃；
 * - 删除/清空用时间戳标记（墓碑），比标记旧的内容丢弃，之后重新观看会自动恢复；
 * - 按最近活动时间倒序取前 [MAX_ENTRIES] 条。
 */
object HistoryMerge {

    const val MAX_ENTRIES = 100
    private const val EPISODE_SEPARATOR = "|"

    /** 某一集删除标记的 key。 */
    fun tombstoneKey(entryKey: String, episodeKey: String): String =
        "$entryKey$EPISODE_SEPARATOR$episodeKey"

    fun merge(a: HistorySnapshot, b: HistorySnapshot): HistorySnapshot {
        val deleted = LinkedHashMap<String, Long>()
        for ((key, value) in a.deleted) deleted[key] = maxOf(value, deleted[key] ?: 0L)
        for ((key, value) in b.deleted) deleted[key] = maxOf(value, deleted[key] ?: 0L)
        val clearedAt = maxOf(a.clearedAt, b.clearedAt)

        val mapA = a.entries.associateBy { it.key }
        val mapB = b.entries.associateBy { it.key }
        val merged = ArrayList<HistoryEntry>()
        for (key in mapA.keys + mapB.keys) {
            mergeEntry(key, mapA[key], mapB[key], deleted, clearedAt)?.let(merged::add)
        }
        val absorbed = absorbSeries(merged)
        val ordered = absorbed
            .sortedWith(compareByDescending<HistoryEntry> { it.updatedAt }.thenBy { it.key })
            .take(MAX_ENTRIES)
        return HistorySnapshot(entries = ordered, deleted = deleted, clearedAt = clearedAt)
    }

    private fun mergeEntry(
        key: String,
        ea: HistoryEntry?,
        eb: HistoryEntry?,
        deleted: Map<String, Long>,
        clearedAt: Long,
    ): HistoryEntry? {
        val at = maxOf(ea?.updatedAt ?: 0L, eb?.updatedAt ?: 0L)
        val episodes = mergeEpisodes(
            key = key,
            a = ea?.episodes.orEmpty(),
            b = eb?.episodes.orEmpty(),
            deleted = deleted,
            clearedAt = clearedAt,
        )
        val cutoff = maxOf(clearedAt, deleted[key] ?: 0L)
        if (cutoff > 0L && at <= cutoff) {
            // 条目本身在清空/删除之前；只有之后重新看过的集才把它带回来
            val latest = episodes.values.maxOfOrNull { it.updatedAt } ?: 0L
            if (episodes.isEmpty() || latest <= cutoff) return null
        }
        val newer = pickNewerEntry(ea, eb)
        val older = if (newer === ea) eb else ea
        var currentKey = newer.episodeKey
        if (currentKey !in episodes) {
            currentKey = episodes.entries
                .maxWithOrNull(
                    compareBy<Map.Entry<String, EpisodeProgress>> { it.value.updatedAt }
                        .thenBy { it.key }
                )?.key.orEmpty()
        }
        val current = episodes[currentKey]
        // 当前集真正看过时，以它的播放器为准（预填记录默认的 web 不覆盖真实选择）
        val watchedPlayer = current?.takeIf { hasProgress(it) }?.lastPlayer?.takeIf { it.isNotBlank() }
        return HistoryEntry(
            key = key,
            title = newer.title.ifBlank { older?.title.orEmpty() }
                .ifBlank { current?.episodeName.orEmpty() },
            url = current?.url?.ifBlank { newer.url } ?: newer.url,
            updatedAt = at,
            episodeName = current?.episodeName?.ifBlank { newer.episodeName } ?: newer.episodeName,
            positionMs = current?.positionMs ?: newer.positionMs,
            durationMs = current?.durationMs ?: newer.durationMs,
            episodeKey = currentKey,
            episodes = episodes,
            videoUrl = current?.videoUrl?.ifBlank { newer.videoUrl } ?: newer.videoUrl,
            lastPlayer = watchedPlayer
                ?: newer.lastPlayer.ifBlank { current?.lastPlayer ?: "web" },
            seriesId = newer.seriesId.takeIf { it > 0 } ?: older?.seriesId ?: 0,
            seriesName = newer.seriesName.ifBlank { older?.seriesName.orEmpty() },
            seriesOrder = maxOf(ea?.seriesOrder ?: 0, eb?.seriesOrder ?: 0),
        )
    }

    private fun mergeEpisodes(
        key: String,
        a: Map<String, EpisodeProgress>,
        b: Map<String, EpisodeProgress>,
        deleted: Map<String, Long>,
        clearedAt: Long,
    ): LinkedHashMap<String, EpisodeProgress> {
        val result = LinkedHashMap<String, EpisodeProgress>()
        for (epKey in (a.keys + b.keys).sorted()) {
            val merged = mergeEpisode(a[epKey], b[epKey]) ?: continue
            val tombstone = deleted[tombstoneKey(key, epKey)] ?: 0L
            val cutoff = maxOf(clearedAt, tombstone)
            if (cutoff > 0L && merged.updatedAt <= cutoff) continue
            result[epKey] = merged
        }
        return result
    }

    /** 合并同一集的两份记录；两边都为 null 时返回 null。 */
    fun mergeEpisode(pa: EpisodeProgress?, pb: EpisodeProgress?): EpisodeProgress? {
        if (pa == null) return pb
        if (pb == null) return pa
        val newer = pickNewerEpisode(pa, pb)
        val older = if (newer === pa) pb else pa
        val aHasProgress = hasProgress(pa)
        val bHasProgress = hasProgress(pb)
        val progress = when {
            aHasProgress && bHasProgress -> newer
            aHasProgress -> pa
            bHasProgress -> pb
            else -> newer
        }
        val updatedAt = if (aHasProgress || bHasProgress) {
            progress.updatedAt
        } else {
            maxOf(pa.updatedAt, pb.updatedAt)
        }
        return EpisodeProgress(
            positionMs = progress.positionMs,
            durationMs = progress.durationMs,
            updatedAt = updatedAt,
            episodeName = newer.episodeName.ifBlank { older.episodeName },
            url = newer.url.ifBlank { older.url },
            videoUrl = newer.videoUrl.ifBlank { older.videoUrl },
            lastPlayer = newer.lastPlayer.ifBlank { older.lastPlayer },
            sources = mergeSources(newer.sources, older.sources),
            order = maxOf(pa.order, pb.order),
            sourceInvalid = newer.sourceInvalid,
            qualityRank = if (newer.qualityRank > 0) newer.qualityRank else older.qualityRank,
        )
    }

    private fun hasProgress(progress: EpisodeProgress): Boolean =
        progress.positionMs > 0L || progress.durationMs > 0L

    private fun pickNewerEpisode(a: EpisodeProgress, b: EpisodeProgress): EpisodeProgress {
        val cmp = compareValuesBy(
            a, b,
            { it.updatedAt },
            { it.positionMs },
            { it.durationMs },
            { it.episodeName },
            { it.url },
            { it.videoUrl },
            { it.lastPlayer },
            { it.order },
            { it.qualityRank },
            { if (it.sourceInvalid) 1 else 0 },
        )
        return if (cmp >= 0) a else b
    }

    private fun pickNewerEntry(a: HistoryEntry?, b: HistoryEntry?): HistoryEntry {
        if (a == null) return b!!
        if (b == null) return a
        val cmp = compareValuesBy(
            a, b,
            { it.updatedAt },
            { it.episodeKey },
            { it.title },
            { it.url },
            { it.videoUrl },
            { it.lastPlayer },
            { it.episodeName },
            { it.positionMs },
            { it.durationMs },
            { it.seriesId },
            { it.seriesName },
        )
        return if (cmp >= 0) a else b
    }

    private fun mergeSources(
        newer: List<EpisodeSource>,
        older: List<EpisodeSource>,
    ): List<EpisodeSource> {
        val result = LinkedHashMap<String, EpisodeSource>()
        fun keyOf(source: EpisodeSource): String =
            source.sid.ifBlank { "url:${source.videoUrl}" }
        newer.forEach { if (it.videoUrl.isNotBlank()) result.putIfAbsent(keyOf(it), it) }
        older.forEach { if (it.videoUrl.isNotBlank()) result.putIfAbsent(keyOf(it), it) }
        return result.values.toList()
    }

    /**
     * 系列合集归并：合并结果里已有 `series:{id}` 时，
     * 把其他端残留的、属于该系列集列表的 `p:{videoId}` 并进对应集后丢弃。
     */
    private fun absorbSeries(entries: List<HistoryEntry>): List<HistoryEntry> {
        val seriesKeys = entries.filter { it.key.startsWith("series:") }
            .map { it.key }
            .sorted()
        if (seriesKeys.isEmpty()) return entries
        val byKey = LinkedHashMap<String, HistoryEntry>()
        entries.forEach { byKey[it.key] = it }
        val removed = HashSet<String>()
        for (seriesKey in seriesKeys) {
            var series = byKey[seriesKey] ?: continue
            val legacyKeys = byKey.keys.filter { key ->
                key.startsWith("p:") &&
                    key !in removed &&
                    series.episodes.containsKey(key.removePrefix("p:"))
            }
            if (legacyKeys.isEmpty()) continue
            val episodes = LinkedHashMap(series.episodes)
            var updatedAt = series.updatedAt
            for (legacyKey in legacyKeys) {
                val legacy = byKey.remove(legacyKey) ?: continue
                removed.add(legacyKey)
                val videoId = legacyKey.removePrefix("p:")
                val legacyEpisode = legacy.episodes[legacy.episodeKey]
                    ?: legacy.episodes.values.maxWithOrNull(
                        compareBy<EpisodeProgress> { it.updatedAt }.thenBy { it.episodeName }
                    )
                    ?: EpisodeProgress(
                        positionMs = legacy.positionMs,
                        durationMs = legacy.durationMs,
                        updatedAt = legacy.updatedAt,
                    )
                val mapped = legacyEpisode.copy(
                    episodeName = legacy.title.ifBlank { legacyEpisode.episodeName },
                    url = legacyEpisode.url.ifBlank { legacy.url },
                    videoUrl = legacyEpisode.videoUrl.ifBlank { legacy.videoUrl },
                    lastPlayer = legacy.lastPlayer,
                )
                episodes[videoId] = mergeEpisode(episodes[videoId], mapped) ?: mapped
                updatedAt = maxOf(updatedAt, legacy.updatedAt)
            }
            val current = episodes[series.episodeKey]
            series = series.copy(
                updatedAt = updatedAt,
                episodes = episodes,
                episodeName = current?.episodeName?.ifBlank { series.episodeName }
                    ?: series.episodeName,
                positionMs = current?.positionMs ?: series.positionMs,
                durationMs = current?.durationMs ?: series.durationMs,
                videoUrl = current?.videoUrl?.ifBlank { series.videoUrl } ?: series.videoUrl,
                url = current?.url?.ifBlank { series.url } ?: series.url,
            )
            byKey[seriesKey] = series
        }
        return entries.mapNotNull { byKey[it.key] }
    }
}

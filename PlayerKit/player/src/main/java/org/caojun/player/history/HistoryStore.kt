package org.caojun.player.history

import android.content.Context
import org.json.JSONArray

/** 预填某部剧时的一条集信息。 */
data class EpisodeSeed(
    val id: String,
    val name: String,
    val videoUrl: String,
)

/** 系列电影里的一部，写入历史时当作一集。 */
data class SeriesMemberSeed(
    val videoId: String,
    val sid: String,
    val title: String,
    val order: Int,
    val pageUrl: String,
    val qualityRank: Int = 0,
    val invalid: Boolean = false,
    val videoUrl: String = "",
)

/**
 * 观看历史，JSON 存在 SharedPreferences 中，最多 [MAX_ENTRIES] 条。
 *
 * 删除标记（墓碑）和清空时间单独存在同一 SharedPreferences 的 key 里，
 * `entries` 的 JSON 结构保持不变。所有公开方法都加锁，
 * 允许同步线程和界面线程同时访问。
 */
class HistoryStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Any()

    /** 本地历史每次变化（保存、删除、清空、合并）都会自增，供同步判断是否需要推送。 */
    @Volatile
    var changeVersion: Long = 0L
        private set

    fun load(): List<HistoryEntry> = synchronized(lock) { loadLocked() }

    /** 本地隐藏的历史 key（只隐藏列表展示，保留全部观看进度，不参与同步）。 */
    fun hiddenKeys(): Set<String> = synchronized(lock) { loadHiddenLocked() }

    /** 只返回未隐藏的历史条目，供历史列表使用。 */
    fun visibleEntries(): List<HistoryEntry> = synchronized(lock) {
        val hidden = loadHiddenLocked()
        loadLocked().filterNot { it.key in hidden }
    }

    fun hide(key: String) = synchronized(lock) {
        val keys = loadHiddenLocked().toMutableSet()
        if (keys.add(key)) saveHiddenLocked(keys)
    }

    fun unhide(key: String) = synchronized(lock) {
        val keys = loadHiddenLocked().toMutableSet()
        if (keys.remove(key)) saveHiddenLocked(keys)
    }

    /** 隐藏当前全部历史条目（清空历史列表但保留进度）。 */
    fun hideAll() = synchronized(lock) {
        val keys = loadHiddenLocked().toMutableSet()
        keys.addAll(loadLocked().map { it.key })
        saveHiddenLocked(keys)
    }

    private fun loadHiddenLocked(): Set<String> {
        val raw = prefs.getString(KEY_HIDDEN, null) ?: return emptySet()
        return runCatching {
            val array = JSONArray(raw)
            buildSet {
                for (i in 0 until array.length()) {
                    val key = array.optString(i)
                    if (key.isNotBlank()) add(key)
                }
            }
        }.getOrDefault(emptySet())
    }

    private fun saveHiddenLocked(keys: Set<String>) {
        val array = JSONArray()
        keys.sorted().forEach { array.put(it) }
        prefs.edit().putString(KEY_HIDDEN, array.toString()).apply()
    }

    private fun loadLocked(): List<HistoryEntry> =
        HistoryJson.parseEntries(prefs.getString(KEY_ENTRIES, null))

    fun record(entry: HistoryEntry) = synchronized(lock) {
        val list = loadLocked().toMutableList()
        list.removeAll { it.key == entry.key }
        list.add(0, entry)
        saveLocked(list.take(MAX_ENTRIES))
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
    ) = synchronized(lock) {
        val list = loadLocked().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0) return@synchronized

        val current = list[index]
        val targetKey = resolveEpisodeKey(current, episodeKey, episodeName)
        val existing = current.episodes[targetKey]
            ?: current.episodes[episodeKey]
        // 系列电影用电影名作集名，不能被网页的「HD中字」等线路名覆盖。
        val nextEpisode = if (current.key.startsWith("series:") &&
            existing?.episodeName?.isNotBlank() == true
        ) {
            existing.episodeName
        } else {
            episodeName.ifBlank {
                existing?.episodeName?.ifBlank {
                    if (current.episodeKey == targetKey) current.episodeName else ""
                }.orEmpty()
            }
        }
        if (current.episodeKey == targetKey &&
            current.positionMs == positionMs &&
            current.durationMs == durationMs &&
            current.episodeName == nextEpisode &&
            (videoUrl.isBlank() || current.videoUrl == videoUrl)
        ) {
            return@synchronized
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
            order = existing?.order ?: 0,
            sourceInvalid = existing?.sourceInvalid ?: false,
            qualityRank = existing?.qualityRank ?: 0,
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
        saveLocked(list)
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
     * 新预填、没看过的集 `updatedAt` 写 0，避免同步时盖掉另一端的真实进度。
     */
    fun seedEpisodes(
        key: String,
        title: String,
        pageUrl: String,
        sid: String,
        seeds: List<EpisodeSeed>,
    ) = synchronized(lock) {
        if (seeds.isEmpty()) return@synchronized
        val list = loadLocked().toMutableList()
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
                updatedAt = 0L,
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
        saveLocked(list.take(MAX_ENTRIES))
    }

    /** 取某部剧某一集已保存的进度。 */
    fun progressOf(key: String, episodeKey: String): EpisodeProgress? =
        load().firstOrNull { it.key == key }?.episodes?.get(episodeKey)

    /** Media3 播放列表切集：只更新当前集指针和顺序，不改已有进度。 */
    fun setCurrentEpisode(key: String, episodeKey: String, episodeName: String) =
        synchronized(lock) {
            val list = loadLocked().toMutableList()
            val index = list.indexOfFirst { it.key == key }
            if (index < 0) return@synchronized
            val current = list[index]
            val targetKey = resolveEpisodeKey(current, episodeKey, episodeName)
            val existing = current.episodes[targetKey] ?: current.episodes[episodeKey]
            val episodes = current.episodes.toMutableMap()
            if (existing == null) {
                episodes[targetKey] = EpisodeProgress(
                    positionMs = 0L,
                    durationMs = 0L,
                    updatedAt = System.currentTimeMillis(),
                    episodeName = episodeName,
                    url = current.url,
                    videoUrl = current.videoUrl,
                    lastPlayer = current.lastPlayer,
                )
            } else if (episodeName.isNotBlank() && existing.episodeName != episodeName) {
                episodes[targetKey] = existing.copy(episodeName = episodeName)
            }
            val target = episodes[targetKey] ?: return@synchronized
            if (current.episodeKey == targetKey &&
                current.episodeName == target.episodeName &&
                current.videoUrl == target.videoUrl &&
                current.url == target.url
            ) {
                return@synchronized
            }
            list[index] = current.copy(
                episodeKey = targetKey,
                episodeName = target.episodeName.ifBlank { episodeName },
                url = target.url.ifBlank { current.url },
                updatedAt = System.currentTimeMillis(),
                positionMs = target.positionMs,
                durationMs = target.durationMs,
                videoUrl = target.videoUrl.ifBlank { current.videoUrl },
                episodes = episodes,
            )
            saveLocked(list)
        }

    /** 更新上次播放页地址、集名和集标识，保留已有进度。 */
    fun updatePage(key: String, url: String, episodeKey: String, episodeName: String) =
        synchronized(lock) {
            val list = loadLocked().toMutableList()
            val index = list.indexOfFirst { it.key == key }
            if (index < 0) return@synchronized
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
                return@synchronized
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
            saveLocked(list)
        }

    /** 记住这部剧上次使用的播放器：web / media3 / external。 */
    fun setLastPlayer(key: String, player: String) = synchronized(lock) {
        val list = loadLocked().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0) return@synchronized
        val current = list[index]
        if (current.lastPlayer == player) return@synchronized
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
        saveLocked(list)
    }

    /** 保存某集的 m3u8，供历史直接用 Media3 / 外部播放器打开。 */
    fun setVideoUrl(key: String, videoUrl: String, episodeKey: String = "") =
        synchronized(lock) {
            if (videoUrl.isBlank()) return@synchronized
            val list = loadLocked().toMutableList()
            val index = list.indexOfFirst { it.key == key }
            if (index < 0) return@synchronized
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
                return@synchronized
            }
            list[index] = current.copy(
                videoUrl = videoUrl,
                episodes = if (episode != null) {
                    current.episodes + (targetKey to episode)
                } else {
                    current.episodes
                },
            )
            saveLocked(list)
        }

    /** 系列预填 m3u8：只在还没有视频地址时写入，避免覆盖正在看的线路和已下载内容。 */
    fun fillVideoUrl(key: String, videoUrl: String, episodeKey: String = "") =
        synchronized(lock) {
            if (videoUrl.isBlank()) return@synchronized
            val list = loadLocked().toMutableList()
            val index = list.indexOfFirst { it.key == key }
            if (index < 0) return@synchronized
            val current = list[index]
            val targetKey = if (episodeKey.isBlank()) {
                resolveEpisodeKey(current, current.episodeKey, current.episodeName)
            } else {
                resolveEpisodeKey(current, episodeKey, "")
            }
            val episode = current.episodes[targetKey]
            if (episode?.videoUrl?.isNotBlank() == true) return@synchronized
            if (episode == null && current.videoUrl.isNotBlank()) return@synchronized
            val updated = (episode ?: EpisodeProgress(0L, 0L, 0L)).copy(
                videoUrl = videoUrl,
                url = episode?.url.orEmpty().ifBlank { current.url },
                episodeName = episode?.episodeName.orEmpty().ifBlank { current.title },
            )
            list[index] = current.copy(
                videoUrl = current.videoUrl.ifBlank { videoUrl },
                episodes = current.episodes + (targetKey to updated),
            )
            saveLocked(list)
        }

    /** 删除整部剧：写条目级墓碑，防止被另一端的旧记录带回来。 */
    fun remove(key: String) = synchronized(lock) {
        val list = loadLocked().filterNot { it.key == key }
        saveLocked(list)
        val hidden = loadHiddenLocked().toMutableSet()
        if (hidden.remove(key)) saveHiddenLocked(hidden)
        addTombstoneLocked(key)
    }

    /** 标记这部电影所属的系列。 */
    fun setSeries(
        key: String,
        seriesId: Int,
        seriesName: String,
        seriesOrder: Int = 0,
    ) = synchronized(lock) {
        if (seriesId <= 0) return@synchronized
        val list = loadLocked().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0) return@synchronized
        if (list[index].seriesId == seriesId &&
            list[index].seriesName == seriesName &&
            list[index].seriesOrder == seriesOrder
        ) {
            return@synchronized
        }
        list[index] = list[index].copy(
            seriesId = seriesId,
            seriesName = seriesName,
            seriesOrder = seriesOrder,
        )
        saveLocked(list)
    }

    /**
     * 把一个系列合并成一条历史，结构和电视剧一致：
     * 每部电影是 `episodes` 里的一集，key 用 videoId。
     * 会吸收当前这部电影原来的普通历史（key = `p:{videoId}`）。
     * 返回系列历史的 key。
     */
    fun upsertSeriesEntry(
        seriesId: Int,
        seriesName: String,
        members: List<SeriesMemberSeed>,
        watchedKey: String = "",
        watchedTargetVideoId: String = "",
    ): String = synchronized(lock) {
        val seriesKey = "series:$seriesId"
        val list = loadLocked().toMutableList()
        val memberIds = members.map { it.videoId }.toSet()

        val legacy = list.filter {
            it.key != seriesKey && (
                it.seriesId == seriesId ||
                    (it.key.startsWith("p:") && it.key.removePrefix("p:") in memberIds) ||
                    (watchedKey.isNotBlank() && it.key == watchedKey)
                )
        }
        val existingSeries = list.firstOrNull { it.key == seriesKey }

        val absorbed = LinkedHashMap<String, EpisodeProgress>()
        existingSeries?.episodes?.forEach { (key, value) -> absorbed[key] = value }
        legacy.forEach { entry ->
            val videoId = if (entry.key == watchedKey &&
                watchedTargetVideoId.isNotBlank()
            ) {
                watchedTargetVideoId
            } else {
                entry.key.removePrefix("p:")
            }
            if (videoId.isBlank() || videoId == entry.key) return@forEach
            val episode = entry.episodes[entry.episodeKey]
                ?: entry.episodes.values.maxByOrNull { it.updatedAt }
                ?: EpisodeProgress(
                    positionMs = entry.positionMs,
                    durationMs = entry.durationMs,
                    updatedAt = entry.updatedAt,
                )
            val mapped = episode.copy(
                episodeName = entry.title.ifBlank { episode.episodeName },
                url = episode.url.ifBlank { entry.url },
                videoUrl = episode.videoUrl.ifBlank { entry.videoUrl },
                lastPlayer = entry.lastPlayer,
            )
            absorbed[videoId] = mergeEpisode(absorbed[videoId], mapped)
        }

        val episodes = LinkedHashMap<String, EpisodeProgress>()
        members.forEachIndexed { index, member ->
            val existing = absorbed.remove(member.videoId)
            val keepExisting = existing?.videoUrl?.isNotBlank() == true
            episodes[member.videoId] = (existing ?: EpisodeProgress(0L, 0L, 0L)).copy(
                episodeName = existing?.episodeName?.ifBlank { member.title } ?: member.title,
                url = existing?.url?.ifBlank { member.pageUrl } ?: member.pageUrl,
                videoUrl = if (keepExisting) {
                    existing?.videoUrl.orEmpty()
                } else {
                    member.videoUrl
                },
                lastPlayer = existing?.lastPlayer ?: "web",
                order = index,
                sourceInvalid = if (keepExisting) {
                    existing?.sourceInvalid ?: false
                } else {
                    member.invalid
                },
                qualityRank = member.qualityRank.takeIf { it > 0 }
                    ?: existing?.qualityRank
                    ?: 0,
            )
        }
        // 站点没搜到、但已经看过的电影放到最后，避免丢失。
        absorbed.entries.forEachIndexed { index, (videoId, episode) ->
            episodes[videoId] = episode.copy(order = members.size + index)
        }

        val watchedVideoId = watchedTargetVideoId
            .ifBlank { watchedKey.removePrefix("p:") }
            .takeIf { watchedKey.startsWith("p:") && episodes.containsKey(it) }
        val watchedEntry = legacy.firstOrNull { it.key == watchedKey }
            ?: legacy.maxByOrNull { it.updatedAt }
        val currentId = watchedVideoId
            ?: watchedEntry?.key?.removePrefix("p:")?.takeIf { episodes.containsKey(it) }
            ?: existingSeries?.episodeKey?.takeIf { episodes.containsKey(it) }
            ?: episodes.keys.firstOrNull().orEmpty()
        val currentEpisode = episodes[currentId]
        val updatedAt = maxOf(
            existingSeries?.updatedAt ?: 0L,
            legacy.maxOfOrNull { it.updatedAt } ?: 0L,
        )
        val entry = HistoryEntry(
            key = seriesKey,
            title = seriesName.ifBlank {
                existingSeries?.title ?: watchedEntry?.title.orEmpty()
            },
            url = currentEpisode?.url.orEmpty(),
            updatedAt = updatedAt,
            episodeName = currentEpisode?.episodeName.orEmpty(),
            positionMs = currentEpisode?.positionMs ?: 0L,
            durationMs = currentEpisode?.durationMs ?: 0L,
            episodeKey = currentId,
            episodes = episodes,
            videoUrl = currentEpisode?.videoUrl.orEmpty(),
            lastPlayer = watchedEntry?.lastPlayer ?: existingSeries?.lastPlayer ?: "web",
            seriesId = seriesId,
            seriesName = seriesName.ifBlank { existingSeries?.seriesName.orEmpty() },
        )

        val legacyKeys = legacy.map { it.key }.toSet()
        val rest = list.filterNot { it.key == seriesKey || it.key in legacyKeys }
        val insertIndex = if (existingSeries != null) {
            list.indexOfFirst { it.key == seriesKey }.coerceIn(0, rest.size)
        } else {
            0
        }
        val result = rest.toMutableList()
        result.add(insertIndex, entry)
        saveLocked(result.take(MAX_ENTRIES))
        seriesKey
    }

    private fun mergeEpisode(
        old: EpisodeProgress?,
        new: EpisodeProgress,
    ): EpisodeProgress {
        if (old == null) return new
        val newer = if (new.updatedAt >= old.updatedAt) new else old
        val older = if (new.updatedAt >= old.updatedAt) old else new
        return newer.copy(
            episodeName = newer.episodeName.ifBlank { older.episodeName },
            url = newer.url.ifBlank { older.url },
            videoUrl = newer.videoUrl.ifBlank { older.videoUrl },
            lastPlayer = newer.lastPlayer.ifBlank { older.lastPlayer },
            sources = (newer.sources + older.sources).distinctBy { it.sid },
            order = maxOf(old.order, new.order),
        )
    }

    /** 删除某一集；删到最后一集时整部剧一起删除。 */
    fun removeEpisode(key: String, episodeKey: String) = synchronized(lock) {
        val list = loadLocked().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0) return@synchronized
        val current = list[index]
        val episodes = current.episodes - episodeKey
        val now = System.currentTimeMillis()
        if (episodes.isEmpty()) {
            list.removeAt(index)
            saveLocked(list)
            addTombstoneLocked(key)
            addTombstoneLocked(HistoryMerge.tombstoneKey(key, episodeKey), now)
            return@synchronized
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
        saveLocked(list)
        addTombstoneLocked(HistoryMerge.tombstoneKey(key, episodeKey), now)
    }

    /** 把某一集替换成新的站点源，保留观看进度。 */
    fun replaceEpisodeSource(
        key: String,
        oldEpisodeKey: String,
        newEpisodeKey: String,
        pageUrl: String,
        videoUrl: String,
        episodeName: String,
        order: Int,
        qualityRank: Int,
        invalid: Boolean,
    ): Boolean = synchronized(lock) {
        if (newEpisodeKey.isBlank()) return@synchronized false
        val list = loadLocked().toMutableList()
        val index = list.indexOfFirst { it.key == key }
        if (index < 0) return@synchronized false
        val current = list[index]
        val old = current.episodes[oldEpisodeKey]
            ?: current.episodes[newEpisodeKey]
            ?: EpisodeProgress(0L, 0L, 0L)
        val now = System.currentTimeMillis()
        val episode = old.copy(
            episodeName = episodeName.ifBlank { old.episodeName },
            url = pageUrl.ifBlank { old.url },
            videoUrl = videoUrl,
            order = order,
            qualityRank = qualityRank,
            sourceInvalid = invalid,
            updatedAt = now,
        )
        val episodes = current.episodes.toMutableMap()
        episodes.remove(oldEpisodeKey)
        episodes[newEpisodeKey] = episode
        val currentChanged = current.episodeKey == oldEpisodeKey ||
            current.episodeKey == newEpisodeKey
        list[index] = current.copy(
            url = if (current.url == old.url) pageUrl.ifBlank { current.url } else current.url,
            episodeKey = if (currentChanged) newEpisodeKey else current.episodeKey,
            episodeName = if (currentChanged) episode.episodeName else current.episodeName,
            positionMs = if (currentChanged) episode.positionMs else current.positionMs,
            durationMs = if (currentChanged) episode.durationMs else current.durationMs,
            videoUrl = if (currentChanged) videoUrl else current.videoUrl,
            updatedAt = if (currentChanged) now else current.updatedAt,
            episodes = episodes,
            seriesId = current.seriesId,
        )
        saveLocked(list)
        // 旧集 key 已被新源替代：写墓碑，避免另一端把失效的旧集合并回来。
        if (oldEpisodeKey.isNotBlank() && oldEpisodeKey != newEpisodeKey) {
            addTombstoneLocked(HistoryMerge.tombstoneKey(key, oldEpisodeKey), now)
        }
        true
    }

    /** 标记某一集的站点源是否失效。 */
    fun setEpisodeInvalid(key: String, episodeKey: String, invalid: Boolean) =
        synchronized(lock) {
            val list = loadLocked().toMutableList()
            val index = list.indexOfFirst { it.key == key }
            if (index < 0) return@synchronized
            val current = list[index]
            val episode = current.episodes[episodeKey] ?: return@synchronized
            if (episode.sourceInvalid == invalid) return@synchronized
            list[index] = current.copy(
                episodes = current.episodes + (episodeKey to episode.copy(
                    sourceInvalid = invalid,
                )),
            )
            saveLocked(list)
        }

    /** 清空历史：记下清空时间，比它旧的另一端记录不会再被合并回来。 */
    fun clear() = synchronized(lock) {
        val now = System.currentTimeMillis()
        prefs.edit()
            .remove(KEY_ENTRIES)
            .remove(KEY_DELETED)
            .remove(KEY_HIDDEN)
            .putLong(KEY_CLEARED_AT, now)
            .commit()
        changeVersion++
        Unit
    }

    // ---------------------------------------------------------------- 同步

    /** 当前历史的完整快照（条目 + 墓碑 + 清空时间）。 */
    fun snapshot(): HistorySnapshot = synchronized(lock) { snapshotLocked() }

    /** 快照编码成同步 JSON（与 macOS 版 HistoryStore.encodeSnapshot 格式一致）。 */
    fun encodeSnapshot(snapshot: HistorySnapshot): String = HistoryJson.snapshotToJson(snapshot)

    /** 解析同步快照 JSON；格式不对返回 null。 */
    fun decodeSnapshot(raw: String): HistorySnapshot? =
        runCatching { HistoryJson.parseSnapshot(raw) }.getOrNull()

    /**
     * 与另一端快照合并：结果写回本地并返回。
     * 与 [HistoryMerge.merge] 同一套规则，两端最终收敛到同一份历史。
     */
    fun mergeRemote(remote: HistorySnapshot): HistorySnapshot = synchronized(lock) {
        val merged = HistoryMerge.merge(snapshotLocked(), remote)
        prefs.edit()
            .putString(KEY_ENTRIES, HistoryJson.entriesToJsonString(merged.entries))
            .putString(KEY_DELETED, HistoryJson.tombstonesToJson(merged.deleted))
            .putLong(KEY_CLEARED_AT, merged.clearedAt)
            .commit()
        changeVersion++
        merged
    }

    private fun snapshotLocked(): HistorySnapshot = HistorySnapshot(
        entries = loadLocked(),
        deleted = HistoryJson.parseTombstones(prefs.getString(KEY_DELETED, null)),
        clearedAt = prefs.getLong(KEY_CLEARED_AT, 0L),
    )

    private fun addTombstoneLocked(key: String, time: Long = System.currentTimeMillis()) {
        val deleted = HistoryJson
            .parseTombstones(prefs.getString(KEY_DELETED, null))
            .toMutableMap()
        deleted[key] = maxOf(time, deleted[key] ?: 0L)
        prefs.edit().putString(KEY_DELETED, HistoryJson.tombstonesToJson(deleted)).apply()
        changeVersion++
    }

    private fun buildEpisodeUrl(pageUrl: String, episodeId: String): String =
        pageUrl.replace(
            Regex("/p/(\\d+)/(\\d+)/(\\d+)"),
            "/p/$1/$2/$episodeId",
        )

    private fun saveLocked(entries: List<HistoryEntry>) {
        prefs.edit().putString(KEY_ENTRIES, HistoryJson.entriesToJsonString(entries)).apply()
        changeVersion++
    }

    companion object {
        private const val PREFS = "player_history"
        private const val KEY_ENTRIES = "entries"
        private const val KEY_DELETED = "deleted"
        private const val KEY_CLEARED_AT = "cleared_at"
        private const val KEY_HIDDEN = "hidden"
        private const val MAX_ENTRIES = HistoryMerge.MAX_ENTRIES
    }
}

package org.caojun.player.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryMergeTest {

    private fun ep(
        p: Long = 0L,
        d: Long = 0L,
        t: Long = 0L,
        name: String = "",
        url: String = "",
        video: String = "",
        player: String = "web",
        sources: List<EpisodeSource> = emptyList(),
        order: Int = 0,
        bad: Boolean = false,
        q: Int = 0,
    ) = EpisodeProgress(p, d, t, name, url, video, player, sources, order, bad, q)

    private fun entry(
        key: String,
        at: Long,
        epKey: String = "",
        eps: Map<String, EpisodeProgress> = emptyMap(),
        title: String = "剧",
        url: String = "https://www.1cbh.cc/p/1/0/$epKey",
        videoUrl: String = "",
        lastPlayer: String = "web",
        episodeName: String = eps[epKey]?.episodeName ?: "",
        seriesId: Int = 0,
        seriesName: String = "",
    ) = HistoryEntry(
        key = key,
        title = title,
        url = url,
        updatedAt = at,
        episodeName = episodeName,
        positionMs = eps[epKey]?.positionMs ?: 0L,
        durationMs = eps[epKey]?.durationMs ?: 0L,
        episodeKey = epKey,
        episodes = eps,
        videoUrl = videoUrl.ifBlank { eps[epKey]?.videoUrl ?: "" },
        lastPlayer = lastPlayer,
        seriesId = seriesId,
        seriesName = seriesName,
    )

    @Test
    fun disjointEntriesAreUnionedAndSorted() {
        val a = HistorySnapshot(entries = listOf(entry("p:1", at = 100)))
        val b = HistorySnapshot(entries = listOf(entry("p:2", at = 200)))
        val merged = HistoryMerge.merge(a, b)
        assertEquals(listOf("p:2", "p:1"), merged.entries.map { it.key })
        assertEquals(merged, HistoryMerge.merge(b, a))
    }

    @Test
    fun prefilledEpisodesDoNotOverrideWatchedProgress() {
        val watched = entry(
            key = "p:1", at = 50, epKey = "10",
            eps = mapOf("10" to ep(p = 1000, d = 2000, t = 50, name = "第10集", video = "https://cdn/10.m3u8", player = "media3")),
            lastPlayer = "media3",
        )
        // 另一端刚预填，还没看过任何集（at 是创建时间，集 t 都是 0）
        val seeded = entry(
            key = "p:1", at = 100, epKey = "",
            eps = mapOf(
                "10" to ep(name = "第10集", url = "url10"),
                "11" to ep(name = "第11集", url = "url11"),
            ),
        )
        val merged = HistoryMerge.merge(
            HistorySnapshot(entries = listOf(watched)),
            HistorySnapshot(entries = listOf(seeded)),
        )
        val item = merged.entries.single()
        assertEquals("10", item.episodeKey)
        assertEquals(1000L, item.positionMs)
        assertEquals(2000L, item.durationMs)
        assertEquals(50L, item.episodes.getValue("10").updatedAt)
        assertEquals(1000L, item.episodes.getValue("10").positionMs)
        assertEquals(0L, item.episodes.getValue("11").updatedAt)
        assertEquals("media3", item.lastPlayer)
        assertEquals(setOf("10", "11"), item.episodes.keys)
        assertEquals(merged, HistoryMerge.merge(
            HistorySnapshot(entries = listOf(seeded)),
            HistorySnapshot(entries = listOf(watched)),
        ))
    }

    @Test
    fun currentEpisodeFollowsNewerActivity() {
        val a = entry(
            key = "p:1", at = 200, epKey = "5",
            eps = mapOf("5" to ep(p = 5000, d = 6000, t = 200, name = "第5集")),
            lastPlayer = "media3",
        )
        val b = entry(
            key = "p:1", at = 300, epKey = "6",
            eps = mapOf(
                "5" to ep(p = 5000, d = 6000, t = 200, name = "第5集"),
                "6" to ep(p = 900, d = 6000, t = 300, name = "第6集", player = "web"),
            ),
            lastPlayer = "web",
        )
        val merged = HistoryMerge.merge(
            HistorySnapshot(entries = listOf(a)),
            HistorySnapshot(entries = listOf(b)),
        ).entries.single()
        assertEquals("6", merged.episodeKey)
        assertEquals(900L, merged.positionMs)
        assertEquals(5000L, merged.episodes.getValue("5").positionMs)
        assertEquals("web", merged.lastPlayer)
    }

    @Test
    fun sourcesUnionBySidWithNewerWinning() {
        val a = entry(
            key = "p:1", at = 100, epKey = "1",
            eps = mapOf("1" to ep(
                p = 10, d = 100, t = 100,
                sources = listOf(
                    EpisodeSource("40", "https://new/1.m3u8"),
                    EpisodeSource("41", "https://a/41.m3u8"),
                ),
            )),
        )
        val b = entry(
            key = "p:1", at = 90, epKey = "1",
            eps = mapOf("1" to ep(
                p = 5, d = 100, t = 90,
                sources = listOf(
                    EpisodeSource("40", "https://old/1.m3u8"),
                    EpisodeSource("42", "https://b/42.m3u8"),
                ),
            )),
        )
        val merged = HistoryMerge.merge(
            HistorySnapshot(entries = listOf(a)),
            HistorySnapshot(entries = listOf(b)),
        ).entries.single().episodes.getValue("1")
        assertEquals(10L, merged.positionMs)
        assertEquals(
            mapOf("40" to "https://new/1.m3u8", "41" to "https://a/41.m3u8", "42" to "https://b/42.m3u8"),
            merged.sources.associate { it.sid to it.videoUrl },
        )
    }

    @Test
    fun seriesAbsorbsLegacyMovieEntry() {
        val series = entry(
            key = "series:100", at = 500, epKey = "v1",
            eps = mapOf(
                "v1" to ep(p = 0, d = 0, t = 0, name = "电影1", order = 0),
                "v2" to ep(p = 0, d = 0, t = 0, name = "电影2", order = 1),
            ),
            title = "合集", seriesId = 100, seriesName = "合集",
        )
        val legacy = entry(
            key = "p:v1", at = 900, epKey = "0",
            eps = mapOf("0" to ep(p = 3000, d = 7000, t = 900, name = "HD中字", video = "https://cdn/v1.m3u8")),
            title = "电影1", lastPlayer = "media3",
        )
        val other = entry(key = "p:999", at = 800, epKey = "1")
        val merged = HistoryMerge.merge(
            HistorySnapshot(entries = listOf(series, other)),
            HistorySnapshot(entries = listOf(legacy)),
        )
        assertEquals(setOf("series:100", "p:999"), merged.entries.map { it.key }.toSet())
        val item = merged.entries.first { it.key == "series:100" }
        val v1 = item.episodes.getValue("v1")
        assertEquals(3000L, v1.positionMs)
        assertEquals("https://cdn/v1.m3u8", v1.videoUrl)
        assertEquals("电影1", v1.episodeName)
        assertEquals(900L, item.updatedAt)
        assertEquals(v1, item.episodes.getValue("v1"))
        assertNull(merged.entries.firstOrNull { it.key == "p:v1" })
    }

    @Test
    fun deleteEntryTombstoneDropsOldButAllowsRewatch() {
        val tomb = mapOf("p:1" to 1000L)
        val old = entry(
            key = "p:1", at = 500, epKey = "1",
            eps = mapOf("1" to ep(p = 10, d = 100, t = 500)),
        )
        val dropped = HistoryMerge.merge(
            HistorySnapshot(entries = emptyList(), deleted = tomb),
            HistorySnapshot(entries = listOf(old)),
        )
        assertTrue(dropped.entries.isEmpty())

        val rewatched = entry(
            key = "p:1", at = 1500, epKey = "2",
            eps = mapOf(
                "1" to ep(p = 10, d = 100, t = 500),
                "2" to ep(p = 20, d = 100, t = 1500),
            ),
        )
        val restored = HistoryMerge.merge(
            HistorySnapshot(entries = emptyList(), deleted = tomb),
            HistorySnapshot(entries = listOf(rewatched)),
        )
        assertEquals(listOf("p:1"), restored.entries.map { it.key })
        assertEquals("2", restored.entries.single().episodeKey)
    }

    @Test
    fun deleteEpisodeTombstoneOnlyDropsThatEpisode() {
        val a = HistorySnapshot(
            entries = listOf(
                entry(
                    key = "p:1", at = 3000, epKey = "1",
                    eps = mapOf("1" to ep(p = 9, d = 100, t = 3000)),
                ),
            ),
            deleted = mapOf(HistoryMerge.tombstoneKey("p:1", "2") to 1000L),
        )
        val b = HistorySnapshot(
            entries = listOf(
                entry(
                    key = "p:1", at = 1000, epKey = "2",
                    eps = mapOf(
                        "1" to ep(p = 5, d = 100, t = 400),
                        "2" to ep(p = 7, d = 100, t = 500),
                    ),
                ),
            ),
        )
        val merged = HistoryMerge.merge(a, b)
        val item = merged.entries.single()
        assertEquals(setOf("1"), item.episodes.keys)
        assertEquals("1", item.episodeKey)
        assertEquals(9L, item.positionMs)
    }

    @Test
    fun clearDropsOldEntriesButKeepsLaterRewatch() {
        val cleared = HistorySnapshot(clearedAt = 1000L)
        val other = HistorySnapshot(
            entries = listOf(
                entry(key = "p:1", at = 500, epKey = "1", eps = mapOf("1" to ep(p = 1, d = 2, t = 500))),
                entry(key = "p:2", at = 1500, epKey = "1", eps = mapOf("1" to ep(p = 3, d = 4, t = 1500))),
            ),
        )
        val merged = HistoryMerge.merge(cleared, other)
        assertEquals(listOf("p:2"), merged.entries.map { it.key })
        assertEquals(1000L, merged.clearedAt)
    }

    @Test
    fun capsAtHundredNewest() {
        val a = HistorySnapshot(entries = (1..120).map { entry("p:$it", at = it.toLong() * 10) })
        val merged = HistoryMerge.merge(a, HistorySnapshot())
        assertEquals(100, merged.entries.size)
        assertEquals("p:120", merged.entries.first().key)
        assertEquals("p:21", merged.entries.last().key)
    }

    @Test
    fun mergeIsCommutativeIdempotentAndJsonRoundTrips() {
        val a = HistorySnapshot(
            entries = listOf(
                entry(
                    key = "p:1", at = 300, epKey = "2",
                    eps = mapOf(
                        "1" to ep(p = 10, d = 100, t = 100, name = "第1集", sources = listOf(EpisodeSource("40", "https://a/1.m3u8"))),
                        "2" to ep(p = 20, d = 100, t = 300, name = "第2集", video = "https://a/2.m3u8"),
                    ),
                    lastPlayer = "media3",
                    videoUrl = "https://a/2.m3u8",
                ),
                entry(key = "p:3", at = 200, epKey = "1", eps = mapOf("1" to ep(p = 5, d = 10, t = 200))),
            ),
            deleted = mapOf(HistoryMerge.tombstoneKey("p:9", "1") to 123L),
            clearedAt = 50L,
        )
        val b = HistorySnapshot(
            entries = listOf(
                entry(
                    key = "p:1", at = 250, epKey = "1",
                    eps = mapOf(
                        "1" to ep(p = 15, d = 100, t = 250, name = "第1集", sources = listOf(EpisodeSource("41", "https://b/1.m3u8"))),
                        "3" to ep(p = 0, d = 0, t = 0, name = "第3集"),
                    ),
                ),
                entry(key = "p:4", at = 400, epKey = "0", eps = mapOf("0" to ep(p = 1, d = 2, t = 400))),
            ),
            deleted = mapOf("p:8" to 77L),
            clearedAt = 20L,
        )
        val ab = HistoryMerge.merge(a, b)
        val ba = HistoryMerge.merge(b, a)
        assertEquals(ab, ba)
        assertEquals(ab, HistoryMerge.merge(ab, a))
        assertEquals(ab, HistoryMerge.merge(ab, b))
        assertEquals(ab, HistoryMerge.merge(ab, ab))

        val json = HistoryJson.snapshotToJson(ab)
        val parsed = HistoryJson.parseSnapshot(json)
        assertEquals(ab.clearedAt, parsed.clearedAt)
        assertEquals(ab.deleted, parsed.deleted)
        assertEquals(ab.entries.map { it.key }, parsed.entries.map { it.key })
        assertEquals(ab.entries.first(), parsed.entries.first())
        // 本地 entries JSON 与快照条目 JSON 同构
        val raw = HistoryJson.entriesToJsonString(ab.entries)
        assertEquals(ab.entries, HistoryJson.parseEntries(raw))
    }

    @Test
    fun zeroEpisodeKeyIsNormalizedOnParse() {
        val raw = """
            [{"key":"p:1","title":"剧","url":"https://www.1cbh.cc/p/1/0/0","at":100,
              "episode":"第01集","episodeKey":"0","position":50,"duration":100,
              "episodes":{"0":{"p":50,"d":100,"t":100,"name":"第01集"},
                          "111":{"p":0,"d":0,"t":0,"name":"第01集"},
                          "222":{"p":0,"d":0,"t":0,"name":"第02集"}}}]
        """.trimIndent()
        val entry = HistoryJson.parseEntries(raw).single()
        assertEquals("111", entry.episodeKey)
        assertEquals(setOf("111", "222"), entry.episodes.keys)
        assertEquals(50L, entry.episodes.getValue("111").positionMs)
    }
}

package org.caojun.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLastFrameStoreTest {

    private val sample = LastPlaybackSnapshot(
        historyKey = "series:100",
        episodeKey = "1001",
        episodeName = "第1集",
        title = "示例剧",
        positionMs = 123_456L,
        durationMs = 2_700_000L,
        averageLuminance = 0.42,
        capturedAt = 1_700_000_000_000L,
        imageWidth = 1920,
        imageHeight = 1080,
    )

    @Test
    fun snapshotRoundTripsThroughJson() {
        val decoded = PlayerLastFrameStore.decodeSnapshot(
            PlayerLastFrameStore.encodeSnapshot(sample)
        )
        assertEquals(sample, decoded)
    }

    @Test
    fun missingOptionalFieldsFallBackToDefaults() {
        val decoded = PlayerLastFrameStore.decodeSnapshot(
            """{"historyKey":"p:1","episodeKey":"0","title":"电影","positionMs":10}"""
        )
        assertEquals("p:1", decoded?.historyKey)
        assertEquals("", decoded?.episodeName)
        assertEquals(0L, decoded?.durationMs)
        assertEquals(0.0, decoded?.averageLuminance ?: -1.0, 0.0)
        assertEquals(0, decoded?.imageWidth)
        assertEquals(0, decoded?.imageHeight)
    }

    @Test
    fun invalidJsonReturnsNull() {
        assertNull(PlayerLastFrameStore.decodeSnapshot("not json"))
    }

    @Test
    fun orientationMismatchDetectsLandscapeImageOnPortraitScreen() {
        assertTrue(PlayerLastFrameStore.isOrientationMismatch(1920, 1080, 1080, 2400))
        assertFalse(PlayerLastFrameStore.isOrientationMismatch(1080, 1920, 1080, 2400))
        assertFalse(PlayerLastFrameStore.isOrientationMismatch(1920, 1080, 2400, 1080))
        assertFalse(PlayerLastFrameStore.isOrientationMismatch(0, 1080, 1080, 2400))
    }
}

package org.caojun.kuaishoucheckin.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CountdownTest {

    @Test
    fun prefersTotalCountdownOverSkipTimer() {
        assertEquals(
            15,
            CountdownParser.extractTexts(listOf("剩余 15 秒", "跳过 3s"))
        )
    }

    @Test
    fun parsesColonFormat() {
        assertEquals(15, CountdownParser.extractTexts(listOf("广告 00:15")))
        assertEquals(65, CountdownParser.extractTexts(listOf("01:05")))
    }

    @Test
    fun highCueWinsOverBareVideoDuration() {
        assertEquals(
            20,
            CountdownParser.extractTexts(listOf("00:07", "倒计时 20s"))
        )
    }

    @Test
    fun ignoresCoinNumbers() {
        assertNull(CountdownParser.extractTexts(listOf("看视频得100金币", "最高1000金币")))
    }

    @Test
    fun trackerDetectsStallAndResetsOnChange() {
        val tracker = CountdownTracker()

        assertEquals(0L, tracker.observe(10, 0L))
        assertEquals(3_000L, tracker.observe(10, 3_000L))
        assertEquals(6_000L, tracker.observe(10, 6_000L))
        assertEquals(0L, tracker.observe(9, 6_500L))
        assertEquals(2_000L, tracker.observe(9, 8_500L))

        tracker.markAction(9_000L)
        assertEquals(500L, tracker.observe(9, 9_500L))
    }
}

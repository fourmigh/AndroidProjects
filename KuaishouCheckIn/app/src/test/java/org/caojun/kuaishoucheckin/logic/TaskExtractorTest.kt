package org.caojun.kuaishoucheckin.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskExtractorTest {

    private fun el(
        text: String,
        centerX: Int,
        centerY: Int,
        width: Int = 180,
        height: Int = 48
    ): ScreenElement = ScreenElement(
        text = text,
        bounds = Bounds(
            centerX - width / 2,
            centerY - height / 2,
            centerX + width / 2,
            centerY + height / 2
        )
    )

    private fun extract(elements: List<ScreenElement>): List<TaskCard> =
        TaskExtractor.extract(elements, 1080, 2400, 1f)

    @Test
    fun extractsSameRowCardsByNearestTitle() {
        val cards = extract(
            listOf(
                el("连续打卡白拿好礼", 400, 150, 500, 60),
                el("看视频得金币", 300, 500, 320, 44),
                el("去完成", 940, 500, 140, 70),
                el("看广告得金币", 300, 700, 320, 44),
                el("去完成", 940, 700, 140, 70),
                el("支付0.1元领好礼", 300, 900, 340, 44),
                el("去完成", 940, 900, 140, 70)
            )
        )

        assertEquals(3, cards.size)
        assertEquals(TaskMode.VIDEO, cards[0].mode)
        assertEquals(TaskDecision.ELIGIBLE, cards[0].decision)
        assertEquals(TaskMode.AD, cards[1].mode)
        assertEquals(TaskDecision.ELIGIBLE, cards[1].decision)
        assertEquals(TaskDecision.SKIP_PAID, cards[2].decision)
    }

    @Test
    fun stackedTitleSkipsRewardOnlyLine() {
        val cards = extract(
            listOf(
                el("观看视频", 300, 400, 220, 44),
                el("最高得1000金币", 300, 450, 300, 36),
                el("去完成", 940, 520, 140, 70)
            )
        )

        assertEquals(1, cards.size)
        assertEquals(TaskMode.VIDEO, cards[0].mode)
        assertEquals("观看视频", cards[0].primaryTitle)
    }

    @Test
    fun completedCardTitleDoesNotLeakIntoNextCard() {
        val cards = extract(
            listOf(
                el("看视频得金币", 300, 300, 300, 44),
                el("已完成", 940, 300, 140, 64),
                el("逛一逛", 300, 600, 320, 44),
                el("去完成", 940, 600, 140, 70)
            )
        )

        assertEquals(1, cards.size)
        assertEquals(TaskDecision.SKIP_NOT_TARGET, cards[0].decision)
        assertFalse(cards[0].context.any { it.contains("看视频") })
    }

    @Test
    fun previousActionableCardDoesNotLeakIntoNextCard() {
        val cards = extract(
            listOf(
                el("逛一逛", 300, 300, 200, 44),
                el("去完成", 940, 300, 140, 70),
                el("支付0.1元", 300, 500, 220, 44),
                el("去完成", 940, 500, 140, 70)
            )
        )

        assertEquals(2, cards.size)
        assertEquals(TaskDecision.SKIP_NOT_TARGET, cards[0].decision)
        assertEquals(TaskDecision.SKIP_PAID, cards[1].decision)
        assertFalse(cards[1].context.any { it.contains("逛一逛") })
    }

    @Test
    fun leftoverPreviousTitleDoesNotTurnCurrentTaskIntoVideo() {
        val cards = extract(
            listOf(
                el("看视频得金币", 300, 300, 300, 44),
                el("最高得1000金币", 300, 340, 300, 36),
                el("逛一逛", 300, 450, 220, 44),
                el("去完成", 940, 520, 140, 70)
            )
        )

        assertEquals(1, cards.size)
        assertEquals("逛一逛", cards[0].primaryTitle)
        assertEquals(TaskDecision.SKIP_NOT_TARGET, cards[0].decision)
        assertFalse(cards[0].eligible)
    }

    @Test
    fun duplicateButtonFromOcrIsCollapsed() {
        val cards = extract(
            listOf(
                el("看视频得金币", 300, 500, 300, 44),
                el("去完成", 940, 500, 140, 70),
                el("去完成", 946, 505, 140, 52)
            )
        )

        assertEquals(1, cards.size)
    }

    @Test
    fun buttonWithoutTitleIsUnknownAndNotEligible() {
        val cards = extract(
            listOf(
                el("连续打卡白拿好礼", 400, 150, 500, 60),
                el("今日任务", 200, 220, 200, 40),
                el("去完成", 940, 500, 140, 70)
            )
        )

        assertEquals(1, cards.size)
        assertEquals(TaskDecision.SKIP_UNKNOWN, cards[0].decision)
        assertTrue(cards[0].context.isEmpty())
    }
}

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
    fun recognizesAllFourTasksFromRealTaskPageLayout() {
        val cards = extract(
            listOf(
                el("今日打卡任务0/4", 400, 888, 300, 44),
                el("观看精彩视频", 441, 1016, 300, 44),
                el("這去观看", 1052, 1054, 100, 56),
                el("看35分钟完成打卡", 460, 1094, 300, 40),
                el("每白签到", 390, 1207, 220, 44),
                el("去签到", 1052, 1241, 100, 56),
                el("点击签到按钮", 418, 1287, 280, 40),
                el("观看广告（0/10", 481, 1396, 300, 44),
                el("去观看", 1052, 1434, 100, 56),
                el("观看10个广告完成打卡", 499, 1478, 320, 40),
                el("观看热门内容（0/5", 516, 1592, 320, 44),
                el("去观看", 1052, 1627, 100, 56),
                el("指定时间可完成任务", 474, 1669, 320, 40)
            )
        )

        assertEquals(4, cards.size)
        assertEquals(listOf(TaskMode.VIDEO, TaskMode.SIGN_IN, TaskMode.AD, TaskMode.VIDEO), cards.map { it.mode })
        assertEquals(listOf(true, true, true, true), cards.map { it.eligible })
        assertEquals(listOf(null, null, 10, 5), cards.map { it.targetCount })
        assertEquals(listOf(null, null, 0, 0), cards.map { it.progressCurrent })
        assertEquals("去观看", cards[0].action)
        assertEquals("去签到", cards[1].action)
        assertEquals("去观看", cards[2].action)
        assertEquals("去观看", cards[3].action)
    }

    @Test
    fun hotContentTitleWinsOverSubtitleWithSameRightEdge() {
        val cards = TaskExtractor.extract(
            listOf(
                ScreenElement("观看热门内容（2/5）", Bounds(286, 971, 893, 1046)),
                ScreenElement("指定时间可完成任务", Bounds(286, 1056, 893, 1121)),
                ScreenElement("去观看", Bounds(926, 984, 1170, 1105), clickable = true),
                ScreenElement("快速通", Bounds(1014, 955, 1170, 1040))
            ),
            screenWidth = 1216,
            screenHeight = 2688,
            density = 3.25f
        )

        assertEquals(1, cards.size)
        assertEquals(TaskMode.VIDEO, cards[0].mode)
        assertEquals(TaskDecision.ELIGIBLE, cards[0].decision)
        assertEquals("观看热门内容（2/5", cards[0].primaryTitle)
        assertEquals("去观看", cards[0].action)
        assertEquals(5, cards[0].targetCount)
        assertEquals(2, cards[0].progressCurrent)
    }

    @Test
    fun keyIsStableWhenProgressCounterChanges() {
        fun extractAd(title: String): TaskCard = extract(
            listOf(
                el(title, 481, 1207, 300, 44),
                el("去观看", 1052, 1241, 100, 56),
                el("观看10个广告完成打卡", 499, 1285, 320, 40)
            )
        ).single()

        val first = extractAd("观看广告（0/10")
        val second = extractAd("观看广告（1/10")
        val completed = extractAd("观看广告（10/10")

        assertEquals(first.key, second.key)
        assertEquals(second.key, completed.key)
        assertEquals(TaskMode.AD, second.mode)
        assertTrue(second.eligible)
        assertEquals(10, first.targetCount)
        assertEquals(10, completed.targetCount)
        assertEquals(0, first.progressCurrent)
        assertEquals(1, second.progressCurrent)
        assertEquals(10, completed.progressCurrent)
    }

    @Test
    fun targetCountCanComeFromQuantityWords() {
        val card = extract(
            listOf(
                el("观看10个广告完成任务", 300, 400, 300, 44),
                el("去观看", 940, 520, 140, 70)
            )
        ).single()

        assertEquals(TaskMode.AD, card.mode)
        assertEquals(10, card.targetCount)
        assertEquals(null, card.progressCurrent)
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

package org.caojun.kuaishoucheckin.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControlsTest {

    private fun el(text: String, y: Int = 500): ScreenElement =
        ScreenElement(text, Bounds(50, y - 20, 350, y + 20))

    @Test
    fun picksExplicitFreeOptionAndIgnoresPaidOne() {
        val chosen = Controls.findFreeWatchOption(
            listOf(
                el("支付0.1元立得", 500),
                el("看视频免费领", 600)
            )
        )
        assertEquals("看视频免费领", chosen?.text)
    }

    @Test
    fun refusesWhenOnlyPaidOptionContainsWatchWords() {
        assertNull(Controls.findFreeWatchOption(listOf(el("支付0.1元看视频领好礼"))))
        assertNull(Controls.findFreeWatchOption(listOf(el("开通会员免费看视频"))))
    }

    @Test
    fun optionConfirmIgnoresPaidLinkAndBackgroundButtons() {
        val chosen = Controls.findOptionConfirm(
            listOf(
                el("去观看", 1434),
                el("2.跳过今日任务快速通查看快速通详细规则", 1955),
                el("支付0.06元+4200金币", 2056),
                el("去看视频", 2411),
                el("支付后不可退款", 2595)
            ),
            screenHeight = 2688
        )
        assertEquals("去看视频", chosen?.text)
        assertEquals(2411, chosen?.bounds?.centerY)

        assertNull(
            Controls.findOptionConfirm(
                listOf(el("去观看", 1500), el("去观看", 1627)),
                screenHeight = 2400
            )
        )
    }

    @Test
    fun optionConfirmToleratesOneCharacterOcrError() {
        val chosen = Controls.findOptionConfirm(
            listOf(
                el("支付0.06元+4200金币", 2056),
                el("去着视频", 2411),
                el("支付后不可退款", 2595)
            ),
            screenHeight = 2688
        )
        assertEquals("去着视频", chosen?.text)
    }

    @Test
    fun expandsOnlyWhenTaskListIsCollapsed() {
        val expand = el("展开更多任务 ↓", 1700)
        val collapse = el("收起更多任务 ↑", 2050)

        assertEquals("展开更多任务 ↓", Controls.findExpandTasks(listOf(expand))?.text)
        assertNull(Controls.findExpandTasks(listOf(collapse)))
        assertNull(Controls.findExpandTasks(listOf(collapse, expand)))
    }

    @Test
    fun detectsRewardSuccessBannerOnAdEndPage() {
        val elements = listOf(
            el("已成功领取奖励 ×", 300).copy(bounds = Bounds(50, 160, 540, 230)),
            el("支付宝", 1300)
        )
        assertEquals(true, Controls.hasRewardSuccessBanner(elements, 2688))
        assertEquals(false, Controls.hasRewardSuccessBanner(listOf(el("已成功领取奖励 ×", 1500)), 2688))
    }

    @Test
    fun detectsBannerMergedWithAdTitleAndUsesSafeClosePosition() {
        val merged = el("已成功领取奖励×同城门窗维修专业可靠价格透明广告", 195).copy(
            bounds = Bounds(50, 160, 1150, 230)
        )
        assertEquals(true, Controls.hasRewardSuccessBanner(listOf(merged), 2688))

        val point = Controls.findClosePoint(listOf(merged), screenWidth = 1216, screenHeight = 2688)
        assertEquals((1216 * 0.405f).toInt() to 195, point)
    }

    @Test
    fun findsRewardedAdCloseOnSuccessBanner() {
        val merged = Controls.findClosePoint(
            listOf(
                el("已成功领取奖励 ×", 300).copy(
                    bounds = Bounds(50, 160, 540, 230)
                ),
                el("了解详情", 1900)
            ),
            screenWidth = 1216,
            screenHeight = 2688
        )
        assertEquals(true, merged != null)
        assertEquals(540 - (70 * 0.45f).toInt(), merged?.first)
        assertEquals(195, merged?.second)

        val explicit = Controls.findClosePoint(
            listOf(el("×", 80)),
            screenWidth = 1216,
            screenHeight = 2688
        )
        assertEquals(200 to 80, explicit)

        assertNull(
            Controls.findClosePoint(
                listOf(el("了解详情", 1900), el("立即下载", 1700)),
                screenWidth = 1216,
                screenHeight = 2688
            )
        )
    }

    @Test
    fun findsRewardButtonByPriority() {
        val chosen = Controls.find(
            listOf(el("取消"), el("领取"), el("领取奖励")),
            Controls.REWARD
        )
        assertEquals("领取奖励", chosen?.text)
    }

    @Test
    fun hotContentOptionSheetUsesBottomConfirmNotBackgroundTaskButton() {
        val chosen = Controls.findOptionConfirm(
            listOf(
                el("观看热门内容（1/5）", 1010),
                el("去观看", 1045),
                el("可任选一方式完成任务", 1420),
                el("跳过今日任务快速通", 1950),
                el("支付0.39元+100金币", 2055),
                el("去完成", 2411)
            ),
            screenHeight = 2688
        )
        assertEquals("去完成", chosen?.text)
        assertEquals(2411, chosen?.bounds?.centerY)
    }

    @Test
    fun recognizesRewardedAdPageAndDoesNotTreatTaskOptionSheetAsAd() {
        val adElements = listOf(
            el("20s后可领取奖励 ×", 180),
            el("广告", 205),
            el("立即下载", 2560),
            el("了解详情", 2500)
        )
        assertEquals(true, Controls.looksLikeRewardedAdPage(adElements, 2688))

        val optionSheet = listOf(
            el("可任选一方式完成任务", 1420),
            el("跳过今日任务快速通", 1950),
            el("支付0.39元+100金币", 2055),
            el("去完成", 2411)
        )
        assertEquals(false, Controls.looksLikeRewardedAdPage(optionSheet, 2688))
        assertEquals(true, Controls.hasFreeChoiceDialog(optionSheet))
    }

    @Test
    fun onlyAllowsFreeOptionClickInsideExplicitChoiceDialog() {
        val adWithFreeText = listOf(
            el("广告", 200),
            el("免费领取", 1200),
            el("了解详情", 2500)
        )
        assertEquals(false, Controls.hasFreeChoiceDialog(adWithFreeText))

        val choice = listOf(
            el("支付0.1元立得", 1200),
            el("看视频免费领", 1300)
        )
        assertEquals(true, Controls.hasFreeChoiceDialog(choice))
    }
}

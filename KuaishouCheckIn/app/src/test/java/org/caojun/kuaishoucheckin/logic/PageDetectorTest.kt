package org.caojun.kuaishoucheckin.logic

import org.junit.Assert.assertEquals
import org.junit.Test

class PageDetectorTest {

    private fun el(text: String, y: Int = 500): ScreenElement =
        ScreenElement(text, Bounds(50, y - 20, 350, y + 20))

    @Test
    fun taskListNeedsAnchorAndAction() {
        val kind = PageDetector.detect(
            listOf(
                el("连续打卡白拿好礼", 150),
                el("看视频得金币", 420),
                el("去完成", 500)
            )
        )
        assertEquals(PageKind.TASK_LIST, kind)
    }

    @Test
    fun bottomListWithSingleCardNeedsExpectingFlag() {
        val elements = listOf(
            el("看视频得金币", 700),
            el("去完成", 780)
        )
        assertEquals(PageKind.UNKNOWN, PageDetector.detect(elements))
        assertEquals(PageKind.TASK_LIST, PageDetector.detect(elements, expectingList = true))
    }

    @Test
    fun adPageWithCountdownAndCtaIsNotTaskList() {
        val kind = PageDetector.detect(
            listOf(
                el("广告", 100),
                el("00:15", 160),
                el("去看看", 500)
            )
        )
        assertEquals(PageKind.UNKNOWN, kind)
    }

    @Test
    fun taskListWithBannerCountdownStillDetected() {
        val kind = PageDetector.detect(
            listOf(
                el("连续打卡白拿好礼", 150),
                el("观看15秒得奖励", 250),
                el("去完成", 500),
                el("去完成", 700)
            )
        )
        assertEquals(PageKind.TASK_LIST, kind)
    }

    @Test
    fun taskCenterWithActivityEntryIsNotTaskList() {
        val kind = PageDetector.detect(
            listOf(
                el("任务中心", 150),
                el("金币商城 规则", 200),
                el("日常任务", 900),
                el("连续打卡 白拿好礼", 1100),
                el("新玩法 打卡中 还差255天拿奖，继续加油", 1180),
                el("去打卡", 1150),
                el("看广告得金币", 1350),
                el("领福利", 1400)
            ),
            expectingList = true
        )
        assertEquals(PageKind.TASK_CENTER, kind)
    }

    @Test
    fun completedTaskCenterWithoutActivityRowStillDetectedWhenReturning() {
        val elements = listOf(
            el("任务中心", 150),
            el("金币商城 规则", 200),
            el("我的金币", 320),
            el("日常任务", 900),
            el("看广告得金币", 1350),
            el("领福利", 1400)
        )
        assertEquals(PageKind.UNKNOWN, PageDetector.detect(elements))
        assertEquals(PageKind.TASK_CENTER, PageDetector.detect(elements, expectingList = true))
    }

    @Test
    fun optionSheetOverDimmedTaskListWinsOverTaskList() {
        val kind = PageDetector.detect(
            listOf(
                el("连续打卡白拿好礼", 150),
                el("今日打卡任务 1/4", 300),
                el("观看精彩视频", 420),
                el("去观看", 450),
                el("今日视频任务", 900),
                el("可任选一方式完成任务", 1000),
                el("观看视频35分钟完成任务", 1150),
                el("跳过今日任务 快速通", 1350),
                el("支付0.12元+4100金币", 1420),
                el("去看视频", 1650)
            ),
            expectingList = true
        )
        assertEquals(PageKind.OPTION_SHEET, kind)
    }

    @Test
    fun liveRoomDetectedFromLiveCues() {
        val kind = PageDetector.detect(
            listOf(
                el("说点什么...", 1900),
                el("直播中", 180),
                el("关注", 1500),
                el("礼物", 1600)
            )
        )
        assertEquals(PageKind.LIVE_ROOM, kind)
    }

    @Test
    fun liveExitDialogDetected() {
        val kind = PageDetector.detect(
            listOf(
                el("确定离开直播间吗？"),
                el("继续观看"),
                el("离开")
            )
        )
        assertEquals(PageKind.LIVE_EXIT_DIALOG, kind)
    }

    @Test
    fun liveExitDialogDetectedFromStrongButtonAlone() {
        val kind = PageDetector.detect(
            listOf(
                el("继续观看"),
                el("狠心离开")
            )
        )
        assertEquals(PageKind.LIVE_EXIT_DIALOG, kind)
    }

    @Test
    fun abandonDialogDetected() {
        val kind = PageDetector.detect(
            listOf(
                el("放弃奖励"),
                el("继续观看"),
                el("放弃")
            )
        )
        assertEquals(PageKind.ABANDON_DIALOG, kind)
    }

    @Test
    fun payDialogDetectedWhenNotTaskList() {
        val kind = PageDetector.detect(
            listOf(
                el("确认支付"),
                el("取消"),
                el("请输入支付密码")
            )
        )
        assertEquals(PageKind.PAY_DIALOG, kind)
    }

    @Test
    fun authDialogDetected() {
        val kind = PageDetector.detect(
            listOf(
                el("请输入验证码"),
                el("获取验证码")
            )
        )
        assertEquals(PageKind.AUTH_DIALOG, kind)
    }

    @Test
    fun dialogOverlayOnTaskListWins() {
        val kind = PageDetector.detect(
            listOf(
                el("连续打卡白拿好礼", 150),
                el("去完成", 500),
                el("放弃奖励"),
                el("继续观看")
            )
        )
        assertEquals(PageKind.ABANDON_DIALOG, kind)
    }
}

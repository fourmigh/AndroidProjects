package org.caojun.kuaishoucheckin.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskClassifierTest {

    @Test
    fun videoTaskIsEligible() {
        val result = TaskClassifier.classify(listOf("观看视频得100金币"))
        assertEquals(TaskDecision.ELIGIBLE, result.decision)
        assertEquals(TaskMode.VIDEO, result.mode)
    }

    @Test
    fun adTaskIsEligible() {
        val result = TaskClassifier.classify(listOf("看广告得奖励"))
        assertEquals(TaskDecision.ELIGIBLE, result.decision)
        assertEquals(TaskMode.AD, result.mode)
    }

    @Test
    fun adAndVideoInSameLinePrefersAd() {
        val result = TaskClassifier.classify(listOf("看广告视频领金币"))
        assertEquals(TaskDecision.ELIGIBLE, result.decision)
        assertEquals(TaskMode.AD, result.mode)
    }

    @Test
    fun paidLineBlocksNearbyVideoTitle() {
        val result = TaskClassifier.classify(listOf("支付0.1元领好礼", "观看视频得金币"))
        assertEquals(TaskDecision.SKIP_PAID, result.decision)
        assertNull(result.mode)
    }

    @Test
    fun membershipAndFreeAdTrapArePaid() {
        assertEquals(
            TaskDecision.SKIP_PAID,
            TaskClassifier.classify(listOf("看视频领会员")).decision
        )
        assertEquals(
            TaskDecision.SKIP_PAID,
            TaskClassifier.classify(listOf("开通免广告特权", "看视频")).decision
        )
    }

    @Test
    fun downloadTaskIsUnsafe() {
        val result = TaskClassifier.classify(listOf("看广告下载应用得奖励"))
        assertEquals(TaskDecision.SKIP_UNSAFE, result.decision)
    }

    @Test
    fun browsingTaskIsNotTarget() {
        val result = TaskClassifier.classify(listOf("浏览商品得金币"))
        assertEquals(TaskDecision.SKIP_NOT_TARGET, result.decision)
        assertNull(result.mode)
    }

    @Test
    fun signInTaskIsEligible() {
        val result = TaskClassifier.classify(listOf("每白签到", "点击签到按钮"))
        assertEquals(TaskDecision.ELIGIBLE, result.decision)
        assertEquals(TaskMode.SIGN_IN, result.mode)
    }

    @Test
    fun paidMakeupSignInIsBlocked() {
        val result = TaskClassifier.classify(listOf("补签卡", "每日签到"))
        assertEquals(TaskDecision.SKIP_PAID, result.decision)
    }

    @Test
    fun hotContentTaskIsTreatedAsVideoLike() {
        val result = TaskClassifier.classify(listOf("观看热门内容（0/5", "指定时间可完成任务"))
        assertEquals(TaskDecision.ELIGIBLE, result.decision)
        assertEquals(TaskMode.VIDEO, result.mode)
    }

    @Test
    fun onlyNearestTitleIsUsedForWhitelist() {
        // 第二行可能是上一张已完成卡片的残留标题，不能把当前的“逛一逛”误判成看视频。
        val result = TaskClassifier.classify(listOf("逛一逛", "看视频得金币"))
        assertEquals(TaskDecision.SKIP_NOT_TARGET, result.decision)
        assertNull(result.mode)
    }

    @Test
    fun paidWordsInAnyNearbyLineStillBlock() {
        val result = TaskClassifier.classify(listOf("看视频得金币", "需支付0.1元"))
        assertEquals(TaskDecision.SKIP_PAID, result.decision)
    }

    @Test
    fun emptyContextIsUnknown() {
        val result = TaskClassifier.classify(emptyList())
        assertEquals(TaskDecision.SKIP_UNKNOWN, result.decision)
    }
}

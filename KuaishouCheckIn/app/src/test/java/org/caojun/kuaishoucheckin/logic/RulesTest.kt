package org.caojun.kuaishoucheckin.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {

    @Test
    fun rewardOnlyLinesAreRecognized() {
        assertTrue(Rules.isRewardOnly("最高得1000金币"))
        assertTrue(Rules.isRewardOnly("+100金币"))
        assertTrue(Rules.isRewardOnly("金币 +100"))
        assertTrue(Rules.isRewardOnly("第3天"))
    }

    @Test
    fun taskTitlesContainingRewardWordsAreNotRewardOnly() {
        assertFalse(Rules.isRewardOnly("逛一逛得金币"))
        assertFalse(Rules.isRewardOnly("看视频得金币"))
        assertFalse(Rules.isRewardOnly("支付0.1元领好礼"))
        assertFalse(Rules.isRewardOnly("看广告下载应用得奖励"))
    }

    @Test
    fun actionLabelToleratesOcrPrefixNoise() {
        assertEquals("去观看", Rules.actionLabelOf("這去观看"))
        assertEquals("去观看", Rules.actionLabelOf("点击去观看"))
        assertEquals("去签到", Rules.actionLabelOf("去签到"))
        assertEquals(null, Rules.actionLabelOf("观看精彩视频"))
    }

    @Test
    fun contextNoiseRecognizesChromeAndButtons() {
        assertTrue(Rules.isContextNoise("去完成"))
        assertTrue(Rules.isContextNoise("已完成"))
        assertTrue(Rules.isContextNoise("连续打卡白拿好礼"))
        assertTrue(Rules.isContextNoise("今日任务"))
        assertTrue(Rules.isContextNoise("首页"))
        assertFalse(Rules.isContextNoise("看视频得金币"))
    }
}

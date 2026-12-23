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
    fun findsRewardButtonByPriority() {
        val chosen = Controls.find(
            listOf(el("取消"), el("领取"), el("领取奖励")),
            Controls.REWARD
        )
        assertEquals("领取奖励", chosen?.text)
    }
}

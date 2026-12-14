package org.caojun.yitang

import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.ui.formatDistance
import org.caojun.yitang.ui.formatDuration
import org.caojun.yitang.ui.planTagLabel
import org.caojun.yitang.ui.transfersLabel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * UI 格式化函数。纯函数，不依赖 Android 运行时，可直接单测。
 */
class RouteVisualsTest {

    @Test
    fun `时长格式`() {
        assertEquals("—", formatDuration(0))
        assertEquals("—", formatDuration(-1))
        assertEquals("不足 1 分钟", formatDuration(30))
        assertEquals("1 分钟", formatDuration(60))
        // 向上取整：61 秒算 2 分钟
        assertEquals("2 分钟", formatDuration(61))
        assertEquals("50 分钟", formatDuration(2948))
        assertEquals("1 小时", formatDuration(3600))
        assertEquals("1 小时 1 分", formatDuration(3660))
        assertEquals("2 小时 3 分", formatDuration(7380))
    }

    @Test
    fun `距离格式`() {
        assertEquals("0 米", formatDistance(0))
        assertEquals("500 米", formatDistance(500))
        assertEquals("999 米", formatDistance(999))
        assertEquals("1.0 公里", formatDistance(1000))
        assertEquals("1.2 公里", formatDistance(1234))
        assertEquals("19.3 公里", formatDistance(19320))
    }

    @Test
    fun `标签文案`() {
        assertEquals("推荐", planTagLabel(PlanTag.RECOMMENDED))
        assertEquals("直达", planTagLabel(PlanTag.DIRECT))
        assertEquals("含打车", planTagLabel(PlanTag.HAS_TAXI))
        assertEquals("最快", planTagLabel(PlanTag.FASTEST))
        assertEquals("少走路", planTagLabel(PlanTag.LEAST_WALK))
        assertEquals("少换乘", planTagLabel(PlanTag.FEWEST_TRANSFER))
        assertEquals("最省", planTagLabel(PlanTag.CHEAPEST))
    }

    @Test
    fun `换乘文案`() {
        assertEquals("直达", transfersLabel(0))
        assertEquals("换乘 1 次", transfersLabel(1))
        assertEquals("换乘 2 次", transfersLabel(2))
    }
}

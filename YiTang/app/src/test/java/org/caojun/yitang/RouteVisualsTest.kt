package org.caojun.yitang

import org.caojun.yitang.ui.formatFare
import org.caojun.yitang.ui.formatHhmm
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 纯数值格式化。文字类格式化已迁到 strings.xml，由 UI 渲染，不在这里测。
 */
class RouteVisualsTest {

    @Test
    fun `HHMM 转时刻`() {
        assertEquals("05:37", formatHhmm("0537"))
        assertEquals("23:00", formatHhmm("2300"))
        assertEquals("", formatHhmm(""))
        assertEquals("abc", formatHhmm("abc"))
    }

    @Test
    fun `票价去掉多余小数`() {
        assertEquals("21", formatFare(21.0))
        assertEquals("7.5", formatFare(7.5))
        assertEquals("0", formatFare(0.0))
    }
}

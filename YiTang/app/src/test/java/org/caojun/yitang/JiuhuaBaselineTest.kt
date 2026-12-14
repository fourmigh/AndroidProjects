package org.caojun.yitang

import org.caojun.yitang.data.TransitParser
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Scorer
import org.caojun.yitang.domain.TransitLeg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 真实响应回归：大地保险大厦 → 久华佳苑。
 *
 * 这条线路里高德会返回一个「14 号线 + 打车」的 0 换乘方案，
 * 必须能被识别成 transfers=0，否则 planner 不会把它当直达基线处理。
 */
class JiuhuaBaselineTest {

    private fun routes(): List<Route> =
        when (val r = TransitParser.parse(fixture("transit_jiuhua_taxi.json"))) {
            is AmapResult.Ok -> r.value
            is AmapResult.Err -> throw AssertionError("解析失败：${r.info}")
        }

    @Test
    fun `解析出5个方案`() {
        assertEquals(5, routes().size)
    }

    @Test
    fun `14号线加打车被算成0换乘`() {
        val taxiRoute = routes().firstOrNull { r ->
            r.legs.any { it.kind == LegKind.TAXI }
        }
        assertTrue("应有含打车段的方案", taxiRoute != null)
        val route = taxiRoute!!
        assertEquals("含打车也应是 0 换乘（打车不算换乘）", 0, route.transfers)
        assertTrue(
            "应含 14 号线",
            route.legs.filterIsInstance<TransitLeg>()
                .any { it.lineName.contains("14号线") },
        )
    }

    @Test
    fun `打印各方案的去重键`() {
        routes().forEachIndexed { i, r ->
            val kinds = r.legs.joinToString("+") { it.kind.name }
            val lines = r.legs.filterIsInstance<TransitLeg>()
                .joinToString("/") { it.lineName.substringBefore("(") }
            println("[$i] transfers=${r.transfers} dur=${r.durationS} fare=${r.fareYuan} " +
                "legs=$kinds lines=$lines")
            println("     key=${Scorer.dedupeKey(r)}")
        }
    }
}

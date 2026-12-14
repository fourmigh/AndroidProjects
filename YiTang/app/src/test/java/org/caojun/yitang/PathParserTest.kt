package org.caojun.yitang

import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.data.PathParser
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.PathLeg
import org.caojun.yitang.domain.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 骑行 / 步行解析。
 *
 * 重点回归实测发现的两处差异：
 * 1. 骑行 duration 在 path 顶层，cost 是空的（照文档取 cost.duration 会拿到 null）
 * 2. 骑行 steps[].polyline 是裸字符串，步行是对象
 */
class PathParserTest {

    private fun parse(name: String, kind: LegKind): List<Route> =
        when (val r = PathParser.parse(fixture(name), kind)) {
            is AmapResult.Ok -> r.value
            is AmapResult.Err -> throw AssertionError("解析失败：${r.info}")
        }

    @Test
    fun `骑行 duration 取自 path 顶层而非 cost`() {
        val routes = parse("bicycling.json", LegKind.RIDE)
        assertEquals(3, routes.size)

        val first = routes.first()
        // 实测 path.duration=1628，path.cost 是空的
        assertEquals(1628, first.durationS)
        assertEquals(3264, first.distanceM)
        assertTrue("时长不应为 0（否则取错了 cost.duration）", first.durationS > 0)
        assertEquals(LegKind.RIDE, first.legs.single().kind)
    }

    @Test
    fun `骑行 step 含转向指令与裸字符串 polyline`() {
        val first = parse("bicycling.json", LegKind.RIDE).first()
        val leg = first.legs.filterIsInstance<PathLeg>().single()

        assertEquals(14, leg.steps.size)
        val step = leg.steps.first()
        assertEquals("向南骑行88米右转", step.instruction)
        assertEquals("右转", step.action)
        assertEquals(88, step.distanceM)
        assertEquals(44, step.durationS) // step.cost.duration
        assertTrue("骑行 polyline 应是裸字符串解析出的点", step.polyline.isNotEmpty())
        assertEquals(8, step.polyline.size)
        assertTrue(leg.polyline.isNotEmpty())
        // 顶层 polyline 由各 step 拼接
        assertTrue(leg.polyline.size >= step.polyline.size)
    }

    @Test
    fun `三个骑行方案时长互不相同`() {
        val durations = parse("bicycling.json", LegKind.RIDE).map { it.durationS }.toSet()
        assertTrue("应有多个不同方案", durations.size > 1)
    }

    @Test
    fun `步行 duration 取自 cost 且 polyline 是对象`() {
        val routes = parse("walking.json", LegKind.WALK)
        assertEquals(1, routes.size)

        val first = routes.first()
        // 实测 walking: path.cost.duration 存在
        assertEquals(397, first.durationS)
        assertEquals(496, first.distanceM)
        assertEquals(LegKind.WALK, first.legs.single().kind)

        val leg = first.legs.filterIsInstance<PathLeg>().single()
        assertTrue(leg.steps.isNotEmpty())
        assertTrue("步行 polyline 应从对象里解析出点", leg.polyline.isNotEmpty())
        assertTrue(leg.steps.all { it.polyline.isNotEmpty() })
    }

    @Test
    fun `步行 step 距离来自 distance 字段`() {
        val leg = parse("walking.json", LegKind.WALK).first()
            .legs.filterIsInstance<PathLeg>().single()
        assertTrue(leg.steps.all { it.distanceM > 0 })
        val sum = leg.steps.sumOf { it.distanceM }
        assertTrue("step 距离之和应接近总距离：$sum vs ${leg.distanceM}",
            kotlin.math.abs(sum - leg.distanceM) <= 50)
    }

    @Test
    fun `非法 kind 被拒绝`() {
        val ex = runCatching {
            PathParser.parse(fixture("walking.json"), LegKind.TRANSIT)
        }.exceptionOrNull()
        assertTrue(ex is IllegalArgumentException)
    }

    @Test
    fun `错误与畸形响应返回 Err`() {
        assertTrue(PathParser.parse("""{"status":"0","info":"DAILY_QUERY_OVER_LIMIT"}""", LegKind.RIDE)
            .let { it is AmapResult.Err && it.kind == AmapErrorKind.QUOTA })
        assertTrue(PathParser.parse("garbage", LegKind.RIDE) is AmapResult.Err)
        assertTrue(PathParser.parse("""{"status":"1","route":{"paths":[]}}""", LegKind.RIDE)
            .let { it is AmapResult.Ok && it.value.isEmpty() })
    }
}

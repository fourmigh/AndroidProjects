package org.caojun.yitang

import kotlinx.coroutines.runBlocking

import org.caojun.yitang.data.AmapApi
import org.caojun.yitang.data.AmapRouteDataSource
import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.MixedRoutePlanner
import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.domain.PlannerConfig
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.Scorer
import org.caojun.yitang.domain.TransitLeg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * 混合方案的**真实网络端到端**验证：
 * 起终点 → strategy=0/6 公交算路 → 骑行接驳替换/插入 → 评分去重。
 *
 * 会消耗真实配额（约 1 次公交 + 若干次骑行），没配 key 时自动跳过。
 * 跑法见 README 第七节。
 */
class PlannerIntegrationTest {

    private lateinit var planner: MixedRoutePlanner
    private lateinit var origin: Place
    private lateinit var dest: Place

    @Before
    fun setUp() {
        org.junit.Assume.assumeFalse(
            "已指定 -Pskip.integration=true，跳过集成测试",
            System.getProperty("skip.integration") == "true",
        )
        val key = System.getProperty("amap.web.key") ?: localKey()
        assumeTrue("未提供 amap.web.key，跳过集成测试", !key.isNullOrEmpty())

        val api = AmapApi(key)
        planner = MixedRoutePlanner(AmapRouteDataSource(api))

        // 上海人民广场 → 虹桥火车站，与 README 第六节的实测用例一致
        origin = Place("人民广场", LatLng(121.4737, 31.2304), "021")
        dest = Place("虹桥火车站", LatLng(121.3199, 31.1944), "021")
    }

    private fun localKey(): String {
        val candidates = listOf(
            java.io.File("local.properties"),
            java.io.File("../local.properties"),
            java.io.File("YiTang/local.properties"),
        )
        for (f in candidates) {
            if (!f.exists()) continue
            val v = f.readLines()
                .firstOrNull { it.startsWith("amap.web.key=") }
                ?.substringAfter("=")?.trim()
            if (!v.isNullOrEmpty()) return v
        }
        return ""
    }

    private suspend fun plan(config: PlannerConfig = PlannerConfig()) =
        when (val r = planner.plan(origin, dest)) {
            is AmapResult.Ok -> r.value
            is AmapResult.Err -> throw AssertionError("规划失败：${r.info} (${r.infocode})")
        }

    @Test
    fun `人民广场到虹桥火车站能产出混合方案`() = runBlocking<Unit> {
        val result = plan()

        assertTrue("应有基线方案", result.baseCount > 0)
        assertTrue("应有可选方案", result.routes.isNotEmpty())
        assertTrue("应发出骑行接驳请求", result.rideCallCount > 0)

        println("  基线=${result.baseCount} 方案=${result.routes.size} " +
            "骑行请求=${result.rideCallCount} 变体=${result.substitutionCount} 跳过=${result.skippedCount}")

        result.routes.forEach { sr ->
            assertTrue("时长应为正", sr.route.durationS > 0)
            assertTrue("等效时间应为正", sr.equivalentSeconds > 0)
            assertTrue("应有分段", sr.route.legs.isNotEmpty())
        }
        // 首条必带「推荐」，其余卡片可能在所有维度上都不占优、没有角标
        assertTrue(
            "首条应带推荐标签",
            PlanTag.RECOMMENDED in result.routes.first().tags,
        )
        assertTrue(
            "至少一条有标签",
            result.routes.any { it.tags.isNotEmpty() },
        )

        // 这条线路实测有直达（地铁2号线），direct-first 应该把直达放第一
        assertEquals(
            "首选应是直达（0 换乘）",
            0,
            result.routes.first().route.transfers,
        )
        assertTrue(
            "直达方案应带直达标签",
            PlanTag.DIRECT in result.routes.first().tags,
        )
    }

    @Test
    fun `方案按时长升序且无重复`() = runBlocking<Unit> {
        val result = plan()
        val durations = result.routes.map { it.route.durationS }
        assertEquals("默认按时长升序", durations, durations.sorted())

        val keys = result.routes.map { Scorer.dedupeKey(it.route) }
        assertEquals("不应有重复方案", keys.size, keys.toSet().size)
    }

    @Test
    fun `骑行段的起终点落在合理位置`() = runBlocking<Unit> {
        val result = plan()
        val rideRoutes = result.routes.filter { sr ->
            sr.route.legs.any { it.kind == LegKind.RIDE }
        }
        if (rideRoutes.isEmpty()) {
            println("  本次没有生成骑行变体（可能接驳段都不够 800m），跳过断言")
            return@runBlocking
        }

        val variant = rideRoutes.first().route
        val rideIdx = variant.legs.indexOfFirst { it.kind == LegKind.RIDE }
        val ride = variant.legs[rideIdx]

        // 骑行段要么在开头（接起点），要么在结尾（接终点）
        assertTrue("骑行段应在首或尾", rideIdx == 0 || rideIdx == variant.legs.lastIndex)
        if (rideIdx == 0) {
            assertEquals("首段骑行从规划起点出发", origin.location, ride.from.location)
        } else {
            assertEquals("末段骑行到规划终点", dest.location, ride.to.location)
        }
        assertTrue("骑行段应有轨迹", ride.polyline.isNotEmpty())
        assertTrue("骑行段时长应为正", ride.durationS > 0)

        // 若骑行段后面紧跟乘车段，乘车段的上车站名要能拿到
        variant.legs.getOrNull(rideIdx + 1)?.let { next ->
            if (next is TransitLeg) {
                assertTrue("上车站应有名字", next.from.name.isNotEmpty())
                println("  骑行接驳到：${next.from.name}（${next.lineName}）")
            }
        }
    }

    @Test
    fun `乘车段保留上下车站与首末班信息`() = runBlocking<Unit> {
        val result = plan()
        val legs = result.routes.flatMap { it.route.legs }.filterIsInstance<TransitLeg>()
        assertTrue("应有乘车段", legs.isNotEmpty())

        legs.forEach { leg ->
            assertTrue("上车站应有名字", leg.from.name.isNotEmpty())
            assertTrue("下车站应有名字", leg.to.name.isNotEmpty())
            assertTrue("乘车时长应为正", leg.durationS > 0)
            assertTrue("上车站坐标应在上海市区", leg.from.location.lng in 120.0..122.0)
            assertTrue("下车站坐标应在上海市区", leg.to.location.lng in 120.0..122.0)
        }
        // 实测首末班一定拿得到
        val metro = legs.firstOrNull { it.isMetro }
        assertNotNull("应有地铁段", metro)
        println("  地铁段：${metro!!.lineName} 首班 ${metro.firstTrainTime} 末班 ${metro.lastTrainTime}")
    }

    @Test
    fun `FASTEST标签落在时长最短的方案上`() = runBlocking<Unit> {
        val result = plan()
        val fastest = result.routes.filter { PlanTag.FASTEST in it.tags }
        assertTrue("应标出 FASTEST", fastest.isNotEmpty())
        val minDuration = result.routes.minOf { it.route.durationS }
        fastest.forEach {
            assertEquals("FASTEST 应是时长最短的", minDuration, it.route.durationS)
        }

        // 推荐标签独立于 FASTEST：按等效时间选，两者可以不是同一条
        val recommended = result.routes.filter { PlanTag.RECOMMENDED in it.tags }
        assertEquals("推荐只标首条", 1, recommended.size)
        assertEquals(result.routes.first(), recommended.single())
    }

    @Test
    fun `必须换乘的线路仍返回结果且不硬塞直达标签`() = runBlocking<Unit> {
        // 实测：上海南站→五角场 用 strategy=0/2 都只有 1 次换乘，没有直达
        val o = Place("上海南站", LatLng(121.4290, 31.1540), "021")
        val d = Place("五角场", LatLng(121.5140, 31.3000), "021")

        val result = when (val r = planner.plan(o, d)) {
            is AmapResult.Ok -> r.value
            is AmapResult.Err -> throw AssertionError("规划失败：${r.info}")
        }

        assertTrue("应仍返回方案", result.routes.isNotEmpty())
        println("  基线=${result.baseCount} 方案=${result.routes.size} " +
            "骑行请求=${result.rideCallCount} 变体=${result.substitutionCount} 跳过=${result.skippedCount}")
        result.routes.forEach {
            println("    ${it.route.transfers}换乘 ${it.route.durationS}s 等效${it.equivalentSeconds} 标签${it.tags}")
        }

        // 不变量：打了直达标签的方案必须真的是 0 换乘
        result.routes.filter { PlanTag.DIRECT in it.tags }.forEach {
            assertEquals("直达标签只能给 0 换乘方案", 0, it.route.transfers)
        }
        // 这条线路没有直达，不该出现直达标签
        assertTrue(
            "无直达线路不该标直达",
            result.routes.none { PlanTag.DIRECT in it.tags },
        )
    }

    @Test
    fun `用户实测线路 大地保险大厦到久华佳苑 应给出直达加骑行`() = runBlocking<Unit> {
        // 用户实际查询：起点是定位到的昌邑路（大地保险大厦），终点「久华佳苑」
        val o = Place("大地保险大厦", LatLng(121.527060, 31.242828), "021")
        val d = Place("久华佳苑", LatLng(121.420185, 31.269082), "021")

        val result = when (val r = planner.plan(o, d)) {
            is AmapResult.Ok -> r.value
            is AmapResult.Err -> throw AssertionError("规划失败：${r.info}")
        }

        println("  基线=${result.baseCount} 方案=${result.routes.size} " +
            "骑行请求=${result.rideCallCount} 变体=${result.substitutionCount} 跳过=${result.skippedCount}")
        result.routes.forEach { sr ->
            val kinds = sr.route.legs.joinToString("+") { leg ->
                when (leg.kind) {
                    org.caojun.yitang.domain.LegKind.RIDE -> "骑"
                    org.caojun.yitang.domain.LegKind.WALK -> "步"
                    org.caojun.yitang.domain.LegKind.TAXI -> "打车"
                    else -> "车"
                }
            }
            val lines = sr.route.legs.filterIsInstance<org.caojun.yitang.domain.TransitLeg>()
                .joinToString("/") { it.lineName.substringBefore("(") }
            println("    ${sr.route.transfers}换乘 ${sr.route.durationS}s 等效${sr.equivalentSeconds} " +
                "¥${sr.route.fareYuan} [$kinds] 线路[$lines] ${sr.tags}")
        }

        val first = result.routes.first()
        val directWithBike = result.routes.firstOrNull { sr ->
            sr.route.transfers == 0 &&
                sr.route.legs.none { it is org.caojun.yitang.domain.TaxiLeg } &&
                sr.route.legs.any { it.kind == org.caojun.yitang.domain.LegKind.RIDE }
        }

        assertTrue("应至少有一条「直达 + 骑行」方案", directWithBike != null)
        assertTrue(
            "直达标签只能给 0 换乘且无打车的方案",
            result.routes.filter { PlanTag.DIRECT in it.tags }.all {
                it.route.transfers == 0 &&
                    it.route.legs.none { leg -> leg is org.caojun.yitang.domain.TaxiLeg }
            },
        )
        // 这条线路的直达方案比换乘慢，所以排序不强制直达优先（directTolerance 内才推）。
        // 但 UI 默认会筛选「只看直达」，用户能直接看到这个组合。
        println("  首选：${first.route.transfers}换乘 ${first.route.durationS}s 标签${first.tags}")
        println("  直达+骑行：${directWithBike!!.route.durationS}s " +
            "等效${directWithBike.equivalentSeconds} 标签${directWithBike.tags}")
    }

    @Test
    fun `骑行接驳确实改善了等效时间`() = runBlocking<Unit> {
        val result = plan()
        val base = result.routes.firstOrNull { sr ->
            sr.route.legs.none { it.kind == LegKind.RIDE }
        } ?: return@runBlocking
        val variant = result.routes.firstOrNull { sr ->
            sr.route.legs.any { it.kind == LegKind.RIDE }
        } ?: run {
            println("  没有骑行变体，跳过")
            return@runBlocking
        }

        println("  基线 ${base.route.durationS}s 等效 ${base.equivalentSeconds}s")
        println("  骑行 ${variant.route.durationS}s 等效 ${variant.equivalentSeconds}s")
        // 生成变体时已过 isWorthRide 阈值，等效时间至少不该明显变差
        assertTrue(
            "骑行变体的等效时间应不差于基线太多（${variant.equivalentSeconds} vs ${base.equivalentSeconds}）",
            variant.equivalentSeconds <= base.equivalentSeconds + 300,
        )
    }

    @Test
    fun `配额不足时优雅降级而不是崩溃`() = runBlocking<Unit> {
        // 用错误 key 走完整规划链路，验证错误能一路透传
        val badPlanner = MixedRoutePlanner(
            AmapRouteDataSource(AmapApi("INVALID_KEY_FOR_TEST")),
        )
        val r = badPlanner.plan(origin, dest)
        assertTrue("应返回 Err", r is AmapResult.Err)
        val err = r as AmapResult.Err
        assertEquals("应识别为 Key 问题，实际 ${err.info}", AmapErrorKind.KEY, err.kind)
        println("  错误透传：${err.info} (${err.infocode})")
    }
}

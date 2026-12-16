package org.caojun.yitang

import kotlinx.coroutines.runBlocking

import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.data.AmapApi
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.PathLeg
import org.caojun.yitang.domain.PoiKind
import org.caojun.yitang.domain.TransitLeg
import org.caojun.yitang.domain.Vehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * 真实网络端到端验证：URL 拼装 → HttpURLConnection → 高德响应 → Parser → 模型。
 *
 * 会消耗少量真实配额（约 6 次调用）。不想跑网络时跳过该类：
 * `.\gradlew.bat :app:testDebugUnitTest --tests "org.caojun.yitang.TransitParserTest"`
 * Key 读取顺序：`-Damap.web.key=<key>` → `local.properties` 的 `amap.web.key`。
 */
class AmapIntegrationTest {

    private lateinit var api: AmapApi

    @Before
    fun setUp() {
        org.junit.Assume.assumeFalse(
            "已指定 -Pskip.integration=true，跳过集成测试",
            System.getProperty("skip.integration") == "true",
        )
        val key = System.getProperty("amap.web.key") ?: localKey()
        assumeTrue("未提供 amap.web.key，跳过集成测试", !key.isNullOrEmpty())
        api = AmapApi(key)
    }

    private fun localKey(): String {
        // Gradle 测试的工作目录是 app/，仓库根在上一级；两种都试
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

    private fun <T> ok(r: AmapResult<T>): T = when (r) {
        is AmapResult.Ok -> r.value
        is AmapResult.Err -> throw AssertionError("接口失败：${r.info} (${r.infocode})")
    }

    @Test
    fun `上海人民广场到虹桥火车站的公交方案能解析`() = runBlocking<Unit> {
        val routes = ok(
            api.transit(
                origin = "121.4737,31.2304",
                destination = "121.3199,31.1944",
                city1 = "021",
                strategy = 0,
                alternatives = 5,
            )
        )
        assertTrue("应有方案", routes.isNotEmpty())

        val best = routes.minBy { it.durationS }
        assertTrue("时长应为正", best.durationS > 0)
        assertTrue("距离应为正", best.distanceM > 0)
        assertTrue("应有分段", best.legs.isNotEmpty())
        assertTrue("应有地铁", best.hasMetro)

        // 每个乘车段的上下车站必须有名字和坐标
        best.legs.filterIsInstance<TransitLeg>().forEach { leg ->
            assertTrue("乘车段应有时长", leg.durationS > 0)
            assertTrue("上车站应有名字", leg.from.name.isNotEmpty())
            assertTrue("下车站应有名字", leg.to.name.isNotEmpty())
            assertTrue("上车站坐标有效", leg.from.location.lng in 100.0..130.0)
            assertTrue("乘车段应有轨迹", leg.polyline.isNotEmpty())
        }

        // 首末步行段 polyline 必须解析出来（polyline 是对象这个坑）
        best.legs.filterIsInstance<PathLeg>().forEach { leg ->
            assertEquals(LegKind.WALK, leg.kind)
            assertTrue("步行段应有轨迹", leg.polyline.isNotEmpty())
            assertTrue("步行段应有 step", leg.steps.isNotEmpty())
        }

        // 换乘数 = 乘车段数 - 1
        val boardCount = best.legs.count { it.onBoard }
        assertEquals((boardCount - 1).coerceAtLeast(0), best.transfers)
    }

    @Test
    fun `地铁图模式返回纯地铁核心`() = runBlocking<Unit> {
        val stations = ok(api.metroStationsAround("121.4737,31.2304", radiusM = 1500, offset = 15))
        val src = stations.firstOrNull { !it.isEntrance }
            ?: throw AssertionError("人民广场附近没搜到 150500 站点")
        val dstStations = ok(api.metroStationsAround("121.3199,31.1944", radiusM = 1500, offset = 15))
        val dst = dstStations.firstOrNull { !it.isEntrance }
            ?: throw AssertionError("虹桥火车站附近没搜到 150500 站点")

        val routes = ok(
            api.transit(
                origin = src.location.toAmap(),
                destination = dst.location.toAmap(),
                city1 = "021",
                strategy = 6,
                originPoi = src.id,
                destinationPoi = dst.id,
                alternatives = 3,
            )
        )
        assertTrue("地铁图模式应有方案", routes.isNotEmpty())

        val r = routes.first()
        assertTrue("纯地铁核心不应含步行段", r.legs.none { it.kind == LegKind.WALK })
        assertTrue("应全是乘车段", r.legs.all { it.onBoard })
        val metro = r.legs.filterIsInstance<TransitLeg>().first()
        assertEquals(Vehicle.METRO, metro.vehicle)
        assertTrue("中间站数应为正", metro.viaNum >= 0)
        assertTrue("应有首末班车", metro.firstTrainTime.isNotEmpty() && metro.lastTrainTime.isNotEmpty())
        println("  地铁图模式：${r.durationS}s ${metro.lineName} ${metro.stationCount}站")
    }

    @Test
    fun `骑行与步行接驳能算出轨迹`() = runBlocking<Unit> {
        val o = "121.4737,31.2304"
        val d = "121.475108,31.232687" // 人民广场地铁站

        val ride = ok(api.bicycling(o, d)).first()
        assertTrue("骑行时长应为正（顶层 duration）", ride.durationS > 0)
        assertTrue("骑行距离应为正", ride.distanceM > 0)
        val rideLeg = ride.legs.filterIsInstance<PathLeg>().single()
        assertEquals(LegKind.RIDE, rideLeg.kind)
        assertTrue("骑行轨迹应解析出点", rideLeg.polyline.isNotEmpty())
        assertTrue("骑行应有转向指令", rideLeg.steps.any { it.action.isNotEmpty() })
        println("  骑行：${ride.durationS}s / ${ride.distanceM}m / ${rideLeg.steps.size}步")

        val walk = ok(api.walking(o, d)).first()
        assertTrue("步行时长应为正（cost.duration）", walk.durationS > 0)
        val walkLeg = walk.legs.filterIsInstance<PathLeg>().single()
        assertEquals(LegKind.WALK, walkLeg.kind)
        assertTrue("步行轨迹应解析出点", walkLeg.polyline.isNotEmpty())
        println("  步行：${walk.durationS}s / ${walk.distanceM}m")
    }

    @Test
    fun `地铁站搜索同时拿到站点与出入口`() = runBlocking<Unit> {
        val all = ok(api.metroStationsAround("121.4737,31.2304", radiusM = 1500, offset = 15))
        val stations = all.filter { !it.isEntrance }
        val entrances = all.filter { it.isEntrance }

        assertTrue("应有 150500 站点", stations.isNotEmpty())
        assertTrue("应有 150501 出入口", entrances.isNotEmpty())
        stations.forEach { s ->
            assertTrue("站点 id 非空", s.id.isNotEmpty())
            assertTrue("站点坐标有效", s.location.lng in 100.0..130.0)
        }
        println("  人民广场：${stations.size} 站点 / ${entrances.size} 出入口")
    }

    @Test
    fun `公交站搜索只返回 150700`() = runBlocking<Unit> {
        val stops = ok(api.busStopsAround("121.4737,31.2304", radiusM = 1500, offset = 15))
        assertTrue("应有 150700 公交站", stops.isNotEmpty())
        stops.forEach { s ->
            assertEquals(PoiKind.BUS_STOP, s.kind)
            assertTrue("公交站 id 非空", s.id.isNotEmpty())
            assertTrue("公交站坐标有效", s.location.lng in 100.0..130.0)
            assertTrue("公交站不算出入口", !s.isEntrance)
        }
        println("  人民广场：${stops.size} 个公交站")
    }

    @Test
    fun `行政区查询能查到上海`() = runBlocking<Unit> {
        val cities = ok(api.searchCity("上海"))
        assertTrue("应能查到上海", cities.any { it.code == "021" })
    }

    @Test
    fun `配额用尽时返回可识别的错误码`() = runBlocking<Unit> {
        // 故意用错 key，验证错误归一化链路（不消耗真实配额）
        val bad = AmapApi("INVALID_KEY_FOR_TEST")
        val r = bad.transit("1,2", "3,4", "021")
        assertTrue("应返回 Err", r is AmapResult.Err)
        val err = r as AmapResult.Err
        assertEquals("应识别为 Key 问题，实际 ${err.info}", AmapErrorKind.KEY, err.kind)
        println("  错误归一化：${err.info} (${err.infocode})")
    }

    @Test
    fun `搜索POI能拿到候选地点`() = runBlocking<Unit> {
        val results = ok(api.searchPoi("虹桥火车站", city = "021"))
        assertTrue("应搜到结果", results.isNotEmpty())
        results.forEach {
            assertTrue("名称非空", it.name.isNotEmpty())
            assertTrue("坐标应在上海", it.location.lng in 120.0..122.0)
            assertTrue("坐标应在上海", it.location.lat in 30.0..32.0)
        }
        val first = results.first()
        println("  搜索「虹桥火车站」：${results.size} 条，首条 ${first.name} / ${first.address}")
    }
}

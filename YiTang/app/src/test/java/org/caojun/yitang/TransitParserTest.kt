package org.caojun.yitang

import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.data.TransitParser
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.PathLeg
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.TrainLeg
import org.caojun.yitang.domain.TransitLeg
import org.caojun.yitang.domain.Vehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 公交/地铁解析。fixture 全部来自上海真实响应（README 第六节）。
 *
 * 重点回归三处文档与实际不符的地方：
 * 1. 地铁在 segments[].bus.buslines[]，不在 railway
 * 2. walking.steps[].polyline 是对象
 * 3. 一个 segment 可能同时含 walking + bus，也可能是空 {}
 */
class TransitParserTest {

    private fun parse(name: String): List<Route> =
        when (val r = TransitParser.parse(fixture(name))) {
            is AmapResult.Ok -> r.value
            is AmapResult.Err -> throw AssertionError("解析失败：${r.info}")
        }

    // ---------- strategy=0：上海人民广场 → 虹桥火车站 ----------

    @Test
    fun `策略0 返回5个方案`() {
        assertEquals(5, parse("transit_strategy0_shanghai.json").size)
    }

    @Test
    fun `首方案总时长与票价与实测一致`() {
        val first = parse("transit_strategy0_shanghai.json").first()
        // API cost.duration = 2948（含等车）
        assertEquals(2948, first.durationS)
        assertEquals(7.0, first.fareYuan, 0.001)
        assertEquals(19320, first.distanceM)
        assertFalse(first.nightFlag)
    }

    @Test
    fun `首方案分段结构为 步行-地铁-步行`() {
        val first = parse("transit_strategy0_shanghai.json").first()
        assertEquals(listOf(LegKind.WALK, LegKind.TRANSIT, LegKind.WALK), first.legs.map { it.kind })
        assertEquals(3, first.legs.size)
        assertEquals(0, first.transfers) // 只有 1 个乘车段，不算换乘
        assertTrue(first.hasMetro)
    }

    @Test
    fun `地铁段靠 type 识别且拿到首末班车与中间站`() {
        val leg = parse("transit_strategy0_shanghai.json").first()
            .legs.filterIsInstance<TransitLeg>().first()

        assertEquals(Vehicle.METRO, leg.vehicle)
        assertTrue(leg.isMetro)
        assertEquals("地铁线路", leg.lineType)
        assertTrue(leg.lineName.startsWith("地铁2号线"))

        // 实测字段
        assertEquals(1950, leg.durationS)
        assertEquals(18320, leg.distanceM)
        assertEquals(9, leg.viaNum)
        assertEquals(9, leg.viaStops.size)
        assertEquals(10, leg.stationCount) // via_stops 9 个 + 下车站
        assertEquals("0537", leg.firstTrainTime)
        assertEquals("2330", leg.lastTrainTime)

        // 上下车名与坐标
        assertEquals("人民广场", leg.from.name)
        assertEquals("虹桥火车站", leg.to.name)
        assertEquals(121.472653, leg.from.location.lng, 1e-6)
        assertEquals(31.233158, leg.from.location.lat, 1e-6)

        // 骑行接驳要用的出入口
        assertNotNull(leg.boardingEntrance)
        assertEquals("3号口", leg.boardingEntrance!!.name)
        assertNotNull(leg.alightingExit)
        assertEquals("A出口", leg.alightingExit!!.name)
        assertEquals(121.319772, leg.alightingExit!!.location.lng, 1e-6)
    }

    @Test
    fun `步行段 polyline 是对象而非裸字符串`() {
        val walk = parse("transit_strategy0_shanghai.json").first()
            .legs.filterIsInstance<PathLeg>().first()

        assertEquals(LegKind.WALK, walk.kind)
        assertEquals(896, walk.distanceM)
        assertEquals(910, walk.durationS) // walking.cost.duration
        assertEquals(6, walk.steps.size)
        // polyline 必须解析出点，否则说明把对象当字符串读了
        assertTrue("步行 polyline 不应为空", walk.polyline.isNotEmpty())
        assertEquals("步行76米左转", walk.steps.first().instruction)
        assertEquals("左转", walk.steps.first().action)
        // 实测首步 polyline 有 6 个点；写死 5 会因为多一个点就挂
        assertEquals(6, walk.steps.first().polyline.size)
        // 起终点坐标来自 walking.origin / destination
        assertEquals(121.473892, walk.from.location.lng, 1e-6)
        assertEquals(121.472656, walk.to.location.lng, 1e-6)
    }

    @Test
    fun `多方案里出现换乘与BRT`() {
        val routes = parse("transit_strategy0_shanghai.json")
        // 实测 5 个方案里有 2 段乘车的（换乘 1 次）
        assertTrue("应存在换乘方案", routes.any { it.transfers == 1 })
        // types=[地铁线路, 快速公交系统]
        val vehicles = routes.flatMap { r -> r.legs.filterIsInstance<TransitLeg>() }
            .map { it.vehicle }.toSet()
        assertTrue(vehicles.contains(Vehicle.METRO))
        assertTrue(vehicles.contains(Vehicle.BRT))
    }

    @Test
    fun `换乘方案含两个乘车段`() {
        val transfer = parse("transit_strategy0_shanghai.json").first { it.transfers == 1 }
        val legs = transfer.legs.filterIsInstance<TransitLeg>()
        assertEquals(2, legs.size)
        // 实测：地铁8号线(1站) + 地铁10号线(12站)
        assertEquals(1, legs[0].viaNum)
        assertEquals(12, legs[1].viaNum)
        assertEquals(Vehicle.METRO, legs[0].vehicle)
        assertEquals(Vehicle.METRO, legs[1].vehicle)
    }

    // ---------- strategy=6：纯地铁核心 ----------

    @Test
    fun `地铁图模式只返回一个纯地铁段且无步行`() {
        val routes = parse("transit_strategy6_metro.json")
        assertEquals(1, routes.size)
        val r = routes.first()
        assertEquals(1, r.legs.size)
        assertEquals(1950, r.durationS)
        assertEquals(7.0, r.fareYuan, 0.001)
        assertTrue(r.legs.single() is TransitLeg)
        assertTrue(r.walkDistanceM == 0)
        assertTrue(r.hasMetro)
        // 纯地铁核心不含首末步行，这正是 strategy=6 解耦接驳的意义
        assertEquals(0, r.legs.count { it.kind == LegKind.WALK })
    }

    // ---------- strategy=5：普通公交 + 无轨电车 ----------

    @Test
    fun `不乘地铁策略拿到普通公交与无轨电车`() {
        val routes = parse("transit_strategy5_bus.json")
        assertTrue(routes.isNotEmpty())
        val legs = routes.flatMap { it.legs.filterIsInstance<TransitLeg>() }
        val types = legs.map { it.vehicle }.toSet()
        assertTrue("应有普通公交", types.contains(Vehicle.BUS))
        assertTrue("应有无轨电车", types.contains(Vehicle.TRAM))
        assertFalse("不该有地铁", types.contains(Vehicle.METRO))
        assertFalse(routes.first().hasMetro)
        // 无轨电车不能被 Vehicle.of 误判成地铁（「无轨」含「轨」字）
        val tram = legs.first { it.vehicle == Vehicle.TRAM }
        assertEquals("无轨电车", tram.lineType)
    }

    @Test
    fun `公交方案的换乘次数按乘车段数算`() {
        val routes = parse("transit_strategy5_bus.json")
        routes.forEach { r ->
            val expected = (r.legs.count { it.onBoard } - 1).coerceAtLeast(0)
            assertEquals(expected, r.transfers)
        }
        // 实测有 2 个乘车段的方案（18路 + 962路）
        assertTrue(routes.any { it.transfers == 1 })
    }

    // ---------- 跨城：railway 只给火车 ----------

    @Test
    fun `跨城方案中 railway 解析为火车而非地铁`() {
        val routes = parse("transit_intercity_railway.json")
        assertEquals(2, routes.size)

        val trains = routes.flatMap { it.legs.filterIsInstance<TrainLeg>() }
        assertEquals(2, trains.size)
        val z172 = trains.first { it.tripNo == "Z172" }
        assertEquals("Z字头的直达特快火车", z172.trainType)
        assertEquals(83891, z172.distanceM)
        assertEquals(2820, z172.durationS) // railway.time 是乘车时长
        assertEquals("1934", z172.departTime) // departure_stop.time 是 HHMM
        assertEquals("2021", z172.arriveTime)
        assertEquals("上海", z172.from.name)
        assertEquals("苏州", z172.to.name)
        assertTrue("应有席别票价", z172.spaces.isNotEmpty())
        assertTrue(z172.spaces.any { it.name.contains("硬座") })
        assertTrue(z172.spaces.all { it.priceYuan > 0 })

        val g7024 = trains.first { it.tripNo == "G7024" }
        assertEquals("G字头的高铁火车", g7024.trainType)

        // 火车段不算换乘口径外的乘车段 —— onBoard 为 true，要计入
        routes.forEach { r ->
            assertTrue("跨城应至少 2 个乘车段", r.legs.count { it.onBoard } >= 2)
        }
    }

    @Test
    fun `跨城方案里的地铁段仍走 bus 字段`() {
        val routes = parse("transit_intercity_railway.json")
        val metros = routes.flatMap { it.legs.filterIsInstance<TransitLeg>() }
            .filter { it.isMetro }
        assertTrue(metros.isNotEmpty())
        // 苏州轨道交通1号线
        assertTrue(metros.any { it.lineName.contains("轨道交通") || it.lineName.contains("地铁") })
    }

    @Test
    fun `跨城末段长步行被正确解析`() {
        val routes = parse("transit_intercity_railway.json")
        val longWalk = routes.flatMap { it.legs.filterIsInstance<PathLeg>() }
            .maxByOrNull { it.distanceM }!!
        assertEquals(1486, longWalk.distanceM)
        assertEquals(1278, longWalk.durationS)
        assertTrue(longWalk.polyline.isNotEmpty())
    }

    // ---------- 容错 ----------

    @Test
    fun `状态为0时返回错误码`() {
        val r = TransitParser.parse("""{"status":"0","info":"INVALID_USER_KEY","infocode":"10001"}""")
        assertTrue(r is AmapResult.Err)
        assertEquals("INVALID_USER_KEY", (r as AmapResult.Err).info)
        assertEquals(AmapErrorKind.KEY, (r as AmapResult.Err).kind)
    }

    @Test
    fun `畸形 body 不崩溃`() {
        assertTrue(TransitParser.parse("not json at all") is AmapResult.Err)
        assertTrue(TransitParser.parse("") is AmapResult.Err)
    }

    @Test
    fun `空 transits 返回空列表`() {
        val r = TransitParser.parse("""{"status":"1","info":"OK","route":{"transits":[]}}""")
        assertEquals(emptyList<Route>(), (r as AmapResult.Ok).value)
    }
}

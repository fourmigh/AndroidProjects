package org.caojun.yitang

import org.caojun.yitang.data.PlanCacheCodec
import org.caojun.yitang.domain.FareSpace
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.NamedLocation
import org.caojun.yitang.domain.NavStep
import org.caojun.yitang.domain.PathLeg
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.PlanCacheEntry
import org.caojun.yitang.domain.PlanResult
import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.ScoredRoute
import org.caojun.yitang.domain.Stop
import org.caojun.yitang.domain.TaxiLeg
import org.caojun.yitang.domain.TrainLeg
import org.caojun.yitang.domain.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 缓存 JSON 往返：覆盖所有 Leg 类型与核心字段，防止模型加字段漏存。 */
class PlanCacheCodecTest {

    private fun fullEntry(): PlanCacheEntry {
        val walk = PathLeg(
            kind = LegKind.WALK,
            from = Stop.of("", LatLng(121.4700, 31.2300)),
            to = Stop.of("上车站", LatLng(121.4750, 31.2310)),
            distanceM = 300,
            durationS = 240,
            polyline = listOf(LatLng(121.4700, 31.2300), LatLng(121.4750, 31.2310)),
            steps = listOf(
                NavStep(
                    instruction = "直行",
                    roadName = "南京西路",
                    distanceM = 300,
                    durationS = 240,
                    action = "直行",
                    walkType = 3,
                    polyline = listOf(LatLng(121.4700, 31.2300)),
                )
            ),
        )
        val transit = transitLeg(
            lineId = "M1",
            lineName = "地铁2号线",
        ).copy(
            viaStops = listOf(Stop("S1", "南京西路", LatLng(121.4600, 31.2300))),
            viaNum = 1,
            firstTrainTime = "0537",
            lastTrainTime = "2330",
            boardingEntrance = NamedLocation("3号口", LatLng(121.4750, 31.2310)),
            alightingExit = NamedLocation("A口", LatLng(121.3200, 31.1940)),
        )
        val train = TrainLeg(
            from = Stop.of("上海", LatLng(121.4550, 31.2490)),
            to = Stop.of("苏州", LatLng(120.6100, 31.3100)),
            distanceM = 84000,
            durationS = 2820,
            polyline = listOf(LatLng(121.4550, 31.2490), LatLng(120.6100, 31.3100)),
            tripNo = "G7024",
            trainType = "G字头的高铁火车",
            departTime = "1800",
            arriveTime = "1825",
            spaces = listOf(FareSpace("二等座", 41.0)),
        )
        val taxi = TaxiLeg(
            from = Stop.of("下车站", LatLng(121.3200, 31.1940)),
            to = Stop.of("终点", LatLng(121.3199, 31.1944)),
            distanceM = 3500,
            durationS = 600,
            polyline = listOf(LatLng(121.3200, 31.1940), LatLng(121.3199, 31.1944)),
            fareYuan = 21.0,
        )
        val ride = PathLeg(
            kind = LegKind.RIDE,
            from = Stop.of("起点", LatLng(121.4737, 31.2304)),
            to = Stop.of("中宁路4号口", LatLng(121.3199, 31.1944)),
            distanceM = 1500,
            durationS = 360,
            polyline = listOf(LatLng(121.4737, 31.2304), LatLng(121.3199, 31.1944)),
            steps = emptyList(),
        )
        val route = Route.from(
            legs = listOf(walk, transit, train, taxi, ride),
            durationS = 4320,
            distanceM = 95000,
            fareYuan = 6.0,
            nightFlag = true,
        )
        val rideOnly = Route.from(
            legs = listOf(ride),
            durationS = 360,
            distanceM = 1500,
            fareYuan = 0.0,
            nightFlag = false,
        )
        val result = PlanResult(
            routes = listOf(
                ScoredRoute(route, 4321.5, setOf(PlanTag.RECOMMENDED, PlanTag.DIRECT)),
                ScoredRoute(rideOnly, 120.0, emptySet()),
            ),
            baseCount = 3,
            rideCallCount = 4,
            substitutionCount = 5,
            skippedCount = 6,
        )
        return PlanCacheEntry(
            id = "entry-1",
            origin = Place("起点A", LatLng(121.4737, 31.2304), "021", "BV10024678"),
            destination = Place("终点B", LatLng(121.3199, 31.1944), "021"),
            settings = RideSettings(
                minWalkM = 600,
                maxRideM = 8000,
                rideSpeedKmh = 18,
                minWalkEnabled = false,
                maxRideEnabled = true,
                rideSpeedEnabled = false,
                stationEnumEnabled = false,
                transportMode = TransportMode.ALL,
            ),
            result = result,
            createdAtMs = 1_700_000_000_000L,
        )
    }

    @Test
    fun `完整缓存条目序列化后能还原`() {
        val entry = fullEntry()
        val json = PlanCacheCodec.encode(listOf(entry))
        assertEquals(listOf(entry), PlanCacheCodec.decode(json))
    }

    @Test
    fun `多条缓存一起保存`() {
        val a = fullEntry()
        val b = a.copy(id = "entry-2", createdAtMs = 1_700_000_100_000L)
        assertEquals(listOf(a, b), PlanCacheCodec.decode(PlanCacheCodec.encode(listOf(a, b))))
    }

    @Test
    fun `损坏的 JSON 返回空列表而不是崩溃`() {
        assertTrue(PlanCacheCodec.decode("not json").isEmpty())
        assertTrue(PlanCacheCodec.decode("""{"entries":"bad"}""").isEmpty())
        // 单条坏数据跳过，好数据保留
        val good = fullEntry()
        val raw = org.json.JSONObject(PlanCacheCodec.encode(listOf(good)))
        raw.getJSONArray("entries").put(org.json.JSONObject().put("id", "broken"))
        assertEquals(listOf(good), PlanCacheCodec.decode(raw.toString()))
    }
}

package org.caojun.yitang

import kotlinx.coroutines.runBlocking
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.CachingRouteDataSource
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.MixedRoutePlanner
import org.caojun.yitang.domain.PlannerConfig
import org.caojun.yitang.domain.RawPlanSnapshot
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.TransitLeg
import org.caojun.yitang.domain.TransportMode
import org.caojun.yitang.domain.Vehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 原始数据缓存重放：跨方案类型 / 改参数时只补缺失请求，已有响应零网络复用。
 */
class RawCacheReuseTest {

    private fun ok(result: AmapResult<org.caojun.yitang.domain.PlanResult>) =
        (result as AmapResult.Ok).value

    private fun newSnapshot() = RawPlanSnapshot(
        id = "raw-1",
        origin = SH_ORIGIN,
        destination = SH_DEST,
        createdAtMs = 1L,
    )

    @Test
    fun `都查的原始快照再查地铁和公交都零请求`() = runBlocking<Unit> {
        val metro = threeLegRoute(firstWalkM = 900, firstWalkS = 800, lineId = "M1")
        val bus = threeLegRoute(
            firstWalkM = 900, firstWalkS = 800, lineId = "B1", vehicle = Vehicle.BUS
        )
        val firstSource = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(metro), 5 to listOf(bus)),
            defaultRide = rideRoute(1500, 400),
        )
        val firstCache = CachingRouteDataSource(firstSource, newSnapshot())
        val first = ok(
            MixedRoutePlanner(firstCache, PlannerConfig(transportMode = TransportMode.ALL))
                .plan(SH_ORIGIN, SH_DEST)
        )
        assertTrue(first.routes.isNotEmpty())
        val snapshot = firstCache.toSnapshot()

        // 用快照重放单查地铁：不应再访问高德
        val metroSource = FakeRouteDataSource()
        val metroCache = CachingRouteDataSource(metroSource, snapshot)
        val metroResult = ok(
            MixedRoutePlanner(metroCache, PlannerConfig(transportMode = TransportMode.METRO))
                .plan(SH_ORIGIN, SH_DEST)
        )
        assertEquals(0, metroCache.networkCalls)
        assertTrue(metroSource.transitCalls.isEmpty())
        assertTrue(metroSource.rideCallKeys.isEmpty())
        assertEquals(0, metroSource.stationCalls)
        assertEquals(0, metroSource.busStopCalls)
        assertTrue("重放结果应有地铁方案", metroResult.routes.any { it.route.hasMetro })
        assertTrue("地铁模式不应出现纯公交", metroResult.routes.none { it.route.hasBus && !it.route.hasMetro })

        // 用快照重放单查公交：同样零请求
        val busSource = FakeRouteDataSource()
        val busCache = CachingRouteDataSource(busSource, snapshot)
        val busResult = ok(
            MixedRoutePlanner(busCache, PlannerConfig(transportMode = TransportMode.BUS))
                .plan(SH_ORIGIN, SH_DEST)
        )
        assertEquals(0, busCache.networkCalls)
        assertTrue(busSource.transitCalls.isEmpty())
        assertTrue(busSource.rideCallKeys.isEmpty())
        assertEquals(0, busSource.busStopCalls)
        assertTrue("重放结果应有纯公交方案", busResult.routes.any { it.route.hasBus && !it.route.hasMetro })
    }

    @Test
    fun `只查地铁后的快照再查都查只补公交请求`() = runBlocking<Unit> {
        val metro = threeLegRoute(firstWalkM = 900, firstWalkS = 800, lineId = "M1")
        val bus = threeLegRoute(
            firstWalkM = 900, firstWalkS = 800, lineId = "B1", vehicle = Vehicle.BUS
        )
        val firstSource = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(metro)),
            defaultRide = rideRoute(1500, 400),
        )
        val firstCache = CachingRouteDataSource(firstSource, newSnapshot())
        ok(
            MixedRoutePlanner(firstCache, PlannerConfig(transportMode = TransportMode.METRO))
                .plan(SH_ORIGIN, SH_DEST)
        )
        // 0/2 基线 + 一次纯地铁原站票价重算（strategy=2）
        assertEquals(listOf(0, 2, 2), firstSource.transitCalls)
        val snapshot = firstCache.toSnapshot()

        val secondSource = FakeRouteDataSource(
            byStrategy = mapOf(5 to listOf(bus)),
            defaultRide = rideRoute(1500, 400),
        )
        val secondCache = CachingRouteDataSource(secondSource, snapshot)
        val all = ok(
            MixedRoutePlanner(secondCache, PlannerConfig(transportMode = TransportMode.ALL))
                .plan(SH_ORIGIN, SH_DEST)
        )

        // 地铁侧的 0/2 命中原始缓存，只补公交 strategy=5；地铁站枚举也不会再请求
        assertEquals(listOf(5), secondSource.transitCalls)
        assertEquals(0, secondSource.stationCalls)
        assertTrue("应补查公交站周边", secondSource.busStopCalls > 0)
        assertTrue("应同时有地铁和公交方案", all.routes.any { it.route.hasMetro } &&
            all.routes.any { it.route.hasBus && !it.route.hasMetro })
    }

    @Test
    fun `改骑行速度时用快照本地重算且零请求`() = runBlocking<Unit> {
        val metro = threeLegRoute(firstWalkM = 900, firstWalkS = 800, lineId = "M1")
        val firstSource = FakeRouteDataSource(
            byStrategy = mapOf(0 to listOf(metro)),
            defaultRide = rideRoute(1500, 400),
        )
        val firstCache = CachingRouteDataSource(firstSource, newSnapshot())
        ok(
            MixedRoutePlanner(firstCache, PlannerConfig(transportMode = TransportMode.METRO, rideSpeedKmh = 15.0))
                .plan(SH_ORIGIN, SH_DEST)
        )
        val snapshot = firstCache.toSnapshot()

        val secondSource = FakeRouteDataSource()
        val secondCache = CachingRouteDataSource(secondSource, snapshot)
        val faster = ok(
            MixedRoutePlanner(secondCache, PlannerConfig(transportMode = TransportMode.METRO, rideSpeedKmh = 20.0))
                .plan(SH_ORIGIN, SH_DEST)
        )

        assertEquals(0, secondCache.networkCalls)
        assertTrue(secondSource.transitCalls.isEmpty())
        assertTrue(secondSource.rideCallKeys.isEmpty())
        // 1500m 在 20km/h 下为 270s（15km/h 时为 360s），说明骑行时长确实按新参数重算了
        assertEquals(
            270,
            MixedRoutePlanner.estimatedRideSeconds(1500, 400, PlannerConfig(rideSpeedKmh = 20.0)),
        )
        assertTrue(
            "应产出按新速度重算的骑行方案",
            faster.routes.any { sr ->
                sr.route.legs.any { it.kind == LegKind.RIDE && it.durationS == 270 }
            },
        )
    }

    @Test
    fun `都查快照重放单查地铁仍遵守原始方案最优3条`() = runBlocking<Unit> {
        fun transferLine(
            prefix: String,
            vehicle: Vehicle,
            id: String,
            firstS: Int,
            secondS: Int,
        ): Route = Route.from(
            legs = listOf(
                walkLeg(200, 160, SH_ORIGIN.location, LatLng(121.4700, 31.2300)),
                transitLeg(
                    lineId = "$prefix$id",
                    lineName = "${if (vehicle == Vehicle.METRO) "地铁" else "公交"}$id",
                    durationS = firstS,
                    from = LatLng(121.4700, 31.2300),
                    to = LatLng(121.3200, 31.1940),
                    entrance = null,
                    exit = null,
                    vehicle = vehicle,
                ),
                transitLeg(
                    lineId = "$prefix${id}B",
                    lineName = "${if (vehicle == Vehicle.METRO) "地铁" else "公交"}${id}B",
                    durationS = secondS,
                    from = LatLng(121.3200, 31.1940),
                    to = SH_DEST.location,
                    entrance = null,
                    exit = null,
                    vehicle = vehicle,
                ),
            ),
            durationS = 160 + firstS + secondS,
            distanceM = 10200,
            fareYuan = 5.0,
            nightFlag = false,
        )
        val metro = (1..5).map { i -> transferLine("M", Vehicle.METRO, "M$i", 1000 * i, 500) }
        val bus = (1..5).map { i -> transferLine("B", Vehicle.BUS, "B$i", 1000 * i, 500) }
        val firstSource = FakeRouteDataSource(
            byStrategy = mapOf(0 to metro, 5 to bus),
            defaultRide = null,
        )
        val firstCache = CachingRouteDataSource(firstSource, newSnapshot())
        ok(
            MixedRoutePlanner(firstCache, PlannerConfig(transportMode = TransportMode.ALL))
                .plan(SH_ORIGIN, SH_DEST)
        )
        val snapshot = firstCache.toSnapshot()

        val secondSource = FakeRouteDataSource()
        val secondCache = CachingRouteDataSource(secondSource, snapshot)
        val metroResult = ok(
            MixedRoutePlanner(secondCache, PlannerConfig(transportMode = TransportMode.METRO))
                .plan(SH_ORIGIN, SH_DEST)
        )
        assertEquals(0, secondCache.networkCalls)
        assertEquals(3, metroResult.routes.count { it.route.transfers > 0 })
        assertEquals(
            listOf("MM1", "MM2", "MM3"),
            metroResult.routes.filter { it.route.transfers > 0 }.map { sr ->
                sr.route.legs.filterIsInstance<TransitLeg>().first().lineId
            },
        )
    }
}

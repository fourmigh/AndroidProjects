package org.caojun.yitang.domain

import kotlinx.coroutines.test.runTest
import org.caojun.yitang.data.RawPlanCacheCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 原始数据缓存与请求包装器的跨平台用例（JVM / JS 各跑一遍）。
 */
class RawCacheTest {

    private val origin = Place("起点A", LatLng(121.4737, 31.2304), "021")
    private val dest = Place("终点B", LatLng(121.3199, 31.1944), "021")
    private val otherOrigin = Place("起点C", LatLng(121.5000, 31.2500), "021")
    private val otherDest = Place("终点D", LatLng(121.3500, 31.2100), "021")

    private fun snapshot(
        id: String = "s1",
        o: Place = origin,
        d: Place = dest,
    ) = RawPlanSnapshot(id = id, origin = o, destination = d, createdAtMs = 1000L)

    private fun route(distanceM: Int = 100): Route = Route.from(
        legs = emptyList(),
        durationS = 60,
        distanceM = distanceM,
        fareYuan = 0.0,
        nightFlag = false,
    )

    private class RecordingSource(
        var transitResult: AmapResult<List<Route>> = AmapResult.ok(emptyList()),
        var bicycleResult: AmapResult<List<Route>> = AmapResult.ok(emptyList()),
        var stationsResult: AmapResult<List<TransitStop>> = AmapResult.ok(emptyList()),
    ) : RouteDataSource {
        val transitKeys = mutableListOf<String>()
        var bicycleCalls = 0
        val stationRadii = mutableListOf<Int>()
        val stationKinds = mutableListOf<String>()

        override suspend fun transit(
            origin: Place,
            destination: Place,
            strategy: Int,
            alternatives: Int,
        ): AmapResult<List<Route>> {
            transitKeys += "$strategy/$alternatives"
            return transitResult
        }

        override suspend fun bicycling(
            origin: LatLng,
            destination: LatLng,
            alternatives: Int,
        ): AmapResult<List<Route>> {
            bicycleCalls++
            return bicycleResult
        }

        override suspend fun metroStationsAround(
            center: LatLng,
            radiusM: Int,
            offset: Int,
        ): AmapResult<List<TransitStop>> {
            stationRadii += radiusM
            stationKinds += "m"
            return stationsResult
        }

        override suspend fun busStopsAround(
            center: LatLng,
            radiusM: Int,
            offset: Int,
        ): AmapResult<List<TransitStop>> {
            stationRadii += radiusM
            stationKinds += "b"
            return stationsResult
        }
    }

    @Test
    fun rawCacheMatchesWithinRadiusAndRemovesMatching() {
        val cache = RawPlanCache(listOf(snapshot("a")))
        val nearO = origin.copy(location = LatLng(origin.location.lng, origin.location.lat + 0.0007))
        val nearD = dest.copy(location = LatLng(dest.location.lng, dest.location.lat + 0.0007))
        assertEquals("a", cache.find(nearO, nearD, radiusM = 100)?.id)
        assertNotNull(cache.find(origin, dest, radiusM = 0))

        val farO = origin.copy(location = LatLng(origin.location.lng, origin.location.lat + 0.0015))
        assertNull(cache.find(farO, dest, radiusM = 100))

        // put 半径内替换旧快照
        cache.put(snapshot("fresh", nearO, nearD), replaceRadiusM = 200)
        assertEquals(1, cache.all().size)
        assertEquals("fresh", cache.all().single().id)

        // 超出半径新增
        cache.put(snapshot("far", otherOrigin, otherDest), replaceRadiusM = 100)
        assertEquals(2, cache.all().size)

        // removeMatching 删除半径内所有快照
        assertEquals(1, cache.removeMatching(origin, dest, radiusM = 200))
        assertEquals(listOf("far"), cache.all().map { it.id })

        assertTrue(cache.removeById("far"))
        assertFalse(cache.removeById("missing"))
        assertTrue(cache.all().isEmpty())
    }

    @Test
    fun cachingSourceReusesSuccessfulResponsesAndDoesNotCacheErrors() = runTest {
        val delegate = RecordingSource(transitResult = AmapResult.ok(listOf(route(120))))
        val base = snapshot()
        val source = CachingRouteDataSource(delegate, base)

        val first = source.transit(origin, dest, strategy = 0, alternatives = 5)
        assertTrue(first is AmapResult.Ok)
        assertEquals(1, delegate.transitKeys.size)
        assertEquals(1, source.networkCalls)
        assertTrue(source.changed)

        // 相同请求命中缓存，不再访问 delegate
        val second = source.transit(origin, dest, strategy = 0, alternatives = 5)
        assertEquals(first, second)
        assertEquals(1, delegate.transitKeys.size)
        assertEquals(1, source.networkCalls)

        // 不同 strategy 走 delegate；失败响应不写入缓存
        delegate.transitResult = AmapResult.err("NETWORK_TIMEOUT", "")
        val failed1 = source.transit(origin, dest, strategy = 2, alternatives = 5)
        assertTrue(failed1 is AmapResult.Err)
        val failed2 = source.transit(origin, dest, strategy = 2, alternatives = 5)
        assertTrue(failed2 is AmapResult.Err)
        assertEquals(3, delegate.transitKeys.size)

        // 之后成功就能缓存
        delegate.transitResult = AmapResult.ok(listOf(route(80)))
        assertTrue(source.transit(origin, dest, strategy = 2, alternatives = 5) is AmapResult.Ok)
        assertTrue(source.transit(origin, dest, strategy = 2, alternatives = 5) is AmapResult.Ok)
        assertEquals(4, delegate.transitKeys.size)

        // 骑行响应同样缓存
        delegate.bicycleResult = AmapResult.ok(listOf(route(500)))
        val from = LatLng(121.47, 31.23)
        val to = LatLng(121.32, 31.19)
        assertTrue(source.bicycling(from, to, alternatives = 1) is AmapResult.Ok)
        assertTrue(source.bicycling(from, to, alternatives = 1) is AmapResult.Ok)
        assertEquals(1, delegate.bicycleCalls)

        val updated = source.toSnapshot()
        assertEquals(base.id, updated.id)
        assertEquals(2, updated.transit.size)
        assertEquals(1, updated.bicycle.size)
    }

    @Test
    fun poiCacheReusesLargerCachedRadiusAndRefetchesOnlyWhenLarger() = runTest {
        val stop = TransitStop("S1", "某地铁站", LatLng(121.48, 31.23), PoiKind.STATION)
        val delegate = RecordingSource(stationsResult = AmapResult.ok(listOf(stop)))
        val source = CachingRouteDataSource(delegate, snapshot())
        val center = LatLng(121.4737, 31.2304)

        // 先请求 5km
        assertTrue(source.metroStationsAround(center, radiusM = 5000, offset = 25) is AmapResult.Ok)
        assertEquals(listOf(5000), delegate.stationRadii)

        // 请求更小半径 1km：复用 5km 的结果，不再请求
        val smaller = source.metroStationsAround(center, radiusM = 1000, offset = 25)
        assertEquals(stop, (smaller as AmapResult.Ok).value.single())
        assertEquals(listOf(5000), delegate.stationRadii)

        // 请求更大半径 8km：重新请求并更新覆盖半径
        assertTrue(source.metroStationsAround(center, radiusM = 8000, offset = 25) is AmapResult.Ok)
        assertEquals(listOf(5000, 8000), delegate.stationRadii)

        // 再请求 6km：8km 已覆盖，命中缓存
        assertTrue(source.metroStationsAround(center, radiusM = 6000, offset = 25) is AmapResult.Ok)
        assertEquals(listOf(5000, 8000), delegate.stationRadii)

        // 公交站是独立缓存（kind 不同）
        assertTrue(source.busStopsAround(center, radiusM = 1000, offset = 25) is AmapResult.Ok)
        assertEquals(listOf(5000, 8000, 1000), delegate.stationRadii)
        assertEquals(listOf("m", "m", "b"), delegate.stationKinds)

        val updated = source.toSnapshot()
        assertEquals(2, updated.pois.size)
        assertEquals(8000, updated.pois.first { it.key.startsWith("p|m") }.radiusM)
    }

    @Test
    fun rawPlanCacheCodecRoundTripsSnapshots() {
        val from = LatLng(121.47, 31.23)
        val to = LatLng(121.32, 31.19)
        val pathLeg = PathLeg(
            kind = LegKind.RIDE,
            from = Stop.of("起点", from),
            to = Stop.of("终点", to),
            distanceM = 1200,
            durationS = 300,
            polyline = listOf(from, to),
            steps = emptyList(),
        )
        val route = Route.from(
            legs = listOf(pathLeg),
            durationS = 300,
            distanceM = 1200,
            fareYuan = 0.0,
            nightFlag = false,
        )
        val stations = listOf(
            TransitStop("S1", "某地铁站", LatLng(121.48, 31.23), PoiKind.STATION),
            TransitStop("E1", "某出入口", LatLng(121.4801, 31.2301), PoiKind.ENTRANCE, "S1"),
            TransitStop("B1", "某公交站", LatLng(121.49, 31.24), PoiKind.BUS_STOP),
        )
        val expected = listOf(
            RawPlanSnapshot(
                id = "s1",
                origin = origin.copy(poiId = "P1"),
                destination = dest,
                createdAtMs = 123456789L,
                transit = listOf(RawTransitEntry("t|k", listOf(route))),
                bicycle = listOf(RawBicycleEntry("b|k", listOf(route))),
                pois = listOf(RawPoiEntry("p|m|k", 5000, stations)),
            )
        )
        val encoded = RawPlanCacheCodec.encode(expected)
        val decoded = RawPlanCacheCodec.decode(encoded)
        assertEquals(expected, decoded)

        // 空列表往返
        assertEquals(emptyList(), RawPlanCacheCodec.decode(RawPlanCacheCodec.encode(emptyList())))
        // 坏 JSON 不抛异常，返回空
        assertEquals(emptyList(), RawPlanCacheCodec.decode("not json"))
        // 单条坏快照跳过，好的保留
        val inner = encoded
            .removePrefix("""{"version":1,"snapshots":[""")
            .removeSuffix("]}")
        val broken = """{"version":1,"snapshots":[{"id":"bad"},""" + inner + "]}"
        assertEquals(1, RawPlanCacheCodec.decode(broken).size)
    }
}

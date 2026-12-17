package org.caojun.yitang

import org.caojun.yitang.domain.CacheSettings
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.PlanCache
import org.caojun.yitang.domain.PlanCacheEntry
import org.caojun.yitang.domain.PlanResult
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.domain.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanCacheTest {

    private val origin = Place("起点A", LatLng(121.4737, 31.2304), "021")
    private val dest = Place("终点B", LatLng(121.3199, 31.1944), "021")
    private val otherOrigin = Place("起点C", LatLng(121.5000, 31.2500), "021")
    private val otherDest = Place("终点D", LatLng(121.3500, 31.2100), "021")

    private fun entry(
        id: String,
        o: Place = origin,
        d: Place = dest,
        settings: RideSettings = RideSettings.DEFAULT,
        createdAtMs: Long = 1000L,
    ) = PlanCacheEntry(
        id = id,
        origin = o,
        destination = d,
        settings = settings,
        result = PlanResult(emptyList(), 0, 0, 0, 0),
        createdAtMs = createdAtMs,
    )

    @Test
    fun `起终点都在半径内命中缓存`() {
        val cache = PlanCache(listOf(entry("a")))
        // 纬度 +0.0007 ≈ 78 米
        val nearOrigin = origin.copy(location = LatLng(origin.location.lng, origin.location.lat + 0.0007))
        val nearDest = dest.copy(location = LatLng(dest.location.lng, dest.location.lat + 0.0007))
        val hit = cache.find(nearOrigin, nearDest, RideSettings.DEFAULT, radiusM = 100)
        assertNotNull("两边都差约 78 米，应命中", hit)
        assertEquals("a", hit!!.id)
    }

    @Test
    fun `任一端超过半径不命中`() {
        val cache = PlanCache(listOf(entry("a")))
        // 纬度 +0.0015 ≈ 167 米，超过 100 米半径
        val farOrigin = origin.copy(location = LatLng(origin.location.lng, origin.location.lat + 0.0015))
        assertNull(cache.find(farOrigin, dest, RideSettings.DEFAULT, radiusM = 100))
        val farDest = dest.copy(location = LatLng(dest.location.lng, dest.location.lat + 0.0015))
        assertNull(cache.find(origin, farDest, RideSettings.DEFAULT, radiusM = 100))
    }

    @Test
    fun `骑行参数不同不命中`() {
        val cache = PlanCache(listOf(entry("a")))
        val otherSettings = RideSettings(transportMode = TransportMode.BUS)
        assertNull(cache.find(origin, dest, otherSettings, radiusM = 100))
        // 半径 0 时只有坐标完全相同才命中
        assertNotNull(cache.find(origin, dest, RideSettings.DEFAULT, radiusM = 0))
    }

    @Test
    fun `多条命中取起终点距离之和最小的一条`() {
        val nearO = origin.copy(location = LatLng(origin.location.lng, origin.location.lat + 0.0002))
        val nearD = dest.copy(location = LatLng(dest.location.lng, dest.location.lat + 0.0002))
        val farO = origin.copy(location = LatLng(origin.location.lng, origin.location.lat + 0.0010))
        val farD = dest.copy(location = LatLng(dest.location.lng, dest.location.lat + 0.0010))
        val cache = PlanCache(
            listOf(
                entry("far", o = farO, d = farD, createdAtMs = 2000L),
                entry("near", o = nearO, d = nearD, createdAtMs = 1000L),
            )
        )
        val hit = cache.find(origin, dest, RideSettings.DEFAULT, radiusM = 200)
        assertEquals("near", hit?.id)
    }

    @Test
    fun `按骑行参数分组并按时间倒序`() {
        val bus = RideSettings(transportMode = TransportMode.BUS)
        val cache = PlanCache(
            listOf(
                entry("old", createdAtMs = 1000L),
                entry("bus", o = otherOrigin, d = otherDest, settings = bus, createdAtMs = 1500L),
                entry("new", createdAtMs = 2000L),
            )
        )
        assertEquals(listOf(RideSettings.DEFAULT, bus), cache.settingsGroups())
        assertEquals(listOf("new", "old"), cache.entriesFor(RideSettings.DEFAULT).map { it.id })
        assertEquals(listOf("bus"), cache.entriesFor(bus).map { it.id })
    }

    @Test
    fun `清空后没有条目`() {
        val cache = PlanCache(listOf(entry("a"), entry("b")))
        cache.clear()
        assertEquals(0, cache.all().size)
        assertNull(cache.find(origin, dest, RideSettings.DEFAULT, radiusM = 1000))
    }

    @Test
    fun `缓存设置默认值与关闭开关后的有效值`() {
        val d = CacheSettings.DEFAULT
        assertEquals(500, d.minTripM)
        assertEquals(300, d.matchRadiusM)
        assertEquals(500, d.effectiveMinTripM)
        assertEquals(300, d.effectiveMatchRadiusM)

        val off = d.copy(minTripEnabled = false, matchRadiusEnabled = false)
        assertEquals(0, off.effectiveMinTripM)
        assertEquals(0, off.effectiveMatchRadiusM)
    }

    @Test
    fun `缓存设置越界被钳制`() {
        val small = CacheSettings(minTripM = -10, matchRadiusM = -1).sanitized()
        assertEquals(0, small.minTripM)
        assertEquals(0, small.matchRadiusM)

        val big = CacheSettings(minTripM = 99_999, matchRadiusM = 99_999).sanitized()
        assertEquals(CacheSettings.MAX_DISTANCE_M, big.minTripM)
        assertEquals(CacheSettings.MAX_DISTANCE_M, big.matchRadiusM)
    }

    @Test
    fun `put 同参数半径内替换旧缓存不新增重复条目`() {
        val nearO = origin.copy(location = LatLng(origin.location.lng, origin.location.lat + 0.0002))
        val nearD = dest.copy(location = LatLng(dest.location.lng, dest.location.lat + 0.0002))
        val cache = PlanCache(listOf(entry("old", createdAtMs = 1000L)))
        val fresh = entry("fresh", o = nearO, d = nearD, createdAtMs = 2000L)
        cache.put(fresh, replaceRadiusM = 200)
        assertEquals(1, cache.all().size)
        assertEquals("fresh", cache.all().single().id)
        assertEquals(2000L, cache.all().single().createdAtMs)
    }

    @Test
    fun `put 超出半径或参数不同时新增条目`() {
        val cache = PlanCache(listOf(entry("old")))
        cache.put(entry("far", o = otherOrigin, d = otherDest), replaceRadiusM = 100)
        cache.put(
            entry("bus", settings = RideSettings(transportMode = TransportMode.BUS)),
            replaceRadiusM = 100,
        )
        assertEquals(3, cache.all().size)
        assertEquals(setOf("old", "far", "bus"), cache.all().map { it.id }.toSet())
    }

    @Test
    fun `removeById 删除指定缓存条目`() {
        val cache = PlanCache(listOf(entry("a"), entry("b")))
        assertTrue(cache.removeById("a"))
        assertEquals(listOf("b"), cache.all().map { it.id })
        assertEquals("b", cache.find(origin, dest, RideSettings.DEFAULT, radiusM = 0)?.id)
        assertFalse(cache.removeById("missing"))
        assertEquals(1, cache.all().size)
    }

    @Test
    fun `entryById 按 id 查找条目`() {
        val cache = PlanCache(listOf(entry("a"), entry("b")))
        assertEquals("a", cache.entryById("a")?.id)
        assertNull(cache.entryById("missing"))
    }

    @Test
    fun `removeMatching 删除起终点匹配的所有参数缓存`() {
        val nearO = origin.copy(location = LatLng(origin.location.lng, origin.location.lat + 0.0002))
        val nearD = dest.copy(location = LatLng(dest.location.lng, dest.location.lat + 0.0002))
        val bus = RideSettings(transportMode = TransportMode.BUS)
        val cache = PlanCache(
            listOf(
                entry("metro", o = nearO, d = nearD),
                entry("bus", o = nearO, d = nearD, settings = bus),
                entry("other", o = otherOrigin, d = otherDest),
            )
        )
        assertEquals(2, cache.removeMatching(origin, dest, radiusM = 200))
        assertEquals(listOf("other"), cache.all().map { it.id })
    }

    @Test
    fun `删除某骑行参数下最后一条后分组消失`() {
        val bus = RideSettings(transportMode = TransportMode.BUS)
        val metro = RideSettings(transportMode = TransportMode.METRO)
        val cache = PlanCache(
            listOf(
                entry("metro", settings = metro),
                entry("bus", o = otherOrigin, d = otherDest, settings = bus),
            )
        )
        assertTrue(cache.removeById("bus"))
        assertEquals(listOf(metro), cache.settingsGroups())
        assertTrue(cache.entriesFor(bus).isEmpty())

        // 同参数还有条目时分组保留
        cache.add(entry("metro2", o = otherOrigin, d = otherDest, settings = metro))
        assertTrue(cache.removeById("metro"))
        assertEquals(listOf(metro), cache.settingsGroups())
        assertEquals(listOf("metro2"), cache.entriesFor(metro).map { it.id })
    }
}

package org.caojun.yitang.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 共享模块在 JVM 与 Kotlin/JS 两个目标上的冒烟测试：
 * 保证公共算法（设置映射、距离计算、缓存匹配）不依赖 JVM 专属 API。
 */
class SharedSmokeTest {

    @Test
    fun rideSettingsMapsToPlannerConfig() {
        val config = RideSettings(
            minWalkM = 600,
            maxRideM = 8000,
            rideSpeedKmh = 18,
            transportMode = TransportMode.ALL,
        ).toPlannerConfig()
        assertEquals(600, config.minWalkToReplaceM)
        assertEquals(8000, config.maxRideM)
        assertEquals(18.0, config.rideSpeedKmh)
        assertEquals(TransportMode.ALL, config.transportMode)
        assertTrue(config.minWalkEnabled)
    }

    @Test
    fun haversineMetersIsReasonable() {
        val a = LatLng(121.4737, 31.2304)
        val b = LatLng(121.4837, 31.2304)
        val d = MixedRoutePlanner.haversineMeters(a, b)
        assertTrue(d in 900.0..1000.0, "实际 $d 米")
        assertEquals(0.0, MixedRoutePlanner.haversineMeters(a, a), 0.01)
    }

    @Test
    fun planCacheMatchesWithinRadiusAndIsolatesSettings() {
        val origin = Place("起点", LatLng(121.4737, 31.2304), "021")
        val dest = Place("终点", LatLng(121.3199, 31.1944), "021")
        val entry = PlanCacheEntry(
            id = "e1",
            origin = origin,
            destination = dest,
            settings = RideSettings.DEFAULT,
            result = PlanResult(emptyList(), 0, 0, 0, 0),
            createdAtMs = 1000L,
        )
        val cache = PlanCache(listOf(entry))
        assertNotNull(cache.find(origin, dest, RideSettings.DEFAULT, radiusM = 0))
        assertNull(
            cache.find(
                origin,
                dest,
                RideSettings(transportMode = TransportMode.BUS),
                radiusM = 0,
            )
        )
    }
}

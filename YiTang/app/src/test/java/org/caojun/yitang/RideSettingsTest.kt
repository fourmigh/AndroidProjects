package org.caojun.yitang

import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.domain.TransportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideSettingsTest {

    @Test
    fun `默认值映射到规划参数`() {
        val config = RideSettings.DEFAULT.toPlannerConfig()
        assertEquals(800, config.minWalkToReplaceM)
        assertEquals(5000, config.maxRideM)
        assertEquals(15.0, config.rideSpeedKmh, 0.001)
    }

    @Test
    fun `自定义值原样映射`() {
        val config = RideSettings(minWalkM = 1200, maxRideM = 20000, rideSpeedKmh = 18)
            .toPlannerConfig()
        assertEquals(1200, config.minWalkToReplaceM)
        assertEquals(20000, config.maxRideM)
        assertEquals(18.0, config.rideSpeedKmh, 0.001)
    }

    @Test
    fun `越界值被钳制`() {
        val tooSmall = RideSettings(minWalkM = -5, maxRideM = 0, rideSpeedKmh = 0).sanitized()
        assertEquals(RideSettings.MIN_WALK_M, tooSmall.minWalkM)
        assertEquals(RideSettings.MIN_RIDE_M, tooSmall.maxRideM)
        assertEquals(RideSettings.MIN_SPEED_KMH, tooSmall.rideSpeedKmh)

        val tooBig = RideSettings(
            minWalkM = 999_999,
            maxRideM = 9_999_999,
            rideSpeedKmh = 999,
        ).sanitized()
        assertEquals(RideSettings.MAX_WALK_M, tooBig.minWalkM)
        assertEquals(RideSettings.MAX_RIDE_M, tooBig.maxRideM)
        assertEquals(RideSettings.MAX_SPEED_KMH, tooBig.rideSpeedKmh)
    }

    @Test
    fun `允许 20 公里骑行`() {
        val settings = RideSettings(maxRideM = 20_000).sanitized()
        assertEquals(20_000, settings.maxRideM)
        assertEquals(20_000, settings.toPlannerConfig().maxRideM)
    }

    @Test
    fun `步行阈值为 0 合法`() {
        val settings = RideSettings(minWalkM = 0).sanitized()
        assertEquals(0, settings.minWalkM)
    }

    @Test
    fun `开关默认全开且映射到规划参数`() {
        val config = RideSettings.DEFAULT.toPlannerConfig()
        assertTrue(config.minWalkEnabled)
        assertTrue(config.maxRideEnabled)
        assertTrue(config.rideSpeedEnabled)
        assertTrue(config.enableStationEnumeration)
        assertEquals(TransportMode.METRO, config.transportMode)
    }

    @Test
    fun `关闭的开关与都查模式原样映射`() {
        val config = RideSettings(
            minWalkEnabled = false,
            maxRideEnabled = false,
            rideSpeedEnabled = false,
            stationEnumEnabled = false,
            transportMode = TransportMode.ALL,
        ).toPlannerConfig()
        assertFalse(config.minWalkEnabled)
        assertFalse(config.maxRideEnabled)
        assertFalse(config.rideSpeedEnabled)
        assertFalse(config.enableStationEnumeration)
        assertEquals(TransportMode.ALL, config.transportMode)
    }
}

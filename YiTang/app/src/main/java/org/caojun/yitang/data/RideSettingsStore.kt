package org.caojun.yitang.data

import android.content.Context
import org.caojun.yitang.domain.RideSettings

/** 骑行参数的本地持久化。距离存米，界面展示时再换算成公里。 */
class RideSettingsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("ride_settings", Context.MODE_PRIVATE)

    fun load(): RideSettings = RideSettings(
        minWalkM = prefs.getInt(KEY_MIN_WALK, RideSettings.DEFAULT.minWalkM),
        maxRideM = prefs.getInt(KEY_MAX_RIDE, RideSettings.DEFAULT.maxRideM),
        rideSpeedKmh = prefs.getInt(KEY_SPEED, RideSettings.DEFAULT.rideSpeedKmh),
    ).sanitized()

    fun save(settings: RideSettings) {
        val s = settings.sanitized()
        prefs.edit()
            .putInt(KEY_MIN_WALK, s.minWalkM)
            .putInt(KEY_MAX_RIDE, s.maxRideM)
            .putInt(KEY_SPEED, s.rideSpeedKmh)
            .apply()
    }

    private companion object {
        const val KEY_MIN_WALK = "ride_min_walk_m"
        const val KEY_MAX_RIDE = "ride_max_m"
        const val KEY_SPEED = "ride_speed_kmh"
    }
}

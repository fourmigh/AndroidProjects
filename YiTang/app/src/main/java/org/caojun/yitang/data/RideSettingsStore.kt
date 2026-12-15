package org.caojun.yitang.data

import android.content.Context
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.domain.TransportMode

/** 骑行参数的本地持久化。距离存米，界面展示时再换算成公里。 */
class RideSettingsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("ride_settings", Context.MODE_PRIVATE)

    fun load(): RideSettings {
        val d = RideSettings.DEFAULT
        return RideSettings(
            minWalkM = prefs.getInt(KEY_MIN_WALK, d.minWalkM),
            maxRideM = prefs.getInt(KEY_MAX_RIDE, d.maxRideM),
            rideSpeedKmh = prefs.getInt(KEY_SPEED, d.rideSpeedKmh),
            rideBufferS = prefs.getInt(KEY_BUFFER, d.rideBufferS),
            minWalkEnabled = prefs.getBoolean(KEY_MIN_WALK_ON, d.minWalkEnabled),
            maxRideEnabled = prefs.getBoolean(KEY_MAX_RIDE_ON, d.maxRideEnabled),
            rideSpeedEnabled = prefs.getBoolean(KEY_SPEED_ON, d.rideSpeedEnabled),
            rideBufferEnabled = prefs.getBoolean(KEY_BUFFER_ON, d.rideBufferEnabled),
            compareRideEnabled = prefs.getBoolean(KEY_COMPARE_ON, d.compareRideEnabled),
            stationEnumEnabled = prefs.getBoolean(KEY_STATION_ENUM_ON, d.stationEnumEnabled),
            transportMode = prefs.getString(KEY_MODE, null)
                ?.let { runCatching { TransportMode.valueOf(it) }.getOrNull() }
                ?: d.transportMode,
        ).sanitized()
    }

    fun save(settings: RideSettings) {
        val s = settings.sanitized()
        prefs.edit()
            .putInt(KEY_MIN_WALK, s.minWalkM)
            .putInt(KEY_MAX_RIDE, s.maxRideM)
            .putInt(KEY_SPEED, s.rideSpeedKmh)
            .putInt(KEY_BUFFER, s.rideBufferS)
            .putBoolean(KEY_MIN_WALK_ON, s.minWalkEnabled)
            .putBoolean(KEY_MAX_RIDE_ON, s.maxRideEnabled)
            .putBoolean(KEY_SPEED_ON, s.rideSpeedEnabled)
            .putBoolean(KEY_BUFFER_ON, s.rideBufferEnabled)
            .putBoolean(KEY_COMPARE_ON, s.compareRideEnabled)
            .putBoolean(KEY_STATION_ENUM_ON, s.stationEnumEnabled)
            .putString(KEY_MODE, s.transportMode.name)
            .apply()
    }

    private companion object {
        // 前三个 key 是历史版本留下的，不要改名，否则升级会丢设置
        const val KEY_MIN_WALK = "ride_min_walk_m"
        const val KEY_MAX_RIDE = "ride_max_m"
        const val KEY_SPEED = "ride_speed_kmh"

        const val KEY_BUFFER = "ride_buffer_s"
        const val KEY_MIN_WALK_ON = "ride_min_walk_on"
        const val KEY_MAX_RIDE_ON = "ride_max_ride_on"
        const val KEY_SPEED_ON = "ride_speed_on"
        const val KEY_BUFFER_ON = "ride_buffer_on"
        const val KEY_COMPARE_ON = "ride_compare_on"
        const val KEY_STATION_ENUM_ON = "ride_station_enum_on"
        const val KEY_MODE = "ride_mode"
    }
}

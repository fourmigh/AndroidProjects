package org.caojun.yitang.data

import android.content.Context
import org.caojun.yitang.domain.CacheSettings

/** 缓存相关设置的本地持久化。 */
class CacheSettingsStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("cache_settings", Context.MODE_PRIVATE)

    fun load(): CacheSettings {
        val d = CacheSettings.DEFAULT
        return CacheSettings(
            cacheEnabled = prefs.getBoolean(KEY_ENABLED, d.cacheEnabled),
            minTripEnabled = prefs.getBoolean(KEY_MIN_TRIP_ON, d.minTripEnabled),
            minTripM = prefs.getInt(KEY_MIN_TRIP_M, d.minTripM),
            matchRadiusEnabled = prefs.getBoolean(KEY_RADIUS_ON, d.matchRadiusEnabled),
            matchRadiusM = prefs.getInt(KEY_RADIUS_M, d.matchRadiusM),
        ).sanitized()
    }

    fun save(settings: CacheSettings) {
        val s = settings.sanitized()
        prefs.edit()
            .putBoolean(KEY_ENABLED, s.cacheEnabled)
            .putBoolean(KEY_MIN_TRIP_ON, s.minTripEnabled)
            .putInt(KEY_MIN_TRIP_M, s.minTripM)
            .putBoolean(KEY_RADIUS_ON, s.matchRadiusEnabled)
            .putInt(KEY_RADIUS_M, s.matchRadiusM)
            .apply()
    }

    private companion object {
        const val KEY_ENABLED = "cache_enabled"
        const val KEY_MIN_TRIP_ON = "min_trip_on"
        const val KEY_MIN_TRIP_M = "min_trip_m"
        const val KEY_RADIUS_ON = "match_radius_on"
        const val KEY_RADIUS_M = "match_radius_m"
    }
}

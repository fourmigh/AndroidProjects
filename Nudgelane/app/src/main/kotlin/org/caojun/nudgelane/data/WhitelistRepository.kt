package org.caojun.nudgelane.data

import android.content.Context

/** 代理名单（包名集合）持久化。 */
class WhitelistRepository(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("nudgelane_settings", Context.MODE_PRIVATE)

    fun load(): Set<String> = prefs.getStringSet(KEY, emptySet())?.toSet().orEmpty()

    fun save(packages: Set<String>) {
        prefs.edit().putStringSet(KEY, packages).apply()
    }

    private companion object {
        const val KEY = "proxy_whitelist_v1"
    }
}

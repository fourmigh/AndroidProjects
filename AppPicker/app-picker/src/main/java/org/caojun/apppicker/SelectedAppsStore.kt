package org.caojun.apppicker

import android.content.Context

class SelectedAppsStore(
    context: Context,
    prefsName: String = DEFAULT_PREFS
) {

    private val prefs = context.applicationContext
        .getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    fun load(default: Set<String>): Set<String> =
        prefs.getStringSet(KEY, default)?.toSet() ?: default

    fun save(selected: Set<String>) {
        prefs.edit().putStringSet(KEY, selected).apply()
    }

    companion object {
        const val DEFAULT_PREFS = "selected_apps"
        private const val KEY = "selected_packages"
    }
}

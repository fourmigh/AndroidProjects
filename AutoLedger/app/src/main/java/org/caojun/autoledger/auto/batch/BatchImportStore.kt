package org.caojun.autoledger.auto.batch

import android.content.Context

/** 记住批量导入上次选择的应用包名。 */
object BatchImportStore {

    private const val PREFS = "batch_import"
    private const val KEY_PACKAGE = "selected_package"

    fun load(context: Context): String? =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PACKAGE, null)

    fun save(context: Context, pkg: String) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PACKAGE, pkg)
            .apply()
    }
}

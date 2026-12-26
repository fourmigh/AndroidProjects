package org.caojun.quicksettings.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/**
 * 设置页跳转：优先直达具体页面，失败时逐级退化。
 *
 * 无线调试页没有公开 action，只能通过 `:settings:show_fragment` 参数让系统设置的
 * `SettingsActivity` 加载 `WirelessDebuggingFragment`：
 * - `ACTION_APPLICATION_DEVELOPMENT_SETTINGS` 指向的 Activity 在清单里固定了
 *   `FRAGMENT_CLASS`，会覆盖 fragment 参数，只能到开发者选项页；
 * - `SubSettings` 在 AOSP 未导出，红魔/中兴 ROM 额外导出了
 *   `com.zte.settings.activity.SubSettingsForOther` 作为通用子设置容器。
 * 按「显式无线调试 Activity → 子设置容器 + fragment 参数 → 开发者选项 → 设置首页」
 * 的顺序探测，兼容 AOSP 与厂商定制 ROM。
 */
object SettingsNavigator {

    private const val SETTINGS_PACKAGE = "com.android.settings"
    private const val WIRELESS_DEBUG_ACTIVITY =
        "com.android.settings.Settings\$WirelessDebuggingActivity"
    private const val WIRELESS_DEBUG_FRAGMENT =
        "com.android.settings.development.WirelessDebuggingFragment"
    private const val SUB_SETTINGS_ACTIVITY = "com.android.settings.SubSettings"
    private const val ZTE_SUB_SETTINGS_ACTIVITY =
        "com.zte.settings.activity.SubSettingsForOther"
    private const val EXTRA_SHOW_FRAGMENT = ":settings:show_fragment"
    private const val EXTRA_SHOW_FRAGMENT_TITLE = ":settings:show_fragment_title"

    private val SEARCH_ACTIONS = listOf(
        "android.settings.APP_SEARCH_SETTINGS",
        "com.android.settings.action.SETTINGS_SEARCH",
    )

    /** 尝试启动；组件不存在、未导出或被 ROM 拦截时返回 false。 */
    fun startSafely(context: Context, intent: Intent): Boolean {
        val target = Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val resolvable = runCatching {
            target.resolveActivity(context.packageManager) != null
        }.getOrDefault(false)
        if (!resolvable) return false
        return runCatching { context.startActivity(target) }.isSuccess
    }

    /** 打开无线调试页，逐级回退。 */
    fun openWirelessDebugging(context: Context): Boolean {
        val candidates = buildList {
            add(
                Intent().setComponent(
                    ComponentName(SETTINGS_PACKAGE, WIRELESS_DEBUG_ACTIVITY)
                )
            )
            // Android 10 及以下没有 WirelessDebuggingFragment，传入会让设置崩溃。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(wirelessFragmentIntent(ZTE_SUB_SETTINGS_ACTIVITY))
                add(wirelessFragmentIntent(SUB_SETTINGS_ACTIVITY))
            }
            add(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            add(Intent(Settings.ACTION_SETTINGS))
        }
        for (intent in candidates) {
            if (startSafely(context, intent)) return true
        }
        return false
    }

    private fun wirelessFragmentIntent(activityClass: String): Intent =
        Intent().setComponent(ComponentName(SETTINGS_PACKAGE, activityClass))
            .putExtra(EXTRA_SHOW_FRAGMENT, WIRELESS_DEBUG_FRAGMENT)
            .putExtra(EXTRA_SHOW_FRAGMENT_TITLE, "无线调试")

    /** 打开一个内置设置项；直达失败时改为在系统设置里搜索它的标题。 */
    fun openEntry(context: Context, entry: SettingEntry): Boolean {
        val intent = runCatching { entry.intent() }.getOrNull()
        if (intent != null && startSafely(context, intent)) return true
        return openSystemSearch(context, entry.title)
    }

    /** 调起系统设置的搜索页；ROM 不支持时退到设置首页。 */
    fun openSystemSearch(context: Context, query: String): Boolean {
        for (action in SEARCH_ACTIONS) {
            val intent = Intent(action)
                .putExtra("query", query)
                .putExtra(Intent.EXTRA_TEXT, query)
            if (startSafely(context, intent)) return true
        }
        return startSafely(context, Intent(Settings.ACTION_SETTINGS))
    }
}

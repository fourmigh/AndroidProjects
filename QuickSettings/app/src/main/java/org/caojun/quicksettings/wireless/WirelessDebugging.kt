package org.caojun.quicksettings.wireless

import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log

/**
 * 无线调试开关的读写。
 *
 * 真实的系统键是 `Settings.Global` 的 `adb_wifi_enabled`，由 system_server 的
 * `AdbDebuggingManager` 监听，写入后会真正起停无线调试。
 * 读取不需要权限；写入需要 `WRITE_SECURE_SETTINGS`（通过 Shizuku 一次性 `pm grant` 获得）。
 */
object WirelessDebugging {

    const val KEY_ADB_WIFI_ENABLED = "adb_wifi_enabled"

    private const val TAG = "WirelessDebugging"

    /** 当前是否开启。 */
    fun isEnabled(context: Context): Boolean = runCatching {
        Settings.Global.getInt(
            context.contentResolver,
            KEY_ADB_WIFI_ENABLED,
            0
        ) != 0
    }.getOrDefault(false)

    /** 开发者选项总开关；关闭时无线调试不可用。 */
    fun isDevelopmentSettingsEnabled(context: Context): Boolean = runCatching {
        Settings.Global.getInt(
            context.contentResolver,
            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
            0
        ) != 0
    }.getOrDefault(false)

    /** 是否已经获得写系统设置的权限。 */
    fun canWrite(context: Context): Boolean = context.checkSelfPermission(
        android.Manifest.permission.WRITE_SECURE_SETTINGS
    ) == PackageManager.PERMISSION_GRANTED

    /** 写入开关；写完立即回读确认。 */
    fun setEnabled(context: Context, enabled: Boolean): Boolean {
        if (!canWrite(context)) return false
        val value = if (enabled) 1 else 0
        val written = runCatching {
            Settings.Global.putInt(context.contentResolver, KEY_ADB_WIFI_ENABLED, value)
        }.onFailure {
            Log.w(TAG, "setEnabled($enabled) failed", it)
        }.isSuccess
        if (!written) return false
        return isEnabled(context) == enabled
    }

    /** 监听开关变化（包括用户从系统设置里手动切换），返回 observer 供注销。 */
    fun registerObserver(
        context: Context,
        onChange: () -> Unit
    ): ContentObserver {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                Log.d(TAG, "adb_wifi_enabled changed")
                onChange()
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(KEY_ADB_WIFI_ENABLED),
            false,
            observer
        )
        return observer
    }

    fun unregister(context: Context, observer: ContentObserver) {
        runCatching { context.contentResolver.unregisterContentObserver(observer) }
    }
}

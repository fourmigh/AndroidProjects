package org.caojun.shizuku

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** Shizuku 的四种状态。 */
enum class ShizukuState {
    NOT_INSTALLED,
    NOT_RUNNING,
    PERMISSION_DENIED,
    READY,
}

/**
 * Shizuku 的通用入口：状态查询、打开应用、下载页、权限请求。
 *
 * 宿主不需要再自己拼 `getLaunchIntentForPackage` 和下载页 Intent。
 */
object ShizukuLauncher {

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val DOWNLOAD_URL = "https://shizuku.rikka.app/download/"

    fun state(context: Context): ShizukuState {
        val gateway = RikkaShizukuGateway(context)
        return when {
            !gateway.isInstalled() -> ShizukuState.NOT_INSTALLED
            !gateway.isRunning() -> ShizukuState.NOT_RUNNING
            !gateway.isPermissionGranted() -> ShizukuState.PERMISSION_DENIED
            else -> ShizukuState.READY
        }
    }

    fun requestPermission(context: Context, code: Int) {
        RikkaShizukuGateway(context).requestPermission(code)
    }

    /** 打开 Shizuku 主界面；没有启动入口时退到应用详情页。 */
    fun openApp(context: Context): Boolean {
        val app = context.applicationContext
        val launch = runCatching {
            app.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        }.getOrNull()
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { app.startActivity(launch) }.isSuccess) return true
        }
        val details = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$SHIZUKU_PACKAGE")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { app.startActivity(details) }.isSuccess
    }

    fun openDownloadPage(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD_URL))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}

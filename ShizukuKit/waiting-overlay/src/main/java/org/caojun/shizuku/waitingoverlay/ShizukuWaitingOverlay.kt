package org.caojun.shizuku.waitingoverlay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.provider.Settings
import org.caojun.shizuku.autoreturn.WaitingOverlay

/**
 * 基于 `SYSTEM_ALERT_WINDOW` 的轻量等待悬浮窗。
 *
 * 没有悬浮窗权限时 [show] 返回 false，宿主会退化为通知兜底。
 */
class ShizukuWaitingOverlay(context: Context) : WaitingOverlay {

    private val app = context.applicationContext
    private var bound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            bound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bound = false
        }
    }

    override fun isReady(): Boolean = Settings.canDrawOverlays(app)

    override fun show(): Boolean {
        if (!isReady()) return false
        if (bound) return true
        bound = runCatching {
            app.bindService(
                Intent(app, WaitingOverlayService::class.java),
                connection,
                Context.BIND_AUTO_CREATE
            )
        }.getOrDefault(false)
        return bound
    }

    override fun hide() {
        if (bound) {
            runCatching { app.unbindService(connection) }
            bound = false
        }
        runCatching { app.stopService(Intent(app, WaitingOverlayService::class.java)) }
    }

    companion object {
        fun isPermissionGranted(context: Context): Boolean =
            Settings.canDrawOverlays(context)

        fun permissionIntent(context: Context): Intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
    }
}

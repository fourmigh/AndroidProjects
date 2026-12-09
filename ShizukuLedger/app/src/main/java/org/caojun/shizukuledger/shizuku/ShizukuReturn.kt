package org.caojun.shizukuledger.shizuku

import android.content.Context
import org.caojun.shizuku.autoreturn.ShizukuLaunchResult
import org.caojun.shizuku.autoreturn.ShizukuReturnDefaults
import org.caojun.shizuku.autoreturn.ShizukuReturnHost
import org.caojun.shizuku.waitingoverlay.ShizukuWaitingOverlay
import org.caojun.shizukuledger.MainActivity

/**
 * 对 ShizukuKit 自动返回能力的接线：只提供目标 Activity、通知文案和等待悬浮窗。
 */
object ShizukuReturn {

    private var host: ShizukuReturnHost? = null

    fun init(context: Context) {
        if (host != null) return
        val app = context.applicationContext
        host = ShizukuReturnHost(
            context = app,
            targetActivity = MainActivity::class.java,
            notification = ShizukuReturnDefaults.notification(context = app),
            waitingOverlay = ShizukuWaitingOverlay(app),
        ).also { it.init() }
    }

    /** 标记启动并打开 Shizuku；缺少悬浮窗权限时返回 NEEDS_OVERLAY_PERMISSION。 */
    fun launchShizuku(): ShizukuLaunchResult =
        host?.launchShizuku() ?: ShizukuLaunchResult.FAILED

    fun onAppResumed() {
        host?.onAppResumed()
    }

    fun consumePermissionRequest(): Boolean =
        host?.consumePermissionRequest() ?: false
}

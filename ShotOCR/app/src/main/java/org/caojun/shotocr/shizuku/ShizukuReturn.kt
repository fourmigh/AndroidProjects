package org.caojun.shotocr.shizuku

import android.content.Context
import org.caojun.floatingbutton.FloatingButtonController
import org.caojun.shizuku.autoreturn.ShizukuLaunchResult
import org.caojun.shizuku.autoreturn.ShizukuReturnDefaults
import org.caojun.shizuku.autoreturn.ShizukuReturnHost
import org.caojun.shizuku.autoreturn.WaitingOverlay
import org.caojun.shotocr.MainActivity
import org.caojun.shotocr.R

/**
 * App 侧对 ShizukuKit 自动返回能力的接线：只提供目标 Activity、通知文案和等待悬浮窗。
 * 前台状态由 [ShizukuReturnHost] 内部通过 ActivityLifecycleCallbacks 跟踪。
 */
object ShizukuReturn {

    private var host: ShizukuReturnHost? = null

    fun init(context: Context) {
        if (host != null) return
        val app = context.applicationContext
        host = ShizukuReturnHost(
            context = app,
            targetActivity = MainActivity::class.java,
            notification = ShizukuReturnDefaults.notification(
                context = app,
                channelId = "shizuku_return_channel",
                channelName = app.getString(R.string.shizuku_return_channel_name),
                channelDescription = app.getString(R.string.shizuku_return_channel_desc),
                title = app.getString(R.string.shizuku_returned_title),
                text = app.getString(R.string.shizuku_returned_message),
                smallIconRes = android.R.drawable.ic_menu_camera,
            ),
            waitingOverlay = FloatingButtonWaitingOverlay(app),
        ).also { it.init() }
    }

    /** 标记启动并打开 Shizuku；缺少悬浮窗权限时返回 NEEDS_OVERLAY_PERMISSION。 */
    fun launchShizuku(): ShizukuLaunchResult =
        host?.launchShizuku() ?: ShizukuLaunchResult.FAILED

    fun onAppResumed() {
        host?.onAppResumed()
    }

    fun consumeAutoRequestPermission(): Boolean =
        host?.consumePermissionRequest() ?: false

    private class FloatingButtonWaitingOverlay(
        private val context: Context,
    ) : WaitingOverlay {
        override fun isReady(): Boolean =
            FloatingButtonController.isPermissionGranted(context)

        override fun show(): Boolean = FloatingButtonController.showWaitingOverlay(context)
        override fun hide() = FloatingButtonController.hideWaitingOverlay(context)
    }
}

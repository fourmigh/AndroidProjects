package org.caojun.shizuku.autoreturn

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import org.caojun.shizuku.RikkaShizukuGateway
import org.caojun.shizuku.ShizukuLauncher

/**
 * 宿主侧统一的「启动 Shizuku 后自动返回」接线。
 *
 * 负责：
 * - 注册 [Application.ActivityLifecycleCallbacks] 跟踪目标 Activity 是否在前台；
 * - 点击启动时标记 pending、启动 Shizuku，失败时自动取消并打开下载页；
 * - binder 到达后把宿主拉回前台，返回后可由宿主消费「自动请求权限」标志。
 *
 * 宿主只需提供 [targetActivity]、通知配置和可选的 [WaitingOverlay]。
 */
class ShizukuReturnHost(
    context: Context,
    private val targetActivity: Class<out Activity>,
    private val notification: ReturnNotificationConfig? = null,
    private val waitingOverlay: WaitingOverlay? = null,
) {

    private val app = context.applicationContext as Application
    private val gateway = RikkaShizukuGateway(app)

    private var foreground = false
    private var attached = false
    private var pendingPermission = false

    private val handler = ShizukuReturnHandler(
        context = app,
        gateway = gateway,
        config = ShizukuReturnConfig(
            targetIntent = Intent(app, targetActivity),
            isTargetForeground = { foreground },
            showWaitingOverlay = { waitingOverlay?.show() == true },
            hideWaitingOverlay = { waitingOverlay?.hide() },
            notification = notification,
            onReturned = { pendingPermission = true },
        ),
    )

    private val callbacks = object : SimpleActivityLifecycleCallbacks() {
        override fun onActivityResumed(activity: Activity) {
            if (targetActivity.isInstance(activity)) foreground = true
        }

        override fun onActivityPaused(activity: Activity) {
            if (targetActivity.isInstance(activity)) foreground = false
        }
    }

    /** 在 Activity.onCreate 或 Application.onCreate 调用，注册前台状态监听。 */
    fun init() {
        if (attached) return
        app.registerActivityLifecycleCallbacks(callbacks)
        attached = true
    }

    /**
     * 打开 Shizuku 并等待 binder 恢复后返回宿主。
     *
     * 没有悬浮窗权限时不启动 Shizuku，返回 [ShizukuLaunchResult.NEEDS_OVERLAY_PERMISSION]，
     * 宿主应先跳到悬浮窗授权页，授权后再调用一次。
     * Shizuku 已经在运行时没有 binder 事件，直接打开应用，不进入等待。
     */
    fun launchShizuku(): ShizukuLaunchResult {
        if (waitingOverlay != null && !waitingOverlay.isReady()) {
            return ShizukuLaunchResult.NEEDS_OVERLAY_PERMISSION
        }
        if (gateway.isRunning()) {
            return if (ShizukuLauncher.openApp(app)) {
                ShizukuLaunchResult.LAUNCHED
            } else {
                ShizukuLaunchResult.FAILED
            }
        }
        handler.markLaunched()
        val launched = ShizukuLauncher.openApp(app)
        if (!launched) {
            handler.cancel()
            ShizukuLauncher.openDownloadPage(app)
            return ShizukuLaunchResult.FAILED
        }
        return ShizukuLaunchResult.LAUNCHED
    }

    /** 宿主回到前台时调用：清除 pending，避免用户手动回来后再次自动跳转。 */
    fun onAppResumed() {
        foreground = true
        handler.onAppResumed()
    }

    /** 自动返回后是否应该立即请求 Shizuku 权限；消费一次后复位。 */
    fun consumePermissionRequest(): Boolean {
        val value = pendingPermission
        pendingPermission = false
        return value
    }

    fun release() {
        if (attached) {
            runCatching { app.unregisterActivityLifecycleCallbacks(callbacks) }
            attached = false
        }
        handler.release()
    }
}

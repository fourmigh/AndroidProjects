package org.caojun.quicksettings.shizuku

import android.content.Context
import org.caojun.quicksettings.MainActivity
import org.caojun.shizuku.autoreturn.ShizukuLaunchResult
import org.caojun.shizuku.autoreturn.ShizukuReturnDefaults
import org.caojun.shizuku.autoreturn.ShizukuReturnHost
import org.caojun.shizuku.waitingoverlay.ShizukuWaitingOverlay

/** 对 ShizukuKit 自动返回能力的接线。 */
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

    fun launchShizuku(): ShizukuLaunchResult =
        host?.launchShizuku() ?: ShizukuLaunchResult.FAILED

    fun onAppResumed() {
        host?.onAppResumed()
    }

    fun consumePermissionRequest(): Boolean =
        host?.consumePermissionRequest() ?: false
}

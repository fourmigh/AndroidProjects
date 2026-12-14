package org.caojun.shizuku

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Log

/** shell 桥的四种状态。 */
enum class ShizukuState {
    NOT_INSTALLED,
    NOT_RUNNING,
    PERMISSION_DENIED,
    READY,
}

/**
 * 状态与启动入口。
 *
 * 类名、枚举和 [ShizukuLaunchResult] 语义保持不变，现有宿主无需修改；
 * 启动动作改为打开 [ShizukuSetupActivity]，在本 App 内通过无线调试启动 shell 桥。
 */
object ShizukuLauncher {

    private const val TAG = "ShellBridge"

    /** 保留常量以兼容仍引用它的宿主。 */
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val DOWNLOAD_URL = "https://shizuku.rikka.app/download/"

    fun state(context: Context): ShizukuState {
        val gateway = RikkaShizukuGateway(context)
        return when {
            !gateway.isRunning() -> ShizukuState.NOT_RUNNING
            !gateway.isPermissionGranted() -> ShizukuState.PERMISSION_DENIED
            else -> ShizukuState.READY
        }
    }

    fun requestPermission(context: Context, code: Int) {
        RikkaShizukuGateway(context).requestPermission(code)
    }

    /**
     * 打开自研的启动界面。
     *
     * 返回 true 表示界面已打开（或已经就绪），调用方可以进入“等待 binder 到达”的流程。
     */
    fun openApp(context: Context): Boolean {
        if (ShellBridgeStarter.isReady()) return true
        return try {
            val intent = Intent(context, ShizukuSetupActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (error: Exception) {
            Log.w(TAG, "cannot open ShizukuSetupActivity", error)
            false
        }
    }

    /** 自研实现不依赖外部 App，没有可跳转的下载页。 */
    fun openDownloadPage(context: Context): Boolean = false
}

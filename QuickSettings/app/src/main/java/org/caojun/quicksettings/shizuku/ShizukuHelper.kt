package org.caojun.quicksettings.shizuku

import android.content.Context
import android.util.Log
import org.caojun.shizuku.RikkaShizukuGateway
import org.caojun.shizuku.RikkaShizukuUserServiceHost
import org.caojun.shizuku.ShizukuLauncher
import org.caojun.shizuku.ShizukuState

/**
 * Shizuku 授权与状态。
 *
 * 状态判断走公共的 [ShizukuLauncher]；这里只保留本 App 特有的一次性
 * `pm grant WRITE_SECURE_SETTINGS` 逻辑。
 */
class ShizukuHelper(context: Context) {

    private val appContext = context.applicationContext
    private val gateway = RikkaShizukuGateway(appContext)
    private val host = RikkaShizukuUserServiceHost(appContext)
    private val removers = mutableListOf<() -> Unit>()

    fun state(): ShizukuState = ShizukuLauncher.state(appContext)

    fun requestPermission(code: Int) {
        ShizukuLauncher.requestPermission(appContext, code)
    }

    fun addPermissionResultListener(listener: (granted: Boolean) -> Unit) {
        val remover = runCatching {
            gateway.addPermissionResultListener { _, granted -> listener(granted) }
        }.getOrNull() ?: return
        removers += remover
    }

    fun addBinderListener(
        onBinderAvailable: () -> Unit,
        onBinderDead: () -> Unit,
    ) {
        runCatching {
            gateway.addBinderReceivedListenerSticky { onBinderAvailable() }
        }.getOrNull()?.let { removers += it }
        runCatching {
            gateway.addBinderDeadListener { onBinderDead() }
        }.getOrNull()?.let { removers += it }
    }

    /** 通过 Shizuku 执行一次 `pm grant`。返回命令是否成功。 */
    suspend fun grantWriteSecureSettings(): Boolean {
        if (state() != ShizukuState.READY) {
            Log.w(TAG, "grant skipped, state=${state()}")
            return false
        }
        val exit = runCatching {
            host.withService(ShizukuShellService::class.java) { binder ->
                IShizukuShell.Stub.asInterface(binder)
                    .grantWriteSecureSettings(appContext.packageName)
            }
        }.onFailure {
            Log.w(TAG, "grant failed", it)
        }.getOrNull()
        Log.d(TAG, "grant exit=$exit")
        return exit == 0
    }

    fun release() {
        removers.forEach { remover -> runCatching { remover() } }
        removers.clear()
    }

    companion object {
        private const val TAG = "ShizukuHelper"
    }
}

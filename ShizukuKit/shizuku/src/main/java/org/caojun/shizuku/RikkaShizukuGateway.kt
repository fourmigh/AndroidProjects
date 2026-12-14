package org.caojun.shizuku

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 基于自研 shell 桥的状态/权限实现。
 *
 * “安装态 / 运行态 / 授权态”这套语义保留下来，是为了让现有宿主 UI 继续可用：
 * - isInstalled: 能力内置，恒为 true
 * - isRunning:   shell 服务是否已把 binder 投递过来
 * - isPermissionGranted: 服务可用即视为已授权
 */
class RikkaShizukuGateway(@Suppress("UNUSED_PARAMETER") context: Context) : ShizukuGateway {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var pendingRequestCode: Int? = null

    override fun isInstalled(): Boolean = true

    override fun isRunning(): Boolean = ShellBridgeHolder.current() != null

    override fun isPermissionGranted(): Boolean = isRunning()

    override fun requestPermission(code: Int) {
        pendingRequestCode = code
        // 阶段 A：启动器（无线调试/USB adb）还没接入。
        // 如果服务已经在跑，直接回调授权成功。
        if (isRunning()) {
            pendingRequestCode = null
        }
    }

    override fun addPermissionResultListener(
        listener: (code: Int, granted: Boolean) -> Unit
    ): () -> Unit {
        val job = scope.launch {
            ShellBridgeHolder.binder.collect { binder ->
                if (binder == null) return@collect
                val code = pendingRequestCode ?: return@collect
                pendingRequestCode = null
                listener(code, true)
            }
        }
        return { job.cancel() }
    }

    override fun addBinderDeadListener(listener: () -> Unit): () -> Unit {
        var wasAlive = ShellBridgeHolder.current() != null
        val job = scope.launch {
            ShellBridgeHolder.binder.collect { binder ->
                val alive = binder != null
                if (wasAlive && !alive) {
                    Log.w(TAG, "binder dead")
                    listener()
                }
                wasAlive = alive
            }
        }
        return { job.cancel() }
    }

    override fun addBinderReceivedListenerSticky(listener: () -> Unit): () -> Unit {
        val job = scope.launch {
            ShellBridgeHolder.binder.collect { binder ->
                if (binder != null) listener()
            }
        }
        return { job.cancel() }
    }

    private companion object {
        const val TAG = "ShellBridge"
    }
}

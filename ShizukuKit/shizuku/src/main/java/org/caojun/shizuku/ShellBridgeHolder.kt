package org.caojun.shizuku

import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 宿主侧的 shell 桥接 binder 缓存。
 *
 * 服务端通过 [ShellBridgeProvider] 把 binder 推进来，这里负责保存、
 * 监听 binder 死亡，并在需要时等待它到达。
 */
object ShellBridgeHolder {

    private const val TAG = "ShellBridge"

    const val KEY_BINDER = "org.caojun.shizuku.BINDER"
    const val METHOD_SEND_BINDER = "sendBinder"

    private val state = MutableStateFlow<IBinder?>(null)
    val binder: StateFlow<IBinder?> = state.asStateFlow()

    private var deathRecipient: IBinder.DeathRecipient? = null

    fun current(): IBinder? = state.value

    fun onBinderReceived(binder: IBinder) {
        if (state.value === binder) return
        clearCurrent()

        val recipient = IBinder.DeathRecipient {
            Log.w(TAG, "shell bridge binder died")
            if (state.value === binder) {
                state.value = null
            }
        }
        runCatching { binder.linkToDeath(recipient, 0) }
            .onSuccess { deathRecipient = recipient }
            .onFailure { Log.w(TAG, "linkToDeath failed", it) }

        state.value = binder
        Log.i(TAG, "shell bridge binder received")
    }

    suspend fun awaitBinder(timeoutMs: Long): IBinder? =
        withTimeoutOrNull(timeoutMs) {
            state.first { it != null }
        }

    private fun clearCurrent() {
        val old = state.value ?: return
        deathRecipient?.let { runCatching { old.unlinkToDeath(it, 0) } }
        deathRecipient = null
        // 不在这里清空 state，由调用方直接写入新 binder，避免中途出现 null 造成误报死亡。
    }
}

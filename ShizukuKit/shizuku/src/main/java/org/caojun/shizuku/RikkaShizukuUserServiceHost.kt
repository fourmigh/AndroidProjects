package org.caojun.shizuku

import android.content.Context
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 通过自研 shell 桥绑定宿主的 UserService。
 *
 * 类名保留 [RikkaShizukuUserServiceHost] 只是为了不破坏现有宿主的调用点，
 * 内部已不再依赖 Rikka Shizuku。
 */
class RikkaShizukuUserServiceHost(@Suppress("UNUSED_PARAMETER") context: Context) :
    ShizukuUserServiceHost {

    override suspend fun <T> withService(
        serviceClass: Class<*>,
        serviceVersion: Int,
        timeoutMs: Long,
        block: suspend (IBinder) -> T
    ): T? {
        val started = SystemClock.elapsedRealtime()
        Log.i(TAG, "bind start: ${serviceClass.name} timeoutMs=$timeoutMs")

        val bridgeBinder = ShellBridgeHolder.awaitBinder(timeoutMs)
        if (bridgeBinder == null) {
            Log.w(TAG, "shell bridge not ready: ${serviceClass.simpleName}")
            return null
        }

        val binder = try {
            val bridge = IShellBridge.Stub.asInterface(bridgeBinder)
            bridge?.bindUserService(serviceClass.name, serviceVersion)
        } catch (t: Throwable) {
            Log.e(TAG, "bindUserService failed: ${serviceClass.simpleName}", t)
            null
        }

        if (binder == null) {
            Log.w(TAG, "user service unavailable: ${serviceClass.simpleName}")
            return null
        }

        Log.i(
            TAG,
            "bind ready: ${serviceClass.simpleName} elapsedMs=${SystemClock.elapsedRealtime() - started}"
        )
        return block(binder)
    }

    private companion object {
        const val TAG = "ShellBridge"
    }
}

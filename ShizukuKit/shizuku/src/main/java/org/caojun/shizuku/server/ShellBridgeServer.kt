package org.caojun.shizuku.server

import android.os.Handler
import android.os.Looper
import android.util.Log
import org.caojun.shizuku.IShellBridge

/**
 * app_process 入口。
 *
 * 启动参数：
 *   0: authority（宿主 provider 的 authority，通常是 "<包名>.shizuku"）
 *   1: hostUid（可选，-1 表示首次调用时自动记录）
 *   2: hostPackage（可选，仅用于日志）
 *
 * 例：
 *   CLASSPATH=/data/app/.../base.apk app_process /system/bin \
 *     org.caojun.shizuku.server.ShellBridgeServer com.example.shizuku 10123 com.example
 */
object ShellBridgeServer {

    private const val TAG = "ShellBridge"
    private const val RETRY_INTERVAL_MS = 2_000L
    private const val MAX_RETRY = 30

    @JvmStatic
    fun main(args: Array<String>) {
        System.err.println("[ShellBridge] main enter args=${args.joinToString(" ")}")
        Looper.prepareMainLooper()
        System.err.println("[ShellBridge] looper prepared")

        val authority = args.getOrNull(0)
        if (authority.isNullOrBlank()) {
            System.err.println("[ShellBridge] missing authority argument")
            Log.e(TAG, "missing authority argument")
            return
        }
        val hostUid = args.getOrNull(1)?.toIntOrNull() ?: -1
        val hostPackage = args.getOrNull(2).orEmpty()

        System.err.println("[ShellBridge] creating service hostUid=$hostUid pkg=$hostPackage")
        val service = ShellBridgeService(hostUid, hostPackage)
        System.err.println("[ShellBridge] server starting uid=${android.os.Process.myUid()} authority=$authority")
        Log.i(
            TAG,
            "server starting uid=${android.os.Process.myUid()} authority=$authority hostUid=$hostUid"
        )

        pushWithRetry(service, authority)
        System.err.println("[ShellBridge] entering looper")
        Looper.loop()
    }

    private fun pushWithRetry(service: IShellBridge.Stub, authority: String) {
        val handler = Handler(Looper.getMainLooper())
        var attempt = 0

        fun attemptPush() {
            attempt++
            if (BridgePusher.push(service, authority)) {
                Log.i(TAG, "binder delivered after $attempt attempt(s)")
                return
            }
            if (attempt >= MAX_RETRY) {
                Log.e(TAG, "give up pushing binder after $attempt attempt(s)")
                return
            }
            handler.postDelayed({ attemptPush() }, RETRY_INTERVAL_MS)
        }

        attemptPush()
    }
}

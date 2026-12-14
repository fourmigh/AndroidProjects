package org.caojun.shizuku.server

import android.content.AttributionSource
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.util.Log

/**
 * 服务端 -> 宿主 App 的 binder 投递。
 *
 * 不能走 `ContentResolver.call`：它内部用 `getContentProvider`，要求调用方是已注册的
 * app 进程（app_process 没有注册），并且会校验 opPackageName 与 UID 一致。
 *
 * 这里用 Shizuku 同款的 `IActivityManager.getContentProviderExternal`，
 * 直接拿到宿主导出的 provider 远程代理，再把 binder 放进 Bundle 调 `call("sendBinder")`。
 * shell（uid 2000）默认持有 `ACCESS_CONTENT_PROVIDERS_EXTERNALLY` 权限。
 */
internal object BridgePusher {

    private const val TAG = "ShellBridge"

    const val KEY_BINDER = "org.caojun.shizuku.BINDER"
    const val METHOD_SEND_BINDER = "sendBinder"

    /** 已获取的 provider 远程代理，重复推送时复用。 */
    @Volatile
    private var cachedProvider: Any? = null

    fun push(service: IBinder, authority: String): Boolean {
        System.err.println("[ShellBridge] push start -> $authority")
        return runCatching {
            val provider = cachedProvider ?: obtainProvider(authority).also { cachedProvider = it }
            if (!isAlive(provider)) {
                System.err.println("[ShellBridge] provider dead, re-acquire")
                cachedProvider = null
                return false
            }

            val extras = Bundle().apply { putBinder(KEY_BINDER, service) }
            val reply = callProvider(provider, authority, extras)
            System.err.println("[ShellBridge] push call returned reply=${reply != null}")
            Log.i(TAG, "binder pushed to $authority (reply=${reply != null})")
            true
        }.onFailure {
            System.err.println("[ShellBridge] push failed: $it")
            it.printStackTrace()
            Log.w(TAG, "push binder to $authority failed", it)
        }.getOrDefault(false)
    }

    private fun obtainProvider(authority: String): Any {
        val am = activityManager()
        val methods = am.javaClass.methods
            .filter { it.name == "getContentProviderExternal" }
        System.err.println(
            "[ShellBridge] am=${am.javaClass.name} getContentProviderExternal=" +
                methods.map { m -> m.parameterTypes.joinToString { it.simpleName } }
        )

        for (method in methods) {
            val args: Array<Any?> = when (method.parameterTypes.size) {
                3 -> arrayOf(authority, USER_SYSTEM, null)
                4 -> arrayOf(authority, USER_SYSTEM, null, authority)
                else -> continue
            }
            val holder = method.invoke(am, *args)
                ?: throw IllegalStateException("ContentProviderHolder is null for $authority")
            val provider = holder.javaClass.getField("provider").get(holder)
                ?: throw IllegalStateException("provider is null for $authority")
            System.err.println("[ShellBridge] got provider: ${provider.javaClass.name}")
            return provider
        }
        throw IllegalStateException("no supported getContentProviderExternal signature")
    }

    private fun activityManager(): Any {
        val method = Class.forName("android.app.ActivityManager").getMethod("getService")
        return method.invoke(null)
            ?: throw IllegalStateException("ActivityManager.getService() returned null")
    }

    private fun isAlive(provider: Any): Boolean = runCatching {
        val binder = provider.javaClass.getMethod("asBinder").invoke(provider) as IBinder
        binder.pingBinder()
    }.getOrDefault(false)

    private fun callProvider(provider: Any, authority: String, extras: Bundle): Bundle? {
        val methods = provider.javaClass.methods.filter { it.name == "call" }

        // Android 12+：call(AttributionSource, authority, method, arg, extras)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val call = methods.firstOrNull {
                it.parameterTypes.size == 5 &&
                    it.parameterTypes[0] == AttributionSource::class.java
            } ?: throw IllegalStateException(
                "unsupported IContentProvider.call: " +
                    methods.joinToString { m -> m.parameterTypes.joinToString { it.simpleName } }
            )

            // Shizuku 同样只用 uid+包名构造：pid 留 INVALID_PID，避免额外校验。
            val source = AttributionSource.Builder(Process.myUid())
                .setPackageName(CALLING_PACKAGE)
                .build()

            return call.invoke(provider, source, authority, METHOD_SEND_BINDER, null, extras)
                as? Bundle
        }

        // Android 11 / 10 / 9 的旧签名。
        val call = methods.firstOrNull {
            it.parameterTypes.lastOrNull() == Bundle::class.java &&
                it.parameterTypes.size == when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> 6
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> 5
                    else -> 4
                }
        } ?: throw IllegalStateException(
            "unsupported IContentProvider.call: " +
                methods.joinToString { m -> m.parameterTypes.joinToString { it.simpleName } }
        )

        val args = when (call.parameterTypes.size) {
            6 -> arrayOf<Any?>(CALLING_PACKAGE, null, authority, METHOD_SEND_BINDER, null, extras)
            5 -> arrayOf<Any?>(CALLING_PACKAGE, authority, METHOD_SEND_BINDER, null, extras)
            else -> arrayOf<Any?>(CALLING_PACKAGE, METHOD_SEND_BINDER, null, extras)
        }
        return call.invoke(provider, *args) as? Bundle
    }

    /** ContentProviderHolder 本身是隐藏类，只能通过反射取 `provider` 字段。 */
    private const val USER_SYSTEM = 0

    /** shell 包名，保证 attribution source 的包与 uid 2000 对应。 */
    private const val CALLING_PACKAGE = "com.android.shell"
}

package org.caojun.shizuku.server

import android.os.Binder
import android.os.IBinder
import android.os.Process
import android.util.Log
import org.caojun.shizuku.IShellBridge
import java.util.concurrent.ConcurrentHashMap

/**
 * 运行在 shell 进程里的桥接服务。
 *
 * 只接受宿主 App 的调用：优先使用启动脚本传入的 hostUid；
 * 若没传，则以第一次调用的 UID 作为宿主 UID，后续必须一致。
 */
internal class ShellBridgeService(
    private val hostUid: Int,
    private val hostPackage: String
) : IShellBridge.Stub() {

    private val userServices = ConcurrentHashMap<String, IBinder>()

    @Volatile
    private var firstCallerUid: Int = -1

    private fun enforceHost() {
        val uid = Binder.getCallingUid()
        if (hostUid >= 0 && uid != hostUid) {
            throw SecurityException("caller uid=$uid, expected host uid=$hostUid")
        }
        val first = firstCallerUid
        if (first == -1) {
            firstCallerUid = uid
        } else if (first != uid) {
            throw SecurityException("caller uid=$uid, first caller uid=$first")
        }
    }

    override fun getServerUid(): Int {
        enforceHost()
        return Process.myUid()
    }

    override fun getSeContext(): String {
        enforceHost()
        return runCatching {
            val selinux = Class.forName("android.os.SELinux")
            selinux.getMethod("getContext").invoke(null) as String
        }.getOrDefault("unknown")
    }

    override fun bindUserService(className: String, version: Int): IBinder? {
        enforceHost()

        userServices[className]?.let { binder ->
            if (binder.isBinderAlive) {
                Log.d(TAG, "reuse user service $className")
                return binder
            }
            userServices.remove(className)
        }

        val binder = UserServiceLoader.load(className) ?: return null
        userServices[className] = binder
        Log.i(TAG, "created user service $className (version=$version, pkg=$hostPackage)")
        return binder
    }

    override fun exit() {
        enforceHost()
        Log.i(TAG, "exit requested by host")
        System.exit(0)
    }

    private companion object {
        const val TAG = "ShellBridge"
    }
}

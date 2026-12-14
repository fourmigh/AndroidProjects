package org.caojun.shizuku.server

import android.content.Intent
import android.os.IBinder
import android.util.Log

/**
 * 在 shell 进程里按类名实例化宿主的 UserService。
 *
 * 服务端与 UserService 在同一个 APK/同一个 classloader 下，直接 Class.forName 即可，
 * 不需要额外构造 PathClassLoader。
 */
internal object UserServiceLoader {

    private const val TAG = "ShellBridge"

    fun load(className: String): IBinder? {
        return runCatching {
            val clazz = Class.forName(className)
            val instance = clazz.getDeclaredConstructor().newInstance()

            // 绝大多数 UserService 直接继承 AIDL Stub，本身就是 IBinder。
            if (instance is IBinder) {
                return instance
            }

            // 兼容以 android.app.Service 形式实现的 UserService。
            // 注意：这种写法需要宿主自己保证 Service 已 attach Context，阶段 A 暂不展开。
            val onBind = clazz.getMethod("onBind", Intent::class.java)
            onBind.invoke(instance, Intent()) as? IBinder
        }.onFailure {
            Log.w(TAG, "load user service $className failed", it)
        }.getOrNull()
    }
}

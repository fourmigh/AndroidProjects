package org.caojun.lanlink

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executor

/** 把回调投递到 Android 主线程的 Executor。 */
class MainThreadExecutor : Executor {
    private val handler = Handler(Looper.getMainLooper())

    override fun execute(command: Runnable) {
        handler.post(command)
    }
}

/**
 * Android 侧入口：把身份存储、广播、发现和收发组装在一起。
 * 业务层只需要：注册路由、起停服务、发现设备、配对、请求。
 */
class LanLink(
    context: Context,
    private val serviceType: String,
    defaultDeviceName: String,
    prefsName: String = "lanlink",
) {
    private val appContext = context.applicationContext
    val store: LanLinkStore = LanLinkStore(
        PrefsLanLinkStorage(appContext, prefsName),
        defaultDeviceName,
    )
    private val mainExecutor = MainThreadExecutor()
    val client: LanLinkClient = LanLinkClient(store, mainExecutor)
    val discovery: LanLinkDiscovery = LanLinkDiscovery(appContext, serviceType)

    fun createServer(): LanLinkServer = LanLinkServer(
        store = store,
        serviceType = serviceType,
        advertiser = NsdAdvertiser(appContext, serviceType),
        callbackExecutor = mainExecutor,
    )
}

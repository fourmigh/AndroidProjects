package org.caojun.shizuku.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 通过 mDNS 找无线调试端口。
 *
 * 无线调试开启后会广播 `_adb-tls-connect._tcp`；点“使用配对码配对设备”时会额外
 * 广播 `_adb-tls-pairing._tcp`。端口每次开关都会变，所以每次都重新发现。
 *
 * NsdManager 同一时间只允许一个 resolve，这里用队列串行处理。
 */
internal class AdbMdns(context: Context) {

    data class Endpoint(val host: String, val port: Int)

    private val manager: NsdManager? =
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    /** 阻塞等待一个端点，超时返回 null。调用方需要在 IO 线程执行。 */
    fun await(serviceType: String, timeoutMs: Long): Endpoint? {
        val nsd = manager ?: return null
        val session = Session(nsd)
        val started = runCatching {
            nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, session)
        }.onFailure {
            Log.w(TAG, "discoverServices $serviceType failed", it)
        }.isSuccess
        if (!started) return null

        return try {
            session.await(timeoutMs)
        } finally {
            runCatching { nsd.stopServiceDiscovery(session) }
        }
    }

    private class Session(private val nsd: NsdManager) :
        NsdManager.DiscoveryListener, NsdManager.ResolveListener {

        private val latch = CountDownLatch(1)
        private val lock = Any()
        private val pending = ArrayDeque<NsdServiceInfo>()
        private var resolving = false

        @Volatile
        private var endpoint: Endpoint? = null

        fun await(timeoutMs: Long): Endpoint? {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            return endpoint
        }

        override fun onDiscoveryStarted(serviceType: String) = Unit

        override fun onDiscoveryStopped(serviceType: String) = Unit

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "start discovery failed: $serviceType error=$errorCode")
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            val first = synchronized(lock) {
                pending.addLast(serviceInfo)
                if (resolving) return
                resolving = true
                pending.removeFirstOrNull()
            }
            if (first != null) resolve(first)
        }

        override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            Log.w(TAG, "resolve failed: ${serviceInfo.serviceName} error=$errorCode")
            next()
        }

        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
            @Suppress("DEPRECATION")
            val address = serviceInfo.host
            val host = address?.hostAddress
            // 本机 mDNS 有时解析到 127.0.0.1，有时解析到 wlan 地址；
            // 两种都能连上 adbd，所以不排除回环地址。
            if (!host.isNullOrBlank()) {
                Log.d(TAG, "resolved ${serviceInfo.serviceName} -> $host:${serviceInfo.port}")
                endpoint = Endpoint(host, serviceInfo.port)
                latch.countDown()
            }
            next()
        }

        private fun next() {
            val service = synchronized(lock) {
                pending.removeFirstOrNull().also { if (it == null) resolving = false }
            }
            if (service != null) resolve(service)
        }

        @Suppress("DEPRECATION")
        private fun resolve(serviceInfo: NsdServiceInfo) {
            runCatching { nsd.resolveService(serviceInfo, this) }.onFailure {
                Log.w(TAG, "resolveService failed", it)
                next()
            }
        }
    }

    private companion object {
        const val TAG = "ShellBridge"
    }
}

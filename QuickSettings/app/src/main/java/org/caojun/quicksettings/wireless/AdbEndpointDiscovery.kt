package org.caojun.quicksettings.wireless

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import java.net.Inet4Address

/** 无线调试 mDNS 广播出来的一个连接端点。 */
data class AdbEndpoint(
    val host: String,
    val port: Int,
    /** true = 配对端口（`adb pair`），false = 连接端口（`adb connect`）。 */
    val pairing: Boolean,
)

/**
 * 通过 mDNS 发现无线调试的随机端口。
 *
 * 无线调试开启后，系统会广播 `_adb-tls-connect._tcp`（已配对连接）
 * 和 `_adb-tls-pairing._tcp`（首次配对）。端口每次开启都会变，所以不做缓存。
 */
class AdbEndpointDiscovery(context: Context) {

    private val appContext = context.applicationContext
    private val nsd: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val queue = ArrayDeque<Pending>()
    private val found = LinkedHashMap<String, AdbEndpoint>()
    private var resolving = false
    private var started = false
    private var callback: ((List<AdbEndpoint>) -> Unit)? = null

    private data class Pending(val info: NsdServiceInfo, val pairing: Boolean)

    /** 开始发现；重复调用不会重复注册，只补发当前结果。 */
    fun start(onResult: (List<AdbEndpoint>) -> Unit) {
        callback = onResult
        if (started) {
            onResult(found.values.toList())
            return
        }
        val manager = nsd ?: return
        started = true
        discover(manager, TYPE_CONNECT, pairing = false)
        discover(manager, TYPE_PAIRING, pairing = true)
    }

    fun stop() {
        started = false
        callback = null
        listeners.forEach { listener ->
            runCatching { nsd?.stopServiceDiscovery(listener) }
        }
        listeners.clear()
        queue.clear()
        found.clear()
        resolving = false
    }

    private fun discover(manager: NsdManager, type: String, pairing: Boolean) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                synchronized(queue) {
                    queue.addLast(Pending(serviceInfo, pairing))
                }
                pump(manager)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                // 重新开关无线调试时端口会变，等下一次 found 覆盖。
                Log.d(TAG, "service lost: ${serviceInfo.serviceName}")
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "start discovery failed: $serviceType error=$errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "stop discovery failed: $serviceType error=$errorCode")
            }
        }
        listeners += listener
        runCatching {
            manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            Log.w(TAG, "discoverServices failed: $type", it)
        }
    }

    /** NsdManager 同一时间只允许一个 resolve，这里串行处理。 */
    private fun pump(manager: NsdManager) {
        if (resolving) return
        val pending = synchronized(queue) { queue.removeFirstOrNull() } ?: return
        resolving = true
        @Suppress("DEPRECATION")
        manager.resolveService(
            pending.info,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "resolve failed: ${serviceInfo.serviceName} error=$errorCode")
                    resolving = false
                    pump(manager)
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val address = serviceInfo.host
                    val host = address?.hostAddress
                    val loopback = address?.isLoopbackAddress == true
                    if (!host.isNullOrBlank() && !loopback) {
                        val endpoint = AdbEndpoint(host, serviceInfo.port, pending.pairing)
                        found["${pending.pairing}-$host-${serviceInfo.port}"] = endpoint
                        callback?.invoke(found.values.toList())
                    }
                    resolving = false
                    pump(manager)
                }
            }
        )
    }

    companion object {
        private const val TAG = "AdbEndpointDiscovery"
        private const val TYPE_CONNECT = "_adb-tls-connect._tcp"
        private const val TYPE_PAIRING = "_adb-tls-pairing._tcp"

        /** 当前网络的 IPv4 地址，用于拼 `adb connect ip:port`。 */
        fun localIpAddress(context: Context): String? {
            val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
            val network = manager.activeNetwork ?: return null
            val properties = manager.getLinkProperties(network) ?: return null
            val addresses = properties.linkAddresses.map { it.address }
            val ipv4 = addresses.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            return (ipv4 ?: addresses.firstOrNull { !it.isLoopbackAddress })?.hostAddress
        }
    }
}

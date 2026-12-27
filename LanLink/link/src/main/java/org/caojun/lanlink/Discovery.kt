package org.caojun.lanlink

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

/** Android NSD（Bonjour）服务广播：服务端监听启动后调用。 */
class NsdAdvertiser(context: Context, private val serviceType: String) : ServiceAdvertiser {
    private val nsd = context.applicationContext
        .getSystemService(Context.NSD_SERVICE) as NsdManager
    private var registrationListener: NsdManager.RegistrationListener? = null

    override fun start(serviceName: String, port: Int, deviceId: String): Boolean {
        stop()
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName.ifBlank { "WebFilm" }
            this.serviceType = this@NsdAdvertiser.serviceType
            this.port = port
            setAttribute("v", "1")
            setAttribute("id", deviceId)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        return try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            registrationListener = listener
            true
        } catch (error: Exception) {
            false
        }
    }

    override fun stop() {
        val listener = registrationListener
        registrationListener = null
        if (listener != null) {
            runCatching { nsd.unregisterService(listener) }
        }
    }
}

/**
 * 局域网设备发现（NSD/Bonjour 浏览）。找到的服务逐个解析，解析成功后回调设备列表。
 * 回调在 NSD 回调线程（通常是主线程）触发。
 */
class LanLinkDiscovery(context: Context, private val serviceType: String) {
    private val nsd = context.applicationContext
        .getSystemService(Context.NSD_SERVICE) as NsdManager
    private val lock = Any()
    private val peers = LinkedHashMap<String, LinkPeer>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var started = false
    private var callback: ((List<LinkPeer>) -> Unit)? = null

    fun start(onChanged: (List<LinkPeer>) -> Unit) {
        stop()
        callback = onChanged
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(service: NsdServiceInfo) {
                synchronized(lock) { resolveQueue.addLast(service) }
                pumpResolve()
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val changed = synchronized(lock) {
                    peers.remove(service.serviceName) != null ||
                        peers.entries.removeAll { it.value.deviceName == service.serviceName }
                }
                if (changed) notifyChanged()
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                stop()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        discoveryListener = listener
        started = true
        runCatching {
            nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            started = false
            discoveryListener = null
        }
    }

    fun stop() {
        val listener = discoveryListener
        val wasStarted = started
        discoveryListener = null
        started = false
        callback = null
        if (listener != null && wasStarted) {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        synchronized(lock) {
            peers.clear()
            resolveQueue.clear()
            resolving = false
        }
    }

    @Suppress("DEPRECATION")
    private fun pumpResolve() {
        val next: NsdServiceInfo
        synchronized(lock) {
            if (resolving) return
            next = resolveQueue.removeFirstOrNull() ?: return
            resolving = true
        }
        val listener = object : NsdManager.ResolveListener {
            override fun onServiceResolved(info: NsdServiceInfo) {
                val id = info.attributes?.get("id")?.toString(Charsets.UTF_8).orEmpty()
                val host = info.host?.hostAddress.orEmpty()
                if (host.isNotEmpty() && info.port > 0) {
                    val key = id.ifBlank { info.serviceName ?: host }
                    val peer = LinkPeer(
                        deviceId = id,
                        deviceName = info.serviceName.orEmpty().ifBlank { host },
                        host = host,
                        port = info.port,
                    )
                    synchronized(lock) { peers[key] = peer }
                    notifyChanged()
                }
                finishResolve()
            }

            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                finishResolve()
            }
        }
        try {
            nsd.resolveService(next, listener)
        } catch (error: Exception) {
            finishResolve()
        }
    }

    private fun finishResolve() {
        synchronized(lock) { resolving = false }
        pumpResolve()
    }

    private fun notifyChanged() {
        val snapshot = synchronized(lock) { peers.values.sortedBy { it.deviceName } }
        callback?.invoke(snapshot)
    }
}

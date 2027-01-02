package org.caojun.webfilm.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.caojun.lanlink.LanLink
import org.caojun.lanlink.LanLinkDiscovery
import org.caojun.lanlink.LanLinkException
import org.caojun.lanlink.LanLinkReason
import org.caojun.lanlink.LinkPeer
import org.caojun.lanlink.PairingListener
import org.caojun.lanlink.PairingSession
import org.caojun.lanlink.TrustedDevice
import org.caojun.webfilm.web.BrowserController

/**
 * WebFilm 的观看历史同步业务（Android 端作为同步发起方）。
 *
 * 通讯、发现、数字比对配对、加密通道都在 `LanLink` 模块里；
 * 这里只负责把 PlayerKit 的历史快照发到 `history/sync` 路由并合并返回结果，
 * 以及决定什么时候同步。
 */
class HistorySyncManager(context: Context, private val controller: BrowserController) {

    companion object {
        const val SERVICE_TYPE = "_webfilm-sync._tcp"
        const val ROUTE = "history/sync"
        const val LANLINK_PREFS = "webfilm_lanlink"

        fun defaultDeviceName(): String =
            "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android" }

        private const val PREFS = "webfilm_sync"
        private const val KEY_AUTO_SYNC = "auto_sync"
        private const val KEY_LAST_SYNC = "last_sync_text"
        private const val KEY_ADDR_PREFIX = "addr_"
        private const val AUTO_SYNC_INTERVAL_MS = 60_000L
        private const val DISCOVERY_UI_TIMEOUT_MS = 15_000L
        private const val SYNC_REQUEST_TIMEOUT_MS = 20_000L
    }

    private val appContext = context.applicationContext
    private val lan = LanLink(
        context = appContext,
        serviceType = SERVICE_TYPE,
        defaultDeviceName = defaultDeviceName(),
        prefsName = LANLINK_PREFS,
    )
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** 设置页展示用发现；同步找地址用另一个实例，互不干扰。 */
    private val uiDiscovery = LanLinkDiscovery(appContext, SERVICE_TYPE)
    private val syncDiscovery = LanLinkDiscovery(appContext, SERVICE_TYPE)

    var autoSync: Boolean by mutableStateOf(prefs.getBoolean(KEY_AUTO_SYNC, true))
        private set
    var pairedDevices: List<TrustedDevice> by mutableStateOf(lan.store.trustedDevices)
        private set
    var discovered: List<LinkPeer> by mutableStateOf(emptyList())
        private set
    var discovering: Boolean by mutableStateOf(false)
        private set
    var syncing: Boolean by mutableStateOf(false)
        private set
    var statusText: String by mutableStateOf("")
        private set
    var lastSyncText: String by mutableStateOf(prefs.getString(KEY_LAST_SYNC, "").orEmpty())
        private set
    var pairingPeerName: String? by mutableStateOf(null)
        private set
    var pairingSas: String? by mutableStateOf(null)
        private set

    private var pairingSession: PairingSession? = null
    private var pairingAddress: Pair<String, Int>? = null
    private var foreground = false
    private var tickerJob: Job? = null
    private var syncJob: Job? = null
    private var discoveryJob: Job? = null
    private var lastSyncedVersion = -1L

    // ---------------------------------------------------------------- 生命周期触发

    /** 回到前台：若本地历史有变化（或从未同步）且在同一局域网，自动同步。 */
    fun onForeground() {
        foreground = true
        refreshPaired()
        stopDiscovery()
        if (autoSync) syncNow(silent = true)
        if (tickerJob?.isActive != true) {
            tickerJob = scope.launch {
                while (isActive) {
                    delay(AUTO_SYNC_INTERVAL_MS)
                    // 不只看本地有没有变化：也定时把 Mac 端的新进度拉回来
                    if (foreground && autoSync && onLocalNetwork()) {
                        syncNow(silent = true)
                    }
                }
            }
        }
    }

    /** 离开前台：把还没同步的进度顺手推一次。 */
    fun onBackground() {
        foreground = false
        stopDiscovery()
        if (pairingSas != null) cancelPairing()
        if (autoSync && onLocalNetwork() && hasPendingChanges()) {
            syncNow(silent = true)
        }
    }

    fun onDestroy() {
        tickerJob?.cancel()
        discoveryJob?.cancel()
        syncJob?.cancel()
        uiDiscovery.stop()
        syncDiscovery.stop()
    }

    // ---------------------------------------------------------------- 设置与状态

    fun updateAutoSync(enabled: Boolean) {
        autoSync = enabled
        prefs.edit().putBoolean(KEY_AUTO_SYNC, enabled).apply()
        if (enabled) syncNow(silent = true)
    }

    fun refreshPaired() {
        pairedDevices = lan.store.trustedDevices
    }

    fun unpair(device: TrustedDevice) {
        lan.store.removeTrusted(device.deviceId)
        prefs.edit().remove(KEY_ADDR_PREFIX + device.deviceId).apply()
        pairedDevices = lan.store.trustedDevices
        statusText = "已移除 ${device.deviceName}"
    }

    /** 是否连接着 Wi-Fi / 有线局域网（移动网络下不自动同步）。 */
    fun onLocalNetwork(): Boolean {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun hasPendingChanges(): Boolean = controller.historyVersion() != lastSyncedVersion

    // ---------------------------------------------------------------- 查找与配对

    fun startDiscovery() {
        discovering = true
        discovered = emptyList()
        discoveryJob?.cancel()
        uiDiscovery.start { peers ->
            scope.launch {
                if (discovering) discovered = peers
            }
        }
        discoveryJob = scope.launch {
            delay(DISCOVERY_UI_TIMEOUT_MS)
            if (discovering) stopDiscovery()
        }
    }

    fun stopDiscovery() {
        discovering = false
        discoveryJob?.cancel()
        discoveryJob = null
        uiDiscovery.stop()
    }

    fun pair(peer: LinkPeer) {
        if (peer.host.isBlank() || peer.port !in 1..65535) {
            statusText = "设备地址无效"
            return
        }
        stopDiscovery()
        val displayName = peer.deviceName.ifBlank { peer.host }
        pairingPeerName = displayName
        pairingSas = null
        pairingAddress = peer.host to peer.port
        statusText = "正在连接 $displayName…"
        val listener = object : PairingListener {
            override fun onSas(session: PairingSession, sas: String) {
                pairingSas = sas
                statusText = "请比对手机和 Mac 上显示的 6 位数字"
            }

            override fun onPaired(session: PairingSession, device: TrustedDevice) {
                pairingSas = null
                pairingSession = null
                pairingAddress?.let { rememberAddress(device.deviceId, it.first, it.second) }
                pairedDevices = lan.store.trustedDevices
                statusText = "已与 ${device.deviceName} 配对"
                syncNow(silent = true)
            }

            override fun onRejected(session: PairingSession, reason: String) {
                pairingSas = null
                pairingSession = null
                statusText = reason.ifBlank { "已取消配对" }
            }

            override fun onFailed(session: PairingSession, error: LanLinkException) {
                pairingSas = null
                pairingSession = null
                statusText = errorText(error)
            }
        }
        pairingSession = lan.client.startPairing(
            host = peer.host,
            port = peer.port,
            peerName = displayName,
            timeoutMs = 120_000L,
            listener = listener,
        )
    }

    /** 手动填 `IP:端口`（端口省略时用默认 51888）。 */
    fun pairManual(input: String) {
        val text = input.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .trimEnd('/')
        if (text.isBlank()) {
            statusText = "请输入 Mac 的地址，例如 192.168.1.23:51888"
            return
        }
        val host: String
        val port: Int
        if (text.contains(":")) {
            val index = text.lastIndexOf(':')
            host = text.substring(0, index).trim('[', ']')
            port = text.substring(index + 1).toIntOrNull() ?: 0
        } else {
            host = text
            port = 51888
        }
        if (host.isBlank() || port !in 1..65535) {
            statusText = "地址格式应为 IP:端口，例如 192.168.1.23:51888"
            return
        }
        pair(LinkPeer(deviceName = host, host = host, port = port))
    }

    fun approvePairing() {
        pairingSession?.approve()
    }

    fun cancelPairing() {
        pairingSession?.reject()
        pairingSession = null
        pairingSas = null
        pairingPeerName = null
        statusText = "已取消配对"
    }

    // ---------------------------------------------------------------- 同步

    /**
     * 立即同步到所有已配对设备。silent = true 时用于自动同步：
     * 成功不弹提示，失败才把原因写到状态栏。
     */
    fun syncNow(silent: Boolean = false) {
        if (syncJob?.isActive == true) return
        val targets = lan.store.trustedDevices
        if (targets.isEmpty()) {
            if (!silent) statusText = "还没有配对的 Mac，先查找并配对"
            return
        }
        if (!onLocalNetwork()) {
            if (!silent) statusText = "请先连接和 Mac 相同的 Wi-Fi"
            return
        }
        syncJob = scope.launch {
            syncing = true
            if (!silent) statusText = "正在同步…"
            val syncedNames = mutableListOf<String>()
            var lastError: LanLinkException? = null
            for (device in targets) {
                try {
                    val address = resolveAddress(device)
                    if (address == null) {
                        lastError = LanLinkException(LanLinkReason.UNREACHABLE, "没有找到 ${device.deviceName}")
                        continue
                    }
                    // 快照在 IO 前取好；合并和刷新在下一轮主线程循环里做
                    val payload = controller.encodeHistorySnapshot(controller.historyForSync())
                        .toByteArray(Charsets.UTF_8)
                    val response = withContext(Dispatchers.IO) {
                        lan.client.request(
                            host = address.first,
                            port = address.second,
                            route = ROUTE,
                            payload = payload,
                            timeoutMs = SYNC_REQUEST_TIMEOUT_MS,
                        )
                    }
                    val merged = controller.decodeHistorySnapshot(String(response, Charsets.UTF_8))
                        ?: throw LanLinkException(LanLinkReason.HANDLER_ERROR, "Mac 返回的数据无法解析")
                    controller.mergeHistoryFromSync(merged)
                    rememberAddress(device.deviceId, address.first, address.second)
                    syncedNames.add(device.deviceName)
                } catch (error: LanLinkException) {
                    lastError = error
                } catch (error: Throwable) {
                    lastError = LanLinkException(LanLinkReason.INTERNAL, error.message ?: "同步失败")
                }
            }
            syncing = false
            pairedDevices = lan.store.trustedDevices
            if (syncedNames.isNotEmpty()) {
                val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                lastSyncText = "上次同步：${syncedNames.joinToString("、")} · $time"
                prefs.edit().putString(KEY_LAST_SYNC, lastSyncText).apply()
                lastSyncedVersion = controller.historyVersion()
                statusText = when {
                    lastError != null -> "部分同步完成：${errorText(lastError)}"
                    silent -> statusText
                    else -> "已同步：两端历史已合并"
                }
            } else if (lastError != null) {
                statusText = errorText(lastError)
            }
        }
    }

    /** 无线触摸板复用同步的地址缓存和发现逻辑，返回已配对 Mac 的可达地址。 */
    suspend fun resolveAddressForTouchpad(device: TrustedDevice): Pair<String, Int>? =
        resolveAddress(device)

    /** 先试上次记住的地址，连不上再用 Bonjour 找一次。 */
    private suspend fun resolveAddress(device: TrustedDevice): Pair<String, Int>? {
        prefs.getString(KEY_ADDR_PREFIX + device.deviceId, null)?.let { saved ->
            val parts = saved.split("|")
            val port = parts.getOrNull(1)?.toIntOrNull()
            if (parts.size == 2 && parts[0].isNotBlank() && port != null && port in 1..65535) {
                val reachable = withContext(Dispatchers.IO) {
                    runCatching {
                        Socket().use { socket ->
                            socket.connect(InetSocketAddress(parts[0], port), 1500)
                        }
                    }.isSuccess
                }
                if (reachable) return parts[0] to port
            }
        }
        val peer = discoverPeer(device.deviceId, 3500L) ?: return null
        if (peer.host.isBlank() || peer.port <= 0) return null
        rememberAddress(device.deviceId, peer.host, peer.port)
        return peer.host to peer.port
    }

    private suspend fun discoverPeer(deviceId: String, timeoutMs: Long): LinkPeer? {
        val found = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<LinkPeer?> { continuation ->
                syncDiscovery.start { peers ->
                    val hit = peers.firstOrNull { it.deviceId == deviceId }
                    if (hit != null && continuation.isActive) continuation.resume(hit)
                }
                continuation.invokeOnCancellation { syncDiscovery.stop() }
            }
        }
        syncDiscovery.stop()
        return found
    }

    private fun rememberAddress(deviceId: String, host: String, port: Int) {
        prefs.edit().putString(KEY_ADDR_PREFIX + deviceId, "$host|$port").apply()
    }

    fun errorText(error: LanLinkException): String = when (error.reason) {
        LanLinkReason.TIMEOUT -> "连接超时，请确认 Mac 上的 WebFilm 已开启同步服务且在同一 Wi-Fi"
        LanLinkReason.UNREACHABLE -> "没有找到 Mac，请确认在同一 Wi-Fi 且 Mac 上的同步服务已开启"
        LanLinkReason.NOT_PAIRED -> "配对已失效，请在 Mac 上移除该设备后重新配对"
        LanLinkReason.PAIRING_CLOSED -> "Mac 上的同步服务没有开启"
        LanLinkReason.REJECTED -> error.message ?: "配对已被拒绝"
        LanLinkReason.AUTHENTICATION_FAILED, LanLinkReason.AUTH_FAILED -> "身份校验失败，请重新配对"
        LanLinkReason.HANDLER_ERROR -> "同步失败：${error.message ?: "Mac 处理失败"}"
        else -> error.message ?: "同步失败"
    }
}

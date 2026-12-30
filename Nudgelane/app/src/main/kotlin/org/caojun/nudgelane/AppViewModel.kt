package org.caojun.nudgelane

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.caojun.mihomokit.ControllerInfoFactory
import org.caojun.mihomokit.MihomoVpn
import org.caojun.mihomokit.VpnOptions
import org.caojun.mihomokit.VpnState
import org.caojun.nudgelane.core.config.ControllerEndpoint
import org.caojun.nudgelane.core.config.MihomoConfigBuilder
import org.caojun.nudgelane.core.outline.OutlineError
import org.caojun.nudgelane.core.outline.OutlineKey
import org.caojun.nudgelane.core.outline.OutlineKeyParser
import org.caojun.nudgelane.core.outline.OutlineParseResult
import org.caojun.nudgelane.data.ProfileRepository
import org.caojun.nudgelane.data.SecureStore
import org.caojun.nudgelane.data.WhitelistRepository

data class InstalledApp(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
)

sealed interface ImportOutcome {
    data class Saved(val key: OutlineKey, val vpnWasStopped: Boolean) : ImportOutcome
    data class Rejected(val error: OutlineError, val detail: String?) : ImportOutcome
}

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val profileRepository = ProfileRepository(SecureStore(app))
    private val whitelistRepository = WhitelistRepository(app)

    /**
     * 设备上已安装且始终加入代理名单的 Google 组件；固定项不可取消，
     * 避免 Google Play 商店因缺少 Google Play 服务/服务框架而无法使用。
     */
    val fixedPackages: Set<String> = FIXED_PACKAGES.filter(::isPackageInstalled).toSet()

    private val _profile = MutableStateFlow(profileRepository.load())
    val profile: StateFlow<OutlineKey?> = _profile.asStateFlow()

    private val _whitelist = MutableStateFlow<Set<String>>(emptySet())
    val whitelist: StateFlow<Set<String>> = _whitelist.asStateFlow()

    val vpnState: StateFlow<VpnState> = MihomoVpn.state

    private val _apps = MutableStateFlow<List<InstalledApp>>(emptyList())
    val apps: StateFlow<List<InstalledApp>> = _apps.asStateFlow()

    private val _appsLoading = MutableStateFlow(true)
    val appsLoading: StateFlow<Boolean> = _appsLoading.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var reconnectJob: Job? = null

    /** 用户期望保持连接；用于在自动重连过程中区分用户是否已主动断开。 */
    private var keepConnected = false

    init {
        val saved = whitelistRepository.load()
        val merged = saved + fixedPackages
        if (merged != saved) whitelistRepository.save(merged)
        _whitelist.value = merged
        if (isVpnActive()) {
            keepConnected = true
            if (merged != saved) scheduleReconnect()
        }
        viewModelScope.launch(Dispatchers.IO) { loadInstalledApps() }
    }

    fun importKey(raw: String): ImportOutcome {
        return when (val result = OutlineKeyParser.parse(raw)) {
            is OutlineParseResult.Failure -> ImportOutcome.Rejected(result.error, result.detail)
            is OutlineParseResult.Success -> {
                profileRepository.save(result.key)
                _profile.value = result.key
                keepConnected = false
                reconnectJob?.cancel()
                val active = isVpnActive()
                if (active) MihomoVpn.stop(app)
                ImportOutcome.Saved(result.key, active)
            }
        }
    }

    fun connect() {
        val key = _profile.value
        if (key == null) {
            emit(app.getString(R.string.message_no_key))
            return
        }
        if (_whitelist.value.isEmpty()) {
            emit(app.getString(R.string.message_empty_whitelist))
            return
        }
        keepConnected = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val controller = ControllerInfoFactory.ephemeral()
                val dir = MihomoVpn.homeDir(app)
                // DIAGNOSTIC: optional override of the proxy list from files/mihomo/debug_allowed.txt
                val debugAllowed = File(dir, "debug_allowed.txt")
                val proxyPackages = if (debugAllowed.isFile) {
                    debugAllowed.readLines().map { it.trim() }.filter { it.isNotEmpty() }
                } else {
                    _whitelist.value.toList()
                }
                val yaml = MihomoConfigBuilder.build(
                    key = key,
                    controller = ControllerEndpoint(controller.host, controller.port, controller.secret),
                    proxyPackages = proxyPackages,
                    enableIpv6 = false, // DIAGNOSTIC: match CMFA default (IPv6 off)
                )
                File(dir, "config.yaml").writeText(yaml)
                MihomoVpn.start(
                    context = app,
                    configYaml = yaml,
                    controller = controller,
                    options = VpnOptions(
                        sessionName = app.getString(R.string.app_name),
                        enableIpv6 = false, // DIAGNOSTIC: match CMFA default (IPv6 off)
                        // 全量 VPN：由内核按包名（PROCESS-NAME 规则）决定代理或直连
                        proxyPackages = proxyPackages,
                    ),
                )
            } catch (t: Throwable) {
                emit(app.getString(R.string.message_connect_error, t.message ?: t.javaClass.simpleName))
            }
        }
    }

    fun disconnect() {
        keepConnected = false
        reconnectJob?.cancel()
        MihomoVpn.stop(app)
    }

    fun setWhitelisted(packageName: String, enabled: Boolean) {
        // 固定的 Google 组件不允许取消
        if (packageName in fixedPackages) return
        val updated = if (enabled) _whitelist.value + packageName else _whitelist.value - packageName
        _whitelist.value = updated
        whitelistRepository.save(updated)
        if (!isVpnActive()) return
        if (updated.isEmpty()) {
            // 名单为空不再满足连接条件，直接断开
            disconnect()
            return
        }
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        // allowed-apps 需要重建 VPN 才能生效；短暂防抖避免连续勾选多次重连
        reconnectJob?.cancel()
        reconnectJob = viewModelScope.launch {
            delay(300)
            withContext(NonCancellable) {
                if (!keepConnected || _profile.value == null || _whitelist.value.isEmpty()) {
                    return@withContext
                }
                if (isVpnActive()) {
                    MihomoVpn.stop(app)
                    withTimeoutOrNull(3000) {
                        MihomoVpn.state.first { it is VpnState.Disconnected }
                    }
                }
                if (keepConnected) connect()
            }
        }
    }

    private fun isVpnActive(): Boolean {
        val state = MihomoVpn.state.value
        return state is VpnState.Connected || state is VpnState.Connecting
    }

    fun onVpnPermissionDenied() {
        emit(app.getString(R.string.message_vpn_permission_denied))
    }

    fun onNotificationPermissionDenied() {
        emit(app.getString(R.string.message_notification_denied))
    }

    fun emit(message: String) {
        _messages.tryEmit(message)
    }

    private fun loadInstalledApps() {
        val pm = app.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        val seen = HashSet<String>()
        val collator = Collator.getInstance(Locale.getDefault())
        val launcherEntries = resolved.asSequence()
            .mapNotNull { info ->
                val pkg = info.activityInfo.packageName
                if (pkg == app.packageName || !seen.add(pkg)) return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                val icon = runCatching { info.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                InstalledApp(pkg, label, icon)
            }
        // 固定包（Google Play 服务/服务框架）通常没有桌面图标，需要单独补入列表
        val fixedEntries = fixedPackages.asSequence()
            .filter { it !in seen }
            .mapNotNull { pkg ->
                val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                val icon = runCatching { info.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                InstalledApp(pkg, label, icon)
            }
        val entries = (launcherEntries + fixedEntries)
            .sortedWith(
                compareBy<InstalledApp> { it.packageName !in fixedPackages }
                    .thenBy(collator) { it.label }
            )
            .toList()
        _apps.value = entries
        _appsLoading.value = false
    }

    private fun isPackageInstalled(packageName: String): Boolean =
        runCatching { app.packageManager.getPackageInfo(packageName, 0) }.isSuccess

    private companion object {
        val FIXED_PACKAGES = listOf(
            "com.android.vending",
            "com.google.android.gms",
            "com.google.android.gsf",
        )
    }
}

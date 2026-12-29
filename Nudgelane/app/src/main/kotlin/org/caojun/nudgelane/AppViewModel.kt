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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.caojun.mihomokit.ControllerInfoFactory
import org.caojun.mihomokit.MihomoVpn
import org.caojun.mihomokit.VpnOptions
import org.caojun.mihomokit.VpnState
import org.caojun.nudgelane.core.config.ControllerEndpoint
import org.caojun.nudgelane.core.config.MihomoConfigBuilder
import org.caojun.nudgelane.core.config.TunDefaults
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

    private val _profile = MutableStateFlow(profileRepository.load())
    val profile: StateFlow<OutlineKey?> = _profile.asStateFlow()

    private val _whitelist = MutableStateFlow(whitelistRepository.load())
    val whitelist: StateFlow<Set<String>> = _whitelist.asStateFlow()

    val vpnState: StateFlow<VpnState> = MihomoVpn.state

    private val _apps = MutableStateFlow<List<InstalledApp>>(emptyList())
    val apps: StateFlow<List<InstalledApp>> = _apps.asStateFlow()

    private val _appsLoading = MutableStateFlow(true)
    val appsLoading: StateFlow<Boolean> = _appsLoading.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var reconnectJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) { loadInstalledApps() }
    }

    fun importKey(raw: String): ImportOutcome {
        return when (val result = OutlineKeyParser.parse(raw)) {
            is OutlineParseResult.Failure -> ImportOutcome.Rejected(result.error, result.detail)
            is OutlineParseResult.Success -> {
                profileRepository.save(result.key)
                _profile.value = result.key
                val active = MihomoVpn.state.value.let {
                    it is VpnState.Connected || it is VpnState.Connecting
                }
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
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val controller = ControllerInfoFactory.ephemeral()
                // 获取当前底层网络接口名（如 wlan0 / rmnet_data3），供内核出站绑定
                val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
                val interfaceName = runCatching {
                    cm?.getLinkProperties(cm.activeNetwork)?.interfaceName
                }.getOrNull()
                val yaml = MihomoConfigBuilder.build(
                    key = key,
                    controller = ControllerEndpoint(controller.host, controller.port, controller.secret),
                    tun = TunDefaults(
                        enableIpv6 = true,
                        mtu = VpnOptions.DEFAULT_MTU,
                    ),
                    interfaceName = interfaceName,
                )
                val dir = MihomoVpn.homeDir(app)
                File(dir, "config.yaml").writeText(yaml)
                MihomoVpn.start(
                    context = app,
                    configYaml = yaml,
                    controller = controller,
                    options = VpnOptions(
                        sessionName = app.getString(R.string.app_name),
                        // 只有名单内应用进入 VPN；名单外应用由系统直接放行
                        allowedPackages = _whitelist.value.toList(),
                    ),
                )
            } catch (t: Throwable) {
                emit(app.getString(R.string.message_connect_error, t.message ?: t.javaClass.simpleName))
            }
        }
    }

    fun disconnect() {
        MihomoVpn.stop(app)
    }

    fun setWhitelisted(packageName: String, enabled: Boolean) {
        val updated = if (enabled) _whitelist.value + packageName else _whitelist.value - packageName
        _whitelist.value = updated
        whitelistRepository.save(updated)
        val state = MihomoVpn.state.value
        if (state is VpnState.Connected || state is VpnState.Connecting) {
            // allowed-apps 需要重建 VPN 才能生效；短暂防抖避免连续勾选多次重连
            reconnectJob?.cancel()
            reconnectJob = viewModelScope.launch {
                delay(300)
                val current = MihomoVpn.state.value
                if (current is VpnState.Connected || current is VpnState.Connecting) {
                    MihomoVpn.stop(app)
                    withTimeoutOrNull(3000) {
                        MihomoVpn.state.first { it is VpnState.Disconnected }
                    }
                }
                if (_profile.value != null) connect()
            }
        }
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
        val entries = resolved.asSequence()
            .mapNotNull { info ->
                val pkg = info.activityInfo.packageName
                if (pkg == app.packageName || !seen.add(pkg)) return@mapNotNull null
                val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
                val icon = runCatching { info.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                InstalledApp(pkg, label, icon)
            }
            .sortedWith(compareBy(collator) { it.label })
            .toList()
        _apps.value = entries
        _appsLoading.value = false
    }
}

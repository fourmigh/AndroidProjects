package org.caojun.quicksettings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.caojun.quicksettings.shizuku.ShizukuHelper
import org.caojun.quicksettings.shizuku.ShizukuReturn
import org.caojun.shizuku.ShizukuState
import org.caojun.shizuku.autoreturn.ShizukuLaunchResult
import org.caojun.quicksettings.wireless.AdbEndpoint
import org.caojun.quicksettings.wireless.AdbEndpointDiscovery
import org.caojun.quicksettings.wireless.WirelessDebugging

data class UiState(
    val enabled: Boolean = false,
    val developmentSettingsEnabled: Boolean = true,
    val canWrite: Boolean = false,
    val shizuku: ShizukuState = ShizukuState.NOT_INSTALLED,
    val localIp: String? = null,
    val connectEndpoint: AdbEndpoint? = null,
    val pairingEndpoint: AdbEndpoint? = null,
    val busy: Boolean = false,
    val message: String? = null,
) {
    val connectCommand: String?
        get() {
            val endpoint = connectEndpoint ?: return null
            val host = localIp ?: endpoint.host
            return "adb connect $host:${endpoint.port}"
        }

    val pairCommand: String?
        get() {
            val endpoint = pairingEndpoint ?: return null
            val host = localIp ?: endpoint.host
            return "adb pair $host:${endpoint.port}"
        }

    /** 只断开这一台设备，避免电脑端残留重复条目。 */
    val disconnectCommand: String?
        get() {
            val endpoint = connectEndpoint ?: return null
            val host = localIp ?: endpoint.host
            return "adb disconnect $host:${endpoint.port}"
        }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val shizuku = ShizukuHelper(app)
    private val discovery = AdbEndpointDiscovery(app)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val observer = WirelessDebugging.registerObserver(app) { refresh() }

    init {
        shizuku.addPermissionResultListener { granted ->
            refresh()
            if (granted) {
                _state.update { it.copy(message = "Shizuku 已授权，点开关即可一键切换") }
            }
        }
        shizuku.addBinderListener(
            onBinderAvailable = { refresh() },
            onBinderDead = { refresh() },
        )
        refresh()
    }

    fun refresh() {
        val enabled = WirelessDebugging.isEnabled(app)
        _state.update {
            it.copy(
                enabled = enabled,
                developmentSettingsEnabled = WirelessDebugging.isDevelopmentSettingsEnabled(app),
                canWrite = WirelessDebugging.canWrite(app),
                shizuku = shizuku.state(),
                localIp = AdbEndpointDiscovery.localIpAddress(app),
            )
        }
        if (enabled) {
            startDiscovery()
        } else {
            discovery.stop()
            _state.update { it.copy(connectEndpoint = null, pairingEndpoint = null) }
        }
    }

    fun toggle(target: Boolean) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            val ok = runCatching { performToggle(target) }.getOrDefault(false)
            refresh()
            val canWrite = WirelessDebugging.canWrite(app)
            _state.update {
                it.copy(
                    busy = false,
                    message = when {
                        ok -> null
                        !canWrite && shizuku.state() != ShizukuState.READY ->
                            "需要先授权 Shizuku 才能一键切换，也可用下方按钮打开系统页面手动切换"
                        !canWrite -> "授权未生效，可重试一次，或到系统页面手动切换"
                        else -> "切换失败，请到系统无线调试页确认"
                    },
                )
            }
        }
    }

    /** 手动执行一次授权（不开关）。 */
    fun authorize() {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            val ok = shizuku.grantWriteSecureSettings()
            refresh()
            _state.update {
                it.copy(
                    busy = false,
                    message = if (ok) {
                        "已获得系统设置权限，之后可一键切换"
                    } else {
                        grantFailureMessage(shizuku.state())
                    },
                )
            }
        }
    }

    fun requestShizukuPermission() {
        shizuku.requestPermission(REQUEST_SHIZUKU_PERMISSION)
    }

    fun openShizuku(): ShizukuLaunchResult {
        val result = ShizukuReturn.launchShizuku()
        if (result == ShizukuLaunchResult.FAILED) {
            _state.update { it.copy(message = "未找到 Shizuku，请先安装并激活") }
        }
        return result
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }

    fun notify(text: String) {
        _state.update { it.copy(message = text) }
    }

    override fun onCleared() {
        WirelessDebugging.unregister(app, observer)
        discovery.stop()
        shizuku.release()
        super.onCleared()
    }

    private suspend fun performToggle(target: Boolean): Boolean {
        if (!WirelessDebugging.canWrite(app)) {
            if (!shizuku.grantWriteSecureSettings()) return false
        }
        return WirelessDebugging.setEnabled(app, target)
    }

    private fun startDiscovery() {
        discovery.start { endpoints ->
            val localIp = _state.value.localIp
            fun pick(pairing: Boolean): AdbEndpoint? {
                val candidates = endpoints.filter { it.pairing == pairing }
                return candidates.firstOrNull { localIp != null && it.host == localIp }
                    ?: candidates.firstOrNull()
            }
            _state.update {
                it.copy(
                    connectEndpoint = pick(pairing = false),
                    pairingEndpoint = pick(pairing = true),
                )
            }
        }
    }

    private fun grantFailureMessage(state: ShizukuState): String = when (state) {
        ShizukuState.NOT_INSTALLED -> "未安装 Shizuku，无法一键切换"
        ShizukuState.NOT_RUNNING -> "Shizuku 未运行，请先打开并激活"
        ShizukuState.PERMISSION_DENIED -> "请在 Shizuku 中允许本应用"
        ShizukuState.READY -> "授权失败，请重试或到系统页面手动切换"
    }

    companion object {
        const val REQUEST_SHIZUKU_PERMISSION = 1001
    }
}

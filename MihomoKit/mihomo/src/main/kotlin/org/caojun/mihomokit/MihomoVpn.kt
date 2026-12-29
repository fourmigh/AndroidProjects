package org.caojun.mihomokit

import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * MihomoKit 的对外入口：负责启动/停止基于 VpnService + mihomo 的 VPN，
 * 并暴露连接状态流。宿主只负责提供 YAML 配置、控制器地址与界面。
 */
object MihomoVpn {

    private val _state = MutableStateFlow<VpnState>(VpnState.Disconnected)
    val state: StateFlow<VpnState> = _state.asStateFlow()

    internal const val ACTION_START = "org.caojun.mihomokit.action.START"
    internal const val ACTION_STOP = "org.caojun.mihomokit.action.STOP"
    internal const val EXTRA_CONFIG_YAML = "extra.config_yaml"
    internal const val EXTRA_CONTROLLER_HOST = "extra.controller_host"
    internal const val EXTRA_CONTROLLER_PORT = "extra.controller_port"
    internal const val EXTRA_CONTROLLER_SECRET = "extra.controller_secret"
    internal const val EXTRA_SESSION_NAME = "extra.session_name"
    internal const val EXTRA_MTU = "extra.mtu"
    internal const val EXTRA_ENABLE_IPV6 = "extra.enable_ipv6"
    internal const val EXTRA_ALLOWED_PACKAGES = "extra.allowed_packages"
    internal const val EXTRA_NOTIFICATION_TITLE = "extra.notification_title"
    internal const val EXTRA_NOTIFICATION_TEXT = "extra.notification_text"

    /**
     * 返回系统 VPN 授权 Intent；为 null 表示已经授权。
     * 宿主需在 Activity 中通过 ActivityResult 启动它以获得用户同意。
     */
    fun createPrepareIntent(context: Context): Intent? = VpnService.prepare(context)

    /** 内核 home 目录：rule-provider 等相对路径文件都放在这里。 */
    fun homeDir(context: Context): File =
        File(context.applicationContext.filesDir, "mihomo").apply { mkdirs() }

    /**
     * 启动连接。调用前需确保 [createPrepareIntent] 返回 null（已授权）。
     * 状态会异步更新为 [VpnState.Connecting] / [VpnState.Connected] / [VpnState.Failed]。
     */
    fun start(
        context: Context,
        configYaml: String,
        controller: ControllerInfo,
        options: VpnOptions = VpnOptions(),
    ) {
        val app = context.applicationContext
        _state.value = VpnState.Connecting
        val intent = Intent(app, MihomoVpnService::class.java).apply {
            action = ACTION_START
            putExtra(EXTRA_CONFIG_YAML, configYaml)
            putExtra(EXTRA_CONTROLLER_HOST, controller.host)
            putExtra(EXTRA_CONTROLLER_PORT, controller.port)
            putExtra(EXTRA_CONTROLLER_SECRET, controller.secret)
            putExtra(EXTRA_SESSION_NAME, options.sessionName)
            putExtra(EXTRA_MTU, options.mtu)
            putExtra(EXTRA_ENABLE_IPV6, options.enableIpv6)
            putStringArrayListExtra(EXTRA_ALLOWED_PACKAGES, ArrayList(options.allowedPackages))
            putExtra(EXTRA_NOTIFICATION_TITLE, options.notificationTitle)
            putExtra(EXTRA_NOTIFICATION_TEXT, options.notificationText)
        }
        ContextCompat.startForegroundService(app, intent)
    }

    /** 请求断开连接；服务销毁时会停止内核。 */
    fun stop(context: Context) {
        val app = context.applicationContext
        if (_state.value is VpnState.Disconnected || _state.value is VpnState.Failed) {
            // 仍确保残留的服务被停止
            app.stopService(Intent(app, MihomoVpnService::class.java))
            return
        }
        val stopIntent = Intent(app, MihomoVpnService::class.java).setAction(ACTION_STOP)
        val sent = runCatching { app.startService(stopIntent) }.isSuccess
        if (!sent) {
            app.stopService(Intent(app, MihomoVpnService::class.java))
        }
    }

    internal fun publish(state: VpnState) {
        _state.value = state
    }
}

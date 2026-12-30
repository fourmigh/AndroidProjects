package org.caojun.mihomokit

/** mihomo external-controller 的 loopback 地址与访问密钥。 */
data class ControllerInfo(
    val host: String = "127.0.0.1",
    val port: Int,
    val secret: String,
) {
    val baseUrl: String get() = "http://$host:$port"
}

/** 建立 VPN 时可调的参数；默认值与 mihomo 内核侧的 TUN 参数保持一致。 */
data class VpnOptions(
    val sessionName: String = "Nudgelane",
    val mtu: Int = 1500,
    val enableIpv6: Boolean = true,
    /**
     * 需要走代理的应用包名。VPN 为全量模式（除宿主自身外所有应用进入 TUN），
     * 内核按包名（PROCESS-NAME 规则）决定这些应用走代理，其余应用直连。
     */
    val proxyPackages: List<String> = emptyList(),
    val notificationTitle: String? = null,
    val notificationText: String? = null,
) {
    companion object {
        const val TUN_GATEWAY4 = "172.19.0.1"
        const val TUN_PREFIX4 = 30
        const val TUN_DNS4 = "8.8.8.8"
        const val TUN_GATEWAY6 = "fdfe:dcba:9876::1"
        const val TUN_PREFIX6 = 126
        const val TUN_DNS6 = "fdfe:dcba:9876::2"
        const val DEFAULT_MTU = 1500
    }
}

sealed interface VpnState {
    data object Disconnected : VpnState
    data object Connecting : VpnState
    data class Connected(val controller: ControllerInfo) : VpnState
    data class Failed(val reason: String) : VpnState
}

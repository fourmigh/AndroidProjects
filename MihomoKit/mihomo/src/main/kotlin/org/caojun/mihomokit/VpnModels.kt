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
    val mtu: Int = 9000,
    val enableIpv6: Boolean = true,
    /** 进入 VPN 的应用包名（系统级 allowed-apps）；宿主自身包名会自动加入，名单外应用完全绕过 VPN。 */
    val allowedPackages: List<String> = emptyList(),
    val notificationTitle: String? = null,
    val notificationText: String? = null,
) {
    companion object {
        const val TUN_GATEWAY4 = "172.19.0.1"
        const val TUN_PREFIX4 = 30
        const val TUN_DNS4 = "172.19.0.2"
        const val TUN_GATEWAY6 = "fdfe:dcba:9876::1"
        const val TUN_PREFIX6 = 126
        const val TUN_DNS6 = "fdfe:dcba:9876::2"
        const val DEFAULT_MTU = 9000
    }
}

sealed interface VpnState {
    data object Disconnected : VpnState
    data object Connecting : VpnState
    data class Connected(val controller: ControllerInfo) : VpnState
    data class Failed(val reason: String) : VpnState
}

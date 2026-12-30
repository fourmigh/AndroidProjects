package org.caojun.nudgelane.core.config

import org.caojun.nudgelane.core.outline.OutlineKey

/** mihomo 控制器地址与密钥；应用内只监听 loopback。 */
data class ControllerEndpoint(
    val host: String = "127.0.0.1",
    val port: Int,
    val secret: String,
)

/**
 * 生成白名单模式的 mihomo 配置。
 *
 * 名单内应用由系统 VpnService 的 allowed-apps 放进 VPN，进入内核的流量全部走代理；
 * 名单外应用与客户端自身由系统直接放行，不经过内核。
 */
object MihomoConfigBuilder {

    private const val PROXY_GROUP_NAME = "PROXY"
    private const val PROXY_NODE_NAME = "Outline"
    private const val DNS_PORT = 1053
    private const val MATCH_DIRECT = "MATCH,DIRECT"

    private val DNS_SERVERS = listOf("223.5.5.5", "119.29.29.29")
    private val PACKAGE_NAME_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    fun isValidPackageName(packageName: String): Boolean = PACKAGE_NAME_REGEX.matches(packageName)

    fun build(
        key: OutlineKey,
        controller: ControllerEndpoint,
        proxyPackages: Collection<String> = emptyList(),
        enableIpv6: Boolean = true,
        mixedPort: Int = 0,
    ): String = buildString {
        append("mixed-port: ").append(mixedPort).append('\n')
        append("allow-lan: false\n")
        append("bind-address: 127.0.0.1\n")
        append("mode: rule\n")
        append("log-level: warning\n")
        append("ipv6: ").append(enableIpv6).append('\n')
        // DIAGNOSTIC: disable process lookup to see whether the resolver breaks connections
        append("find-process-mode: off\n")
        append("unified-delay: true\n")
        // 持久化 fake-ip 映射，避免重连后系统/浏览器缓存的旧 fake-ip 找不到对应域名
        append("profile:\n")
        append("  store-fake-ip: true\n")
        append("  store-selected: true\n")
        append("external-controller: ").append(quote("${controller.host}:${controller.port}")).append('\n')
        append("secret: ").append(quote(controller.secret)).append('\n')
        append("dns:\n")
        append("  enable: true\n")
        append("  listen: 127.0.0.1:").append(DNS_PORT).append('\n')
        append("  ipv6: ").append(enableIpv6).append('\n')
        append("  enhanced-mode: fake-ip\n")
        append("  fake-ip-range: 198.18.0.1/16\n")
        append("  fake-ip-filter:\n")
        append("    - '+.lan'\n")
        append("    - '+.local'\n")
        append("    - 'localhost.ptlogin2.qq.com'\n")
        append("  default-nameserver:\n")
        for (server in DNS_SERVERS) append("    - ").append(server).append('\n')
        append("  nameserver:\n")
        for (server in DNS_SERVERS) append("    - ").append(server).append('\n')
        append("  proxy-server-nameserver:\n")
        for (server in DNS_SERVERS) append("    - ").append(server).append('\n')
        append("tun:\n")
        append("  enable: true\n")
        append("  stack: gvisor\n")
        append("  auto-route: false\n")
        append("  auto-detect-interface: false\n")
        append("  dns-hijack:\n")
        append("    - 'any:53'\n")
        append("proxies:\n")
        append("  - name: ").append(quote(PROXY_NODE_NAME)).append('\n')
        append("    type: ss\n")
        append("    server: ").append(quote(key.host)).append('\n')
        append("    port: ").append(key.port).append('\n')
        append("    cipher: ").append(quote(key.method)).append('\n')
        append("    password: ").append(quote(key.password)).append('\n')
        append("    udp: true\n")
        append("proxy-groups:\n")
        append("  - name: ").append(quote(PROXY_GROUP_NAME)).append('\n')
        append("    type: select\n")
        append("    proxies:\n")
        append("      - ").append(quote(PROXY_NODE_NAME)).append('\n')
        append("rules:\n")
        val packages = proxyPackages.asSequence()
            .map { it.trim() }
            .filter(::isValidPackageName)
            .distinct()
            .sorted()
            .toList()
        for (pkg in packages) {
            append("  - ").append(quote("PROCESS-NAME,$pkg,$PROXY_GROUP_NAME")).append('\n')
        }
        append("  - ").append(quote(MATCH_DIRECT)).append('\n')
    }

    /** YAML 双引号字符串转义。 */
    internal fun quote(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') {
                    append("\\x").append(ch.code.toString(16).padStart(2, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }
}

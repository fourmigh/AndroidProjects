package org.caojun.nudgelane.core.config

/**
 * 白名单模式（方案 B）：名单内应用由系统 VpnService allowed-apps 放进 VPN，
 * 因此进入 mihomo 的流量直接全部走代理，不再需要内核按进程匹配规则。
 */
object RuleProviderBuilder {

    const val PROVIDER_NAME = "app-whitelist"
    const val PROVIDER_FILE_NAME = "app-whitelist.yaml"
    const val PROXY_POLICY = "PROXY"

    val RULES: List<String> = listOf(
        "MATCH,$PROXY_POLICY",
    )

    private val PACKAGE_NAME_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

    fun isValidPackageName(packageName: String): Boolean = PACKAGE_NAME_REGEX.matches(packageName)

    /** 生成 rule-provider 的 payload 行（不含 YAML 包装），排序去重保证输出稳定。 */
    fun buildPayload(packages: Collection<String>): List<String> =
        packages.asSequence()
            .map { it.trim() }
            .filter { isValidPackageName(it) }
            .distinct()
            .sorted()
            .map { "PROCESS-NAME,$it" }
            .toList()

    /** 生成 mihomo `type: file, behavior: classical` 规则提供者文件内容。 */
    fun render(packages: Collection<String>): String {
        val payload = buildPayload(packages)
        if (payload.isEmpty()) return "payload: []\n"
        return buildString {
            append("payload:\n")
            for (line in payload) {
                append("  - '").append(line).append("'\n")
            }
        }
    }
}

/** 控制器地址与密钥；应用内只监听 loopback。 */
data class ControllerEndpoint(
    val host: String = "127.0.0.1",
    val port: Int,
    val secret: String,
)

/** tun 参数需与 VpnService 侧建立的接口保持一致。 */
data class TunDefaults(
    val enableIpv6: Boolean = true,
    val mtu: Int = 9000,
)

/** 生成白名单模式的 mihomo 配置。 */
object MihomoConfigBuilder {

    private const val PROXY_GROUP_NAME = "PROXY"
    private const val PROXY_NODE_NAME = "Outline"
    const val DNS_PORT = 1053

    private val DNS_SERVERS = listOf("223.5.5.5", "119.29.29.29")

    fun build(
        key: org.caojun.nudgelane.core.outline.OutlineKey,
        controller: ControllerEndpoint,
        tun: TunDefaults = TunDefaults(),
        interfaceName: String? = null,
    ): String = buildString {
        append("mixed-port: 0\n")
        append("allow-lan: false\n")
        append("bind-address: 127.0.0.1\n")
        append("mode: rule\n")
        append("log-level: warning\n")
        append("ipv6: ").append(if (tun.enableIpv6) "true" else "false").append('\n')
        // 名单由 VpnService allowed-apps 决定，内核无需按进程匹配
        append("find-process-mode: off\n")
        // 内核出站 socket 直接绑定到底层网络接口（Android per-app VPN 下用底层网卡直连）
        if (!interfaceName.isNullOrBlank()) {
            append("interface-name: ").append(quote(interfaceName)).append('\n')
        }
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
        append("  ipv6: ").append(if (tun.enableIpv6) "true" else "false").append('\n')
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
        for (rule in RuleProviderBuilder.RULES) {
            append("  - ").append(quote(rule)).append('\n')
        }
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

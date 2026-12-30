package org.caojun.nudgelane.core

import org.caojun.nudgelane.core.config.ControllerEndpoint
import org.caojun.nudgelane.core.config.MihomoConfigBuilder
import org.caojun.nudgelane.core.outline.OutlineKey
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MihomoConfigBuilderTest {

    @Test
    fun fullTunnelConfigUsesProcessRulesAndDirectFallback() {
        val key = OutlineKey(
            host = "example.com",
            port = 443,
            method = "aes-256-gcm",
            password = "p\"a\\ss\nword",
            name = "Test",
        )
        val yaml = MihomoConfigBuilder.build(
            key,
            ControllerEndpoint(port = 19090, secret = "token123"),
            proxyPackages = listOf("com.example.app", "com.android.vending", "invalid package"),
        )
        assertTrue(yaml.contains("mode: rule\n"))
        assertTrue(yaml.contains("find-process-mode: always\n"))
        assertTrue(yaml.contains("enhanced-mode: fake-ip\n"))
        assertTrue(yaml.contains("profile:\n  store-fake-ip: true\n  store-selected: true\n"))
        assertTrue(yaml.contains("external-controller: \"127.0.0.1:19090\"\n"))
        assertTrue(yaml.contains("secret: \"token123\"\n"))
        assertTrue(yaml.contains("server: \"example.com\"\n"))
        assertTrue(yaml.contains("cipher: \"aes-256-gcm\"\n"))
        assertTrue(yaml.contains("password: \"p\\\"a\\\\ss\\nword\"\n"))
        assertFalse(yaml.contains("rule-providers:"))
        assertTrue(yaml.contains("  - \"PROCESS-NAME,com.android.vending,PROXY\"\n"))
        assertTrue(yaml.contains("  - \"PROCESS-NAME,com.example.app,PROXY\"\n"))
        assertTrue(yaml.contains("  - \"MATCH,DIRECT\"\n"))
        assertFalse(yaml.contains("invalid package"))
        // 不再使用旧的白名单规则或按国家/规则集分流
        assertFalse(yaml.contains("MATCH,PROXY"))
        assertFalse(yaml.contains("GEOIP"))
        assertFalse(yaml.contains("RULE-SET"))
        assertFalse(yaml.contains("interface-name"))
    }
}

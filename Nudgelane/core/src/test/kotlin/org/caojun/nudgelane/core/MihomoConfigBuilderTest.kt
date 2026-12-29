package org.caojun.nudgelane.core

import org.caojun.nudgelane.core.config.ControllerEndpoint
import org.caojun.nudgelane.core.config.MihomoConfigBuilder
import org.caojun.nudgelane.core.outline.OutlineKey
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MihomoConfigBuilderTest {

    @Test
    fun whitelistModeConfigContainsExpectedRules() {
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
        )
        assertTrue(yaml.contains("mode: rule\n"))
        assertTrue(yaml.contains("find-process-mode: off\n"))
        assertTrue(yaml.contains("enhanced-mode: fake-ip\n"))
        assertTrue(yaml.contains("profile:\n  store-fake-ip: true\n  store-selected: true\n"))
        assertTrue(yaml.contains("external-controller: \"127.0.0.1:19090\"\n"))
        assertTrue(yaml.contains("secret: \"token123\"\n"))
        assertTrue(yaml.contains("server: \"example.com\"\n"))
        assertTrue(yaml.contains("cipher: \"aes-256-gcm\"\n"))
        assertTrue(yaml.contains("password: \"p\\\"a\\\\ss\\nword\"\n"))
        assertFalse(yaml.contains("rule-providers:"))
        assertTrue(yaml.contains("  - \"MATCH,PROXY\"\n"))
        // 不再包含旧的“国内直连、其余代理”或按进程匹配的白名单规则
        assertFalse(yaml.contains("GEOIP"))
        assertFalse(yaml.contains("MATCH,DIRECT"))
        assertFalse(yaml.contains("RULE-SET"))
    }
}

package org.caojun.quicksettings.settings

import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCatalogTest {

    @Test
    fun `search matches title`() {
        val results = SettingsCatalog.search("蓝牙")
        assertTrue(results.any { it.id == "bluetooth" })
    }

    @Test
    fun `search matches keywords`() {
        val results = SettingsCatalog.search("wifi")
        assertTrue(results.any { it.id == "wifi" })
    }

    @Test
    fun `search is case insensitive`() {
        val results = SettingsCatalog.search("NFC")
        assertTrue(results.any { it.id == "nfc" })
    }

    @Test
    fun `blank query returns all entries`() {
        assertTrue(SettingsCatalog.search("").size == SettingsCatalog.entries.size)
    }

    @Test
    fun `unknown query returns empty`() {
        assertTrue(SettingsCatalog.search("不存在的设置项").isEmpty())
    }

    @Test
    fun `every group has at least one entry`() {
        SettingsCatalog.groups.forEach { group ->
            assertTrue("group $group is empty", SettingsCatalog.inGroup(group).isNotEmpty())
        }
    }

    @Test
    fun `entry ids are unique`() {
        val ids = SettingsCatalog.entries.map { it.id }
        assertTrue(ids.size == ids.distinct().size)
    }
}

package org.caojun.nudgelane.core

import java.io.File
import org.caojun.nudgelane.core.config.RuleProviderBuilder
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleVectorsTest {

    private fun vectorFile(relative: String): File {
        val root = System.getProperty("nudgelane.shared.dir")
            ?: error("nudgelane.shared.dir system property is not set")
        val file = File(root, relative)
        assertTrue("missing vector file: ${file.absolutePath}", file.isFile)
        return file
    }

    @Test
    fun ruleProviderMatchesSharedVectors() {
        val json = JSONObject(vectorFile("vectors/rules/whitelist.json").readText())
        assertEquals(json.getString("providerName"), RuleProviderBuilder.PROVIDER_NAME)
        val rules = json.getJSONArray("rules")
        assertEquals((0 until rules.length()).map { rules.getString(it) }, RuleProviderBuilder.RULES)

        val cases = json.getJSONArray("cases")
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val name = case.getString("name")
            val input = case.getJSONArray("packages")
            val packages = (0 until input.length()).map { input.getString(it) }
            val expected = case.getJSONArray("expectPayload")
            val expectedPayload = (0 until expected.length()).map { expected.getString(it) }
            assertEquals(name, expectedPayload, RuleProviderBuilder.buildPayload(packages))

            val rendered = RuleProviderBuilder.render(packages)
            for (line in expectedPayload) {
                assertTrue("$name: rendered provider missing $line", rendered.contains("- '$line'\n"))
            }
            if (expectedPayload.isEmpty()) {
                assertEquals("$name: empty provider", "payload: []\n", rendered)
            }
        }
    }
}

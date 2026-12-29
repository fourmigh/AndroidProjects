package org.caojun.nudgelane.core

import java.io.File
import org.caojun.nudgelane.core.outline.OutlineError
import org.caojun.nudgelane.core.outline.OutlineKeyParser
import org.caojun.nudgelane.core.outline.OutlineParseResult
import org.caojun.nudgelane.core.outline.OutlineWarning
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineVectorsTest {

    private fun vectorFile(relative: String): File {
        val root = System.getProperty("nudgelane.shared.dir")
            ?: error("nudgelane.shared.dir system property is not set")
        val file = File(root, relative)
        assertTrue("missing vector file: ${file.absolutePath}", file.isFile)
        return file
    }

    @Test
    fun parserMatchesSharedVectors() {
        val json = JSONObject(vectorFile("vectors/outline/v1.json").readText())
        val cases = json.getJSONArray("cases")
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val name = case.getString("name")
            val result = OutlineKeyParser.parse(case.getString("input"))
            if (case.has("expectError")) {
                val expected = OutlineError.entries.first { it.wire == case.getString("expectError") }
                assertTrue("$name: expected failure $expected but was $result", result is OutlineParseResult.Failure)
                assertEquals(name, expected, (result as OutlineParseResult.Failure).error)
            } else {
                val expect = case.getJSONObject("expect")
                assertTrue("$name: expected success but was $result", result is OutlineParseResult.Success)
                val key = (result as OutlineParseResult.Success).key
                assertEquals(name, expect.getString("host"), key.host)
                assertEquals(name, expect.getInt("port"), key.port)
                assertEquals(name, expect.getString("method"), key.method)
                assertEquals(name, expect.getString("password"), key.password)
                assertEquals(name, expect.getString("name"), key.name)
                val warningsJson = expect.getJSONArray("warnings")
                val expectedWarnings = (0 until warningsJson.length()).map { OutlineWarning.fromWire(warningsJson.getString(it)) }
                assertEquals(name, expectedWarnings, key.warnings)
            }
        }
    }
}

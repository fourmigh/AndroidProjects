package org.caojun.yitang

import org.caojun.yitang.data.CityParser
import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.City
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CityParserTest {

    private fun parse(body: String): List<City> = when (val r = CityParser.parse(body)) {
        is AmapResult.Ok -> r.value
        is AmapResult.Err -> throw AssertionError("解析失败：${r.info}")
    }

    @Test
    fun `直辖市返回 citycode`() {
        val body = """
            {"status":"1","info":"OK","districts":[
              {"adcode":"310000","citycode":"021","name":"上海市","level":"province"}
            ]}
        """.trimIndent()
        assertEquals(listOf(City("上海市", "021")), parse(body))
    }

    @Test
    fun `过滤没有 citycode 的项并按 code 去重`() {
        val body = """
            {"status":"1","info":"OK","districts":[
              {"adcode":"320000","citycode":[],"name":"江苏省"},
              {"adcode":"320500","citycode":"0512","name":"苏州市"},
              {"adcode":"320500","citycode":"0512","name":"苏州市"}
            ]}
        """.trimIndent()
        assertEquals(listOf(City("苏州市", "0512")), parse(body))
    }

    @Test
    fun `错误响应返回 Err`() {
        val r = CityParser.parse("""{"status":"0","info":"INVALID_USER_KEY","infocode":"10001"}""")
        assertTrue(r is AmapResult.Err)
        assertEquals(AmapErrorKind.KEY, (r as AmapResult.Err).kind)
    }
}

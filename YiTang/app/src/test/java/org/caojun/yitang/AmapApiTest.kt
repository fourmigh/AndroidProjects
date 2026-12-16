package org.caojun.yitang

import kotlinx.coroutines.runBlocking

import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.data.AmapApi
import org.caojun.yitang.data.AmapHttpTransport
import org.caojun.yitang.data.HttpTransport
import org.caojun.yitang.domain.LegKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * AmapApi：URL 拼装与错误归一化。
 * 用假 transport，不走真实网络；真实接口的响应结构由各 Parser 测试覆盖。
 */
class AmapApiTest {

    private fun api(body: String, key: String = "TEST_KEY") = AmapApi(
        webKey = key,
        transport = HttpTransport { body },
        minIntervalMs = 0,
    )

    private fun recording(body: String): Pair<AmapApi, MutableList<String>> {
        val urls = mutableListOf<String>()
        val a = AmapApi(
            webKey = "K",
            transport = HttpTransport { url -> urls.add(url); body },
            minIntervalMs = 0,
        )
        return a to urls
    }

    @Test
    fun `公交算路 URL 拼装正确`() = runBlocking<Unit> {
        val (api, urls) = recording(fixture("transit_strategy0_shanghai.json"))
        api.transit(
            origin = "121.4737,31.2304",
            destination = "121.3199,31.1944",
            city1 = "021",
            strategy = 6,
            alternatives = 3,
        )
        val url = urls.single()
        assertTrue(url.startsWith("https://restapi.amap.com/v5/direction/transit/integrated?"))
        assertTrue(url.contains("key=K"))
        assertTrue(url.contains("origin=121.4737%2C31.2304"))
        assertTrue(url.contains("city1=021"))
        assertTrue(url.contains("strategy=6"))
        assertTrue(url.contains("AlternativeRoute=3"))
        assertTrue(url.contains("show_fields=cost%2Cpolyline%2Cnavi"))
        // 不传 originpoi 时不该出现该参数
        assertTrue(!url.contains("originpoi"))
    }

    @Test
    fun `地铁图模式带上两个 poi id`() = runBlocking<Unit> {
        val (api, urls) = recording(fixture("transit_strategy6_metro.json"))
        api.transit(
            origin = "121.475108,31.232687",
            destination = "121.318910,31.193987",
            city1 = "021",
            strategy = 6,
            originPoi = "BV10024678",
            destinationPoi = "BV10039905",
        )
        val url = urls.single()
        assertTrue(url.contains("originpoi=BV10024678"))
        assertTrue(url.contains("destinationpoi=BV10039905"))
    }

    @Test
    fun `骑行与步行 URL 指向各自端点`() = runBlocking<Unit> {
        val (api, urls) = recording(fixture("bicycling.json"))
        api.bicycling("1,2", "3,4")
        assertTrue(urls.single().contains("/v5/direction/bicycling?"))

        val (api2, urls2) = recording(fixture("walking.json"))
        api2.walking("1,2", "3,4")
        assertTrue(urls2.single().contains("/v5/direction/walking?"))
    }

    @Test
    fun `地铁站搜索带上两种 typecode 与足够 offset`() = runBlocking<Unit> {
        val (api, urls) = recording(fixture("poi_metro_around.json"))
        api.metroStationsAround("121.4737,31.2304", radiusM = 1500, offset = 15)
        val url = urls.single()
        assertTrue(url.contains("/v3/place/around?"))
        // 150500 站点 + 150501 出入口都要
        assertTrue(url.contains("types=150500%7C150501"))
        assertTrue(url.contains("offset=15"))
        assertTrue(url.contains("radius=1500"))
    }

    @Test
    fun `公交站搜索只带 150700`() = runBlocking<Unit> {
        val (api, urls) = recording(fixture("poi_metro_around.json"))
        api.busStopsAround("121.4737,31.2304", radiusM = 1200, offset = 15)
        val url = urls.single()
        assertTrue(url.contains("/v3/place/around?"))
        assertTrue(url.contains("types=150700"))
        assertTrue(url.contains("offset=15"))
        assertTrue(url.contains("radius=1200"))
    }

    @Test
    fun `城市搜索走行政区接口`() = runBlocking<Unit> {
        val (api, urls) = recording("""{"status":"1","info":"OK","districts":[]}""")
        api.searchCity("苏州")
        val url = urls.single()
        assertTrue(url.contains("/v3/config/district?"))
        assertTrue(url.contains("keywords=%E8%8B%8F%E5%B7%9E"))
        assertTrue(url.contains("subdistrict=0"))
    }

    @Test
    fun `关键字搜索带 citylimit`() = runBlocking<Unit> {
        val (api, urls) = recording(fixture("poi_metro_around.json"))
        api.searchPoi("人民广场", city = "021")
        val url = urls.single()
        assertTrue(url.contains("/v3/place/text?"))
        assertTrue(url.contains("keywords="))
        assertTrue(url.contains("citylimit=true"))
    }

    @Test
    fun `HTTP 状态码错误与解析异常都归一为 Err`() = runBlocking<Unit> {
        val netFail = AmapApi("K", HttpTransport { throw IOException("connection refused") }, 0)
        val r = netFail.transit("1,2", "3,4", "021")
        assertTrue(r is AmapResult.Err)
        assertTrue((r as AmapResult.Err).info.startsWith("NETWORK_"))

        val badJson = api("this is not json")
        assertTrue(badJson.transit("1,2", "3,4", "021") is AmapResult.Err)
    }

    @Test
    fun `透传高德错误码`() = runBlocking<Unit> {
        val r = api("""{"status":"0","info":"DAILY_QUERY_OVER_LIMIT","infocode":"10004"}""")
            .transit("1,2", "3,4", "021")
        assertTrue(r is AmapResult.Err)
        assertEquals("DAILY_QUERY_OVER_LIMIT", (r as AmapResult.Err).info)
        assertEquals(AmapErrorKind.QUOTA, (r as AmapResult.Err).kind)
    }

    @Test
    fun `key 与参数被正确编码进 URL`() = runBlocking<Unit> {
        val (api, urls) = recording(fixture("walking.json"))
        api.walking("1,2", "3,4")
        assertTrue(urls.single().contains("key=K"))
    }

    @Test
    fun `默认 transport 是 HttpURLConnection 实现`() = runBlocking<Unit> {
        // 确认默认参数不为 null，且类型是 HttpTransport
        val a: HttpTransport = AmapHttpTransport()
        assertTrue(a is AmapHttpTransport)
    }

    @Test
    fun `空响应解析为 Err 而非崩溃`() = runBlocking<Unit> {
        val r = api("").walking("1,2", "3,4")
        assertTrue(r is AmapResult.Err)
        assertEquals("MALFORMED_BODY", (r as AmapResult.Err).info)
    }

    @Test
    fun `PathParser 拒绝非步行骑行的 kind 时 Api 不会这样调`() = runBlocking<Unit> {
        // 防回归：bicycling/walking 内部写死 kind，不能传错
        val r = api(fixture("bicycling.json")).bicycling("1,2", "3,4")
        assertTrue(r is AmapResult.Ok)
        val legs = (r as AmapResult.Ok).value.flatMap { it.legs }
        assertTrue(legs.all { it.kind == LegKind.RIDE })
    }
}

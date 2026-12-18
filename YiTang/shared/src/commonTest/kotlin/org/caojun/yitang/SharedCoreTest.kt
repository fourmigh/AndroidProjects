package org.caojun.yitang

import kotlinx.coroutines.test.runTest
import org.caojun.yitang.data.CityParser
import org.caojun.yitang.data.HttpTransport
import org.caojun.yitang.data.PathParser
import org.caojun.yitang.data.PlanJson
import org.caojun.yitang.data.PoiParser
import org.caojun.yitang.data.TransitParser
import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.City
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.PoiKind
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.domain.Vehicle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 共享层（解析器 / 编解码 / 算法门面）的跨平台用例：
 * 同一份代码在 `jvmTest` 与 `jsNodeTest` 各跑一遍，防止 JS 端行为漂移。
 */
class SharedCoreTest {

    @Test
    fun cityParserFiltersMissingCityCodeAndDuplicates() {
        val body = """
            {"status":"1","info":"OK","districts":[
              {"adcode":"310000","citycode":"021","name":"上海市"},
              {"adcode":"320000","citycode":[],"name":"江苏省"},
              {"adcode":"320500","citycode":"0512","name":"苏州市"},
              {"adcode":"320500","citycode":"0512","name":"苏州市"}
            ]}
        """.trimIndent()
        val r = CityParser.parse(body)
        assertTrue(r is AmapResult.Ok, r.toString())
        assertEquals(listOf(City("上海市", "021"), City("苏州市", "0512")), r.value)
    }

    @Test
    fun cityParserErrorIsClassified() {
        val r = CityParser.parse("""{"status":"0","info":"INVALID_USER_KEY","infocode":"10001"}""")
        assertTrue(r is AmapResult.Err)
        assertEquals(AmapErrorKind.KEY, r.kind)
    }

    @Test
    fun poiParserKeepsOnlyKnownKinds() {
        val r = PoiParser.parse(TRANSIT_POIS_JSON)
        assertTrue(r is AmapResult.Ok, r.toString())
        val kinds = r.value.map { it.kind }
        assertEquals(listOf(PoiKind.STATION, PoiKind.ENTRANCE, PoiKind.BUS_STOP), kinds)
        assertEquals("P1", r.value[1].parentId)
    }

    @Test
    fun pathParserParsesBicyclingBarePolyline() {
        val r = PathParser.parse(BICYCLE_JSON, LegKind.RIDE)
        assertTrue(r is AmapResult.Ok, r.toString())
        val route = r.value.single()
        assertEquals(1200, route.distanceM)
        assertEquals(300, route.durationS)
        val leg = route.legs.single()
        assertEquals(LegKind.RIDE, leg.kind)
        assertEquals(3, leg.polyline.size)
    }

    @Test
    fun transitParserParsesWalkingAndMetro() {
        val r = TransitParser.parse(TRANSIT_JSON)
        assertTrue(r is AmapResult.Ok, r.toString())
        val route = r.value.single()
        assertEquals(0, route.transfers)
        assertEquals(1120, route.walkDistanceM) // 1000 + 120 米步行
        val transit = route.legs.filterIsInstance<org.caojun.yitang.domain.TransitLeg>().single()
        assertEquals(Vehicle.METRO, transit.vehicle)
        assertTrue(route.hasMetro)
        assertFalse(route.hasBus)
    }

    @Test
    fun settingsJsonRoundTripsAndSanitizes() {
        val text = PlanJson.defaultRideSettingsJson()
        assertEquals(RideSettings.DEFAULT, org.caojun.yitang.data.PlanCacheCodec.decodeSettingsJson(text))
        assertEquals(
            RideSettings.DEFAULT,
            org.caojun.yitang.data.PlanCacheCodec.decodeSettingsJson(text)?.sanitized(),
        )
        assertTrue(text.contains("\"transportMode\":\"ALL\""), text)
        assertTrue(text.contains("\"connectionPreference\":\"SHORTEST_DURATION\""), text)
        assertEquals(
            org.caojun.yitang.domain.ConnectionPreference.SHORTEST_DURATION,
            org.caojun.yitang.domain.ConnectionPreference.fromStoredName("BALANCED"),
        )
        assertEquals(
            org.caojun.yitang.domain.ConnectionPreference.SHORTEST_RIDE_DISTANCE,
            org.caojun.yitang.domain.ConnectionPreference.fromStoredName("SHORTEST_RIDE"),
        )
    }

    @Test
    fun planJsonPlansWithFakeTransport() = runTest {
        val transport = HttpTransport { url -> fakeHttpBody(url) }
        val raw = PlanJson.plan(PLAN_REQUEST_JSON, transport = transport, minIntervalMs = 0L)
        assertTrue(raw.contains("\"ok\":true"), raw)
        assertTrue(raw.contains("\"RIDE\""), raw)
        assertTrue(raw.contains("\"equivalentSeconds\""), raw)
        assertFalse(raw.contains("\"ok\":false"), raw)
    }

    @Test
    fun planJsonBadRequestReturnsErrorWithoutThrowing() = runTest {
        val raw = PlanJson.plan(
            """{"webKey":"","origin":{"name":"a","lng":1.0,"lat":2.0,"cityCode":"021"},"destination":{"name":"b","lng":1.1,"lat":2.1,"cityCode":"021"}}""",
            transport = HttpTransport { error("transport should not be called") },
            minIntervalMs = 0L,
        )
        assertTrue(raw.contains("\"ok\":false"), raw)
        assertTrue(raw.contains("BAD_REQUEST"), raw)
    }

    @Test
    fun transportModesAreExportedAsJsonArray() {
        assertEquals("[\"METRO\",\"BUS\",\"ALL\"]", PlanJson.transportModesJson())
    }
}

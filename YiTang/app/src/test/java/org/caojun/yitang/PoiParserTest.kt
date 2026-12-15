package org.caojun.yitang

import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.data.PoiParser
import org.caojun.yitang.domain.PoiKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 地铁站 POI 解析。
 *
 * 实测坑：types=150500 的返回会混入 150501 出入口，且 150500 常排在后面，
 * 所以请求 offset 要给足（≥10），这里再按 typecode 分类，两类都保留。
 */
class PoiParserTest {

    private fun parse(name: String) =
        when (val r = PoiParser.parse(fixture(name))) {
            is AmapResult.Ok -> r.value
            is AmapResult.Err -> throw AssertionError("解析失败：${r.info}")
        }

    @Test
    fun `返回15条且按 typecode 分类`() {
        val all = parse("poi_metro_around.json")
        assertEquals(15, all.size)

        val stations = PoiParser.stationsOnly(all)
        val entrances = PoiParser.entrancesOnly(all)
        assertEquals(1, stations.size)
        assertEquals(14, entrances.size)
        assertEquals(15, stations.size + entrances.size)

        assertTrue(stations.all { !it.isEntrance })
        assertTrue(entrances.all { it.isEntrance })
    }

    @Test
    fun `站点能拿到 id 与坐标`() {
        val station = PoiParser.stationsOnly(parse("poi_metro_around.json")).single()
        assertEquals("BV10024678", station.id)
        assertEquals("人民广场(地铁站)", station.name)
        assertEquals(121.475108, station.location.lng, 1e-6)
        assertEquals(31.232687, station.location.lat, 1e-6)
        // strategy=6 地铁图模式必须用 150500 的 id，出入口 id 会 INVALID_PARAMS
        assertFalse(station.isEntrance)
    }

    @Test
    fun `出入口带 parent 指向所属站点`() {
        val entrances = PoiParser.entrancesOnly(parse("poi_metro_around.json"))
        assertTrue(entrances.isNotEmpty())
        // 实测出入口 parent 都指向 BV10024678
        assertTrue(entrances.all { it.parentId == "BV10024678" })
        val entrance = entrances.first { it.id == "BX10026266" || it.name.contains("出入口") }
        assertEquals(121.475826, entrance.location.lng, 1e-6)
    }

    @Test
    fun `typecode 映射到 PoiKind`() {
        assertEquals(PoiKind.STATION, PoiKind.of("150500"))
        assertEquals(PoiKind.ENTRANCE, PoiKind.of("150501"))
        assertEquals(PoiKind.BUS_STOP, PoiKind.of("150700"))
        assertNull(PoiKind.of("150704"))
        assertNull(PoiKind.of("1507000"))
    }

    @Test
    fun `公交站 POI 被解析为 BUS_STOP`() {
        val body = """
            {"status":"1","info":"OK","pois":[
              {"id":"B1","typecode":"150700","name":"人民广场(公交站)","location":"121.475864,31.231029"},
              {"id":"B2","typecode":"150704","name":"某快速公交站","location":"121.474411,31.227252"},
              {"id":"B3","typecode":"150500","name":"人民广场(地铁站)","location":"121.475108,31.232687"}
            ]}
        """.trimIndent()
        val r = PoiParser.parse(body)
        assertTrue(r is AmapResult.Ok)
        val value = (r as AmapResult.Ok).value
        assertEquals(listOf("B1", "B3"), value.map { it.id })
        assertEquals(PoiKind.BUS_STOP, value.first().kind)
        assertFalse(value.first().isEntrance)
    }

    @Test
    fun `未知 typecode 被过滤`() {
        val body = """
            {"status":"1","info":"OK","pois":[
              {"id":"A","typecode":"150500","name":"站","location":"121.0,31.0"},
              {"id":"B","typecode":"050000","name":"餐厅","location":"121.0,31.0"},
              {"id":"C","typecode":"150704","name":"快速公交站","location":"121.0,31.0"},
              {"id":"D","typecode":"150501","name":"口","location":"121.0,31.0"}
            ]}
        """.trimIndent()
        val r = PoiParser.parse(body)
        assertTrue(r is AmapResult.Ok)
        val value = (r as AmapResult.Ok).value
        assertEquals(listOf("A", "D"), value.map { it.id })
        assertEquals(listOf(false, true), value.map { it.isEntrance })
    }

    @Test
    fun `脏坐标与缺 id 的条目被跳过`() {
        val body = """
            {"status":"1","info":"OK","pois":[
              {"id":"","typecode":"150500","name":"无id","location":"121.0,31.0"},
              {"id":"X","typecode":"150500","name":"坏坐标","location":"abc"},
              {"id":"Y","typecode":"150500","name":"超范围","location":"999,31.0"},
              {"id":"Z","typecode":"150500","name":"好","location":"121.0,31.0"}
            ]}
        """.trimIndent()
        val r = PoiParser.parse(body) as AmapResult.Ok
        assertEquals(listOf("Z"), r.value.map { it.id })
    }

    @Test
    fun `错误与畸形响应`() {
        val err = PoiParser.parse("""{"status":"0","info":"INVALID_USER_KEY","infocode":"10001"}""")
        assertTrue(err is AmapResult.Err)
        assertEquals("INVALID_USER_KEY", (err as AmapResult.Err).info)

        assertTrue(PoiParser.parse("oops") is AmapResult.Err)

        val empty = PoiParser.parse("""{"status":"1","info":"OK","pois":[]}""") as AmapResult.Ok
        assertTrue(empty.value.isEmpty())
    }

    @Test
    fun `空数组字段不当崩溃`() {
        // 实测 importance / biz_ext 等字段会返回 []
        val body = """
            {"status":"1","info":"OK","pois":[
              {"id":"A","typecode":"150500","name":"站","location":"121.0,31.0",
               "importance":[],"photos":[],"biz_ext":{"cost":[]},"tel":[]}
            ]}
        """.trimIndent()
        val r = PoiParser.parse(body) as AmapResult.Ok
        assertEquals(1, r.value.size)
        assertEquals("站", r.value.single().name)
    }

    // ---------- 普通 POI 搜索（起终点选点） ----------

    @Test
    fun `普通POI搜索解析名称地址与坐标`() {
        val body = """
            {"status":"1","info":"OK","pois":[
              {"id":"B001","typecode":"150200","name":"虹桥火车站","address":"申贵路1500号",
               "location":"121.3199,31.1944","citycode":"021"},
              {"id":"B002","typecode":"120000","name":"某小区","address":[],
               "location":"121.4000,31.2000","citycode":"021"}
            ]}
        """.trimIndent()
        val r = PoiParser.parsePlaces(body) as AmapResult.Ok
        assertEquals(2, r.value.size)

        val station = r.value[0]
        assertEquals("B001", station.id)
        assertEquals("虹桥火车站", station.name)
        assertEquals("申贵路1500号", station.address)
        assertEquals(121.3199, station.location.lng, 1e-6)
        assertEquals(31.1944, station.location.lat, 1e-6)
        assertEquals("021", station.cityCode)

        // address 为 [] 时归一成空串，而不是 "[...]"
        val community = r.value[1]
        assertEquals("", community.address)
    }

    @Test
    fun `普通POI搜索不过滤typecode`() {
        val body = """
            {"status":"1","info":"OK","pois":[
              {"id":"1","typecode":"050000","name":"餐厅","location":"121.0,31.0"},
              {"id":"2","typecode":"150500","name":"地铁站","location":"121.0,31.0"}
            ]}
        """.trimIndent()
        val r = PoiParser.parsePlaces(body) as AmapResult.Ok
        assertEquals("普通搜索不该按 typecode 过滤", 2, r.value.size)
    }

    @Test
    fun `普通POI搜索跳过无名无坐标条目`() {
        val body = """
            {"status":"1","info":"OK","pois":[
              {"id":"1","typecode":"050000","name":"","location":"121.0,31.0"},
              {"id":"2","typecode":"050000","name":"有名字","location":"bad"},
              {"id":"3","typecode":"050000","name":"正常","location":"121.0,31.0"}
            ]}
        """.trimIndent()
        val r = PoiParser.parsePlaces(body) as AmapResult.Ok
        assertEquals(listOf("3"), r.value.map { it.id })
    }

    @Test
    fun `普通POI搜索错误与空结果`() {
        assertTrue(PoiParser.parsePlaces("""{"status":"0","info":"INVALID_USER_KEY"}""")
            .let { it is AmapResult.Err && it.kind == AmapErrorKind.KEY })
        assertTrue(PoiParser.parsePlaces("bad json") is AmapResult.Err)
        val empty = PoiParser.parsePlaces("""{"status":"1","info":"OK","pois":[]}""") as AmapResult.Ok
        assertTrue(empty.value.isEmpty())
    }
}

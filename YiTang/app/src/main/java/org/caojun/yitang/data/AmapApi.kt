package org.caojun.yitang.data

import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.MetroStation
import org.caojun.yitang.domain.Poi
import org.caojun.yitang.domain.Route
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 传输层抽象，单测注入假实现，避免走真实网络。 */
fun interface HttpTransport {
    /** @return 响应体原文；网络失败抛 [IOException] */
    @Throws(IOException::class)
    fun get(url: String): String
}

/** 默认实现：HttpURLConnection，超时 8s / 15s。 */
class AmapHttpTransport(
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 15_000,
) : HttpTransport {
    override fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.requestMethod = "GET"
        conn.setRequestProperty("Accept", "application/json")
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw IOException("HTTP $code 无响应体")
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * 高德 Web 服务 API 客户端。
 *
 * 只覆盖本项目要用的 5 个接口，字段解析交给各 Parser。
 * Key 由外部传入（BuildConfig.AMAP_WEB_KEY），本类不读配置，
 * 这样单测可以直接 new 一个不带 key 的实例喂假响应。
 */
class AmapApi(
    private val webKey: String,
    private val transport: HttpTransport = AmapHttpTransport(),
) {
    /** 公交/地铁算路。city 用 citycode，如上海 "021"。 */
    fun transit(
        origin: String,
        destination: String,
        city1: String,
        city2: String = city1,
        strategy: Int = 0,
        alternatives: Int = 5,
        originPoi: String? = null,
        destinationPoi: String? = null,
        date: String? = null,
        time: String? = null,
    ): AmapResult<List<Route>> = get(
        url("v5/direction/transit/integrated") {
            put("origin", origin)
            put("destination", destination)
            put("city1", city1)
            put("city2", city2)
            put("strategy", strategy.toString())
            put("AlternativeRoute", alternatives.toString())
            put("show_fields", "cost,polyline,navi")
            originPoi?.let { put("originpoi", it) }
            destinationPoi?.let { put("destinationpoi", it) }
            date?.let { put("date", it) }
            time?.let { put("time", it) }
        },
    ) { TransitParser.parse(it) }

    /** 骑行算路。 */
    fun bicycling(
        origin: String,
        destination: String,
        alternatives: Int = 1,
    ): AmapResult<List<Route>> = get(
        url("v5/direction/bicycling") {
            put("origin", origin)
            put("destination", destination)
            put("alternative_route", alternatives.toString())
            put("show_fields", "cost,polyline,navi")
        },
    ) { PathParser.parse(it, org.caojun.yitang.domain.LegKind.RIDE) }

    /** 步行算路。 */
    fun walking(
        origin: String,
        destination: String,
        alternatives: Int = 1,
    ): AmapResult<List<Route>> = get(
        url("v5/direction/walking") {
            put("origin", origin)
            put("destination", destination)
            put("alternative_route", alternatives.toString())
            put("show_fields", "cost,polyline,navi")
        },
    ) { PathParser.parse(it, org.caojun.yitang.domain.LegKind.WALK) }

    /**
     * 周边找地铁站与出入口。
     *
     * 实测 `types=150500` 会混入 150501 出入口，且 150500 常被排到后面，
     * 所以 [offset] 默认给 15（README 建议 ≥10），再由 [PoiParser] 按 typecode 分类。
     */
    fun metroStationsAround(
        location: String,
        radiusM: Int = 1500,
        offset: Int = 15,
    ): AmapResult<List<MetroStation>> = get(
        url("v3/place/around") {
            put("location", location)
            put("types", "${PoiParser.TYPE_STATION}|${PoiParser.TYPE_ENTRANCE}")
            put("radius", radiusM.toString())
            put("offset", offset.toString())
            put("extensions", "base")
        },
    ) { PoiParser.parse(it) }

    /** 关键字搜索 POI（起终点选点用）。 */
    fun searchPoi(
        keywords: String,
        city: String? = null,
        offset: Int = 10,
    ): AmapResult<List<Poi>> = get(
        url("v3/place/text") {
            put("keywords", keywords)
            city?.let { put("city", it) }
            put("citylimit", "true")
            put("offset", offset.toString())
            put("extensions", "base")
        },
    ) { PoiParser.parsePlaces(it) }

    private fun url(path: String, params: MutableMap<String, String>.() -> Unit): String {
        val map = linkedMapOf<String, String>()
        map["key"] = webKey
        map["output"] = "json"
        map.params()
        val query = map.entries.joinToString("&") { (k, v) ->
            "${enc(k)}=${enc(v)}"
        }
        return "https://restapi.amap.com/$path?$query"
    }

    private fun <T> get(url: String, parse: (String) -> AmapResult<T>): AmapResult<T> =
        try {
            parse(transport.get(url))
        } catch (e: IOException) {
            AmapResult.err("NETWORK_${e.javaClass.simpleName}", "-1")
        } catch (e: Exception) {
            AmapResult.err("PARSE_${e.javaClass.simpleName}", "-1")
        }

    private fun enc(v: String): String = URLEncoder.encode(v, Charsets.UTF_8.name())

    companion object {
        const val BASE = "https://restapi.amap.com/"
    }
}

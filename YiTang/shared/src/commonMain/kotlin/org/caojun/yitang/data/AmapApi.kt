package org.caojun.yitang.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.City
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.Poi
import org.caojun.yitang.domain.PoiKind
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.TransitStop
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** HTTP GET 抽象：Android 用 HttpURLConnection，JS/小程序由外部注入 wx.request 适配。 */
fun interface HttpTransport {
    suspend fun get(url: String): String
}

/** 平台默认传输实现；小程序端会通过 [AmapApi] 构造参数注入自己的实现。 */
expect fun defaultHttpTransport(): HttpTransport

/**
 * 高德 Web 服务 API 客户端（KMP 共享，suspend）。
 *
 * 只覆盖本项目要用的接口，字段解析交给各 Parser。
 * Key 由外部传入（BuildConfig.AMAP_WEB_KEY 或 JS 宿主注入），本类不读配置，
 * 这样单测可以直接 new 一个不带真实 key 的实例喂假 transport。
 */
class AmapApi(
    private val webKey: String,
    private val transport: HttpTransport = defaultHttpTransport(),
    /**
     * 两次请求之间的最小间隔（毫秒）。
     *
     * 一次混合规划会连发 10+ 个请求（基线 + 站点枚举 + 骑行），
     * 个人 Key 的 QPS 很低，不节流会直接撞 `CUQPS_HAS_EXCEEDED_THE_LIMIT`。
     * 单测里传 0 关掉，避免拖慢测试。
     */
    private val minIntervalMs: Long = 250,
) {
    private val clock = TimeSource.Monotonic
    private val throttleMutex = Mutex()
    private var lastRequest: TimeMark? = null

    /** 公交/地铁算路。city 用 citycode，如上海 "021"。 */
    suspend fun transit(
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
    suspend fun bicycling(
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
    ) { PathParser.parse(it, LegKind.RIDE) }

    /** 步行算路。 */
    suspend fun walking(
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
    ) { PathParser.parse(it, LegKind.WALK) }

    /**
     * 周边找地铁站与出入口。
     *
     * 实测 `types=150500` 会混入 150501 出入口，且 150500 常被排到后面，
     * 所以 [offset] 默认给 15（README 建议 ≥10），再由 [PoiParser] 按 typecode 分类。
     */
    suspend fun metroStationsAround(
        location: String,
        radiusM: Int = 1500,
        offset: Int = 15,
    ): AmapResult<List<TransitStop>> = get(
        url("v3/place/around") {
            put("location", location)
            put("types", "${PoiKind.STATION.code}|${PoiKind.ENTRANCE.code}")
            put("radius", radiusM.toString())
            put("offset", offset.toString())
            put("extensions", "base")
        },
    ) { PoiParser.parse(it) }

    /**
     * 周边找公交站（typecode 150700）。
     *
     * 实测 `types=150700` 会混入 `150704`（快速公交站）等子类，由 [PoiParser] 按 typecode 只留公交站。
     */
    suspend fun busStopsAround(
        location: String,
        radiusM: Int = 1200,
        offset: Int = 15,
    ): AmapResult<List<TransitStop>> = get(
        url("v3/place/around") {
            put("location", location)
            put("types", PoiKind.BUS_STOP.code)
            put("radius", radiusM.toString())
            put("offset", offset.toString())
            put("extensions", "base")
        },
    ) { PoiParser.parse(it) }

    /** 关键字搜索 POI（起终点选点用）。 */
    suspend fun searchPoi(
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

    /** 按关键字查城市，返回带 citycode 的候选（手动切换当前城市用）。 */
    suspend fun searchCity(keywords: String): AmapResult<List<City>> = get(
        url("v3/config/district") {
            put("keywords", keywords)
            put("subdistrict", "0")
            put("extensions", "base")
        },
    ) { CityParser.parse(it) }

    private fun url(path: String, params: MutableMap<String, String>.() -> Unit): String {
        val map = linkedMapOf<String, String>()
        map["key"] = webKey
        map["output"] = "json"
        map.params()
        val query = map.entries.joinToString("&") { (k, v) ->
            "${enc(k)}=${enc(v)}"
        }
        return "$BASE$path?$query"
    }

    private suspend fun <T> get(url: String, parse: (String) -> AmapResult<T>): AmapResult<T> {
        throttle()
        val first = call(url, parse)
        // 撞 QPS 上限时等一下重试一次，避免整条方案因为一次限流就丢了
        if (first is AmapResult.Err && first.kind == org.caojun.yitang.domain.AmapErrorKind.RATE_LIMIT) {
            delay(QPS_RETRY_DELAY_MS)
            lastRequest = clock.markNow()
            return call(url, parse)
        }
        return first
    }

    /** 保证两次请求至少间隔 [minIntervalMs]，防止突发流量触发限流。 */
    private suspend fun throttle() {
        if (minIntervalMs <= 0) return
        throttleMutex.withLock {
            val wait = lastRequest?.let { minIntervalMs.milliseconds - it.elapsedNow() }
            if (wait != null && wait.inWholeMilliseconds > 0) {
                delay(wait.inWholeMilliseconds)
            }
            lastRequest = clock.markNow()
        }
    }

    private suspend fun <T> call(url: String, parse: (String) -> AmapResult<T>): AmapResult<T> {
        val body = try {
            transport.get(url)
        } catch (e: Exception) {
            return AmapResult.err("NETWORK_${e::class.simpleName ?: "Error"}", "-1")
        }
        return try {
            parse(body)
        } catch (e: Exception) {
            AmapResult.err("PARSE_${e::class.simpleName ?: "Error"}", "-1")
        }
    }

    /**
     * URL 参数编码（UTF-8 百分号编码，空格转 %20，字母数字与 -_.~ 保留）。
     * Kotlin common 没有 URLEncoder，Android/JS 两端共用这份实现，保证 URL 字节一致。
     */
    private fun enc(v: String): String {
        val out = StringBuilder()
        for (b in v.encodeToByteArray()) {
            val n = b.toInt() and 0xFF
            val c = n.toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-_.~") {
                out.append(c)
            } else {
                out.append('%')
                out.append(HEX[n shr 4])
                out.append(HEX[n and 0x0F])
            }
        }
        return out.toString()
    }

    companion object {
        const val BASE = "https://restapi.amap.com/"

        /** 实际使用 HTTPS 前缀（保留 BASE 兼容旧引用） */
        private const val QPS_RETRY_DELAY_MS = 600L

        private const val HEX = "0123456789ABCDEF"
    }
}

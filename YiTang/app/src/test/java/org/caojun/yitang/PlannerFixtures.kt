package org.caojun.yitang

import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.MixedRoutePlanner
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.PlannerConfig
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.RouteDataSource
import org.caojun.yitang.domain.TransitStop

/**
 * 假数据源：按 strategy 分发，记录每次调用，骑行结果按起终点 key 查表。
 * [defaultRide] 作为兜底，避免每个 key 都要硬编码；不走网络，纯内存。
 */
internal open class FakeRouteDataSource(
    private val byStrategy: Map<Int, List<Route>> = emptyMap(),
    private val rides: Map<String, Route> = emptyMap(),
    private val defaultRide: Route? = null,
    private val stations: List<TransitStop> = emptyList(),
    private val transitOverride: ((Place, Place, Int) -> AmapResult<List<Route>>)? = null,
    private val busStops: List<TransitStop> = emptyList(),
) : RouteDataSource {

    val transitCalls = mutableListOf<Int>()
    val rideCallKeys = mutableListOf<String>()
    var transitResult: AmapResult<List<Route>>? = null
    var stationCalls = 0
    var busStopCalls = 0

    override suspend fun transit(
        origin: Place,
        destination: Place,
        strategy: Int,
        alternatives: Int,
    ): AmapResult<List<Route>> {
        transitCalls += strategy
        transitResult?.let { return it }
        transitOverride?.let { return it(origin, destination, strategy) }
        return AmapResult.ok(byStrategy[strategy] ?: emptyList())
    }

    override suspend fun bicycling(
        origin: LatLng,
        destination: LatLng,
        alternatives: Int,
    ): AmapResult<List<Route>> {
        val key = "${origin.toAmap()}>${destination.toAmap()}"
        rideCallKeys += key
        val route = rides[key] ?: defaultRide ?: return AmapResult.ok(emptyList())
        return AmapResult.ok(listOf(route))
    }

    override suspend fun metroStationsAround(
        center: LatLng,
        radiusM: Int,
        offset: Int,
    ): AmapResult<List<TransitStop>> {
        stationCalls++
        return AmapResult.ok(stations)
    }

    override suspend fun busStopsAround(
        center: LatLng,
        radiusM: Int,
        offset: Int,
    ): AmapResult<List<TransitStop>> {
        busStopCalls++
        return AmapResult.ok(busStops)
    }
}

/** 用真实公交 fixture 当基线，保证测试贴着实际数据结构走。 */
internal fun realBaseline(): List<Route> =
    when (val r = org.caojun.yitang.data.TransitParser.parse(fixture("transit_strategy0_shanghai.json"))) {
        is AmapResult.Ok -> r.value
        is AmapResult.Err -> throw AssertionError("fixture 解析失败：${r.info}")
    }

internal fun realMetroCore(): List<Route> =
    when (val r = org.caojun.yitang.data.TransitParser.parse(fixture("transit_strategy6_metro.json"))) {
        is AmapResult.Ok -> r.value
        is AmapResult.Err -> throw AssertionError("fixture 解析失败：${r.info}")
    }

/** 高德 strategy=5「不乘地铁」的真实响应：普通公交 / 无轨电车。 */
internal fun realBusBaseline(): List<Route> =
    when (val r = org.caojun.yitang.data.TransitParser.parse(fixture("transit_strategy5_bus.json"))) {
        is AmapResult.Ok -> r.value
        is AmapResult.Err -> throw AssertionError("fixture 解析失败：${r.info}")
    }

internal val SH_ORIGIN = Place(
    name = "起点",
    location = LatLng(121.4737, 31.2304),
    cityCode = "021",
)

internal val SH_DEST = Place(
    name = "终点",
    location = LatLng(121.3199, 31.1944),
    cityCode = "021",
)

/** 骑行结果：给定距离与时长，拼一条最简 PathLeg。 */
internal fun rideRoute(distanceM: Int, durationS: Int): Route =
    org.caojun.yitang.data.PathParser.parse(
        """
        {"status":"1","info":"OK","route":{"paths":[{
            "distance":"$distanceM","duration":"$durationS",
            "steps":[{"instruction":"骑行","step_distance":"$distanceM",
                      "cost":{"duration":"$durationS"},
                      "navi":{"action":"直行"},
                      "polyline":"121.4737,31.2304;121.4750,31.2320"}]
        }]}}
        """.trimIndent(),
        org.caojun.yitang.domain.LegKind.RIDE,
    ).let {
        when (it) {
            is AmapResult.Ok -> it.value.first()
            is AmapResult.Err -> throw AssertionError("构造骑行路线失败：${it.info}")
        }
    }

// ---------- 合成路线构造器 ----------

/** 最简步行段。 */
internal fun walkLeg(distanceM: Int, durationS: Int, from: LatLng, to: LatLng) =
    org.caojun.yitang.domain.PathLeg(
        kind = org.caojun.yitang.domain.LegKind.WALK,
        from = org.caojun.yitang.domain.Stop.of("", from),
        to = org.caojun.yitang.domain.Stop.of("", to),
        distanceM = distanceM,
        durationS = durationS,
        polyline = listOf(from, to),
        steps = emptyList(),
    )

/** 最简乘车段，可指定上下车出入口（骑行接驳的落点）。 */
internal fun transitLeg(
    lineId: String = "L1",
    lineName: String = "地铁1号线",
    distanceM: Int = 5000,
    durationS: Int = 600,
    from: LatLng = LatLng(121.4700, 31.2300),
    to: LatLng = LatLng(121.3200, 31.1940),
    entrance: LatLng? = LatLng(121.475884, 31.231844),
    exit: LatLng? = LatLng(121.319772, 31.194152),
    vehicle: org.caojun.yitang.domain.Vehicle = org.caojun.yitang.domain.Vehicle.METRO,
) = org.caojun.yitang.domain.TransitLeg(
    from = org.caojun.yitang.domain.Stop.of("上车站", from),
    to = org.caojun.yitang.domain.Stop.of("下车站", to),
    distanceM = distanceM,
    durationS = durationS,
    polyline = listOf(from, to),
    lineId = lineId,
    lineName = lineName,
    lineType = if (vehicle == org.caojun.yitang.domain.Vehicle.METRO) "地铁线路" else "普通公交线路",
    vehicle = vehicle,
    viaStops = emptyList(),
    viaNum = 3,
    firstTrainTime = "0530",
    lastTrainTime = "2300",
    boardingEntrance = entrance?.let {
        org.caojun.yitang.domain.NamedLocation("3号口", it)
    },
    alightingExit = exit?.let {
        org.caojun.yitang.domain.NamedLocation("A口", it)
    },
)

/** 地铁站 POI（150500），用于站点枚举测试。 */
internal fun metroStation(
    id: String,
    name: String,
    location: LatLng,
) = org.caojun.yitang.domain.TransitStop(
    id = id,
    name = name,
    location = location,
    kind = org.caojun.yitang.domain.PoiKind.STATION,
)

/** 公交站 POI（150700），用于公交站枚举测试。 */
internal fun busStop(
    id: String,
    name: String,
    location: LatLng,
) = org.caojun.yitang.domain.TransitStop(
    id = id,
    name = name,
    location = location,
    kind = org.caojun.yitang.domain.PoiKind.BUS_STOP,
)

/**
 * 「步行 → 乘车 → 步行」三段式基线，形态与 strategy=0 的真实方案一致。
 * [firstWalkM] / [lastWalkM] 用来卡首末段替换阈值。
 */
internal fun threeLegRoute(
    firstWalkM: Int,
    firstWalkS: Int,
    lastWalkM: Int = 100,
    lastWalkS: Int = 80,
    transitS: Int = 1000,
    fare: Double = 5.0,
    entrance: LatLng? = LatLng(121.475884, 31.231844),
    exit: LatLng? = LatLng(121.319772, 31.194152),
    lineId: String = "L1",
    vehicle: org.caojun.yitang.domain.Vehicle = org.caojun.yitang.domain.Vehicle.METRO,
): Route {
    val o = SH_ORIGIN.location
    val d = SH_DEST.location
    val mid1 = LatLng(121.4700, 31.2300)
    val mid2 = LatLng(121.3200, 31.1940)
    val isBus = vehicle != org.caojun.yitang.domain.Vehicle.METRO
    return Route.from(
        legs = listOf(
            walkLeg(firstWalkM, firstWalkS, o, mid1),
            transitLeg(
                lineId = lineId,
                lineName = if (isBus) "18路" else "地铁1号线",
                durationS = transitS,
                from = mid1,
                to = mid2,
                entrance = if (isBus) null else entrance,
                exit = if (isBus) null else exit,
                vehicle = vehicle,
            ),
            walkLeg(lastWalkM, lastWalkS, mid2, d),
        ),
        durationS = firstWalkS + transitS + lastWalkS,
        distanceM = firstWalkM + 5000 + lastWalkM,
        fareYuan = fare,
        nightFlag = false,
    )
}

/**
 * 打车段。高德 transit 响应的 `taxi` 字段会解析成这个。
 * 用户要的是「地铁 + 骑行」，所以 planner 允许把首末打车段换成骑行。
 */
internal fun taxiLeg(
    distanceM: Int = 2500,
    durationS: Int = 840,
    fare: Double = 15.0,
    // 默认贴着 SH_DEST（虹桥）附近，模拟「出站后打车到终点」
    from: LatLng = LatLng(121.3220, 31.1960),
    to: LatLng = LatLng(121.3199, 31.1944),
) = org.caojun.yitang.domain.TaxiLeg(
    from = org.caojun.yitang.domain.Stop.of("下车点", from),
    to = org.caojun.yitang.domain.Stop.of("终点", to),
    distanceM = distanceM,
    durationS = durationS,
    polyline = listOf(from, to),
    fareYuan = fare,
)

/**
 * 「步行 → 乘车 → 步行 → 打车」的基线，形态与高德返回的
 * 「地铁 + 打车」方案一致（实测 14 号线那趟就是这种）。
 */
internal fun taxiTailRoute(
    firstWalkM: Int = 603,
    firstWalkS: Int = 480,
    transitS: Int = 1852,
    taxiDurationS: Int = 840,
    taxiFare: Double = 15.0,
): Route = Route.from(
    legs = listOf(
        walkLeg(firstWalkM, firstWalkS, SH_ORIGIN.location, SH_DEST.location),
        transitLeg(durationS = transitS),
        walkLeg(117, 94, SH_DEST.location, SH_DEST.location),
        taxiLeg(durationS = taxiDurationS, fare = taxiFare),
    ),
    durationS = firstWalkS + transitS + 94 + taxiDurationS,
    distanceM = firstWalkM + 12000 + 117 + 2500,
    fareYuan = 6.0 + taxiFare,
    nightFlag = false,
)

/** 「步行 → 乘车 → 换乘 → 乘车 → 步行」的换乘基线，transfers=1。 */internal fun transferRoute(
    firstWalkM: Int = 900,
    firstWalkS: Int = 800,
): Route = Route.from(
    legs = listOf(
        walkLeg(firstWalkM, firstWalkS, SH_ORIGIN.location, SH_DEST.location),
        transitLeg(lineId = "A", durationS = 700),
        transitLeg(lineId = "B", durationS = 700),
    ),
    durationS = firstWalkS + 1400,
    distanceM = firstWalkM + 12000,
    fareYuan = 7.0,
    nightFlag = false,
)

/** 「乘车」单段式基线，形态与 strategy=6 的纯地铁核心一致。 */
internal fun metroCoreRoute(
    transitS: Int = 1000,
    entrance: LatLng = LatLng(121.4900, 31.2304),
    exit: LatLng = LatLng(121.3100, 31.1944),
): Route = Route.from(
    legs = listOf(
        transitLeg(
            durationS = transitS,
            from = LatLng(121.4900, 31.2304),
            to = LatLng(121.3100, 31.1944),
            entrance = entrance,
            exit = exit,
        ),
    ),
    durationS = transitS,
    distanceM = 18000,
    fareYuan = 7.0,
    nightFlag = false,
)

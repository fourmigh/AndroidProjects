package org.caojun.yitang.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import org.caojun.yitang.domain.FareSpace
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.Leg
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.NamedLocation
import org.caojun.yitang.domain.NavStep
import org.caojun.yitang.domain.PathLeg
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.PlanCacheEntry
import org.caojun.yitang.domain.PlanResult
import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.ScoredRoute
import org.caojun.yitang.domain.Stop
import org.caojun.yitang.domain.TaxiLeg
import org.caojun.yitang.domain.TrainLeg
import org.caojun.yitang.domain.TransitLeg
import org.caojun.yitang.domain.TransportMode
import org.caojun.yitang.domain.Vehicle

/**
 * 规划缓存的 JSON 编解码（kotlinx.serialization.json，Android/JVM 与 JS 共用）。
 *
 * 只存恢复 UI 需要的字段；`Route.walkDistanceM/rideDistanceM` 由 legs 重新汇总。
 * 解码容错：单条坏数据跳过，整文件坏掉返回空列表，不让缓存拖垮启动。
 */
object PlanCacheCodec {

    private const val VERSION = 1

    fun encode(entries: List<PlanCacheEntry>): String = buildJsonObject {
        put("version", VERSION)
        put("entries", buildJsonArray {
            entries.forEach { add(encodeEntry(it)) }
        })
    }.toString()

    fun decode(text: String): List<PlanCacheEntry> = runCatching {
        val root = Json.parseToJsonElement(text) as? JsonObject ?: return emptyList()
        val arr = root["entries"] as? JsonArray ?: return emptyList()
        buildList {
            arr.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                // 旧版本「骑行距离优先」的缓存结果排序与现在不一致，直接丢弃；
                // 旧「总时长优先」条目顺序本来就是默认顺序，保留。
                val legacyPreference = (obj["settings"] as? JsonObject)
                    ?.get("connectionPreference")
                    ?.let { (it as? JsonPrimitive)?.contentOrNull }
                if (legacyPreference == "SHORTEST_RIDE_DISTANCE" ||
                    legacyPreference == "SHORTEST_RIDE"
                ) {
                    return@forEach
                }
                runCatching { decodeEntry(obj) }.getOrNull()?.let(::add)
            }
        }
    }.getOrDefault(emptyList())

    // ---------- 对外 JSON 入口（JS 门面/跨模块复用） ----------

    fun encodeSettingsJson(s: RideSettings): String = encodeSettingsObject(s).toString()

    fun decodeSettingsJson(text: String): RideSettings? =
        parseObj(text)?.let { o -> runCatching { decodeSettingsObject(o) }.getOrNull() }

    fun encodePlaceJson(p: Place): String = encodePlaceObject(p).toString()

    fun decodePlaceJson(text: String): Place? =
        parseObj(text)?.let { o -> runCatching { decodePlaceObject(o) }.getOrNull() }

    fun encodeResultJson(r: PlanResult): String = encodeResultObject(r).toString()

    fun decodeResultJson(text: String): PlanResult? =
        parseObj(text)?.let { o -> runCatching { decodeResultObject(o) }.getOrNull() }

    private fun parseObj(text: String): JsonObject? = runCatching {
        Json.parseToJsonElement(text) as? JsonObject
    }.getOrNull()

    // ---------- entry ----------

    private fun encodeEntry(e: PlanCacheEntry): JsonObject = buildJsonObject {
        put("id", e.id)
        put("origin", encodePlaceObject(e.origin))
        put("destination", encodePlaceObject(e.destination))
        put("settings", encodeSettingsObject(e.settings))
        put("result", encodeResultObject(e.result))
        put("createdAtMs", e.createdAtMs)
    }

    private fun decodeEntry(o: JsonObject): PlanCacheEntry = PlanCacheEntry(
        id = o.str("id"),
        origin = decodePlaceObject(o.reqObj("origin")),
        destination = decodePlaceObject(o.reqObj("destination")),
        settings = decodeSettingsObject(o.reqObj("settings")),
        result = decodeResultObject(o.reqObj("result")),
        createdAtMs = o.long("createdAtMs"),
    )

    // ---------- place ----------

    // 原始数据缓存编解码复用这些对象级编解码函数（同模块 internal）
    internal fun encodePlaceForRaw(p: Place): JsonObject = encodePlaceObject(p)
    internal fun decodePlaceForRaw(o: JsonObject): Place = decodePlaceObject(o)
    internal fun encodeRouteForRaw(r: Route): JsonObject = encodeRoute(r)
    internal fun decodeRouteForRaw(o: JsonObject): Route = decodeRoute(o)
    internal fun encodeLatLngForRaw(p: LatLng): JsonObject = encodeLatLng(p)
    internal fun decodeLatLngForRaw(o: JsonObject): LatLng = decodeLatLng(o)

    private fun encodePlaceObject(p: Place): JsonObject = buildJsonObject {
        put("name", p.name)
        put("location", encodeLatLng(p.location))
        put("cityCode", p.cityCode)
        p.poiId?.let { put("poiId", it) }
    }

    private fun decodePlaceObject(o: JsonObject): Place = Place(
        name = o.str("name"),
        location = decodeLatLng(o.reqObj("location")),
        cityCode = o.str("cityCode"),
        poiId = o["poiId"]?.takeIf { it !is JsonNull }?.let { o.str("poiId") },
    )

    // ---------- settings ----------

    private fun encodeSettingsObject(s: RideSettings): JsonObject = buildJsonObject {
        put("minWalkM", s.minWalkM)
        put("maxRideM", s.maxRideM)
        put("rideSpeedKmh", s.rideSpeedKmh)
        put("minWalkEnabled", s.minWalkEnabled)
        put("maxRideEnabled", s.maxRideEnabled)
        put("rideSpeedEnabled", s.rideSpeedEnabled)
        put("stationEnumEnabled", s.stationEnumEnabled)
        put("transportMode", s.transportMode.name)
    }

    private fun decodeSettingsObject(o: JsonObject): RideSettings {
        val d = RideSettings.DEFAULT
        return RideSettings(
            minWalkM = o.int("minWalkM", d.minWalkM),
            maxRideM = o.int("maxRideM", d.maxRideM),
            rideSpeedKmh = o.int("rideSpeedKmh", d.rideSpeedKmh),
            minWalkEnabled = o.bool("minWalkEnabled", d.minWalkEnabled),
            maxRideEnabled = o.bool("maxRideEnabled", d.maxRideEnabled),
            rideSpeedEnabled = o.bool("rideSpeedEnabled", d.rideSpeedEnabled),
            stationEnumEnabled = o.bool("stationEnumEnabled", d.stationEnumEnabled),
            transportMode = runCatching { TransportMode.valueOf(o.str("transportMode")) }
                .getOrDefault(d.transportMode),
        )
    }

    // ---------- result / route / legs ----------

    private fun encodeResultObject(r: PlanResult): JsonObject = buildJsonObject {
        put("routes", buildJsonArray { r.routes.forEach { add(encodeScored(it)) } })
        put("baseCount", r.baseCount)
        put("rideCallCount", r.rideCallCount)
        put("substitutionCount", r.substitutionCount)
        put("skippedCount", r.skippedCount)
    }

    private fun decodeResultObject(o: JsonObject): PlanResult {
        val routes = (o["routes"] as? JsonArray).orEmpty().map {
            decodeScored(it as JsonObject)
        }
        return PlanResult(
            routes = routes,
            baseCount = o.int("baseCount"),
            rideCallCount = o.int("rideCallCount"),
            substitutionCount = o.int("substitutionCount"),
            skippedCount = o.int("skippedCount"),
        )
    }

    private fun encodeScored(s: ScoredRoute): JsonObject = buildJsonObject {
        put("route", encodeRoute(s.route))
        put("equivalentSeconds", s.equivalentSeconds)
        put("tags", buildJsonArray { s.tags.forEach { add(JsonPrimitive(it.name)) } })
    }

    private fun decodeScored(o: JsonObject): ScoredRoute {
        val tags = (o["tags"] as? JsonArray).orEmpty().mapNotNull { el ->
            val name = (el as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            runCatching { PlanTag.valueOf(name) }.getOrNull()
        }.toSet()
        return ScoredRoute(
            route = decodeRoute(o.reqObj("route")),
            equivalentSeconds = o.dbl("equivalentSeconds"),
            tags = tags,
        )
    }

    private fun encodeRoute(r: Route): JsonObject = buildJsonObject {
        put("legs", buildJsonArray { r.legs.forEach { add(encodeLeg(it)) } })
        put("durationS", r.durationS)
        put("distanceM", r.distanceM)
        put("fareYuan", r.fareYuan)
        put("nightFlag", r.nightFlag)
    }

    private fun decodeRoute(o: JsonObject): Route {
        val legs = (o["legs"] as? JsonArray).orEmpty().map { decodeLeg(it as JsonObject) }
        return Route.from(
            legs = legs,
            durationS = o.int("durationS"),
            distanceM = o.int("distanceM"),
            fareYuan = o.dbl("fareYuan"),
            nightFlag = o.bool("nightFlag"),
        )
    }

    private fun encodeLeg(leg: Leg): JsonObject = buildJsonObject {
        put("kind", leg.kind.name)
        put("from", encodeStop(leg.from))
        put("to", encodeStop(leg.to))
        put("distanceM", leg.distanceM)
        put("durationS", leg.durationS)
        put("polyline", encodePolyline(leg.polyline))
        when (leg) {
            is PathLeg -> put("steps", buildJsonArray { leg.steps.forEach { add(encodeStep(it)) } })
            is TransitLeg -> {
                put("lineId", leg.lineId)
                put("lineName", leg.lineName)
                put("lineType", leg.lineType)
                put("vehicle", leg.vehicle.name)
                put("viaStops", buildJsonArray { leg.viaStops.forEach { add(encodeStop(it)) } })
                put("viaNum", leg.viaNum)
                put("firstTrainTime", leg.firstTrainTime)
                put("lastTrainTime", leg.lastTrainTime)
                leg.boardingEntrance?.let { put("boardingEntrance", encodeNamed(it)) }
                leg.alightingExit?.let { put("alightingExit", encodeNamed(it)) }
            }
            is TrainLeg -> {
                put("tripNo", leg.tripNo)
                put("trainType", leg.trainType)
                put("departTime", leg.departTime)
                put("arriveTime", leg.arriveTime)
                put("spaces", buildJsonArray {
                    leg.spaces.forEach {
                        add(buildJsonObject {
                            put("name", it.name)
                            put("priceYuan", it.priceYuan)
                        })
                    }
                })
            }
            is TaxiLeg -> put("fareYuan", leg.fareYuan)
        }
    }

    private fun decodeLeg(o: JsonObject): Leg {
        val kind = LegKind.valueOf(o.str("kind"))
        val from = decodeStop(o.reqObj("from"))
        val to = decodeStop(o.reqObj("to"))
        val distanceM = o.int("distanceM")
        val durationS = o.int("durationS")
        val polyline = decodePolyline(o.str("polyline"))
        return when (kind) {
            LegKind.WALK, LegKind.RIDE -> PathLeg(
                kind = kind,
                from = from,
                to = to,
                distanceM = distanceM,
                durationS = durationS,
                polyline = polyline,
                steps = (o["steps"] as? JsonArray).orEmpty().map { decodeStep(it as JsonObject) },
            )
            LegKind.TRANSIT -> {
                val via = (o["viaStops"] as? JsonArray).orEmpty().map { decodeStop(it as JsonObject) }
                TransitLeg(
                    from = from,
                    to = to,
                    distanceM = distanceM,
                    durationS = durationS,
                    polyline = polyline,
                    lineId = o.str("lineId"),
                    lineName = o.str("lineName"),
                    lineType = o.str("lineType"),
                    vehicle = runCatching { Vehicle.valueOf(o.str("vehicle")) }
                        .getOrDefault(Vehicle.OTHER),
                    viaStops = via,
                    viaNum = o.int("viaNum", via.size),
                    firstTrainTime = o.str("firstTrainTime"),
                    lastTrainTime = o.str("lastTrainTime"),
                    boardingEntrance = (o["boardingEntrance"] as? JsonObject)?.let(::decodeNamed),
                    alightingExit = (o["alightingExit"] as? JsonObject)?.let(::decodeNamed),
                )
            }
            LegKind.TRAIN -> TrainLeg(
                from = from,
                to = to,
                distanceM = distanceM,
                durationS = durationS,
                polyline = polyline,
                tripNo = o.str("tripNo"),
                trainType = o.str("trainType"),
                departTime = o.str("departTime"),
                arriveTime = o.str("arriveTime"),
                spaces = (o["spaces"] as? JsonArray).orEmpty().map {
                    val s = it as JsonObject
                    FareSpace(s.str("name"), s.dbl("priceYuan"))
                },
            )
            LegKind.TAXI -> TaxiLeg(
                from = from,
                to = to,
                distanceM = distanceM,
                durationS = durationS,
                polyline = polyline,
                fareYuan = o.dbl("fareYuan"),
            )
        }
    }

    // ---------- primitives ----------

    private fun encodeLatLng(p: LatLng): JsonObject = buildJsonObject {
        put("lng", p.lng)
        put("lat", p.lat)
    }

    private fun decodeLatLng(o: JsonObject): LatLng = LatLng(o.dbl("lng"), o.dbl("lat"))

    private fun encodeStop(s: Stop): JsonObject = buildJsonObject {
        put("id", s.id)
        put("name", s.name)
        put("location", encodeLatLng(s.location))
    }

    private fun decodeStop(o: JsonObject): Stop = Stop(
        id = o.str("id"),
        name = o.str("name"),
        location = decodeLatLng(o.reqObj("location")),
    )

    private fun encodeNamed(n: NamedLocation): JsonObject = buildJsonObject {
        put("name", n.name)
        put("location", encodeLatLng(n.location))
    }

    private fun decodeNamed(o: JsonObject): NamedLocation = NamedLocation(
        name = o.str("name"),
        location = decodeLatLng(o.reqObj("location")),
    )

    private fun encodeStep(s: NavStep): JsonObject = buildJsonObject {
        put("instruction", s.instruction)
        put("roadName", s.roadName)
        put("distanceM", s.distanceM)
        put("durationS", s.durationS)
        put("action", s.action)
        s.walkType?.let { put("walkType", it) }
        put("polyline", encodePolyline(s.polyline))
    }

    private fun decodeStep(o: JsonObject): NavStep = NavStep(
        instruction = o.str("instruction"),
        roadName = o.str("roadName"),
        distanceM = o.int("distanceM"),
        durationS = o.int("durationS"),
        action = o.str("action"),
        walkType = if (o.hasNonNull("walkType")) o.int("walkType") else null,
        polyline = decodePolyline(o.str("polyline")),
    )

    private fun encodePolyline(points: List<LatLng>): String =
        points.joinToString(";") { "${it.lng},${it.lat}" }

    private fun decodePolyline(raw: String): List<LatLng> {
        if (raw.isBlank()) return emptyList()
        return raw.split(';').mapNotNull { piece ->
            val i = piece.indexOf(',')
            if (i <= 0) return@mapNotNull null
            val lng = piece.substring(0, i).toDoubleOrNull() ?: return@mapNotNull null
            val lat = piece.substring(i + 1).toDoubleOrNull() ?: return@mapNotNull null
            LatLng(lng, lat)
        }
    }

    // ---------- JsonObject helpers ----------

    private fun JsonObject.reqObj(key: String): JsonObject =
        this[key] as? JsonObject ?: error("missing $key")

    private fun JsonObject.hasNonNull(key: String): Boolean {
        val el = this[key] ?: return false
        return el !is JsonNull
    }

    private fun JsonObject.str(key: String, default: String = ""): String {
        val el = this[key] ?: return default
        if (el is JsonNull || el !is JsonPrimitive) return default
        return el.contentOrNull ?: default
    }

    private fun JsonObject.int(key: String, default: Int = 0): Int =
        str(key).toIntOrNull() ?: default

    private fun JsonObject.long(key: String, default: Long = 0L): Long =
        str(key).toLongOrNull() ?: default

    private fun JsonObject.dbl(key: String, default: Double = 0.0): Double =
        str(key).toDoubleOrNull() ?: default

    private fun JsonObject.bool(key: String, default: Boolean = false): Boolean =
        str(key).toBooleanStrictOrNull() ?: default

    private fun List<JsonElement>.orEmpty(): List<JsonElement> = this

    // ---------- JsonObjectBuilder 重载：自动包 JsonPrimitive ----------

    private fun JsonObjectBuilder.put(key: String, value: String) = put(key, JsonPrimitive(value))
    private fun JsonObjectBuilder.put(key: String, value: Int) = put(key, JsonPrimitive(value))
    private fun JsonObjectBuilder.put(key: String, value: Long) = put(key, JsonPrimitive(value))
    private fun JsonObjectBuilder.put(key: String, value: Double) = put(key, JsonPrimitive(value))
    private fun JsonObjectBuilder.put(key: String, value: Boolean) = put(key, JsonPrimitive(value))
}

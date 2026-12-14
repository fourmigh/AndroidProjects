package org.caojun.yitang.data

import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.Leg
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.NavStep
import org.caojun.yitang.domain.NamedLocation
import org.caojun.yitang.domain.PathLeg
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Stop
import org.caojun.yitang.domain.TaxiLeg
import org.caojun.yitang.domain.TrainLeg
import org.caojun.yitang.domain.TransitLeg
import org.caojun.yitang.domain.Vehicle
import org.json.JSONObject

/**
 * `v5/direction/transit/integrated` 响应解析。
 *
 * 实测结论（见 README 第六节）：
 * - 地铁在 `segments[].bus.buslines[]`，靠 `type` 区分，**不走 railway**；
 * - `railway` 只承载跨城火车（含 spaces 席别票价）；
 * - 一个 segment 可能同时含 walking + bus，也可能什么都不含（实测有 `{}`）；
 * - `walking.steps[].polyline` 是对象，`buslines[].polyline` 也是对象。
 */
internal object TransitParser {

    fun parse(body: String): AmapResult<List<Route>> {
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: return AmapResult.err("MALFORMED_BODY", "-1")
        if (!Json.isOk(root)) return AmapResult.err(Json.info(root), Json.infocode(root))

        val routes = ArrayList<Route>()
        Json.each(Json.arr(Json.obj(root, "route"), "transits")) { transit ->
            parseTransit(transit)?.let(routes::add)
        }
        return AmapResult.ok(routes)
    }

    private fun parseTransit(transit: JSONObject): Route? {
        val legs = ArrayList<Leg>()
        Json.each(Json.arr(transit, "segments")) { seg ->
            // 顺序固定：先步行，再乘车（可能一个 segment 里两者都有）
            parseWalking(Json.obj(seg, "walking"))?.let(legs::add)
            Json.each(Json.arr(Json.obj(seg, "bus"), "buslines")) { line ->
                legs.add(parseBusLine(line))
            }
            Json.obj(seg, "railway")?.let { legs.add(parseRailway(it)) }
            Json.obj(seg, "taxi")?.let { legs.add(parseTaxi(it)) }
        }
        if (legs.isEmpty()) return null

        val cost = Json.obj(transit, "cost")
        return Route.from(
            legs = legs,
            durationS = Json.int(cost, "duration").takeIf { it > 0 },
            distanceM = Json.int(transit, "distance").takeIf { it > 0 },
            fareYuan = Json.double(cost, "transit_fee"),
            nightFlag = Json.str(transit, "nightflag") == "1",
        )
    }

    /** 步行段：首末接驳与站内换乘。无有效点时返回 null（挡掉 `{}` 空 segment）。 */
    private fun parseWalking(w: JSONObject?): PathLeg? {
        if (w == null) return null
        val steps = parseSteps(w)
        val distance = Json.int(w, "distance")
        val duration = Json.int(Json.obj(w, "cost"), "duration")
        if (steps.isEmpty() && distance <= 0) return null
        return PathLeg(
            kind = LegKind.WALK,
            from = Stop.of("", Geo.point(Json.str(w, "origin")) ?: return null),
            to = Stop.of("", Geo.point(Json.str(w, "destination")) ?: return null),
            distanceM = distance,
            durationS = duration,
            polyline = Geo.concat(*steps.map { it.polyline }.toTypedArray()),
            steps = steps,
        )
    }

    private fun parseBusLine(line: JSONObject): TransitLeg {
        val dep = Json.obj(line, "departure_stop")
        val arr = Json.obj(line, "arrival_stop")
        val lineType = Json.str(line, "type")
        return TransitLeg(
            from = parseStop(dep, ""),
            to = parseStop(arr, ""),
            distanceM = Json.int(line, "distance"),
            durationS = Json.int(Json.obj(line, "cost"), "duration"),
            polyline = Geo.polyline(Json.str(Json.obj(line, "polyline"), "polyline")),
            lineId = Json.str(line, "id"),
            lineName = Json.str(line, "name"),
            lineType = lineType,
            vehicle = Vehicle.of(lineType),
            viaStops = parseViaStops(line),
            viaNum = Json.int(line, "via_num"),
            firstTrainTime = Json.str(line, "station_start_time"),
            lastTrainTime = Json.str(line, "station_end_time"),
            boardingEntrance = parseNamed(Json.obj(dep, "entrance")),
            alightingExit = parseNamed(Json.obj(arr, "exit")),
        )
    }

    private fun parseRailway(r: JSONObject): TrainLeg {
        val dep = Json.obj(r, "departure_stop")
        val arr = Json.obj(r, "arrival_stop")
        val spaces = ArrayList<org.caojun.yitang.domain.FareSpace>()
        Json.each(Json.arr(r, "spaces")) { s ->
            spaces.add(
                org.caojun.yitang.domain.FareSpace(
                    name = Json.str(s, "code"),
                    priceYuan = Json.double(s, "cost"),
                )
            )
        }
        return TrainLeg(
            from = parseStop(dep, ""),
            to = parseStop(arr, ""),
            distanceM = Json.int(r, "distance"),
            // railway 的 time 是乘车时长（秒），不是发车时刻
            durationS = Json.int(r, "time"),
            polyline = Geo.polyline(Json.str(Json.obj(r, "polyline"), "polyline")),
            tripNo = Json.str(r, "trip"),
            trainType = Json.str(r, "type"),
            // 火车站的 time 是 HHMM 时刻
            departTime = Json.str(dep, "time"),
            arriveTime = Json.str(arr, "time"),
            spaces = spaces,
        )
    }

    private fun parseTaxi(t: JSONObject): TaxiLeg {
        val poly = Json.obj(t, "polyline")
        return TaxiLeg(
            from = Stop.of(Json.str(t, "startname"), Geo.point(Json.str(t, "startpoint")) ?: error("taxi without start point")),
            to = Stop.of(Json.str(t, "endname"), Geo.point(Json.str(t, "endpoint")) ?: error("taxi without end point")),
            distanceM = Json.int(t, "distance"),
            durationS = Json.int(t, "drivetime"),
            polyline = Geo.polyline(Json.str(poly, "polyline")),
            fareYuan = Json.double(t, "price"),
        )
    }

    private fun parseStop(o: JSONObject?, fallbackName: String): Stop {
        if (o == null) return Stop.of(fallbackName, org.caojun.yitang.domain.LatLng(0.0, 0.0))
        return Stop(
            id = Json.str(o, "id"),
            name = Json.str(o, "name").ifEmpty { fallbackName },
            location = Geo.point(Json.str(o, "location"))
                ?: org.caojun.yitang.domain.LatLng(0.0, 0.0),
        )
    }

    private fun parseNamed(o: JSONObject?): NamedLocation? {
        if (o == null) return null
        val loc = Geo.point(Json.str(o, "location")) ?: return null
        val name = Json.str(o, "name")
        return if (name.isEmpty()) null else NamedLocation(name, loc)
    }

    private fun parseViaStops(line: JSONObject): List<Stop> {
        val out = ArrayList<Stop>()
        Json.each(Json.arr(line, "via_stops")) { s ->
            val loc = Geo.point(Json.str(s, "location")) ?: return@each
            out.add(Stop(Json.str(s, "id"), Json.str(s, "name"), loc))
        }
        return out
    }

    /** 步行段的 steps：polyline 是对象，navi 里有 action。 */
    private fun parseSteps(w: JSONObject): List<NavStep> {
        val out = ArrayList<NavStep>()
        Json.each(Json.arr(w, "steps")) { s ->
            val navi = Json.obj(s, "navi")
            out.add(
                NavStep(
                    instruction = Json.str(s, "instruction"),
                    roadName = Json.str(s, "road"),
                    distanceM = Json.int(s, "distance"),
                    durationS = 0,
                    action = Json.str(navi, "action"),
                    walkType = Json.int(navi, "walk_type").takeIf { Json.str(navi, "walk_type").isNotEmpty() },
                    polyline = Geo.stepPolyline(s),
                )
            )
        }
        return out
    }
}

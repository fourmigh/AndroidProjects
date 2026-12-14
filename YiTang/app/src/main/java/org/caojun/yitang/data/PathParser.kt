package org.caojun.yitang.data

import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.NavStep
import org.caojun.yitang.domain.PathLeg
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Stop
import org.json.JSONObject

/**
 * `v5/direction/bicycling` 与 `v5/direction/walking` 响应解析。
 *
 * 实测差异（两者不能共用取值方式）：
 * | 字段 | 骑行 | 步行 |
 * |---|---|---|
 * | 总时长 | `path.duration` 顶层 | `path.cost.duration` |
 * | step 时长 | `step.cost.duration` | 无（用 step.distance 自估） |
 * | step polyline | **裸字符串** | **对象** `{"polyline":…}` |
 * | 转向 | `step.navi.action` | `step.navi.action` |
 *
 * 官方文档写「show_fields=cost 返回 duration」，实测骑行的 cost 是空的，
 * 照文档取 `cost.duration` 会拿到 null。
 */
internal object PathParser {

    fun parse(body: String, kind: LegKind): AmapResult<List<Route>> {
        require(kind == LegKind.WALK || kind == LegKind.RIDE) { "kind must be WALK or RIDE, was $kind" }
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: return AmapResult.err("MALFORMED_BODY", "-1")
        if (!Json.isOk(root)) return AmapResult.err(Json.info(root), Json.infocode(root))

        val routes = ArrayList<Route>()
        Json.each(Json.arr(Json.obj(root, "route"), "paths")) { path ->
            parsePath(path, kind)?.let(routes::add)
        }
        return AmapResult.ok(routes)
    }

    private fun parsePath(path: JSONObject, kind: LegKind): Route? {
        val steps = parseSteps(path, kind)
        if (steps.isEmpty()) return null

        // 骑行在顶层，步行在 cost.duration —— 两个都试
        val duration = Json.int(path, "duration").takeIf { it > 0 }
            ?: Json.int(Json.obj(path, "cost"), "duration").takeIf { it > 0 }
            ?: 0

        val leg = PathLeg(
            kind = kind,
            from = Stop.of("", steps.first().polyline.firstOrNull() ?: return null),
            to = Stop.of("", steps.last().polyline.lastOrNull() ?: return null),
            distanceM = Json.int(path, "distance"),
            durationS = duration,
            polyline = Geo.concat(*steps.map { it.polyline }.toTypedArray()),
            steps = steps,
        )
        return Route.from(
            legs = listOf(leg),
            durationS = duration.takeIf { it > 0 },
            distanceM = leg.distanceM.takeIf { it > 0 },
            fareYuan = 0.0,
            nightFlag = false,
        )
    }

    private fun parseSteps(path: JSONObject, kind: LegKind): List<NavStep> {
        val out = ArrayList<NavStep>()
        Json.each(Json.arr(path, "steps")) { s ->
            val navi = Json.obj(s, "navi")
            val polyline = Geo.stepPolyline(s)
            if (polyline.isEmpty()) return@each
            // 步行没有 cost.duration，按 1.25 m/s（实测 4.5 km/h）自估
            val duration = Json.int(Json.obj(s, "cost"), "duration").takeIf { it > 0 }
                ?: (Json.int(s, "step_distance").takeIf { it > 0 } ?: Json.int(s, "distance"))
                    .let { (it / 1.25).toInt().takeIf { d -> d > 0 } }
                ?: 0
            out.add(
                NavStep(
                    instruction = Json.str(s, "instruction"),
                    roadName = Json.str(s, "road_name").ifEmpty { Json.str(s, "road") },
                    distanceM = Json.int(s, "step_distance").takeIf { it > 0 }
                        ?: Json.int(s, "distance"),
                    durationS = duration,
                    action = Json.str(navi, "action"),
                    walkType = Json.int(navi, "walk_type")
                        .takeIf { Json.str(navi, "walk_type").isNotEmpty() },
                    polyline = polyline,
                )
            )
        }
        return out
    }
}

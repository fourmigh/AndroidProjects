package org.caojun.yitang.data

import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.MetroStation
import org.caojun.yitang.domain.Poi
import org.json.JSONObject

/**
 * `v3/place/around` 响应解析（找地铁站与出入口）。
 *
 * 实测：`types=150500` 的返回会**混入 150501 出入口子项**，
 * 且真正的 150500 站点常被排到后面（offset=3 时一条都没有，offset=6 才出现）。
 * 所以请求时 offset 要给足，这里再按 typecode 分类，两类都留着：
 * - 150500 站点 → strategy=6 地铁图模式的 originpoi/destinationpoi 必须用它
 * - 150501 出入口 → 骑行接驳的落点（比站中心准）
 */
internal object PoiParser {

    const val TYPE_STATION = "150500"
    const val TYPE_ENTRANCE = "150501"

    fun parse(body: String): AmapResult<List<MetroStation>> {
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: return AmapResult.err("MALFORMED_BODY", "-1")
        if (!Json.isOk(root)) return AmapResult.err(Json.info(root), Json.infocode(root))

        val out = ArrayList<MetroStation>()
        Json.each(Json.arr(root, "pois")) { poi ->
            val typecode = Json.str(poi, "typecode")
            if (typecode != TYPE_STATION && typecode != TYPE_ENTRANCE) return@each
            val location = Geo.point(Json.str(poi, "location")) ?: return@each
            val id = Json.str(poi, "id")
            if (id.isEmpty()) return@each
            out.add(
                MetroStation(
                    id = id,
                    name = Json.str(poi, "name"),
                    location = location,
                    isEntrance = typecode == TYPE_ENTRANCE,
                    parentId = Json.str(poi, "parent"),
                )
            )
        }
        return AmapResult.ok(out)
    }

    /** 只留站点（150500），按离 [center] 由近到远排序。 */
    fun stationsOnly(list: List<MetroStation>): List<MetroStation> =
        list.filter { !it.isEntrance }

    /** 只留出入口（150501）。 */
    fun entrancesOnly(list: List<MetroStation>): List<MetroStation> =
        list.filter { it.isEntrance }

    /**
     * 解析普通 POI 搜索结果（起终点选点用）。
     * 与 [parse] 的区别：不按 typecode 过滤，什么都收。
     */
    fun parsePlaces(body: String): AmapResult<List<Poi>> {
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: return AmapResult.err("MALFORMED_BODY", "-1")
        if (!Json.isOk(root)) return AmapResult.err(Json.info(root), Json.infocode(root))

        val out = ArrayList<Poi>()
        Json.each(Json.arr(root, "pois")) { poi ->
            val name = Json.str(poi, "name")
            if (name.isEmpty()) return@each
            val location = Geo.point(Json.str(poi, "location")) ?: return@each
            out.add(
                Poi(
                    id = Json.str(poi, "id"),
                    name = name,
                    // address 缺失时高德返回 []，Json.str 会归一成空串
                    address = Json.str(poi, "address"),
                    location = location,
                    cityCode = Json.str(poi, "citycode"),
                )
            )
        }
        return AmapResult.ok(out)
    }
}

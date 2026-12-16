package org.caojun.yitang.data

import kotlinx.serialization.json.JsonObject

import org.caojun.yitang.domain.LatLng

/**
 * 高德坐标串解析。
 *
 * 实测的三个坑：
 * 1. 步行 / 公交的 `steps[].polyline` 是**对象** `{"polyline": "…"}`；
 * 2. 骑行的 `steps[].polyline` 是**裸字符串** `"lon,lat;lon,lat"`；
 * 3. 火车站的 `location` 用**空格**分隔 `"121.455768 31.249650"`，不是逗号。
 *
 * 所以 [polyline] 和 [point] 都要同时兼容两种分隔方式，
 * 并且由调用方决定先取对象还是先取字符串（见 [stepPolyline]）。
 */
internal object Geo {

    /** 解析 "lon,lat;lon,lat;…" 或 "lon lat;…"，容忍空段与脏点。 */
    fun polyline(raw: String): List<LatLng> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<LatLng>(raw.count { it == ';' } + 1)
        for (piece in raw.split(';')) {
            point(piece)?.let(out::add)
        }
        return out
    }

    /** 解析单个点，兼容逗号与空格分隔。 */
    fun point(raw: String): LatLng? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val sep = when {
            t.contains(',') -> ','
            t.contains(' ') -> ' '
            else -> return null
        }
        val i = t.indexOf(sep)
        if (i <= 0) return null
        val lng = t.substring(0, i).trim().toDoubleOrNull() ?: return null
        val lat = t.substring(i + 1).trim().toDoubleOrNull() ?: return null
        // GCJ-02 粗校验，挡掉明显脏数据
        if (lng < -180 || lng > 180 || lat < -90 || lat > 90) return null
        return LatLng(lng, lat)
    }

    /**
     * 取 step 的 polyline：先按对象 `{"polyline": "…"}` 取，取不到再按裸字符串取。
     * 步行走第一条，骑行走第二条。
     */
    fun stepPolyline(step: JsonObject): List<LatLng> {
        val nested = Json.obj(step, "polyline")
        if (nested != null) return polyline(Json.str(nested, "polyline"))
        return polyline(Json.str(step, "polyline"))
    }

    /** 把多段 polyline 拼成一条（用于整段路线着色）。 */
    fun concat(vararg lists: List<LatLng>): List<LatLng> {
        val out = ArrayList<LatLng>()
        for (l in lists) out.addAll(l)
        return out
    }
}

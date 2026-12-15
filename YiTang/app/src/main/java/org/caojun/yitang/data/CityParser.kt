package org.caojun.yitang.data

import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.City
import org.json.JSONObject

/**
 * 高德 `v3/config/district` 响应解析（手动切换城市时用）。
 *
 * 只保留带非空 `citycode` 的项：
 * - 普通地级市直接返回自己（如 苏州市 / 0512）；
 * - 直辖市（如 上海市）以省级项返回，也带 citycode `021`；
 * - 省份等没有 citycode 的项过滤掉。
 */
internal object CityParser {

    fun parse(body: String): AmapResult<List<City>> {
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: return AmapResult.err("MALFORMED_BODY", "-1")
        if (!Json.isOk(root)) return AmapResult.err(Json.info(root), Json.infocode(root))

        val out = ArrayList<City>()
        Json.each(Json.arr(root, "districts")) { d ->
            val code = Json.str(d, "citycode").trim()
            val name = Json.str(d, "name").trim()
            if (code.isNotEmpty() && name.isNotEmpty()) {
                out.add(City(name, code))
            }
        }
        return AmapResult.ok(out.distinctBy { it.code })
    }
}

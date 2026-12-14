package org.caojun.yitang.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 高德响应的取值工具。
 *
 * 高德字段类型极不稳定：同一个字段有时是字符串 "2948"、有时是数字 2948、
 * 缺失时是 ""、数组缺失时是 []（实测 `"importance":[]`）。
 * 所以一律走这里的 opt* 方法，不要直接 `getInt`。
 */
internal object Json {

    /** 取字符串；缺失、空数组、空对象都返回 ""。 */
    fun str(o: JSONObject?, key: String): String {
        if (o == null || !o.has(key)) return ""
        val v = o.opt(key) ?: return ""
        return when (v) {
            is String -> v
            is JSONArray -> ""
            is JSONObject -> ""
            else -> v.toString()
        }
    }

    /** 取整数；空串、非数字、缺失都返回 [default]。 */
    fun int(o: JSONObject?, key: String, default: Int = 0): Int =
        str(o, key).toIntOrNull() ?: default

    /** 取小数；票价 "7.0"、"19.500000" 都能吃。 */
    fun double(o: JSONObject?, key: String, default: Double = 0.0): Double =
        str(o, key).toDoubleOrNull() ?: default

    /** 取子对象；值为 {} 或缺失时返回 null。 */
    fun obj(o: JSONObject?, key: String): JSONObject? {
        if (o == null || !o.has(key)) return null
        return o.optJSONObject(key)?.takeIf { it.length() > 0 }
    }

    /** 取数组；值为 ""、缺失、非数组时返回空数组。 */
    fun arr(o: JSONObject?, key: String): JSONArray {
        if (o == null || !o.has(key)) return JSONArray()
        return o.optJSONArray(key) ?: JSONArray()
    }

    /** 遍历数组，跳过非对象元素。 */
    fun each(a: JSONArray, block: (JSONObject) -> Unit) {
        for (i in 0 until a.length()) {
            a.optJSONObject(i)?.let(block)
        }
    }

    /** 状态检查：status 可能是 1 也可能是 "1"。 */
    fun isOk(root: JSONObject): Boolean = str(root, "status") == "1"

    fun info(root: JSONObject): String = str(root, "info")

    fun infocode(root: JSONObject): String = str(root, "infocode")
}

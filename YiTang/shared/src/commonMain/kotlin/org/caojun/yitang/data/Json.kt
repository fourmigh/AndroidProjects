package org.caojun.yitang.data

import kotlinx.serialization.json.Json as KJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 高德响应的取值工具（Kotlin Multiplatform，Android 与 JS 共用）。
 *
 * 高德字段类型极不稳定：同一个字段有时是字符串 "2948"、有时是数字 2948、
 * 缺失时是 ""、数组缺失时是 []（实测 `"importance":[]`）。
 * 所以一律走这里的 opt* 方法，不要直接强转。
 */
internal object Json {

    /** 解析响应体为 JsonObject；畸形返回 null。 */
    fun parse(body: String): JsonObject? = runCatching {
        KJson.parseToJsonElement(body) as? JsonObject
    }.getOrNull()

    /** 取字符串；缺失、null、空数组、空对象都返回 ""。 */
    fun str(o: JsonObject?, key: String): String {
        val el = o?.get(key) ?: return ""
        if (el is JsonNull) return ""
        if (el !is JsonPrimitive) return ""
        return el.content
    }

    /** 取整数；空串、非数字、缺失都返回 [default]。 */
    fun int(o: JsonObject?, key: String, default: Int = 0): Int =
        str(o, key).toIntOrNull() ?: default

    /** 取小数；票价 "7.0"、"19.500000" 都能吃。 */
    fun double(o: JsonObject?, key: String, default: Double = 0.0): Double =
        str(o, key).toDoubleOrNull() ?: default

    /** 取子对象；值为 {} 或缺失时返回 null。 */
    fun obj(o: JsonObject?, key: String): JsonObject? {
        val el = o?.get(key) as? JsonObject ?: return null
        return el.takeIf { it.isNotEmpty() }
    }

    /** 取数组；值为 ""、缺失、非数组时返回空数组。 */
    fun arr(o: JsonObject?, key: String): JsonArray =
        o?.get(key) as? JsonArray ?: JsonArray(emptyList())

    /** 遍历数组，跳过非对象元素。 */
    fun each(a: JsonArray, block: (JsonObject) -> Unit) {
        a.forEach { el -> if (el is JsonObject) block(el) }
    }

    /** 状态检查：status 可能是 1 也可能是 "1"。 */
    fun isOk(root: JsonObject): Boolean = str(root, "status") == "1"

    fun info(root: JsonObject): String = str(root, "info")

    fun infocode(root: JsonObject): String = str(root, "infocode")
}

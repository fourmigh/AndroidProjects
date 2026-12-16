package org.caojun.yitang.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.MixedRoutePlanner
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.domain.TransportMode

/**
 * JS 门面使用的 JSON 协议（commonMain 实现，JVM 与 JS 共用，便于跨平台单测）。
 *
 * 请求（[plan] 的 requestJson）：
 * ```json
 * {
 *   "webKey": "...",
 *   "origin": {"name": "起点", "lng": 121.47, "lat": 31.23, "cityCode": "021"},
 *   "destination": {"name": "终点", "lng": 121.32, "lat": 31.19, "cityCode": "021"},
 *   "settings": { ...可省略，字段同 RideSettings... }
 * }
 * ```
 * 响应永远是 JSON 字符串，不向调用方抛裸异常：
 * - 成功：`{"ok":true,"result":{...PlanResult...}}`
 * - 失败：`{"ok":false,"error":"...","info":"..."?,"infocode":"..."?,"kind":"..."?}`
 */
object PlanJson {

    /** 默认骑行参数（默认值来自 [RideSettings.DEFAULT]，小程序初始化设置页可用）。 */
    fun defaultRideSettingsJson(): String = PlanCacheCodec.encodeSettingsJson(RideSettings.DEFAULT)

    /** 可用方案类型枚举名（给 JS 侧做下拉选项）。 */
    fun transportModesJson(): String = buildJsonArray {
        TransportMode.entries.forEach { add(JsonPrimitive(it.name)) }
    }.toString()

    suspend fun plan(
        requestJson: String,
        transport: HttpTransport? = null,
        minIntervalMs: Long = 250L,
    ): String {
        return try {
            val root = Json.parse(requestJson)
            ?: return errorJson("BAD_REQUEST", "root must be a JSON object")
        val webKey = strOf(root["webKey"]).orEmpty()
        if (webKey.isBlank()) return errorJson("BAD_REQUEST", "missing webKey")

        val origin = parsePlace(root["origin"])
            ?: return errorJson("BAD_REQUEST", "missing or invalid origin")
        val destination = parsePlace(root["destination"])
            ?: return errorJson("BAD_REQUEST", "missing or invalid destination")

        val settings = when (val el = root["settings"]) {
            null -> RideSettings.DEFAULT
            is JsonObject -> PlanCacheCodec.decodeSettingsJson(el.toString())
                ?: return errorJson("BAD_REQUEST", "invalid settings")
            else -> return errorJson("BAD_REQUEST", "settings must be a JSON object")
        }.sanitized()

        val api = AmapApi(
            webKey = webKey,
            transport = transport ?: defaultHttpTransport(),
            minIntervalMs = minIntervalMs,
        )
        val result = MixedRoutePlanner(
            source = AmapRouteDataSource(api),
            config = settings.toPlannerConfig(),
        ).plan(origin, destination)

        when (result) {
            is AmapResult.Ok -> buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("result", kotlinx.serialization.json.Json.parseToJsonElement(
                    PlanCacheCodec.encodeResultJson(result.value)
                ))
            }.toString()

            is AmapResult.Err -> buildJsonObject {
                put("ok", JsonPrimitive(false))
                put("error", JsonPrimitive(result.info))
                put("info", JsonPrimitive(result.info))
                put("infocode", JsonPrimitive(result.infocode))
                put("kind", JsonPrimitive(result.kind.name))
            }.toString()
        }
        } catch (e: Throwable) {
            // 不把 Kotlin/JS 异常直接抛给宿主
            errorJson("EXCEPTION_${e::class.simpleName ?: "Error"}", e.message ?: "")
        }
    }

    private fun errorJson(code: String, message: String): String = buildJsonObject {
        put("ok", JsonPrimitive(false))
        put("error", JsonPrimitive(if (message.isBlank()) code else "$code: $message"))
        put("kind", JsonPrimitive("BAD_REQUEST"))
    }.toString()

    private fun parsePlace(el: JsonElement?): Place? {
        val o = el as? JsonObject ?: return null
        val name = strOf(o["name"]) ?: return null
        val lng = o["lng"].toDoubleOrNull() ?: return null
        val lat = o["lat"].toDoubleOrNull() ?: return null
        val cityCode = strOf(o["cityCode"]) ?: return null
        val poiId = strOf(o["poiId"])?.takeIf { it.isNotEmpty() }
        return Place(
            name = name,
            location = LatLng(lng, lat),
            cityCode = cityCode,
            poiId = poiId,
        )
    }

    private fun strOf(el: JsonElement?): String? {
        val p = el as? JsonPrimitive ?: return null
        return p.contentOrNull
    }

    private fun JsonElement?.toDoubleOrNull(): Double? = strOf(this)?.toDoubleOrNull()
}

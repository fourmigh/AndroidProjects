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
import org.caojun.yitang.domain.PoiKind
import org.caojun.yitang.domain.RawBicycleEntry
import org.caojun.yitang.domain.RawPoiEntry
import org.caojun.yitang.domain.RawPlanSnapshot
import org.caojun.yitang.domain.RawTransitEntry
import org.caojun.yitang.domain.TransitStop

/**
 * 原始数据缓存（[RawPlanSnapshot]）的 JSON 编解码。
 *
 * 与 [PlanCacheCodec] 分开存文件：原始数据按起终点存、不依赖骑行参数，
 * 最终结果仍按 [org.caojun.yitang.domain.RideSettings] 分组。
 * 解码容错：单条坏快照/坏响应跳过，整文件坏掉返回空列表。
 */
object RawPlanCacheCodec {

    private const val VERSION = 1

    fun encode(snapshots: List<RawPlanSnapshot>): String = buildJsonObject {
        put("version", VERSION)
        put("snapshots", buildJsonArray {
            snapshots.forEach { add(encodeSnapshot(it)) }
        })
    }.toString()

    fun decode(text: String): List<RawPlanSnapshot> = runCatching {
        val root = Json.parseToJsonElement(text) as? JsonObject ?: return emptyList()
        val arr = root["snapshots"] as? JsonArray ?: return emptyList()
        buildList {
            arr.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                runCatching { decodeSnapshot(obj) }.getOrNull()?.let(::add)
            }
        }
    }.getOrDefault(emptyList())

    private fun encodeSnapshot(s: RawPlanSnapshot): JsonObject = buildJsonObject {
        put("id", s.id)
        put("origin", PlanCacheCodec.encodePlaceForRaw(s.origin))
        put("destination", PlanCacheCodec.encodePlaceForRaw(s.destination))
        put("createdAtMs", s.createdAtMs)
        put("transit", buildJsonArray {
            s.transit.forEach { e ->
                add(buildJsonObject {
                    put("key", e.key)
                    put("routes", buildJsonArray {
                        e.routes.forEach { add(PlanCacheCodec.encodeRouteForRaw(it)) }
                    })
                })
            }
        })
        put("bicycle", buildJsonArray {
            s.bicycle.forEach { e ->
                add(buildJsonObject {
                    put("key", e.key)
                    put("routes", buildJsonArray {
                        e.routes.forEach { add(PlanCacheCodec.encodeRouteForRaw(it)) }
                    })
                })
            }
        })
        put("pois", buildJsonArray {
            s.pois.forEach { e ->
                add(buildJsonObject {
                    put("key", e.key)
                    put("radiusM", e.radiusM)
                    put("stops", buildJsonArray {
                        e.stops.forEach { add(encodeStop(it)) }
                    })
                })
            }
        })
    }

    private fun decodeSnapshot(o: JsonObject): RawPlanSnapshot {
        val transit = (o["transit"] as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            runCatching {
                RawTransitEntry(
                    key = obj.str("key"),
                    routes = (obj["routes"] as? JsonArray).orEmpty().map {
                        PlanCacheCodec.decodeRouteForRaw(it as JsonObject)
                    },
                )
            }.getOrNull()
        }
        val bicycle = (o["bicycle"] as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            runCatching {
                RawBicycleEntry(
                    key = obj.str("key"),
                    routes = (obj["routes"] as? JsonArray).orEmpty().map {
                        PlanCacheCodec.decodeRouteForRaw(it as JsonObject)
                    },
                )
            }.getOrNull()
        }
        val pois = (o["pois"] as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            runCatching {
                RawPoiEntry(
                    key = obj.str("key"),
                    radiusM = obj.int("radiusM"),
                    stops = (obj["stops"] as? JsonArray).orEmpty().map {
                        decodeStop(it as JsonObject)
                    },
                )
            }.getOrNull()
        }
        return RawPlanSnapshot(
            id = o.str("id"),
            origin = PlanCacheCodec.decodePlaceForRaw(o.reqObj("origin")),
            destination = PlanCacheCodec.decodePlaceForRaw(o.reqObj("destination")),
            createdAtMs = o.long("createdAtMs"),
            transit = transit,
            bicycle = bicycle,
            pois = pois,
        )
    }

    private fun encodeStop(s: TransitStop): JsonObject = buildJsonObject {
        put("id", s.id)
        put("name", s.name)
        put("location", PlanCacheCodec.encodeLatLngForRaw(s.location))
        put("kind", s.kind.name)
        put("parentId", s.parentId)
    }

    private fun decodeStop(o: JsonObject): TransitStop = TransitStop(
        id = o.str("id"),
        name = o.str("name"),
        location = PlanCacheCodec.decodeLatLngForRaw(o.reqObj("location")),
        kind = runCatching { PoiKind.valueOf(o.str("kind")) }.getOrDefault(PoiKind.STATION),
        parentId = o.str("parentId"),
    )

    // ---------- JsonObject helpers ----------

    private fun JsonObject.reqObj(key: String): JsonObject =
        this[key] as? JsonObject ?: error("missing $key")

    private fun JsonObject.str(key: String, default: String = ""): String {
        val el = this[key] ?: return default
        if (el is JsonNull || el !is JsonPrimitive) return default
        return el.contentOrNull ?: default
    }

    private fun JsonObject.int(key: String, default: Int = 0): Int =
        str(key).toIntOrNull() ?: default

    private fun JsonObject.long(key: String, default: Long = 0L): Long =
        str(key).toLongOrNull() ?: default

    private fun List<JsonElement>.orEmpty(): List<JsonElement> = this

    private fun JsonObjectBuilder.put(key: String, value: String) = put(key, JsonPrimitive(value))
    private fun JsonObjectBuilder.put(key: String, value: Int) = put(key, JsonPrimitive(value))
    private fun JsonObjectBuilder.put(key: String, value: Long) = put(key, JsonPrimitive(value))
}

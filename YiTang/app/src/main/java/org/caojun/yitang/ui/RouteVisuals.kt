package org.caojun.yitang.ui

import android.content.Context
import androidx.compose.ui.graphics.Color
import org.caojun.yitang.R
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.Leg
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.TrainLeg
import org.caojun.yitang.domain.TransitLeg
import org.caojun.yitang.ui.theme.LegColors
import java.util.Locale

/** 分段配色：步行灰、骑行橙、地铁蓝、公交红、火车紫。 */
fun legColor(leg: Leg): Color = when {
    leg.kind == LegKind.WALK -> LegColors.Walk
    leg.kind == LegKind.RIDE -> LegColors.Ride
    leg.kind == LegKind.TRAIN -> LegColors.Transfer
    leg is TransitLeg && leg.isMetro -> LegColors.Subway
    leg.kind == LegKind.TRANSIT -> LegColors.Bus
    else -> LegColors.Transfer
}

/** 步行用虚线，其余实线。 */
fun legIsDotted(leg: Leg): Boolean = leg.kind == LegKind.WALK

/** 方案的主要公共交通类型，用于列表卡片票价左边的文字胶囊。 */
enum class TransportKind { METRO, BUS, METRO_BUS, TRAIN, WALK }

fun transportKind(route: Route): TransportKind = when {
    route.hasMetro && route.hasBus -> TransportKind.METRO_BUS
    route.hasMetro -> TransportKind.METRO
    route.hasBus -> TransportKind.BUS
    route.hasTrain -> TransportKind.TRAIN
    else -> TransportKind.WALK
}

/** 换乘点：站名 + 坐标。 */
data class MapPoint(val name: String, val location: LatLng)

/**
 * 找出一条路线里的换乘点：相邻两段乘车段（公交/地铁/火车）的衔接位置。
 *
 * 坐标优先用前一段的出站口（地铁 `alightingExit`），没有则用前一段下车站中心
 * （公交没有出入口）；名称取前一段下车站名，没有则取后一段上车站名。
 * 直达方案（不足两段乘车）返回空。
 * 方案页的换乘点文字胶囊已移除，目前主要供单测使用；详情分界线用 [legBoundaryPoint]。
 */
fun transferPoints(route: Route): List<MapPoint> {
    val rides = route.legs.filter { it is TransitLeg || it is TrainLeg }
    if (rides.size < 2) return emptyList()
    val out = ArrayList<MapPoint>()
    for (i in 0 until rides.size - 1) {
        val prev = rides[i]
        val next = rides[i + 1]
        val prevTransit = prev as? TransitLeg
        val location = prevTransit?.alightingExit?.location ?: prev.to.location
        val name = prev.to.name.ifEmpty { next.from.name }
        out.add(MapPoint(name, location))
    }
    return out.distinctBy { "${it.location.lng},${it.location.lat}" }
}

/**
 * 第 [index] 段结束后的衔接点（用于分段详情分界线上的地图按钮，index < legs.lastIndex）。
 *
 * 坐标优先取前一段的终点（地铁出站口 → 站中心），前一段没有有效坐标时退回后一段的起点
 * （地铁上车口 → 站中心）；坐标缺失或为 (0,0) 时返回 null。
 */
fun legBoundaryPoint(route: Route, index: Int): MapPoint? {
    if (index !in 0 until route.legs.lastIndex) return null
    val prev = route.legs[index]
    val next = route.legs[index + 1]
    val prevLoc = when (prev) {
        is TransitLeg -> prev.alightingExit?.location ?: prev.to.location
        else -> prev.to.location
    }
    val nextLoc = when (next) {
        is TransitLeg -> next.boardingEntrance?.location ?: next.from.location
        else -> next.from.location
    }
    val location = if (prevLoc.isValid()) prevLoc else nextLoc
    if (!location.isValid()) return null
    val name = prev.to.name.ifEmpty { next.from.name }
    return MapPoint(name, location)
}

private fun LatLng.isValid(): Boolean = lat != 0.0 || lng != 0.0

/** 高德的时间字段是 HHMM 字符串，如 "0537" → "05:37"。空串返回空。 */
fun formatHhmm(hhmm: String): String {
    val t = hhmm.trim()
    if (t.length != 4 || t.any { !it.isDigit() }) return t
    return "${t.substring(0, 2)}:${t.substring(2, 4)}"
}

/** 票价，去掉多余的小数位：21.0 → "21"，7.5 → "7.5"。 */
fun formatFare(fare: Double): String {
    if (fare <= 0.0) return "0"
    val rounded = Math.round(fare * 10) / 10.0
    return if (rounded == rounded.toInt().toDouble()) rounded.toInt().toString()
    else String.format(Locale.US, "%.1f", rounded)
}

fun durationText(context: Context, seconds: Int): String = when {
    seconds <= 0 -> context.getString(R.string.duration_unknown)
    seconds < 60 -> context.getString(R.string.duration_less_minute)
    seconds < 3600 -> context.getString(R.string.duration_minutes, (seconds + 59) / 60)
    else -> {
        val h = seconds / 3600
        val m = (seconds % 3600 + 59) / 60
        if (m == 0) context.getString(R.string.duration_hours, h)
        else context.getString(R.string.duration_hours_minutes, h, m)
    }
}

fun distanceText(context: Context, meters: Int): String = when {
    meters <= 0 -> context.getString(R.string.distance_zero)
    meters < 1000 -> context.getString(R.string.distance_meters, meters)
    else -> context.getString(R.string.distance_km, meters / 1000.0)
}

fun tagText(context: Context, tag: PlanTag): String = context.getString(
    when (tag) {
        PlanTag.RECOMMENDED -> R.string.tag_recommended
        PlanTag.DIRECT -> R.string.tag_direct
        PlanTag.HAS_TAXI -> R.string.tag_has_taxi
        PlanTag.FASTEST -> R.string.tag_fastest
        PlanTag.LEAST_WALK -> R.string.tag_least_walk
        PlanTag.FEWEST_TRANSFER -> R.string.tag_fewest_transfer
        PlanTag.CHEAPEST -> R.string.tag_cheapest
    }
)

fun transfersText(context: Context, transfers: Int): String =
    if (transfers <= 0) context.getString(R.string.transfers_zero)
    else context.getString(R.string.transfers_n, transfers)

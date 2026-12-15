package org.caojun.yitang.ui

import android.content.Context
import androidx.compose.ui.graphics.Color
import org.caojun.yitang.R
import org.caojun.yitang.domain.Leg
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.domain.Route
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

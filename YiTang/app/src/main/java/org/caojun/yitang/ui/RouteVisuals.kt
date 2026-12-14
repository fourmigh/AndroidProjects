package org.caojun.yitang.ui

import androidx.compose.ui.graphics.Color
import org.caojun.yitang.domain.Leg
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.domain.TransitLeg
import org.caojun.yitang.ui.theme.LegColors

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

fun formatDuration(seconds: Int): String = when {
    seconds <= 0 -> "—"
    seconds < 60 -> "不足 1 分钟"
    seconds < 3600 -> "${(seconds + 59) / 60} 分钟"
    else -> {
        val h = seconds / 3600
        val m = (seconds % 3600 + 59) / 60
        if (m == 0) "$h 小时" else "$h 小时 $m 分"
    }
}

fun formatDistance(meters: Int): String = when {
    meters <= 0 -> "0 米"
    meters < 1000 -> "$meters 米"
    // 固定 Locale.US，避免在逗号小数点的语言环境下出现 "1,2 公里"
    else -> String.format(java.util.Locale.US, "%.1f 公里", meters / 1000.0)
}

fun planTagLabel(tag: PlanTag): String = when (tag) {
    PlanTag.RECOMMENDED -> "推荐"
    PlanTag.DIRECT -> "直达"
    PlanTag.HAS_TAXI -> "含打车"
    PlanTag.FASTEST -> "最快"
    PlanTag.LEAST_WALK -> "少走路"
    PlanTag.FEWEST_TRANSFER -> "少换乘"
    PlanTag.CHEAPEST -> "最省"
}

/** 方案里换乘次数对应的简短说明。 */
fun transfersLabel(transfers: Int): String =
    if (transfers <= 0) "直达" else "换乘 $transfers 次"

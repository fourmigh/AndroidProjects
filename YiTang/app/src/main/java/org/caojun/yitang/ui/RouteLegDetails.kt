package org.caojun.yitang.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.caojun.yitang.R
import org.caojun.yitang.domain.Leg
import org.caojun.yitang.domain.LegKind
import org.caojun.yitang.domain.NamedLocation
import org.caojun.yitang.domain.PathLeg
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Stop
import org.caojun.yitang.domain.TaxiLeg
import org.caojun.yitang.domain.TrainLeg
import org.caojun.yitang.domain.TransitLeg

/** 分段标题类型。文本在渲染时从 resources 取。 */
enum class LegTitle { WALK, RIDE, TRANSFER, TAXI, LINE }

/**
 * 展开后的单段信息（纯数据，不含文案）。
 *
 * 文本由 [RouteLegDetails] 用 resources 拼，测试只断言结构。
 */
data class LegSegment(
    val kind: LegKind,
    val title: LegTitle,
    /** 乘车段/火车段显示线路或车次 */
    val lineName: String = "",
    val from: String,
    val to: String,
    val distanceM: Int = 0,
    val durationS: Int = 0,
    val stationCount: Int = 0,
    val firstTrain: String = "",
    val lastTrain: String = "",
    val fareYuan: Double? = null,
    val viaStops: List<String> = emptyList(),
    val isTransferWalk: Boolean = false,
)

/**
 * 把一条路线拆成可读的分段明细。
 *
 * 步行段本身没有起终点名称（解析时是空串），所以按上下文补：
 * - 首段：起点 → 下一段乘车段的「上车站 + 入口」
 * - 中间：上一段的「下车站 + 出口」 → 下一段的「上车站 + 入口」，标成站内换乘
 * - 末段：上一段的「下车站 + 出口」 → 终点
 */
fun buildLegSegments(
    route: Route,
    originLabel: String,
    destLabel: String,
): List<LegSegment> {
    val legs = route.legs
    return legs.mapIndexed { index, leg ->
        when (leg) {
            is TransitLeg -> LegSegment(
                kind = leg.kind,
                title = LegTitle.LINE,
                // 线路名带终点说明，如「地铁14号线(桂桥路--封浜)」，只留前半段
                lineName = leg.lineName.substringBefore("(").ifEmpty { leg.lineName },
                from = stationLabel(leg.from, leg.boardingEntrance),
                to = stationLabel(leg.to, leg.alightingExit),
                stationCount = leg.stationCount,
                firstTrain = leg.firstTrainTime,
                lastTrain = leg.lastTrainTime,
                viaStops = leg.viaStops.map { it.name },
            )
            is TrainLeg -> LegSegment(
                kind = leg.kind,
                title = LegTitle.LINE,
                lineName = leg.tripNo,
                from = joinNameTime(leg.from.name, leg.departTime),
                to = joinNameTime(leg.to.name, leg.arriveTime),
                durationS = leg.durationS,
                fareYuan = leg.spaces.firstOrNull()?.priceYuan,
            )
            is PathLeg -> pathSegment(legs, index, leg, originLabel, destLabel)
            is TaxiLeg -> LegSegment(
                kind = leg.kind,
                title = LegTitle.TAXI,
                from = leg.from.name,
                to = leg.to.name,
                durationS = leg.durationS,
                fareYuan = leg.fareYuan,
            )
        }
    }
}

private fun pathSegment(
    legs: List<Leg>,
    index: Int,
    leg: PathLeg,
    originLabel: String,
    destLabel: String,
): LegSegment {
    val prevTransit = legs.subList(0, index).filterIsInstance<TransitLeg>().lastOrNull()
    val nextTransit = legs.subList(index + 1, legs.size).filterIsInstance<TransitLeg>().firstOrNull()
    val isTransfer = leg.kind == LegKind.WALK && prevTransit != null && nextTransit != null

    val from = when {
        // 骑行段的起终点是规划时填好的，直接用
        leg.kind == LegKind.RIDE && leg.from.name.isNotEmpty() -> leg.from.name
        prevTransit != null -> stationLabel(prevTransit.to, prevTransit.alightingExit)
        else -> originLabel
    }
    val to = when {
        leg.kind == LegKind.RIDE && leg.to.name.isNotEmpty() -> leg.to.name
        nextTransit != null -> stationLabel(nextTransit.from, nextTransit.boardingEntrance)
        else -> destLabel
    }

    return LegSegment(
        kind = leg.kind,
        title = when {
            leg.kind == LegKind.RIDE -> LegTitle.RIDE
            isTransfer -> LegTitle.TRANSFER
            else -> LegTitle.WALK
        },
        from = from,
        to = to,
        distanceM = leg.distanceM,
        durationS = leg.durationS,
        isTransferWalk = isTransfer,
    )
}

/** 「人民广场」+「3号口」→「人民广场 3号口」；缺失时退回可用的一项。 */
private fun stationLabel(stop: Stop, entrance: NamedLocation?): String = when {
    stop.name.isEmpty() -> entrance?.name.orEmpty()
    entrance == null || entrance.name.isEmpty() -> stop.name
    else -> "${stop.name} ${entrance.name}"
}

private fun joinNameTime(name: String, time: String): String = when {
    name.isEmpty() -> time
    time.isEmpty() -> name
    else -> "$name $time"
}

/** 展开的分段明细。中间站默认收起，点「中间站 N」才展开；分段分界线上可点地图按钮全屏看衔接点。 */
@Composable
fun RouteLegDetails(
    route: Route,
    originLabel: String,
    destLabel: String,
    modifier: Modifier = Modifier,
    onShowMap: (MapPoint) -> Unit = {},
    /** 导出分享图模式：展开所有中间站，隐藏可点击的地图按钮 */
    exportMode: Boolean = false,
) {
    val segments = remember(route, originLabel, destLabel) {
        buildLegSegments(route, originLabel, destLabel)
    }
    Column(modifier.fillMaxWidth()) {
        segments.forEachIndexed { index, segment ->
            if (index > 0) {
                val boundary = legBoundaryPoint(route, index - 1)?.let { p ->
                    val label = segments[index - 1].to.ifEmpty { segment.from }
                    if (label.isEmpty()) p else p.copy(name = label)
                }
                if (boundary != null && !exportMode) {
                    SegmentDivider(onClick = { onShowMap(boundary) })
                } else {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 6.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                    )
                }
            }
            LegSegmentRow(segment = segment, leg = route.legs[index], exportMode = exportMode)
        }
    }
}

/**
 * 分段分界线 + 右端圆形地图按钮：和首页起终点分界线上的对调按钮同款，
 * 按钮圆心压在线上，卡片底色遮住身后的线。
 */
@Composable
private fun SegmentDivider(onClick: () -> Unit) {
    val desc = stringResource(R.string.map_view)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp),
    ) {
        HorizontalDivider(
            modifier = Modifier.align(Alignment.Center),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(30.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                    shape = CircleShape,
                )
                .clickable(onClick = onClick)
                .semantics { contentDescription = desc },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_map_pin),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun LegSegmentRow(segment: LegSegment, leg: Leg, exportMode: Boolean = false) {
    val context = LocalContext.current
    var showVia by remember(segment) { mutableStateOf(false) }
    val viaVisible = exportMode || showVia

    val title = when (segment.title) {
        LegTitle.LINE -> segment.lineName
        LegTitle.WALK -> context.getString(R.string.leg_walk)
        LegTitle.RIDE -> context.getString(R.string.leg_ride)
        LegTitle.TRANSFER -> context.getString(R.string.leg_transfer)
        LegTitle.TAXI -> context.getString(R.string.leg_taxi)
    }
    val meta = buildMeta(context, segment)
    val separator = context.getString(R.string.meta_separator)

    Row(Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .padding(top = 5.dp)
                .size(9.dp)
                .background(legColor(leg), CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (segment.viaStops.isNotEmpty() && !exportMode) {
                    TextButton(onClick = { showVia = !showVia }) {
                        Text(
                            text = if (showVia) {
                                context.getString(R.string.leg_via_hide)
                            } else {
                                context.getString(R.string.leg_via_show, segment.viaStops.size)
                            },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            Text(
                text = context.getString(R.string.leg_from_to, segment.from, segment.to),
                style = MaterialTheme.typography.bodySmall,
            )
            if (meta.isNotEmpty()) {
                Text(
                    text = meta.joinToString(separator),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }
            if (viaVisible) {
                Text(
                    text = segment.viaStops.joinToString(context.getString(R.string.list_separator)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                )
            }
        }
    }
}

private fun buildMeta(context: Context, segment: LegSegment): List<String> = buildList {
    when (segment.title) {
        LegTitle.LINE -> {
            if (segment.stationCount > 0) {
                add(context.getString(R.string.leg_stations, segment.stationCount))
            }
            if (segment.firstTrain.isNotEmpty()) {
                add(context.getString(R.string.leg_first_train, formatHhmm(segment.firstTrain)))
            }
            if (segment.lastTrain.isNotEmpty()) {
                add(context.getString(R.string.leg_last_train, formatHhmm(segment.lastTrain)))
            }
            if (segment.durationS > 0 && segment.stationCount == 0) {
                add(context.getString(R.string.leg_about, durationText(context, segment.durationS)))
            }
            segment.fareYuan?.let {
                add(context.getString(R.string.routes_fare, formatFare(it)))
            }
        }
        LegTitle.TAXI -> {
            segment.fareYuan?.let {
                add(context.getString(R.string.routes_fare, formatFare(it)))
            }
            if (segment.durationS > 0) {
                add(context.getString(R.string.leg_about, durationText(context, segment.durationS)))
            }
        }
        else -> {
            if (segment.distanceM > 0) add(distanceText(context, segment.distanceM))
            if (segment.durationS > 0) {
                add(context.getString(R.string.leg_about, durationText(context, segment.durationS)))
            }
            segment.fareYuan?.let {
                add(context.getString(R.string.routes_fare, formatFare(it)))
            }
        }
    }
}

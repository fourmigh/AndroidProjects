package org.caojun.yitang.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import org.caojun.yitang.domain.LatLng as DomainLatLng
import org.caojun.yitang.domain.Leg
import org.caojun.yitang.domain.Route
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * lite 版路线地图：不依赖高德地图 SDK，直接用 Compose Canvas 画路线折线与起终点。
 *
 * 坐标仍是高德 GCJ-02 的 `LatLng(lng, lat)`，按比例投影到当前画布并按最大范围自适应缩放，
 * 没有道路底图；功能与参数和 full 版的 [RouteMapView] 保持一致，调用方无感知。
 */
@Composable
fun RouteMapView(
    route: Route?,
    modifier: Modifier = Modifier,
    fitPaddingDp: Int = 40,
    interactive: Boolean = true,
) {
    val background = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    Box(modifier.background(background)) {
        Canvas(Modifier.fillMaxSize()) {
            if (route != null) drawRoute(route, focus = null, fitPaddingPx = fitPaddingDp.dp.toPx())
        }
    }
}

/**
 * lite 版换乘点地图：画出整条路线，并用蓝点高亮 [point]。
 *
 * 不依赖高德 SDK；[zoom] / [title] 保留签名以兼容 full 版调用方。
 */
@Composable
fun PointMapView(
    route: Route?,
    point: DomainLatLng,
    title: String,
    zoom: Float = 17.5f,
    modifier: Modifier = Modifier,
) {
    val background = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    Box(modifier.background(background)) {
        Canvas(Modifier.fillMaxSize()) {
            if (route != null) {
                drawRoute(route, focus = point, fitPaddingPx = 24.dp.toPx())
            } else {
                drawPoint(point)
            }
        }
    }
}

private fun DrawScope.drawRoute(route: Route, focus: DomainLatLng?, fitPaddingPx: Float) {
    val points = route.legs.flatMap { it.plottablePoints() }
    if (points.isEmpty()) return

    val minLng = points.minOf { it.lng }
    val maxLng = points.maxOf { it.lng }
    val minLat = points.minOf { it.lat }
    val maxLat = points.maxOf { it.lat }
    val midLng = (minLng + maxLng) / 2.0
    val midLat = (minLat + maxLat) / 2.0
    val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(0.01)

    val padding = fitPaddingPx.coerceAtMost(min(size.width, size.height) / 3f)
    val availableWidth = (size.width - padding * 2).coerceAtLeast(1f)
    val availableHeight = (size.height - padding * 2).coerceAtLeast(1f)
    // 很小的范围给一个最小跨度，避免缩放到单点导致比例失真
    val xSpan = ((maxLng - minLng) * cosLat).coerceAtLeast(MIN_SPAN_DEG)
    val ySpan = (maxLat - minLat).coerceAtLeast(MIN_SPAN_DEG)
    val scale = min(availableWidth / xSpan, availableHeight / ySpan)
    val centerX = size.width / 2f
    val centerY = size.height / 2f

    fun project(p: DomainLatLng): Offset = Offset(
        x = centerX + ((p.lng - midLng) * cosLat * scale).toFloat(),
        y = centerY - ((p.lat - midLat) * scale).toFloat(),
    )

    route.legs.forEach { leg -> drawLeg(leg, ::project) }

    val start = points.first()
    val end = points.last()
    drawCircle(Color.White, radius = START_RADIUS + 2f, center = project(start))
    drawCircle(Color(0xFF2DA44E), radius = START_RADIUS, center = project(start))
    drawCircle(Color.White, radius = START_RADIUS + 2f, center = project(end))
    drawCircle(Color(0xFFCF222E), radius = START_RADIUS, center = project(end))

    if (focus != null && focus.isPlottable()) {
        val c = project(focus)
        drawCircle(Color.White, radius = FOCUS_RADIUS + 3f, center = c)
        drawCircle(Color(0xFF1E88E5), radius = FOCUS_RADIUS, center = c)
    }
}

private fun DrawScope.drawLeg(leg: Leg, project: (DomainLatLng) -> Offset) {
    val pts = leg.plottablePoints()
    if (pts.size < 2) return
    val path = Path().apply {
        val first = project(pts.first())
        moveTo(first.x, first.y)
        for (i in 1 until pts.size) {
            val p = project(pts[i])
            lineTo(p.x, p.y)
        }
    }
    val dotted = legIsDotted(leg)
    drawPath(
        path = path,
        color = legColor(leg),
        style = Stroke(
            width = if (dotted) 5f else 7f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
            pathEffect = if (dotted) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null,
        ),
    )
}

private fun DrawScope.drawPoint(point: DomainLatLng) {
    if (!point.isPlottable()) return
    val c = Offset(size.width / 2f, size.height / 2f)
    drawCircle(Color.White, radius = FOCUS_RADIUS + 3f, center = c)
    drawCircle(Color(0xFF1E88E5), radius = FOCUS_RADIUS, center = c)
}

private fun Leg.plottablePoints(): List<DomainLatLng> {
    val polyline = polyline.filter { it.isPlottable() }
    if (polyline.isNotEmpty()) return polyline
    return listOf(from.location, to.location).filter { it.isPlottable() }
}

private fun DomainLatLng.isPlottable(): Boolean = !(lat == 0.0 && lng == 0.0)

private const val MIN_SPAN_DEG = 0.002
private const val START_RADIUS = 7f
private const val FOCUS_RADIUS = 7f

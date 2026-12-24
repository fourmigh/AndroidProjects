package org.caojun.yitang.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapView
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.PolylineOptions
import org.caojun.yitang.R
import org.caojun.yitang.domain.LatLng as DomainLatLng
import org.caojun.yitang.domain.Leg
import org.caojun.yitang.domain.Route

/**
 * 路线地图：按段着色画 polyline，起点绿、终点红，自动缩放到整条路线。
 *
 * [route] 变化时重画（LaunchedEffect 以 route 为 key，data class 的相等性能用于去重）。
 * 注意高德 `LatLng(lat, lng)` 与领域模型 `LatLng(lng, lat)` **参数顺序相反**。
 */
@Composable
fun RouteMapView(
    route: Route?,
    modifier: Modifier = Modifier,
    fitPaddingDp: Int = 40,
    interactive: Boolean = true,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val originLabel = stringResource(R.string.marker_origin)
    val destLabel = stringResource(R.string.marker_dest)
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    val aMap = remember(mapView) { mapView.map }

    DisposableEffect(mapView) {
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(interactive) {
        // 标题栏小地图不响应拖动/缩放，点击由外层透明热区打开全屏
        aMap.uiSettings.setAllGesturesEnabled(interactive)
    }

    LaunchedEffect(route, fitPaddingDp) {
        aMap.clear()
        if (route == null) {
            aMap.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(SHANGHAI_LAT, SHANGHAI_LNG), 12f))
            return@LaunchedEffect
        }
        route.legs.forEach { drawLeg(aMap, it) }
        drawEndpoints(aMap, route, originLabel, destLabel)
        val paddingPx = with(density) { fitPaddingDp.dp.roundToPx() }
        fitBounds(aMap, route, paddingPx)
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

/**
 * 换乘点放大地图：画出整条路线着色，在 [point] 处加标记并放大到 [zoom]。
 *
 * 只在全屏弹窗打开时创建，关闭后随 composition 销毁，不增加常驻 MapView 数量。
 */
@Composable
fun PointMapView(
    route: Route?,
    point: DomainLatLng,
    title: String,
    zoom: Float = 17.5f,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    val aMap = remember(mapView) { mapView.map }

    DisposableEffect(mapView) {
        mapView.onResume()
        onDispose {
            mapView.onPause()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(route, point, zoom) {
        aMap.clear()
        route?.legs?.forEach { drawLeg(aMap, it) }
        val target = LatLng(point.lat, point.lng)
        aMap.addMarker(
            MarkerOptions()
                .position(target)
                .title(title)
                .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE))
        )
        aMap.moveCamera(CameraUpdateFactory.newLatLngZoom(target, zoom))
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun drawLeg(aMap: AMap, leg: Leg) {
    if (leg.polyline.size < 2) return
    val options = PolylineOptions()
        .addAll(leg.polyline.map { LatLng(it.lat, it.lng) })
        .color(legColor(leg).toArgb())
        .width(if (legIsDotted(leg)) 10f else 13f)
        .setDottedLine(legIsDotted(leg))
    aMap.addPolyline(options)
}

private fun drawEndpoints(aMap: AMap, route: Route, originLabel: String, destLabel: String) {
    val points = route.legs.flatMap { it.polyline }
    val start = points.firstOrNull() ?: return
    val end = points.lastOrNull() ?: return
    aMap.addMarker(
        MarkerOptions()
            .position(LatLng(start.lat, start.lng))
            .title(originLabel)
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN))
    )
    aMap.addMarker(
        MarkerOptions()
            .position(LatLng(end.lat, end.lng))
            .title(destLabel)
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED))
    )
}

private fun fitBounds(aMap: AMap, route: Route, paddingPx: Int) {
    val points = route.legs.flatMap { it.polyline }
    if (points.size < 2) return
    val builder = LatLngBounds.Builder()
    points.forEach { builder.include(LatLng(it.lat, it.lng)) }
    runCatching {
        aMap.moveCamera(CameraUpdateFactory.newLatLngBounds(builder.build(), paddingPx))
    }
}

private const val SHANGHAI_LAT = 31.2304
private const val SHANGHAI_LNG = 121.4737

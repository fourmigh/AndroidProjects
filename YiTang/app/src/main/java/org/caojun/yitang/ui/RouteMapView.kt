package org.caojun.yitang.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapView
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.PolylineOptions
import org.caojun.yitang.domain.Leg
import org.caojun.yitang.domain.Route

/**
 * 路线地图：按段着色画 polyline，起点绿、终点红，自动缩放到整条路线。
 *
 * [route] 变化时重画（LaunchedEffect 以 route 为 key，data class 的相等性能用于去重）。
 * 注意高德 `LatLng(lat, lng)` 与领域模型 `LatLng(lng, lat)` **参数顺序相反**。
 */
@Composable
fun RouteMapView(route: Route?, modifier: Modifier = Modifier) {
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

    LaunchedEffect(route) {
        aMap.clear()
        if (route == null) {
            aMap.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(SHANGHAI_LAT, SHANGHAI_LNG), 12f))
            return@LaunchedEffect
        }
        route.legs.forEach { drawLeg(aMap, it) }
        drawEndpoints(aMap, route)
        fitBounds(aMap, route)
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

private fun drawEndpoints(aMap: AMap, route: Route) {
    val points = route.legs.flatMap { it.polyline }
    val start = points.firstOrNull() ?: return
    val end = points.lastOrNull() ?: return
    aMap.addMarker(
        MarkerOptions()
            .position(LatLng(start.lat, start.lng))
            .title("起点")
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_GREEN))
    )
    aMap.addMarker(
        MarkerOptions()
            .position(LatLng(end.lat, end.lng))
            .title("终点")
            .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED))
    )
}

private fun fitBounds(aMap: AMap, route: Route) {
    val points = route.legs.flatMap { it.polyline }
    if (points.size < 2) return
    val builder = LatLngBounds.Builder()
    points.forEach { builder.include(LatLng(it.lat, it.lng)) }
    runCatching {
        aMap.moveCamera(CameraUpdateFactory.newLatLngBounds(builder.build(), 120))
    }
}

private const val SHANGHAI_LAT = 31.2304
private const val SHANGHAI_LNG = 121.4737

package org.caojun.yitang.data

import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.LatLng
import org.caojun.yitang.domain.TransitStop
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.RouteDataSource

/**
 * [RouteDataSource] 的高德实现：把 domain 的 [Place] 拆成坐标串 + citycode，
 * 再交给 [AmapApi]。
 *
 * 单独包一层而不是让 [AmapApi] 直接 implements，有两个原因：
 * 1. `AmapApi.transit(String, String, ...)` 与接口的 `transit(Place, Place, ...)`
 *    重载会让调用点歧义，尤其是都有默认参数时；
 * 2. planner 单测可以直接塞假 [RouteDataSource]，不用 mock HTTP。
 */
class AmapRouteDataSource(
    private val api: AmapApi,
) : RouteDataSource {

    override suspend fun transit(
        origin: Place,
        destination: Place,
        strategy: Int,
        alternatives: Int,
    ): AmapResult<List<Route>> = api.transit(
        origin = origin.location.toAmap(),
        destination = destination.location.toAmap(),
        city1 = origin.cityCode,
        city2 = destination.cityCode,
        strategy = strategy,
        alternatives = alternatives,
        originPoi = origin.poiId,
        destinationPoi = destination.poiId,
    )

    override suspend fun bicycling(
        origin: LatLng,
        destination: LatLng,
        alternatives: Int,
    ): AmapResult<List<Route>> = api.bicycling(
        origin = origin.toAmap(),
        destination = destination.toAmap(),
        alternatives = alternatives,
    )

    override suspend fun metroStationsAround(
        center: LatLng,
        radiusM: Int,
        offset: Int,
    ): AmapResult<List<TransitStop>> = api.metroStationsAround(
        location = center.toAmap(),
        radiusM = radiusM,
        offset = offset,
    )

    override suspend fun busStopsAround(
        center: LatLng,
        radiusM: Int,
        offset: Int,
    ): AmapResult<List<TransitStop>> = api.busStopsAround(
        location = center.toAmap(),
        radiusM = radiusM,
        offset = offset,
    )
}

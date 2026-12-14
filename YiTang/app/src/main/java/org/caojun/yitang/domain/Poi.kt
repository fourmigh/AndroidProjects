package org.caojun.yitang.domain

/**
 * 搜索结果 POI，用于起终点选择。
 *
 * 与 [MetroStation] 的区别：那个专指地铁站/出入口（typecode 150500/150501），
 * 这个是什么 POI 都可能（餐厅、小区、写字楼）。
 */
data class Poi(
    val id: String,
    val name: String,
    val address: String,
    val location: LatLng,
    /** POI 所属城市 citycode，如上海 "021"；高德不一定返回，空串表示未知 */
    val cityCode: String = "",
)

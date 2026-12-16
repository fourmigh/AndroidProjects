package org.caojun.yitang.domain

/**
 * 搜索结果 POI，用于起终点选择。
 *
 * 与 [TransitStop] 的区别：那个专指地铁站/出入口/公交站（typecode 150500/150501/150700），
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

/**
 * 站点 POI 的 typecode。
 *
 * - [STATION] 150500：地铁站，`strategy=6` 地铁图模式必须用它当 `originpoi` / `destinationpoi`；
 * - [ENTRANCE] 150501：地铁出入口，骑行接驳的落点（比站中心准）；
 * - [BUS_STOP] 150700：公交站，公交 + 骑行枚举的接驳点（没有出入口，用站中心）。
 *
 * 请求 `types=150500` 时高德会把 150501 混在结果里，`types=150700` 也会混入 `150704`
 * （快速公交站）等子类，所以要按 [code] 反查分类，只认本枚举里的三类。
 */
enum class PoiKind(val code: String) {
    STATION("150500"),
    ENTRANCE("150501"),
    BUS_STOP("150700");

    companion object {
        fun of(code: String): PoiKind? = entries.firstOrNull { it.code == code }
    }
}

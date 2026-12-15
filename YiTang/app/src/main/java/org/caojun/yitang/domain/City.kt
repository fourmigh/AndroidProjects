package org.caojun.yitang.domain

/**
 * 当前城市。高德公交算路的 `city1/city2` 与 POI 搜索的 `city` 参数需要 citycode，
 * 所以城市名和 citycode 成对保存（如 上海 / 021、苏州 / 0512）。
 */
data class City(
    val name: String,
    val code: String,
)

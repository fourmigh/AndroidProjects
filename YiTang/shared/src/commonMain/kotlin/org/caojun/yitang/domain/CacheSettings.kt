package org.caojun.yitang.domain

/**
 * 结果缓存相关的用户设置（与骑行参数分开保存）。
 *
 * - [cacheEnabled]：是否使用/写入缓存；关闭后已有缓存仍可在缓存页查看；
 * - [minTripEnabled] + [minTripM]：起终点距离小于该值时直接提示步行、不发起规划；
 * - [matchRadiusEnabled] + [matchRadiusM]：新查询起点、终点分别距缓存 ≤ 该值时复用缓存；
 *   关闭后只有坐标完全相同才匹配（半径按 0 算）。
 */
data class CacheSettings(
    val cacheEnabled: Boolean = true,
    val minTripEnabled: Boolean = true,
    val minTripM: Int = 500,
    val matchRadiusEnabled: Boolean = true,
    val matchRadiusM: Int = 300,
) {
    val effectiveMinTripM: Int get() = if (minTripEnabled) minTripM else 0

    val effectiveMatchRadiusM: Int get() = if (matchRadiusEnabled) matchRadiusM else 0

    fun sanitized(): CacheSettings = copy(
        minTripM = minTripM.coerceIn(MIN_DISTANCE_M, MAX_DISTANCE_M),
        matchRadiusM = matchRadiusM.coerceIn(MIN_DISTANCE_M, MAX_DISTANCE_M),
    )

    companion object {
        const val MIN_DISTANCE_M = 0
        const val MAX_DISTANCE_M = 10_000

        val DEFAULT = CacheSettings()
    }
}

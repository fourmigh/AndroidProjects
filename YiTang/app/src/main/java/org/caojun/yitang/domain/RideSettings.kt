package org.caojun.yitang.domain

/**
 * 用户可调的骑行参数。
 *
 * 与 [PlannerConfig] 分开，是因为这里只有「用户关心的三项」，
 * 其它算法参数（换乘罚时、票价权重等）不暴露给用户。
 *
 * 内部距离一律用**米**，界面上骑行用公里展示，由 UI 做换算。
 */
data class RideSettings(
    /** 步行超过多少米才考虑换骑行 */
    val minWalkM: Int = 800,
    /** 骑行接驳最远多少米（用户自己决定能骑多远） */
    val maxRideM: Int = 5000,
    /** 估算骑行速度，km/h */
    val rideSpeedKmh: Int = 15,
) {

    fun toPlannerConfig(): PlannerConfig = PlannerConfig(
        minWalkToReplaceM = minWalkM,
        maxRideM = maxRideM,
        rideSpeedKmh = rideSpeedKmh.toDouble(),
    )

    /** 兜底钳制，防止输入异常（例如手滑多打几个 0）把请求量打爆。 */
    fun sanitized(): RideSettings = copy(
        minWalkM = minWalkM.coerceIn(MIN_WALK_M, MAX_WALK_M),
        maxRideM = maxRideM.coerceIn(MIN_RIDE_M, MAX_RIDE_M),
        rideSpeedKmh = rideSpeedKmh.coerceIn(MIN_SPEED_KMH, MAX_SPEED_KMH),
    )

    companion object {
        const val MIN_WALK_M = 0
        const val MAX_WALK_M = 100_000
        const val MIN_RIDE_M = 100
        const val MAX_RIDE_M = 100_000
        const val MIN_SPEED_KMH = 1
        const val MAX_SPEED_KMH = 60

        val DEFAULT = RideSettings()
    }
}

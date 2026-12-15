package org.caojun.yitang.domain

/**
 * 用户可调的骑行参数。
 *
 * 与 [PlannerConfig] 分开：那边是算法内部常量（评分权重、请求上限等），
 * 这里只放「用户真的会改」的部分，以及每项判断的调试开关。
 *
 * 距离统一按**米**存，只有界面展示时按公里换算。
 *
 * 开关默认全部开启、模式默认地铁，与历史行为一致；
 * 关掉某项判断后，对应的数值仍保留，只是本次查询不参与过滤/计算。
 */
data class RideSettings(
    /** 骑行接驳最小步行（少于它不换骑行） */
    val minWalkM: Int = 800,
    /** 骑行接驳最远距离（`maxRideEnabled` 关闭时不生效） */
    val maxRideM: Int = 5000,
    /** 骑行估算速度，km/h（`rideSpeedEnabled` 关闭时改用高德时长） */
    val rideSpeedKmh: Int = 15,
    /** 取还车缓冲，秒（`rideBufferEnabled` 关闭时按 0 计） */
    val rideBufferS: Int = 180,
    /** 开关：步行超过 [minWalkM] 才换骑行 */
    val minWalkEnabled: Boolean = true,
    /** 开关：骑行最远不超过 [maxRideM] */
    val maxRideEnabled: Boolean = true,
    /** 开关：按 [rideSpeedKmh] 估算骑行时长 */
    val rideSpeedEnabled: Boolean = true,
    /** 开关：时长计入 [rideBufferS] 取还车缓冲 */
    val rideBufferEnabled: Boolean = true,
    /** 开关：比较骑行与步行/打车谁更快；关掉则无条件替换首末步行 */
    val compareRideEnabled: Boolean = true,
    /** 开关：没有直达时枚举周边地铁站 */
    val stationEnumEnabled: Boolean = true,
    /** 方案类型：地铁 / 公交 二选一 */
    val transportMode: TransportMode = TransportMode.METRO,
) {

    fun toPlannerConfig(): PlannerConfig = PlannerConfig(
        minWalkToReplaceM = minWalkM,
        maxRideM = maxRideM,
        rideSpeedKmh = rideSpeedKmh.toDouble(),
        rideBufferS = rideBufferS,
        minWalkEnabled = minWalkEnabled,
        maxRideEnabled = maxRideEnabled,
        rideSpeedEnabled = rideSpeedEnabled,
        rideBufferEnabled = rideBufferEnabled,
        compareRideEnabled = compareRideEnabled,
        enableStationEnumeration = stationEnumEnabled,
        transportMode = transportMode,
    )

    /** 边界钳制，防止输入异常（比如手滑输成负数或几个 0）让算法跑飞。 */
    fun sanitized(): RideSettings = copy(
        minWalkM = minWalkM.coerceIn(MIN_WALK_M, MAX_WALK_M),
        maxRideM = maxRideM.coerceIn(MIN_RIDE_M, MAX_RIDE_M),
        rideSpeedKmh = rideSpeedKmh.coerceIn(MIN_SPEED_KMH, MAX_SPEED_KMH),
        rideBufferS = rideBufferS.coerceIn(MIN_BUFFER_S, MAX_BUFFER_S),
    )

    companion object {
        const val MIN_WALK_M = 0
        const val MAX_WALK_M = 100_000
        const val MIN_RIDE_M = 100
        const val MAX_RIDE_M = 100_000
        const val MIN_SPEED_KMH = 1
        const val MAX_SPEED_KMH = 60
        const val MIN_BUFFER_S = 0
        const val MAX_BUFFER_S = 1800

        val DEFAULT = RideSettings()
    }
}

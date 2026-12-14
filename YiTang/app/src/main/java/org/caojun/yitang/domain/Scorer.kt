package org.caojun.yitang.domain

/**
 * 方案评分与去重。
 *
 * 等效时间公式（README 第七节）：
 * ```
 * 等效时间 = 总时长
 *          + 步行秒数 × walkTimeWeight      // 步行不舒适，额外加权
 *          + 换乘次数 × transferPenaltyS    // 换乘有等待与不确定性
 *          + 票价(元) × farePenaltySPerYuan // 花钱也是成本
 *          + 有骑行接驳 ? rideRiskPenaltyS : 0
 * ```
 *
 * 注意 [Route.durationS] 里**已经含**步行时间，所以 [PlannerConfig.walkTimeWeight]
 * = 1.5 表示步行 1 秒总共按 2.5 秒计（1 种实际 + 1.5 种惩罚）。
 * 调小到 0 就退化成纯按总时长排序。
 */
object Scorer {

    /** 方案里的步行总时长（秒）。 */
    fun walkSeconds(route: Route): Int =
        route.legs.filter { it.kind == LegKind.WALK }.sumOf { it.durationS }

    /** 是否含骑行接驳段。 */
    fun hasRide(route: Route): Boolean = route.legs.any { it.kind == LegKind.RIDE }

    /** 等效时间，越小越好。 */
    fun equivalentSeconds(route: Route, config: PlannerConfig): Double {
        val walkPenalty = walkSeconds(route) * config.walkTimeWeight
        val transferPenalty = route.transfers * config.transferPenaltyS
        val farePenalty = route.fareYuan * config.farePenaltySPerYuan
        val ridePenalty = if (hasRide(route)) config.rideRiskPenaltyS.toDouble() else 0.0
        return route.durationS + walkPenalty + transferPenalty + farePenalty + ridePenalty
    }

    /**
     * 去重键：乘车段用「线路 + 上下车站」，步行/骑行段用「类型 + 距离分桶」。
     *
     * 距离按 50m 分桶，这样同一段的步行版与骑行版（距离差几百米）一定不同键，
     * 而重复请求产生的完全相同的段会撞键被去掉。
     */
    fun dedupeKey(route: Route): String = buildString {
        for (leg in route.legs) {
            when (leg) {
                is TransitLeg -> {
                    append('T').append(leg.lineId)
                    append(':').append(leg.from.id).append('-').append(leg.to.id)
                }
                is TrainLeg -> append('R').append(leg.tripNo)
                is TaxiLeg -> append('X').append(leg.distanceM / 50)
                is PathLeg -> {
                    append(if (leg.kind == LegKind.RIDE) 'B' else 'W')
                    append(':').append(leg.distanceM / 50)
                }
                else -> append('?')
            }
            append('|')
        }
    }

    /**
     * 给一组方案打标签。每个维度的并列最优都打上，避免只标第一个。
     * 输入应已按等效时间排序，这里只读不改顺序。
     *
     * [PlanTag.RECOMMENDED] 固定给 `routes[0]`——它就是等效时间最优解。
     * 没有它的话，一个方案若在四个维度上都不是最优就会一个角标都没有，
     * 列表页会出现「裸卡片」。
     */
    fun assignTags(routes: List<ScoredRoute>): List<ScoredRoute> {
        if (routes.isEmpty()) return routes

        fun <T : Comparable<T>> best(selector: (Route) -> T): Set<T> {
            val min = routes.minOf { selector(it.route) }
            return routes.filter { selector(it.route) == min }.map { selector(it.route) }.toSet()
        }

        val fastest = best { it.durationS }
        val leastWalk = best { it.walkDistanceM }
        val fewestTransfer = best { it.transfers }
        val cheapest = best { it.fareYuan }

        return routes.mapIndexed { index, sr ->
            val tags = buildSet {
                if (index == 0) add(PlanTag.RECOMMENDED)
                // 0 换乘且确实坐了车、且没有打车段，才叫「直达」
                if (sr.route.transfers == 0 &&
                    sr.route.legs.any { it.onBoard } &&
                    sr.route.legs.none { it is TaxiLeg }
                ) {
                    add(PlanTag.DIRECT)
                }
                if (sr.route.legs.any { it is TaxiLeg }) add(PlanTag.HAS_TAXI)
                if (sr.route.durationS in fastest) add(PlanTag.FASTEST)
                if (sr.route.walkDistanceM in leastWalk) add(PlanTag.LEAST_WALK)
                if (sr.route.transfers in fewestTransfer) add(PlanTag.FEWEST_TRANSFER)
                if (sr.route.fareYuan in cheapest) add(PlanTag.CHEAPEST)
            }
            sr.copy(tags = tags)
        }
    }
}

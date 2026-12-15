package org.caojun.yitang.domain

/**
 * 规划用的地点。[cityCode] 是公交算路必填的城市编码（上海 "021"）。
 * [poiId] 用于 strategy=6 地铁图模式，必须是 150500 站点 id。
 */
data class Place(
    val name: String,
    val location: LatLng,
    val cityCode: String,
    val poiId: String? = null,
)

/**
 * planner 依赖的算路能力。放 domain 是为了让 [MixedRoutePlanner] 不依赖 data 层，
 * 单测直接塞假实现即可，不用 mock HTTP。
 */
interface RouteDataSource {
    fun transit(
        origin: Place,
        destination: Place,
        strategy: Int,
        alternatives: Int,
    ): AmapResult<List<Route>>

    fun bicycling(origin: LatLng, destination: LatLng, alternatives: Int): AmapResult<List<Route>>

    fun metroStationsAround(center: LatLng, radiusM: Int, offset: Int): AmapResult<List<TransitStop>>

    /** 周边公交站（typecode 150700），公交 + 骑行枚举用 */
    fun busStopsAround(center: LatLng, radiusM: Int, offset: Int): AmapResult<List<TransitStop>>
}

/** 方案类型：地铁（含地铁+公交混合）或纯公交（不乘地铁）。 */
enum class TransportMode { METRO, BUS }

/**
 * 混合方案生成的可调参数。
 *
 * 默认值全部来自 README 第六节的实测结论，不是拍脑袋：
 * - [minWalkToReplaceM] = 800：实测 <1km 的骑行接驳几乎必输步行
 *   （请求 500m 直线，骑行实际要走 2209m）
 * - [rideSpeedKmh] = 15：API 只给 6.6~8 km/h，明显偏慢，要按真实车速复核
 * - [rideBufferS] = 180：取还车、找车、锁车的缓冲
 *
 * 带 `Enabled` 后缀的开关默认开启；关掉后对应的判断不参与结果，便于调试。
 */
data class PlannerConfig(
    /**
     * 公交算路返回几条基线方案（strategy=0 推荐）。
     * **别设太小**：实测「14 号线 + 打车」这种直达方案可能排在第 4、5 位，
     * 只取 3 条就会漏掉。`AlternativeRoute` 是同一个请求的参数，加条数不增加调用次数。
     */
    val baseAlternatives: Int = 5,
    /** 最少换乘基线返回几条（strategy=2）。用户明确要「不换乘」，这条必须有 */
    val leastTransferAlternatives: Int = 5,
    /** 不乘地铁基线返回几条（strategy=5），公交模式使用。文档上限 10 */
    val busAlternatives: Int = 10,
    /** 方案类型：地铁（0/2/6 基线 + 地铁站枚举）或公交（strategy=5 基线 + 公交站枚举） */
    val transportMode: TransportMode = TransportMode.METRO,
    /**
     * 是否主动枚举周边站点，拼「骑行到站 + 直达」的组合：
     * 地铁模式枚举地铁站，公交模式枚举公交站。
     */
    val enableStationEnumeration: Boolean = true,
    /**
     * 每侧最多取几个候选地铁站，控制请求量。
     *
     * 枚举的搜索半径与最远距离**直接跟随 [maxRideM]**（也就是界面上的「骑行最远」），
     * 不再另设固定上限；POI 接口半径上限 50km 会自动钳制。
     */
    val maxStationsPerSide: Int = 3,
    /**
     * 每侧最多取几个候选公交站，控制请求量；公交站更密，默认比地铁少。
     * 搜索半径同样跟随 [maxRideM]。
     */
    val maxBusStopsPerSide: Int = 3,
    /** 骑行到站的直线距离下限，太近不值得骑 */
    val minRideToStationM: Int = 600,
    /** 步行段短于这个值就不考虑换成骑行 */
    val minWalkToReplaceM: Int = 800,
    /** 骑行接驳距离上限，超过就认为不现实 */
    val maxRideM: Int = 5000,
    /** 取还车缓冲，判断「值不值」时加上 */
    val rideBufferS: Int = 180,
    /** 复核骑行时长用的车速，km/h */
    val rideSpeedKmh: Double = 15.0,
    /** 开关：是否用「步行短于 [minWalkToReplaceM] 就不换骑行」拦一道 */
    val minWalkEnabled: Boolean = true,
    /** 开关：是否用 [maxRideM] 限制骑行接驳距离 */
    val maxRideEnabled: Boolean = true,
    /** 开关：是否按 [rideSpeedKmh] 重算骑行时长；关掉则用高德 API 返回的 duration */
    val rideSpeedEnabled: Boolean = true,
    /** 开关：时长里是否计入 [rideBufferS] 取还车缓冲；关掉按 0 计 */
    val rideBufferEnabled: Boolean = true,
    /** 开关：是否比较「骑行 vs 步行/打车」谁更快；关掉则无条件替换首末步行 */
    val compareRideEnabled: Boolean = true,
    /**
     * 一次规划最多发几个骑行算路请求，防止配额被打爆。
     * 公交模式有「截断首辆公交 + 骑行」与站点枚举两路，给到 16 避免后面的候选被饿死。
     */
    val maxRideCalls: Int = 16,
    /**
     * 是否允许把路线首末的**打车段替换成骑行**。
     * 用户要的是「地铁 + 骑行」，不是「地铁 + 打车」，
     * 而且打车费按 [farePenaltySPerYuan] 折算后，骑行通常更划算。
     */
    val replaceTaxiWithRide: Boolean = true,
    /**
     * 是否**把仍然含打车的方案从结果里剔除**。
     *
     * 注意顺序：先做「打车 → 骑行」替换，再过滤掉还挂着打车的方案。
     * 如果先过滤，高德那条「14 号线 + 打车」会被整条丢掉，
     * 「14 号线 + 骑行」这个最优组合也就没了。
     */
    val excludeTaxiRoutes: Boolean = true,
    /**
     * 打车段用于比较时额外计入的**等车时间**（秒）。
     * 叫车、司机接驾、上车都要等，实测这段不比骑行取还车短。
     * 不加这一项，3.5km 的骑行会因为只慢几十秒而被判成「不如打车」。
     */
    val taxiWaitS: Int = 300,
    /** 评分：步行每秒再罚多少秒（1.5 = 步行 1 秒按 2.5 秒算，含本身耗时） */
    val walkTimeWeight: Double = 1.5,
    /** 评分：每次换乘罚多少秒。用户明确不想换乘，所以罚得重 */
    val transferPenaltyS: Int = 600,
    /** 评分：每元票价罚多少秒（0.3 分钟/元） */
    val farePenaltySPerYuan: Double = 18.0,
    /** 评分：有骑行接驳时的不确定罚时（2 分钟） */
    val rideRiskPenaltyS: Int = 120,
    /**
     * 有 0 换乘方案时，是否把它排在换乘方案前面。
     *
     * **默认关闭**：列表按时长排序、全部展示，由用户自己挑。
     * 打开后才会「直达优先」，适合想要「绝不换乘」的场景。
     */
    val preferDirect: Boolean = false,
    /** 直达方案最多比最优方案慢多少秒，超过就不再强推直达 */
    val directToleranceS: Int = 1200,
    /** 最终返回几条方案。默认给足，让用户自己挑 */
    val topK: Int = 20,
)

/** 方案标签，用于列表页的角标。[RECOMMENDED] 永远标在排序后的第一条上。 */
enum class PlanTag {
    RECOMMENDED,
    DIRECT,
    /** 含打车段（本应用主力是地铁+骑行，打车只是备选，需要显式标出来） */
    HAS_TAXI,
    FASTEST,
    LEAST_WALK,
    FEWEST_TRANSFER,
    CHEAPEST,
}

/** 评分后的方案。 */
data class ScoredRoute(
    val route: Route,
    /** 等效时间（秒），越小越好 */
    val equivalentSeconds: Double,
    val tags: Set<PlanTag> = emptySet(),
)

/** 一次规划的完整结果，附带诊断信息便于调参与埋点。 */
data class PlanResult(
    val routes: List<ScoredRoute>,
    /** 未改动的基线方案数（strategy=0 与 strategy=6 之和） */
    val baseCount: Int,
    /** 实际发出的骑行算路请求数（含缓存命中前的去重） */
    val rideCallCount: Int,
    /** 成功生成的骑行接驳变体数 */
    val substitutionCount: Int,
    /** 因阈值/配额/不划算而放弃的替换次数 */
    val skippedCount: Int,
)

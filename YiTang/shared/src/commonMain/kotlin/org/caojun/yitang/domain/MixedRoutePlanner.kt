package org.caojun.yitang.domain

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 混合出行方案生成器。
 *
 * 输入起终点，输出若干「公交/地铁 + 首末段骑行」的候选方案。
 *
 * ## 基线来源
 *
 * | 基线 | strategy | 作用 |
 * |---|---|---|
 * | 推荐 | 0 | 综合最优，首末是步行段 |
 * | **最少换乘** | 2 | 用户明确不想换乘，这条保证能拿到直达方案 |
 * | 地铁图 | 6 | 纯地铁核心（两端必须都是 150500 站点 POI） |
 *
 * ## 决策树（关键）
 *
 * ```
 * 基线里有 0 换乘的？
 *   ├─ 有 → 只给这些直达基线做首末骑行替换
 *   └─ 没有 → 枚举起终点周边地铁站，找「骑行到站 + 该站直达终点」
 *              ├─ 找到了 → 用这些组合，换乘基线不再做骑行替换
 *              └─ 没找到 → 退化为给换乘基线做首末替换
 * ```
 *
 * 枚举这一段是「不要换乘，要一次地铁 + 一次骑行」的核心：
 * 光靠 strategy=0 的推荐方案，永远只能在**它给定的线路**上换步行，
 * 换不出「骑到另一个站、坐直达线」这种组合。
 *
 * 阈值见 [PlannerConfig]，全部来自实测（README 第六节）。
 * **本类是同步阻塞的，会发网络请求**，调用方需切到 IO 线程。
 */
class MixedRoutePlanner(
    private val source: RouteDataSource,
    private val config: PlannerConfig = PlannerConfig(),
) {

    /** 首/末边。 */
    private enum class Edge { START, END }

    suspend fun plan(origin: Place, destination: Place): AmapResult<PlanResult> {
        // 都查：地铁和公交各按单模式流程规划并过滤一遍，再合并排序。
        if (config.transportMode == TransportMode.ALL) {
            return planAll(origin, destination)
        }
        return planSingle(origin, destination)
    }

    /**
     * 单模式规划（都查的每一遍也走这里）。
     *
     * 规划过程（截断、枚举、替换）完全保留，最终输出统一按以下规则过滤：
     * - 高德原始基线整体（不区分直达/换乘，含「打车 → 骑行」替换版本）
     *   按排序最多保留 [MAX_ORIGINAL_RESULTS] 条；
     * - 本地生成的 0 换乘方案（截断、站点枚举、0 换乘基线的首末替换等）全部保留；
     * - 本地生成的换乘变体不展示。
     */
    private suspend fun planSingle(
        origin: Place,
        destination: Place,
    ): AmapResult<PlanResult> {
        val baseline = ArrayList<Route>()

        if (config.transportMode == TransportMode.BUS) {
            // 公交模式：只查「不乘地铁」，失败没有其他基线可退
            when (val r = source.transit(
                origin, destination, STRATEGY_NO_METRO, config.busAlternatives
            )) {
                is AmapResult.Err -> return r
                is AmapResult.Ok -> baseline += r.value
            }
        } else {
            when (val r = source.transit(
                origin, destination, STRATEGY_RECOMMENDED, config.baseAlternatives
            )) {
                is AmapResult.Err -> return r
                is AmapResult.Ok -> baseline += r.value
            }

            // 最少换乘基线：用户要「不换乘」，这条是主力
            when (val r = source.transit(
                origin, destination, STRATEGY_LEAST_TRANSFER, config.leastTransferAlternatives
            )) {
                is AmapResult.Err -> Unit // 失败不影响主流程
                is AmapResult.Ok -> baseline += r.value
            }

            // 两端都是地铁站时，额外取一份纯地铁核心（失败不影响主流程）
            if (origin.poiId != null && destination.poiId != null) {
                when (val r = source.transit(
                    origin, destination, STRATEGY_METRO_MAP, config.baseAlternatives
                )) {
                    is AmapResult.Err -> Unit
                    is AmapResult.Ok -> baseline += r.value
                }
            }

        }

        // 多个 strategy 可能返回同一方案；再按方案类型过滤：
        // 地铁模式保留含地铁的方案（混合也算）但排除纯公交；
        // 公交模式只保留不含地铁的纯公交方案。
        val rawBaselines = dedupe(baseline).filter { route ->
            if (config.transportMode == TransportMode.METRO) {
                route.hasMetro || !route.hasBus
            } else {
                route.hasBus && !route.hasMetro
            }
        }
        // 公交即使基线为空，周边站点枚举也可能拼出方案
        val canEnumerateBus = config.transportMode == TransportMode.BUS &&
            config.enableStationEnumeration
        if (rawBaselines.isEmpty() && !canEnumerateBus) {
            return AmapResult.ok(PlanResult(emptyList(), 0, 0, 0, 0))
        }

        val session = Session(origin, destination)
        // 纯地铁 0 换乘：原方案也用高德「上车站 → 原下车站」重算票价，
        // 与提前下车方案统一口径（查询失败则保留高德原 transit_fee）。
        val baselines = if (config.transportMode == TransportMode.METRO) {
            session.revalueMetroBaselineFares(rawBaselines)
        } else {
            rawBaselines
        }
        val variants = ArrayList<Route>(baselines.size * 2)
        variants += baselines

        // 高德原始基线（直达/换乘同一池）的 dedupeKey；
        // 含打车基线把打车端替换成骑行后的版本也会记入（见 addVariants）。
        val originalKeys = HashSet<String>()
        baselines.forEach { originalKeys += Scorer.dedupeKey(it) }

        val directBaselines = baselines.filter { it.transfers == 0 }
        // 「干净直达」= 0 换乘、不含打车。含打车的直达不能算，否则会跳过枚举，
        // 把「4 号线 + 骑行」这类其他线路的方案一起丢掉。
        val cleanDirect = directBaselines.filter { route ->
            route.legs.none { it is TaxiLeg }
        }

        // 地铁换乘截断：独立于「干净直达」分支，即使已有干净直达（不再枚举地铁站）
        // 也先尝试截断换乘基线，补出「地铁 → 骑行」。先于站点枚举执行，保证有骑行预算。
        for (base in baselines) {
            val truncated = session.metroTransferThenRide(base)
            if (truncated.isNotEmpty()) {
                variants += truncated
                session.substitutions += truncated.size
            }
        }

        // 纯地铁 0 换乘「提前下车省钱」：票价用高德「上车站 → 提前下车站」的查询结果，
        // 不估算。独立于「干净直达」分支，放在换乘截断之后、站点枚举之前。
        for (base in baselines) {
            val cheaper = session.metroEarlyAlightCheaper(base)
            if (cheaper.isNotEmpty()) {
                variants += cheaper
                session.substitutions += cheaper.size
            }
        }

        // 公交：截断第一辆公交 + 公交站枚举
        if (config.transportMode == TransportMode.BUS) {
            var hasZeroTransferBus = baselines.any { it.transfers == 0 }
            // 1) 换乘方案截断：只坐第一辆公交，下车站（或中间最近站）直接骑行到终点。
            //    放在最前面，优先占用骑行请求预算。
            for (base in baselines) {
                val truncated = session.firstTransitThenRide(base)
                if (truncated.isNotEmpty()) {
                    variants += truncated
                    session.substitutions += truncated.size
                    if (truncated.any { it.transfers == 0 }) hasZeroTransferBus = true
                }
            }
            // 2) 枚举终点/起点周边公交站，拼「骑行到站 + 一条公交线路」。
            if (config.enableStationEnumeration) {
                val destStops = session.nearbyBusStops(
                    destination.location, config.maxBusStopsPerSide
                )
                // 起点侧同一页 POI 最多取 10 站：先用最近 3 站，0 换乘查不到时再把剩余站点纳入枚举
                val originStopCap = maxOf(config.maxBusStopsPerSide, EXPANDED_ORIGIN_BUS_STOPS)
                val allOriginStops = session.nearbyBusStops(origin.location, originStopCap)
                val initialOriginStops = allOriginStops.take(config.maxBusStopsPerSide)
                val enumerated = session.enumerateBusStops(
                    destStops = destStops,
                    originStops = initialOriginStops,
                )
                if (enumerated.isNotEmpty()) {
                    variants += enumerated
                    session.substitutions += enumerated.size
                    if (enumerated.any { it.transfers == 0 }) hasZeroTransferBus = true
                }
                // 0 换乘查不到 → 只扩大起点侧候选（骑行到更远公交站再坐一趟到终点）
                if (!hasZeroTransferBus) {
                    val extraOriginStops = allOriginStops.drop(initialOriginStops.size)
                    if (extraOriginStops.isNotEmpty()) {
                        val expanded = session.enumerateBusStops(
                            destStops = emptyList(),
                            originStops = extraOriginStops,
                        )
                        if (expanded.isNotEmpty()) {
                            variants += expanded
                            session.substitutions += expanded.size
                        }
                    }
                }
            }
        }

        if (config.transportMode == TransportMode.BUS) {
            if (cleanDirect.isNotEmpty()) {
                cleanDirect.forEach { addVariants(session, it, variants, originalKeys) }
            } else {
                directBaselines.forEach { addVariants(session, it, variants, originalKeys) }
                baselines.filter { it.transfers != 0 }
                    .forEach { addVariants(session, it, variants, originalKeys) }
            }
        } else if (cleanDirect.isNotEmpty()) {
            // 地铁：已有干净直达，只给它们做首末骑行替换，不再花请求枚举地铁站
            cleanDirect.forEach { addVariants(session, it, variants, originalKeys) }
        } else {
            // 没有干净直达：
            // 1) 含打车的直达先做「打车 → 骑行」替换
            directBaselines.forEach { addVariants(session, it, variants, originalKeys) }
            // 2) 再枚举地铁站，找其他线路的「骑行 + 直达地铁」
            val enumerated = if (config.enableStationEnumeration) {
                session.enumerateStations()
            } else {
                emptyList()
            }
            if (enumerated.isNotEmpty()) {
                variants += enumerated
                session.substitutions += enumerated.size
            } else {
                // 实在找不到直达，退化为给换乘基线做首末替换
                baselines.filter { it.transfers != 0 }
                    .forEach { addVariants(session, it, variants, originalKeys) }
            }
        }

        val scored = variants
            .filter { route ->
                // 打车不是本应用的方式：替换后仍含打车的方案直接剔除
                !config.excludeTaxiRoutes || route.legs.none { it is TaxiLeg }
            }
            .map { ScoredRoute(it, Scorer.equivalentSeconds(it, config)) }
        val ordered = orderRoutes(scored)

        // 去重要在 take(topK) 之前，否则重复项会挤占名额
        val seen = HashSet<String>()
        val deduped = ordered.filter { Scorer.dedupeKey(it.route).let(seen::add) }

        // 结果过滤：
        // - 高德原始基线整体（直达/换乘同一池，含打车替换版本）按排序只留最优 3 条；
        // - 本地生成的 0 换乘方案（截断/枚举/首末替换产生）全部保留；
        // - 本地生成的换乘变体不展示。
        var keptOriginal = 0
        val filtered = deduped.filter { sr ->
            val key = Scorer.dedupeKey(sr.route)
            if (key in originalKeys) {
                if (keptOriginal >= MAX_ORIGINAL_RESULTS) return@filter false
                keptOriginal++
                true
            } else {
                sr.route.transfers == 0
            }
        }
        val top = Scorer.assignTags(filtered.take(config.topK))

        return AmapResult.ok(
            PlanResult(
                routes = top,
                baseCount = baselines.size,
                rideCallCount = session.rideCalls,
                substitutionCount = session.substitutions,
                skippedCount = session.skipped,
            )
        )
    }

    /**
     * 都查：用同一份参数把地铁和公交各自完整规划一遍。
     *
     * 两边各有自己的基线请求、站点枚举、骑行请求配额（`maxRideCalls` 各 24）
     * 和 `topK`，不会互相挤占；一边失败不影响另一边，两边都失败时优先返回地铁侧错误。
     * 串行执行，避免共享高德客户端节流状态并发问题。
     */
    private suspend fun planAll(origin: Place, destination: Place): AmapResult<PlanResult> {
        // 两遍各自完整规划并按同一结果过滤规则输出（≈ 单查地铁结果 ∪ 单查公交结果）。
        val metro = MixedRoutePlanner(
            source, config.copy(transportMode = TransportMode.METRO)
        ).planSingle(origin, destination)
        val bus = MixedRoutePlanner(
            source, config.copy(transportMode = TransportMode.BUS)
        ).planSingle(origin, destination)
        if (metro is AmapResult.Ok && bus is AmapResult.Ok) {
            // 都查：有地铁方案时公交只保留 0 换乘（高德直达 / 首辆公交截断 / 公交站枚举）；
            // 只有高德没有地铁方案（只有公交）时才保留公交换乘方案。
            val busResult = if (metro.value.routes.any { it.route.hasMetro }) {
                bus.value.copy(routes = bus.value.routes.filter { it.route.transfers == 0 })
            } else {
                bus.value
            }
            return AmapResult.ok(mergeAll(metro.value, busResult))
        }
        if (metro is AmapResult.Ok) return metro
        if (bus is AmapResult.Ok) return bus
        return metro
    }

    /**
     * 合并地铁与公交两边结果：去重、统一按时长排序、重新打标签，
     * 诊断计数相加。两边各自已经 `take(topK)`，合并后不再二次截断，
     * 避免某一类被另一类整体挤出列表（最多 `2 × topK` 条）。
     */
    private fun mergeAll(metro: PlanResult, bus: PlanResult): PlanResult {
        val scored = (metro.routes + bus.routes).map {
            ScoredRoute(it.route, Scorer.equivalentSeconds(it.route, config))
        }
        val ordered = orderRoutes(scored)
        val seen = HashSet<String>()
        val deduped = ordered.filter { Scorer.dedupeKey(it.route).let(seen::add) }
        val top = Scorer.assignTags(deduped)
        return PlanResult(
            routes = top,
            baseCount = metro.baseCount + bus.baseCount,
            rideCallCount = metro.rideCallCount + bus.rideCallCount,
            substitutionCount = metro.substitutionCount + bus.substitutionCount,
            skippedCount = metro.skippedCount + bus.skippedCount,
        )
    }

    /**
     * 排序：默认**按时长升序**，全部展示，由用户自己选。
     *
     * [PlannerConfig.preferDirect] 打开时才改成「直达优先」：
     * 含打车段的方案永远排最后（打车不是本应用的目标方式），
     * 其余按直达 + 等效时间排。直达比最优方案慢太多
     * （超过 [PlannerConfig.directToleranceS]）时不强推。
     */
    private fun orderRoutes(scored: List<ScoredRoute>): List<ScoredRoute> {
        if (!config.preferDirect) {
            // 时长优先，同长度时用等效时间兜底
            return scored.sortedWith(
                compareBy({ it.route.durationS }, { it.equivalentSeconds })
            )
        }

        val taxiLast = compareBy<ScoredRoute>(
            { if (it.route.legs.any { leg -> leg is TaxiLeg }) 1 else 0 },
            { it.equivalentSeconds },
        )

        // 只拿「不含打车」的方案来算最优，否则会拿打车方案当基准
        val nonTaxi = scored.filter { it.route.legs.none { leg -> leg is TaxiLeg } }
        val bestAny = nonTaxi.minOfOrNull { it.equivalentSeconds }
            ?: return scored.sortedWith(taxiLast)
        val bestDirect = nonTaxi.filter { it.route.transfers == 0 }
            .minByOrNull { it.equivalentSeconds }
            ?: return scored.sortedWith(taxiLast)

        val directAcceptable = bestDirect.equivalentSeconds <= bestAny + config.directToleranceS

        return if (directAcceptable) {
            scored.sortedWith(
                compareBy(
                    { if (it.route.legs.any { leg -> leg is TaxiLeg }) 1 else 0 },
                    { if (it.route.transfers > 0) 1 else 0 },
                    { it.equivalentSeconds },
                )
            )
        } else {
            scored.sortedWith(taxiLast)
        }
    }

    /**
     * 为基线生成首末骑行变体。
     *
     * 含打车基线若只替换了打车所在的端点（[taxiEnds]），该变体视为原始基线的
     * 「打车 → 骑行」版本，记入 [originalKeys] 参与原始方案前 N 筛选；
     * 其它本地生成的变体不记入（最终按结果过滤规则处理）。
     */
    private suspend fun addVariants(
        session: Session,
        base: Route,
        into: MutableList<Route>,
        originalKeys: MutableSet<String>,
    ) {
        val taxiEnds = buildSet {
            if (base.legs.firstOrNull() is TaxiLeg) add(Edge.START)
            if (base.legs.lastOrNull() is TaxiLeg) add(Edge.END)
        }
        for (edges in candidateEdgeSets(base)) {
            val variant = session.buildVariant(base, edges)
            if (variant != null) {
                into += variant
                session.substitutions++
                if (taxiEnds.isNotEmpty() && edges == taxiEnds) {
                    originalKeys += Scorer.dedupeKey(variant)
                }
            } else {
                session.skipped++
            }
        }
    }

    private fun dedupe(routes: List<Route>): List<Route> {
        val seen = HashSet<String>()
        return routes.filter { Scorer.dedupeKey(it).let(seen::add) }
    }

    /**
     * 一条基线能生成哪些边组合。
     * 只有 1 条腿且是步行时，首末是同一条腿，替换两次会把时长算错，所以只做 START。
     */
    private fun candidateEdgeSets(base: Route): List<Set<Edge>> {
        if (base.legs.isEmpty()) return emptyList()
        val singleWalkLeg = base.legs.size == 1 && base.legs[0] is PathLeg
        if (singleWalkLeg) return listOf(setOf(Edge.START))

        val all = linkedSetOf(setOf(Edge.START), setOf(Edge.END), setOf(Edge.START, Edge.END))
        return all.toList()
    }

    /** 一次规划的可变状态：骑行请求缓存与计数。 */
    private inner class Session(val origin: Place, val destination: Place) {
        val cache = HashMap<String, AmapResult<List<Route>>>()
        /** 本遍规划内的地铁票价查询缓存（key = 上车站坐标 > 下车站坐标）。 */
        private val fareQuoteCache = HashMap<String, AmapResult<List<Route>>>()
        var rideCalls = 0
        var substitutions = 0
        var skipped = 0

        /** 取骑行路线，带缓存与配额上限。返回 null 表示拿不到。 */
        suspend fun fetchRide(from: LatLng, to: LatLng): Route? {
            val key = "${from.toAmap()}>${to.toAmap()}"
            val result = cache[key] ?: run {
                if (rideCalls >= config.maxRideCalls) return null
                rideCalls++
                source.bicycling(from, to, 1).also { cache[key] = it }
            }
            return (result as? AmapResult.Ok)?.value?.firstOrNull()
        }

        /**
         * 枚举起终点周边地铁站，拼「骑行 + 该站直达终点」/「起点直达该站 + 骑行」。
         *
         * 起点侧和终点侧各最多 [PlannerConfig.maxStationsPerSide] 个站，
         * 每个站先查公交（最少换乘），只保留 0 换乘的方案，再取骑行。
         */
        suspend fun enumerateStations(): List<Route> {
            val out = ArrayList<Route>()

            for (station in nearbyStations(origin.location)) {
                val fromStation = source.transit(
                    Place(station.name, station.location, origin.cityCode),
                    destination,
                    STRATEGY_LEAST_TRANSFER,
                    2,
                )
                if (fromStation !is AmapResult.Ok) continue
                for (route in fromStation.value) {
                    if (route.transfers != 0) continue
                    val target = boardingPoint(route.legs) ?: station.location
                    val ride = fetchRide(origin.location, target) ?: continue
                    val leg = toRideLeg(
                        ride,
                        from = origin.location,
                        fromName = origin.name,
                        to = target,
                        toName = route.legs.firstOrNull()?.from?.name ?: station.name,
                    ) ?: continue
                    val prepended = prepend(route, leg)
                    out += prepended
                    // 起点这侧的公交方案可能还要走很远，顺手也换成骑行
                    addOppositeRide(prepended, Edge.END)?.let(out::add)
                }
            }

            for (station in nearbyStations(destination.location)) {
                val toStation = source.transit(
                    origin,
                    Place(station.name, station.location, destination.cityCode),
                    STRATEGY_LEAST_TRANSFER,
                    2,
                )
                if (toStation !is AmapResult.Ok) continue
                for (route in toStation.value) {
                    if (route.transfers != 0) continue
                    val from = alightingPoint(route.legs) ?: station.location
                    val ride = fetchRide(from, destination.location) ?: continue
                    val leg = toRideLeg(
                        ride,
                        from = from,
                        fromName = route.legs.lastOrNull()?.to?.name ?: station.name,
                        to = destination.location,
                        toName = destination.name,
                    ) ?: continue
                    val appended = append(route, leg)
                    out += appended
                    // 终点这侧的公交方案可能还有一段很长的步行（实测 2.7km），
                    // 同样换成骑行。这样才真正是「骑行 + 地铁 + 骑行」。
                    addOppositeRide(appended, Edge.START)?.let(out::add)
                }
            }

            return out
        }

        /**
         * 枚举起终点周边**公交站**，拼「一条公交线路 + 骑行接驳」。
         *
         * 和地铁站枚举思路一致：不要求起点到终点有直达公交，而是
         * - 终点侧：从起点坐到终点周边的公交站 Q（只坐一条线、0 换乘），下车后骑行到终点；
         * - 起点侧：骑行到起点周边的公交站 P，再坐一条 0 换乘公交到终点。
         *
         * 用 `strategy=5`（不乘地铁），只保留 `transfers == 0 && hasBus && !hasMetro` 的方案，
         * 所以不会混进地铁或换乘公交。
         */
        suspend fun enumerateBusStops(
            destStops: List<TransitStop>,
            originStops: List<TransitStop>,
        ): List<Route> {
            val out = ArrayList<Route>()

            // 终点侧：公交到离终点最近的站，再骑行到终点
            for (stop in destStops) {
                val toStop = source.transit(
                    origin,
                    Place(stop.name, stop.location, destination.cityCode),
                    STRATEGY_NO_METRO,
                    2,
                )
                if (toStop !is AmapResult.Ok) continue
                for (route in toStop.value) {
                    if (!isPureBusDirect(route)) continue
                    val from = alightingPoint(route.legs) ?: stop.location
                    val ride = fetchRide(from, destination.location) ?: continue
                    val leg = toRideLeg(
                        ride,
                        from = from,
                        fromName = route.legs.lastOrNull()?.to?.name ?: stop.name,
                        to = destination.location,
                        toName = destination.name,
                    ) ?: continue
                    val appended = append(route, leg)
                    out += appended
                    // 起点侧步行还很长时，也换成骑行
                    addOppositeRide(appended, Edge.START)?.let(out::add)
                }
            }

            // 起点侧：骑行到附近公交站，再坐公交到终点
            for (stop in originStops) {
                val fromStop = source.transit(
                    Place(stop.name, stop.location, origin.cityCode),
                    destination,
                    STRATEGY_NO_METRO,
                    2,
                )
                if (fromStop !is AmapResult.Ok) continue
                for (route in fromStop.value) {
                    if (!isPureBusDirect(route)) continue
                    val target = boardingPoint(route.legs) ?: stop.location
                    val ride = fetchRide(origin.location, target) ?: continue
                    val leg = toRideLeg(
                        ride,
                        from = origin.location,
                        fromName = origin.name,
                        to = target,
                        toName = route.legs.firstOrNull()?.from?.name ?: stop.name,
                    ) ?: continue
                    val prepended = prepend(route, leg)
                    out += prepended
                    addOppositeRide(prepended, Edge.END)?.let(out::add)
                }
            }

            return out
        }

        /**
         * 地铁换乘截断：在方案里最后一个地铁段的站点（`viaStops + to`）里挑离终点近的，
         * 提前下车，丢掉后面的换乘公交/步行，直接骑行到终点。
         *
         * 高德公交算路不会把长距离骑行当作末端接驳，所以基线不会给出
         * 「4 号线到上海体育馆 + 直接骑行到终点」；现有首末替换只能把最后的步行换成骑行，
         * 换不掉中间的换乘公交。这里在地铁段截断，补出「地铁 + 骑行」方案。
         *
         * 候选站按到终点的直线距离升序，最多试 [MAX_TRUNCATE_STOPS] 个，第一个骑行不超上限的选中；
         * 换乘站之后的站点不在本方案数据里，无法参与选择。
         *
         * 只处理地铁段之后还有换乘乘车段的方案；地铁后只剩步行时由常规末段替换处理。
         */
        suspend fun metroTransferThenRide(base: Route): List<Route> {
            if (!base.hasMetro) return emptyList()
            val lastMetroIdx = base.legs.indexOfLast { it is TransitLeg && it.isMetro }
            if (lastMetroIdx < 0 || lastMetroIdx == base.legs.lastIndex) return emptyList()
            val after = base.legs.subList(lastMetroIdx + 1, base.legs.size)
            if (after.none { it is TransitLeg }) return emptyList()

            val metroLeg = base.legs[lastMetroIdx] as TransitLeg
            // 候选：中间站（viaIndex=下标）和原下车站（viaIndex=-1）
            val candidates = buildList {
                metroLeg.viaStops.forEachIndexed { i, stop -> add(i to stop) }
                add(-1 to metroLeg.to)
            }
                .sortedBy { (_, stop) -> haversineMeters(stop.location, destination.location) }
                .filter { (_, stop) ->
                    if (!config.maxRideEnabled) return@filter true
                    // 实际骑行路径 ≥ 直线距离，直线已超上限的不用发请求
                    haversineMeters(stop.location, destination.location) <= config.maxRideM
                }
                .take(MAX_TRUNCATE_STOPS)

            val afterDurationS = after.sumOf { it.durationS }
            val afterDistanceM = after.sumOf { it.distanceM }
            for ((viaIndex, stop) in candidates) {
                val cutMetro = cutTransitAt(metroLeg, viaIndex, stop)
                val from = cutMetro.alightingExit?.location ?: stop.location
                val ride = fetchRide(from, destination.location) ?: continue
                val rideLeg = toRideLeg(
                    ride,
                    from = from,
                    fromName = stop.name.ifEmpty { destination.name },
                    to = destination.location,
                    toName = destination.name,
                ) ?: continue

                val kept = base.legs.subList(0, lastMetroIdx).toList() + cutMetro
                val skippedMetroS = (metroLeg.durationS - cutMetro.durationS).coerceAtLeast(0)
                val skippedMetroM = (metroLeg.distanceM - cutMetro.distanceM).coerceAtLeast(0)
                // 截断后只剩一段地铁时，原总价里可能还含着已被截掉的公交换乘费
                // （例如「地铁 5 元 + 公交 2 元」截成「地铁 + 骑行」仍显示 7 元）。
                // 这里直接查「上车站 → 截断下车站」的纯地铁票价，查到就用它。
                // 查询失败或 kept 里还有别的公交/火车/打车时，退回原总价。
                val onlyOneMetro = kept.count { it is TransitLeg } == 1 &&
                    kept.none { it is TrainLeg || it is TaxiLeg }
                val fareYuan = if (onlyOneMetro) {
                    quotedMetroFare(metroLeg, stop) ?: truncatedFare(base.fareYuan, kept)
                } else {
                    truncatedFare(base.fareYuan, kept)
                }
                val truncated = Route.from(
                    legs = kept,
                    durationS = (
                        base.durationS
                            - afterDurationS
                            - skippedMetroS
                        ).coerceAtLeast(0),
                    distanceM = (
                        base.distanceM
                            - afterDistanceM
                            - skippedMetroM
                        ).coerceAtLeast(0),
                    fareYuan = fareYuan,
                    nightFlag = base.nightFlag,
                )
                val appended = append(truncated, rideLeg)
                val out = ArrayList<Route>(2)
                out += appended
                // 首段步行还很长时也换成骑行：骑行 → 地铁 → 骑行
                addOppositeRide(appended, Edge.START)?.let(out::add)
                return out
            }
            return emptyList()
        }

        /**
         * 纯地铁 0 换乘方案的原方案票价重算：用高德「上车站 → 原下车站」的查询结果替换
         * 整条方案的 `transit_fee`，与提前下车方案统一口径。
         * 查询失败、无匹配或票价 ≤ 0 时保留原值。
         */
        suspend fun revalueMetroBaselineFares(routes: List<Route>): List<Route> =
            routes.map { base ->
                if (!isPureSingleMetro(base)) return@map base
                val metroLeg = base.legs.filterIsInstance<TransitLeg>().single()
                val fare = quotedMetroFare(metroLeg, metroLeg.to) ?: return@map base
                if (fare <= 0.0) return@map base
                base.copy(fareYuan = fare)
            }

        /**
         * 纯地铁 0 换乘「提前下车省钱」：高德只给整条方案的 `transit_fee`，
         * 拆不出单段地铁票价。原方案票价已由 [revalueMetroBaselineFares] 用
         * 「上车站 → 原下车站」重算，这里逐个查「上车站 → 提前下车站」的票价；
         * 只有比原下车站基准便宜才生成。
         *
         * 只处理「一段地铁 + 首末步行」的 0 换乘纯地铁方案；
         * 含公交/火车/打车或换乘的方案不处理（拆不出单段价格）。
         *
         * 候选站取 `viaStops` 最后 [MAX_EARLY_ALIGHT_STOPS] 个中间站
         * （= 提前 1~3 站，不含原下车站），按到终点直线距离升序；
         * 直线已超「骑行最远」的站不发任何请求。
         *
         * 与换乘截断不同，这里**不提前返回**：每个候选都查票价，
         * 所有确实更便宜且骑行合规的站都会生成方案。
         */
        suspend fun metroEarlyAlightCheaper(base: Route): List<Route> {
            if (!isPureSingleMetro(base)) return emptyList()
            val metroLeg = base.legs.filterIsInstance<TransitLeg>().single()
            if (metroLeg.viaStops.isEmpty()) return emptyList()
            // 原下车站票价基准必须能同口径查询到；查不到就不生成（避免拿不可靠的基准判断便宜）
            val originalFare = quotedMetroFare(metroLeg, metroLeg.to) ?: return emptyList()
            if (originalFare <= 0.0) return emptyList()

            val firstCandidateIdx =
                (metroLeg.viaStops.size - MAX_EARLY_ALIGHT_STOPS).coerceAtLeast(0)
            val candidates = metroLeg.viaStops.withIndex()
                .filter { (i, _) -> i >= firstCandidateIdx }
                .map { (i, stop) -> i to stop }
                .sortedBy { (_, stop) ->
                    haversineMeters(stop.location, destination.location)
                }
                .filter { (_, stop) ->
                    if (!config.maxRideEnabled) return@filter true
                    // 实际骑行路径 ≥ 直线距离，直线已超上限的不用查票价/发骑行
                    haversineMeters(stop.location, destination.location) <= config.maxRideM
                }

            val metroIdx = base.legs.indexOf(metroLeg)
            val after = base.legs.subList(metroIdx + 1, base.legs.size)
            val afterDurationS = after.sumOf { it.durationS }
            val afterDistanceM = after.sumOf { it.distanceM }

            val out = ArrayList<Route>(candidates.size)
            for ((viaIndex, stop) in candidates) {
                val fare = quotedMetroFare(metroLeg, stop) ?: continue
                if (fare <= 0.0 || fare >= originalFare) continue

                val ride = fetchRide(stop.location, destination.location) ?: continue
                val rideLeg = toRideLeg(
                    ride,
                    from = stop.location,
                    fromName = stop.name.ifEmpty { destination.name },
                    to = destination.location,
                    toName = destination.name,
                ) ?: continue

                val cutMetro = cutTransitAt(metroLeg, viaIndex, stop)
                val kept = base.legs.subList(0, metroIdx).toList() + cutMetro
                val skippedMetroS = (metroLeg.durationS - cutMetro.durationS).coerceAtLeast(0)
                val skippedMetroM = (metroLeg.distanceM - cutMetro.distanceM).coerceAtLeast(0)
                val truncated = Route.from(
                    legs = kept,
                    durationS = (
                        base.durationS
                            - afterDurationS
                            - skippedMetroS
                        ).coerceAtLeast(0),
                    distanceM = (
                        base.distanceM
                            - afterDistanceM
                            - skippedMetroM
                        ).coerceAtLeast(0),
                    fareYuan = fare,
                    nightFlag = base.nightFlag,
                )
                val appended = append(truncated, rideLeg)
                out += appended
                // 首段步行还很长时也换成骑行：骑行 → 地铁 → 骑行
                addOppositeRide(appended, Edge.START)?.let(out::add)
            }
            return out
        }

        /** 0 换乘、只有一段地铁、无公交/火车/打车：可查「上车站 → 下车站」票价的纯地铁方案。 */
        private fun isPureSingleMetro(route: Route): Boolean {
            if (route.transfers != 0) return false
            if (!route.hasMetro || route.hasBus) return false
            if (route.legs.any { it is TaxiLeg || it is TrainLeg }) return false
            val metroLegs = route.legs.filterIsInstance<TransitLeg>()
            return metroLegs.size == 1 && metroLegs[0].isMetro
        }

        /**
         * 查「上车站 → [alightStop]」的地铁票价。
         *
         * 只接受 0 换乘、单段地铁、同一线路、终点站匹配的方案；
         * 多个匹配时取最低价。查询失败或没有匹配返回 null。
         * 本遍规划内按起终点坐标缓存，原下车站基准与提前站查询不重复发请求。
         */
        private suspend fun quotedMetroFare(
            metroLeg: TransitLeg,
            alightStop: Stop,
        ): Double? {
            val from = Place(metroLeg.from.name, metroLeg.from.location, origin.cityCode)
            val to = Place(
                alightStop.name.ifEmpty { metroLeg.to.name },
                alightStop.location,
                origin.cityCode,
            )
            val key = "${from.location.toAmap()}>${to.location.toAmap()}"
            val result = fareQuoteCache[key] ?: source.transit(
                from, to, STRATEGY_LEAST_TRANSFER, 2
            ).also { fareQuoteCache[key] = it }
            if (result !is AmapResult.Ok) return null
            return result.value
                .filter { isSameMetroFareQuote(it, metroLeg, alightStop) }
                .minOfOrNull { it.fareYuan }
        }

        /** 判断一条「上车站 → 提前下车站」方案是否就是同一线路、同一终点站的地铁票价。 */
        private fun isSameMetroFareQuote(
            quote: Route,
            metroLeg: TransitLeg,
            alightStop: Stop,
        ): Boolean {
            if (quote.transfers != 0) return false
            if (!quote.hasMetro || quote.hasBus) return false
            if (quote.legs.any { it is TaxiLeg || it is TrainLeg }) return false
            val legs = quote.legs.filterIsInstance<TransitLeg>()
            if (legs.size != 1) return false
            val leg = legs[0]
            if (!leg.isMetro) return false
            if (!sameMetroLine(leg, metroLeg)) return false
            if (alightStop.name.isNotEmpty() && leg.to.name == alightStop.name) return true
            return haversineMeters(leg.to.location, alightStop.location) <=
                SAME_STATION_RADIUS_M
        }

        /** 同一线路：优先比 `lineId`，缺失时比去掉方向括号的线路名。 */
        private fun sameMetroLine(a: TransitLeg, b: TransitLeg): Boolean {
            if (a.lineId.isNotEmpty() && b.lineId.isNotEmpty()) return a.lineId == b.lineId
            val aName = metroLineBaseName(a.lineName)
            val bName = metroLineBaseName(b.lineName)
            return aName.isNotEmpty() && aName == bName
        }

        /** 去掉方向括号：`地铁2号线(浦东1号2号航站楼--蟠祥路…)` → `地铁2号线`。 */
        private fun metroLineBaseName(name: String): String =
            name.substringBefore('(').substringBefore('（').trim()

        /**
         * 只坐第一辆公交，并在这段公交**经过的站点里挑离终点最近的**下车，再骑行到终点。
         *
         * 高德方案「步行 → 公交A → 步行 → 公交B → 步行」中，第一段公交的站点序列是
         * `from + viaStops + to`：换乘站 `to` 不一定是离终点最近的，可能前几站更近。
         * 所以候选下车站取 `viaStops + to`（不含上车站），按到终点的直线距离升序，
         * 最多试 [MAX_TRUNCATE_STOPS] 个，第一个骑行距离不超过「骑行最远」的被选中。
         *
         * 限制：换乘站**之后**的站点不在本方案数据里，无法参与选择。
         * 第一段公交已是最后一段时返回空（由常规首末替换处理）。
         */
        suspend fun firstTransitThenRide(base: Route): List<Route> {
            if (!base.hasBus || base.hasMetro) return emptyList()
            val firstIdx = base.legs.indexOfFirst { it is TransitLeg }
            if (firstIdx < 0 || firstIdx == base.legs.lastIndex) return emptyList()

            val firstTransit = base.legs[firstIdx] as TransitLeg
            // 候选：中间站（viaIndex=下标）和原下车站（viaIndex=-1）
            val candidates = buildList {
                firstTransit.viaStops.forEachIndexed { i, stop -> add(i to stop) }
                add(-1 to firstTransit.to)
            }
                .sortedBy { (_, stop) -> haversineMeters(stop.location, destination.location) }
                .filter { (_, stop) ->
                    if (!config.maxRideEnabled) return@filter true
                    // 实际骑行路径 ≥ 直线距离，直线已超上限的不用发请求（节省骑行配额）
                    haversineMeters(stop.location, destination.location) <= config.maxRideM
                }
                .take(MAX_TRUNCATE_STOPS)

            for ((viaIndex, stop) in candidates) {
                val ride = fetchRide(stop.location, destination.location) ?: continue
                val rideLeg = toRideLeg(
                    ride,
                    from = stop.location,
                    fromName = stop.name.ifEmpty { destination.name },
                    to = destination.location,
                    toName = destination.name,
                ) ?: continue

                val cutTransit = cutTransitAt(firstTransit, viaIndex, stop)
                val kept = base.legs.subList(0, firstIdx).toList() + cutTransit
                val removed = base.legs.subList(firstIdx + 1, base.legs.size)
                val skippedTransitS = (firstTransit.durationS - cutTransit.durationS).coerceAtLeast(0)
                val skippedTransitM = (firstTransit.distanceM - cutTransit.distanceM).coerceAtLeast(0)
                val truncated = Route.from(
                    legs = kept,
                    durationS = (
                        base.durationS
                            - removed.sumOf { it.durationS }
                            - skippedTransitS
                        ).coerceAtLeast(0),
                    distanceM = (
                        base.distanceM
                            - removed.sumOf { it.distanceM }
                            - skippedTransitM
                        ).coerceAtLeast(0),
                    // 高德只给整条方案的 transit_fee（两条公交换乘 4 元）。
                    // 截断后只剩第一辆公交时按 2 元/段封顶，避免继续显示换乘总价。
                    fareYuan = truncatedFare(base.fareYuan, kept),
                    nightFlag = base.nightFlag,
                )
                val appended = append(truncated, rideLeg)
                val out = ArrayList<Route>(2)
                out += appended
                // 首段步行还很长时，也换成骑行：骑行 → 公交A → 骑行
                addOppositeRide(appended, Edge.START)?.let(out::add)
                return out
            }
            return emptyList()
        }

        /**
         * 截断后的票价估算。高德只给整条方案的 `transit_fee`（如两条公交 4 元），
         * 拆不出单段价格，所以：
         * - 仍含地铁段：保留原总价（地铁按里程计价，无法按段分）；
         * - 只剩公交段：按 [BUS_FARE_PER_BOARDING_YUAN] 元/段封顶，原价更低时保留原价。
         */
        private fun truncatedFare(original: Double, kept: List<Leg>): Double {
            if (kept.any { it is TransitLeg && it.isMetro }) return original
            val busLegs = kept.count { it is TransitLeg && it.vehicle != Vehicle.METRO }
            if (busLegs <= 0) return original
            val estimated = BUS_FARE_PER_BOARDING_YUAN * busLegs
            return if (original > 0) original.coerceAtMost(estimated) else estimated
        }

        /**
         * 把第一段公交在 [viaIndex] 对应的站截断。
         *
         * [viaIndex] = -1 表示原下车站，直接返回原段；
         * 否则新下车站是 `viaStops[viaIndex]`，保留它之前的中间站，
         * 时长与距离按乘坐站数比例缩放（高德不给分段中间站的耗时）。
         */
        private fun cutTransitAt(
            transit: TransitLeg,
            viaIndex: Int,
            stop: Stop,
        ): TransitLeg {
            if (viaIndex < 0) return transit
            val oldStops = transit.stationCount.coerceAtLeast(1)
            val newStops = viaIndex + 1
            val ratio = newStops.toDouble() / oldStops
            return transit.copy(
                to = stop,
                viaStops = transit.viaStops.take(viaIndex),
                viaNum = viaIndex,
                durationS = (transit.durationS * ratio).toInt().coerceAtLeast(1),
                distanceM = (transit.distanceM * ratio).toInt().coerceAtLeast(0),
                alightingExit = null,
            )
        }

        /** 0 换乘、含公交段、不含地铁段。 */
        private fun isPureBusDirect(route: Route): Boolean =
            route.transfers == 0 && route.hasBus && !route.hasMetro

        /** 站点枚举的搜索半径：直接跟随用户设的「骑行最远」，POI 接口半径上限 50km。 */
        private val stationSearchRadiusM: Int
            get() = config.maxRideM.coerceIn(MIN_STATION_SEARCH_M, MAX_AMAP_POI_RADIUS_M)

        /** 站点直线距离上限，与搜索半径一致；实际骑行路径仍由 toRideLeg 的 maxRideM 把关 */
        private val maxStationDistanceM: Double
            get() = config.maxRideM.coerceAtMost(MAX_AMAP_POI_RADIUS_M).toDouble()

        /**
         * 周边公交站，按直线距离排序，只留骑行最远范围内的；最多取 [limit] 个
         * （仍来自同一页 POI 最近 25 个内，不额外翻页）。
         */
        suspend fun nearbyBusStops(center: LatLng, limit: Int): List<TransitStop> {
            val result = source.busStopsAround(center, stationSearchRadiusM, STATION_POI_OFFSET)
            if (result !is AmapResult.Ok) return emptyList()
            return result.value.asSequence()
                .filter { it.kind == PoiKind.BUS_STOP }
                .map { it to haversineMeters(center, it.location) }
                .filter { (_, d) ->
                    d >= config.minRideToStationM && d <= maxStationDistanceM
                }
                .sortedBy { (_, d) -> d }
                .take(limit)
                .map { (s, _) -> s }
                .toList()
        }

        /**
         * 枚举出的路线只补了一端的骑行，另一端可能还留着长步行。
         * 只有当那一端确实够长（超过替换阈值）时才再发一次骑行请求，避免浪费配额。
         */
        private suspend fun addOppositeRide(route: Route, edge: Edge): Route? {
            if (route.walkDistanceM < config.minWalkToReplaceM) return null
            return buildVariant(route, setOf(edge))
        }

        /** 周边地铁站（不含出入口），按直线距离排序，只留骑行最远范围内的。 */
        private suspend fun nearbyStations(center: LatLng): List<TransitStop> {
            val result = source.metroStationsAround(center, stationSearchRadiusM, STATION_POI_OFFSET)
            if (result !is AmapResult.Ok) return emptyList()
            return result.value.asSequence()
                .filter { !it.isEntrance }
                .map { it to haversineMeters(center, it.location) }
                .filter { (_, d) ->
                    d >= config.minRideToStationM && d <= maxStationDistanceM
                }
                .sortedBy { (_, d) -> d }
                .take(config.maxStationsPerSide)
                .map { (s, _) -> s }
                .toList()
        }

        /** 骑行路线转成 PathLeg，顺带做距离上限与时长复核。 */
        fun toRideLeg(
            rideRoute: Route,
            from: LatLng,
            fromName: String,
            to: LatLng,
            toName: String,
        ): PathLeg? {
            val raw = rideRoute.legs.filterIsInstance<PathLeg>().firstOrNull() ?: return null
            if (config.maxRideEnabled && raw.distanceM > config.maxRideM) return null
            return raw.copy(
                kind = LegKind.RIDE,
                from = Stop.of(fromName, from),
                to = Stop.of(toName, to),
                durationS = estimatedRideSeconds(raw.distanceM, raw.durationS, config),
            )
        }

        /**
         * 骑行段插到路线最前面。
         *
         * 公交方案的第一段通常是「站中心 → 上车站台」的步行，
         * 而骑行已经把人送到入口，这段留着就会显示成「骑行 → 步行 → 地铁」。
         * 所以丢掉它——**只丢首段**，中间换乘步行不能动。
         */
        fun prepend(route: Route, rideLeg: PathLeg): Route {
            val legs = route.legs.toMutableList()
            val first = legs.firstOrNull()
            val dropFirst = first is PathLeg && first.kind == LegKind.WALK && legs.size > 1
            if (dropFirst) legs.removeAt(0)

            return Route.from(
                legs = listOf(rideLeg) + legs,
                durationS = (
                    route.durationS
                        - (if (dropFirst) (first as PathLeg).durationS else 0)
                        + rideLeg.durationS
                    ).coerceAtLeast(0),
                distanceM = (
                    route.distanceM
                        - (if (dropFirst) (first as PathLeg).distanceM else 0)
                        + rideLeg.distanceM
                    ).coerceAtLeast(0),
                fareYuan = route.fareYuan,
                nightFlag = route.nightFlag,
            )
        }

        /**
         * 骑行段追加到路线最后面。
         *
         * 公交方案的最后一段通常是「下车站台 → 站中心」的步行，
         * 而骑行是从**该站出口**出发的，这段方向相反、纯属多余，
         * 留着就会显示成「地铁 → 步行 → 骑行」。同样只丢末段。
         */
        fun append(route: Route, rideLeg: PathLeg): Route {
            val legs = route.legs.toMutableList()
            val last = legs.lastOrNull()
            val dropLast = last is PathLeg && last.kind == LegKind.WALK && legs.size > 1
            if (dropLast) legs.removeAt(legs.lastIndex)

            return Route.from(
                legs = legs + rideLeg,
                durationS = (
                    route.durationS
                        - (if (dropLast) (last as PathLeg).durationS else 0)
                        + rideLeg.durationS
                    ).coerceAtLeast(0),
                distanceM = (
                    route.distanceM
                        - (if (dropLast) (last as PathLeg).distanceM else 0)
                        + rideLeg.distanceM
                    ).coerceAtLeast(0),
                fareYuan = route.fareYuan,
                nightFlag = route.nightFlag,
            )
        }

        /**
         * 按指定边生成变体；任一边不满足阈值就整体放弃（返回 null）。
         * 端点从 [base] 算，因为替换/插入都不改动乘车段。
         */
        suspend fun buildVariant(base: Route, edges: Set<Edge>): Route? {
            var current = base
            for (edge in edges) {
                val edgeLeg = edgeLegAt(base, edge)
                val endpoints = rideEndpoints(base, edge)
                val straightM = haversineMeters(endpoints.from, endpoints.to)

                val isWalk = edgeLeg is PathLeg
                val isTaxi = edgeLeg is TaxiLeg
                val replaceable = isWalk || (isTaxi && config.replaceTaxiWithRide)

                if (config.minWalkEnabled) {
                    // 替换步行时先用步行距离卡阈值，省掉注定失败的请求
                    if (isWalk && edgeLeg.distanceM < config.minWalkToReplaceM) return null
                    // 插入场景用直线距离预判，避免为 <800m 的接驳发请求
                    if (!replaceable && straightM < config.minWalkToReplaceM) return null
                }

                val rideRoute = fetchRide(endpoints.from, endpoints.to) ?: return null
                // 达到步行阈值且骑行不超「骑行最远」就直接换骑行，不再比较谁更快
                val rideLeg = toRideLeg(
                    rideRoute,
                    from = endpoints.from,
                    fromName = endpoints.fromName,
                    to = endpoints.to,
                    toName = endpoints.toName,
                ) ?: return null
                current = applyRide(current, edge, rideLeg)
            }
            return current
        }

        /** 该边的腿（步行 / 打车 / 乘车都可能是）。 */
        private fun edgeLegAt(base: Route, edge: Edge): Leg? = when (edge) {
            Edge.START -> base.legs.firstOrNull()
            Edge.END -> base.legs.lastOrNull()
        }

        /**
         * 骑行的起终点与名称。
         *
         * 锚点（用于取地铁出入口）的选取：该边是**步行段**时，锚点是它旁边的乘车段；
         * 该边本身就是**乘车段**时（`strategy=6` 纯地铁核心），锚点就是它自己。
         */
        private fun rideEndpoints(base: Route, edge: Edge): RideEndpoints = when (edge) {
            Edge.START -> {
                val edgeLeg = base.legs.firstOrNull()
                val anchor = if (edgeLeg is PathLeg) {
                    base.legs.drop(1).firstOrNull { it !is PathLeg }
                } else {
                    edgeLeg
                }
                RideEndpoints(
                    from = origin.location,
                    fromName = origin.name,
                    // 打车段有自己的起点，直接用它，别用站中心
                    to = when (edgeLeg) {
                        is TaxiLeg -> edgeLeg.to.location
                        else -> boardingPoint(base.legs) ?: anchor?.from?.location ?: origin.location
                    },
                    toName = anchor?.from?.name ?: "",
                )
            }
            Edge.END -> {
                val edgeLeg = base.legs.lastOrNull()
                val anchor = if (edgeLeg is PathLeg) {
                    base.legs.dropLast(1).lastOrNull { it !is PathLeg }
                } else {
                    edgeLeg
                }
                RideEndpoints(
                    from = when (edgeLeg) {
                        is TaxiLeg -> edgeLeg.from.location
                        else -> alightingPoint(base.legs) ?: anchor?.to?.location
                            ?: destination.location
                    },
                    fromName = anchor?.to?.name ?: "",
                    to = destination.location,
                    toName = destination.name,
                )
            }
        }
    }

    private data class RideEndpoints(
        val from: LatLng,
        val fromName: String,
        val to: LatLng,
        val toName: String,
    )

    /** 上车点：优先首个 TransitLeg 的地铁出入口（比站中心准），没有就用站中心。 */
    private fun boardingPoint(legs: List<Leg>): LatLng? {
        val first = legs.filterIsInstance<TransitLeg>().firstOrNull() ?: return null
        return first.boardingEntrance?.location ?: first.from.location
    }

    /** 下车点：优先最后一个 TransitLeg 的出站口。 */
    private fun alightingPoint(legs: List<Leg>): LatLng? {
        val last = legs.filterIsInstance<TransitLeg>().lastOrNull() ?: return null
        return last.alightingExit?.location ?: last.to.location
    }

    /**
     * 把骑行段落到路线里。
     * 该边现在是步行或打车 → **替换**；是乘车段 → **插入**。
     *
     * 替换时总时长扣掉原段、加骑行、再加取还车缓冲；
     * 打车段被替换时还要**从票价里扣掉车费**。
     */
    private fun applyRide(route: Route, edge: Edge, rideLeg: PathLeg): Route {
        val legs = route.legs.toMutableList()
        val edgeLeg = when (edge) {
            Edge.START -> legs.firstOrNull()
            Edge.END -> legs.lastOrNull()
        }
        val replaceable = edgeLeg is PathLeg || (edgeLeg is TaxiLeg && config.replaceTaxiWithRide)

        if (replaceable) {
            val idx = if (edge == Edge.START) 0 else legs.lastIndex
            val old = legs[idx]

            // 打车段前后往往还有一段「走到打车点」的步行。骑行是从打车起点出发的，
            // 这段留着就会显示成「地铁 → 步行 → 骑行」，所以一并去掉。
            var droppedWalk: PathLeg? = null
            if (old is TaxiLeg) {
                val walkIdx = if (edge == Edge.START) idx + 1 else idx - 1
                val candidate = legs.getOrNull(walkIdx)
                if (candidate is PathLeg && candidate.kind == LegKind.WALK) {
                    droppedWalk = candidate
                    legs.removeAt(walkIdx)
                }
            }

            val target = if (edge == Edge.START) 0 else legs.lastIndex
            legs[target] = rideLeg

            // 打车段被换掉时，票价里要扣掉车费
            val fare = if (old is TaxiLeg) {
                (route.fareYuan - old.fareYuan).coerceAtLeast(0.0)
            } else {
                route.fareYuan
            }
            return Route.from(
                legs = legs,
                durationS = (
                    route.durationS
                        - old.durationS
                        - (droppedWalk?.durationS ?: 0)
                        + rideLeg.durationS
                    ).coerceAtLeast(0),
                distanceM = (
                    route.distanceM
                        - old.distanceM
                        - (droppedWalk?.distanceM ?: 0)
                        + rideLeg.distanceM
                    ).coerceAtLeast(0),
                fareYuan = fare,
                nightFlag = route.nightFlag,
            )
        }

        if (edge == Edge.START) legs.add(0, rideLeg) else legs.add(rideLeg)
        return Route.from(
            legs = legs,
            durationS = route.durationS + rideLeg.durationS,
            distanceM = route.distanceM + rideLeg.distanceM,
            fareYuan = route.fareYuan,
            nightFlag = route.nightFlag,
        )
    }

    companion object {
        /** 推荐模式，首末段是步行 */
        const val STRATEGY_RECOMMENDED = 0
        /** 最少换乘模式，用户要「不换乘」时的主力 */
        const val STRATEGY_LEAST_TRANSFER = 2
        /** 纯地铁核心，起终点必须都是 150500 站点 POI，用插入策略 */
        const val STRATEGY_METRO_MAP = 6
        /** 不乘地铁（公交模式），只返回普通公交/电车方案 */
        const val STRATEGY_NO_METRO = 5


        /** 高德 `v3/place/around` 的 radius 上限（米） */
        const val MAX_AMAP_POI_RADIUS_M = 50_000

        /** 站点搜索半径的防呆下限（米），避免 maxRideM 设得很小时 radius=0 报错 */
        private const val MIN_STATION_SEARCH_M = 1_000

        /** 周边站点 POI 一次取够，减少因 offset 太小漏掉站点（文档上限 25） */
        private const val STATION_POI_OFFSET = 25

        /** 截断公交/地铁时，按直线距离最多尝试几个候选下车站（骑行路径超上限就试下一个） */
        private const val MAX_TRUNCATE_STOPS = 3

        /** 纯地铁提前下车省钱：最多尝试提前几站（取 viaStops 最后几个中间站） */
        private const val MAX_EARLY_ALIGHT_STOPS = 3

        /** 票价查询结果与提前下车站的坐标容差（米），名字对不上时按坐标匹配 */
        private const val SAME_STATION_RADIUS_M = 200.0

        /** 单遍最终结果里高德原始基线最多展示几条（直达/换乘同一池，按排序取前 N） */
        private const val MAX_ORIGINAL_RESULTS = 3

        /**
         * 公交 0 换乘查不到时，起点侧候选公交站从 3 站扩大到最多几个
         * （仍只用同一页 POI 最近 25 个站，不额外翻页；只对命中的 0 换乘方案发骑行请求）
         */
        private const val EXPANDED_ORIGIN_BUS_STOPS = 10

        /** 上海普通公交单次乘车估算票价（元），用于截断方案重算总价 */
        private const val BUS_FARE_PER_BOARDING_YUAN = 2.0

        /**
         * 骑行时长估算。
         *
         * **不采信高德返回的 duration**：实测它按 6.6~8 km/h 给，
         * 对 3~5km 的接驳会算出 40+ 分钟，导致「地铁 + 骑行」永远输给换乘方案。
         * 真实城市骑行约 12~15 km/h，这里统一按 [PlannerConfig.rideSpeedKmh] 估算。
         *
         * 距离为 0（数据异常）时才退回 API 值。
         */
        fun estimatedRideSeconds(
            distanceM: Int,
            apiDurationS: Int,
            config: PlannerConfig = PlannerConfig(),
        ): Int {
            // 开关关闭时完全采信高德 API 的 duration（用于调试对比）
            if (!config.rideSpeedEnabled) return apiDurationS
            val speedMps = config.rideSpeedKmh / 3.6
            if (speedMps <= 0) return apiDurationS
            // 必须四舍五入：15km/h = 4.1666… m/s，1000m 算出来是 239.999…
            val bySpeed = (distanceM / speedMps).roundToInt()
            return if (bySpeed > 0) bySpeed else apiDurationS
        }

        /** 两点间直线距离（米），用于插入场景的阈值预判。 */
        fun haversineMeters(a: LatLng, b: LatLng): Double {
            val r = 6371000.0
            val dLat = (b.lat - a.lat) * PI / 180.0
            val dLng = (b.lng - a.lng) * PI / 180.0
            val lat1 = a.lat * PI / 180.0
            val lat2 = b.lat * PI / 180.0
            val h = sin(dLat / 2) * sin(dLat / 2) +
                cos(lat1) * cos(lat2) * sin(dLng / 2) * sin(dLng / 2)
            return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }
    }
}

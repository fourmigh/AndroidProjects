package org.caojun.yitang.domain

import kotlin.math.asin
import kotlin.math.cos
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

    fun plan(origin: Place, destination: Place): AmapResult<PlanResult> {
        val baseline = ArrayList<Route>()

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

        // 多个 strategy 可能返回同一方案
        val baselines = dedupe(baseline)
        if (baselines.isEmpty()) {
            return AmapResult.ok(PlanResult(emptyList(), 0, 0, 0, 0))
        }

        val session = Session(origin, destination)
        val variants = ArrayList<Route>(baselines.size * 2)
        variants += baselines

        val directBaselines = baselines.filter { it.transfers == 0 }
        // 「干净直达」= 0 换乘、不含打车。含打车的直达不能算，否则会跳过枚举，
        // 把「4 号线 + 骑行」这类其他线路的方案一起丢掉。
        val cleanDirect = directBaselines.filter { route ->
            route.legs.none { it is TaxiLeg }
        }

        if (cleanDirect.isNotEmpty()) {
            // 已有干净直达：只给它们做首末骑行替换，不再花请求枚举
            cleanDirect.forEach { addVariants(session, it, variants) }
        } else {
            // 没有干净直达：
            // 1) 含打车的直达先做「打车 → 骑行」替换
            directBaselines.forEach { addVariants(session, it, variants) }
            // 2) 再枚举站点，找其他线路的「骑行 + 直达地铁」
            val enumerated = session.enumerateStations()
            if (enumerated.isNotEmpty()) {
                variants += enumerated
                session.substitutions += enumerated.size
            } else {
                // 实在找不到直达，退化为给换乘基线做首末替换
                baselines.filter { it.transfers != 0 }
                    .forEach { addVariants(session, it, variants) }
            }
        }

        val scored = variants
            .filter { route ->
                // 打车不是本应用的方式：替换后仍含打车的方案直接剔除
                !config.excludeTaxiRoutes || route.legs.none { it is TaxiLeg }
            }
            .map { ScoredRoute(it, Scorer.equivalentSeconds(it, config)) }
        val ordered = orderByPreference(scored)

        // 去重要在 take(topK) 之前，否则重复项会挤占名额
        val seen = HashSet<String>()
        val deduped = ordered.filter { Scorer.dedupeKey(it.route).let(seen::add) }
        val top = Scorer.assignTags(deduped.take(config.topK))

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
     * 排序：默认**按时长升序**，全部展示，由用户自己选。
     *
     * [PlannerConfig.preferDirect] 打开时才改成「直达优先」：
     * 含打车段的方案永远排最后（打车不是本应用的目标方式），
     * 其余按直达 + 等效时间排。直达比最优方案慢太多
     * （超过 [PlannerConfig.directToleranceS]）时不强推。
     */
    private fun orderByPreference(scored: List<ScoredRoute>): List<ScoredRoute> {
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

    private fun addVariants(session: Session, base: Route, into: MutableList<Route>) {
        for (edges in candidateEdgeSets(base)) {
            val variant = session.buildVariant(base, edges)
            if (variant != null) {
                into += variant
                session.substitutions++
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
        var rideCalls = 0
        var substitutions = 0
        var skipped = 0

        /** 取骑行路线，带缓存与配额上限。返回 null 表示拿不到。 */
        fun fetchRide(from: LatLng, to: LatLng): Route? {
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
        fun enumerateStations(): List<Route> {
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
         * 枚举出的路线只补了一端的骑行，另一端可能还留着长步行。
         * 只有当那一端确实够长（超过替换阈值）时才再发一次骑行请求，避免浪费配额。
         */
        private fun addOppositeRide(route: Route, edge: Edge): Route? {
            if (route.walkDistanceM < config.minWalkToReplaceM) return null
            return buildVariant(route, setOf(edge))
        }

        /** 周边地铁站（不含出入口），按直线距离排序，只留骑行合理范围内的。 */
        private fun nearbyStations(center: LatLng): List<MetroStation> {
            val result = source.metroStationsAround(center, config.stationRadiusM, 15)
            if (result !is AmapResult.Ok) return emptyList()
            return result.value.asSequence()
                .filter { !it.isEntrance }
                .map { it to haversineMeters(center, it.location) }
                .filter { (_, d) ->
                    d >= config.minRideToStationM && d <= config.maxRideToStationM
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
            if (raw.distanceM > config.maxRideM) return null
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
                        + config.rideBufferS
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
                        + config.rideBufferS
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
        fun buildVariant(base: Route, edges: Set<Edge>): Route? {
            var current = base
            for (edge in edges) {
                val edgeLeg = edgeLegAt(base, edge)
                val endpoints = rideEndpoints(base, edge)
                val straightM = haversineMeters(endpoints.from, endpoints.to)

                val isWalk = edgeLeg is PathLeg
                val isTaxi = edgeLeg is TaxiLeg
                val replaceable = isWalk || (isTaxi && config.replaceTaxiWithRide)

                // 替换步行时先用步行距离卡阈值，省掉注定失败的请求
                if (isWalk && edgeLeg.distanceM < config.minWalkToReplaceM) return null
                // 插入场景用直线距离预判，避免为 <800m 的接驳发请求
                if (!replaceable && straightM < config.minWalkToReplaceM) return null

                val rideRoute = fetchRide(endpoints.from, endpoints.to) ?: return null
                val raw = rideRoute.legs.filterIsInstance<PathLeg>().firstOrNull() ?: return null
                // 打车段不做「值不值得」比较：直接换成骑行。
                // 距离上限仍由 toRideLeg 里的 maxRideM（用户自设）把关。
                if (edgeLeg !is TaxiLeg && !isWorthRide(raw, edgeLeg, straightM)) return null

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
                        + config.rideBufferS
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
            durationS = route.durationS + rideLeg.durationS + config.rideBufferS,
            distanceM = route.distanceM + rideLeg.distanceM,
            fareYuan = route.fareYuan,
            nightFlag = route.nightFlag,
        )
    }

    /**
     * 值不值得换成骑行。
     *
     * - 距离太远（> [PlannerConfig.maxRideM]）→ 否
     * - 原段是步行：步行距离不够 800m → 否；否则比「骑行 + 缓冲」与「原步行」
     * - 原段是打车：把车费按 [PlannerConfig.farePenaltySPerYuan] 折算进时间再比，
     *   这样「骑 15 分钟省 15 元」可能比「打车 14 分钟」更划算
     * - 无原段（插入）：用**直线距离**估算步行耗时来比，
     *   不能用骑行路径距离——实测骑行会绕路（500m 直线绕成 2209m）
     */
    private fun isWorthRide(ride: PathLeg, edgeLeg: Leg?, straightLineM: Double): Boolean {
        if (ride.distanceM > config.maxRideM) return false
        val rideSeconds = estimatedRideSeconds(ride.distanceM, ride.durationS, config)

        val baselineSeconds: Double = when (edgeLeg) {
            is PathLeg -> {
                if (edgeLeg.distanceM < config.minWalkToReplaceM) return false
                edgeLeg.durationS.toDouble()
            }
            is TaxiLeg -> edgeLeg.durationS +
                edgeLeg.fareYuan * config.farePenaltySPerYuan +
                config.taxiWaitS
            else -> {
                if (straightLineM < config.minWalkToReplaceM) return false
                straightLineM / WALK_SPEED_MPS
            }
        }
        return rideSeconds + config.rideBufferS < baselineSeconds
    }

    companion object {
        /** 推荐模式，首末段是步行 */
        const val STRATEGY_RECOMMENDED = 0
        /** 最少换乘模式，用户要「不换乘」时的主力 */
        const val STRATEGY_LEAST_TRANSFER = 2
        /** 纯地铁核心，起终点必须都是 150500 站点 POI，用插入策略 */
        const val STRATEGY_METRO_MAP = 6

        /** 实测步行速度 4.5 km/h，用于估算「不骑车要走多久」 */
        const val WALK_SPEED_MPS = 1.25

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
            val speedMps = config.rideSpeedKmh / 3.6
            if (speedMps <= 0) return apiDurationS
            // 必须四舍五入：15km/h = 4.1666… m/s，1000m 算出来是 239.999…
            val bySpeed = Math.round(distanceM / speedMps).toInt()
            return if (bySpeed > 0) bySpeed else apiDurationS
        }

        /** 两点间直线距离（米），用于插入场景的阈值预判。 */
        fun haversineMeters(a: LatLng, b: LatLng): Double {
            val r = 6371000.0
            val dLat = Math.toRadians(b.lat - a.lat)
            val dLng = Math.toRadians(b.lng - a.lng)
            val lat1 = Math.toRadians(a.lat)
            val lat2 = Math.toRadians(b.lat)
            val h = sin(dLat / 2) * sin(dLat / 2) +
                cos(lat1) * cos(lat2) * sin(dLng / 2) * sin(dLng / 2)
            return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
        }
    }
}

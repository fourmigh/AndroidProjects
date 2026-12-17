package org.caojun.yitang.domain

/** 原始数据缓存：公交算路响应。 */
data class RawTransitEntry(
    val key: String,
    val routes: List<Route>,
)

/** 原始数据缓存：骑行算路响应。 */
data class RawBicycleEntry(
    val key: String,
    val routes: List<Route>,
)

/** 原始数据缓存：周边站点 POI 响应，[radiusM] 是该响应覆盖的搜索半径。 */
data class RawPoiEntry(
    val key: String,
    val radiusM: Int,
    val stops: List<TransitStop>,
)

/**
 * 一趟规划的高德原始响应快照（与骑行参数无关）。
 *
 * 只存高德成功返回的数据（空列表也算成功）；失败响应不存，下次仍会重试。
 * 骑行换乘/时长的重算结果在最终结果缓存 [PlanCache] 里，不混在这里。
 */
data class RawPlanSnapshot(
    val id: String,
    val origin: Place,
    val destination: Place,
    val createdAtMs: Long,
    val transit: List<RawTransitEntry> = emptyList(),
    val bicycle: List<RawBicycleEntry> = emptyList(),
    val pois: List<RawPoiEntry> = emptyList(),
) {
    val isEmpty: Boolean
        get() = transit.isEmpty() && bicycle.isEmpty() && pois.isEmpty()
}

/**
 * 原始数据缓存（永久保存，无条数上限）：按起终点匹配，不依赖 [RideSettings]。
 *
 * 匹配规则与 [PlanCache] 相同：起终点分别距离 ≤ [radiusM]，
 * 多条命中时取起终点距离之和最小的一条。
 */
class RawPlanCache(initial: List<RawPlanSnapshot> = emptyList()) {

    private val entries = ArrayList<RawPlanSnapshot>(initial)

    fun all(): List<RawPlanSnapshot> = entries.toList()

    fun find(origin: Place, destination: Place, radiusM: Int): RawPlanSnapshot? {
        val idx = bestMatchIndex(origin, destination, radiusM)
        return if (idx >= 0) entries[idx] else null
    }

    fun add(snapshot: RawPlanSnapshot) {
        entries.add(snapshot)
    }

    /** 同起终点（半径内）已有快照时替换它，否则追加。 */
    fun put(snapshot: RawPlanSnapshot, replaceRadiusM: Int) {
        val idx = bestMatchIndex(snapshot.origin, snapshot.destination, replaceRadiusM)
        if (idx >= 0) entries[idx] = snapshot else entries.add(snapshot)
    }

    fun removeById(id: String): Boolean = entries.removeAll { it.id == id }

    /** 删除起终点都在匹配半径内的所有快照。返回删除条数。 */
    fun removeMatching(origin: Place, destination: Place, radiusM: Int): Int {
        val before = entries.size
        entries.removeAll { entry ->
            MixedRoutePlanner.haversineMeters(entry.origin.location, origin.location) <= radiusM &&
                MixedRoutePlanner.haversineMeters(entry.destination.location, destination.location) <= radiusM
        }
        return before - entries.size
    }

    fun clear() {
        entries.clear()
    }

    private fun bestMatchIndex(origin: Place, destination: Place, radiusM: Int): Int {
        var bestIdx = -1
        var bestScore = Double.MAX_VALUE
        for ((i, entry) in entries.withIndex()) {
            val dOrigin = MixedRoutePlanner.haversineMeters(entry.origin.location, origin.location)
            val dDestination = MixedRoutePlanner.haversineMeters(
                entry.destination.location, destination.location
            )
            if (dOrigin > radiusM || dDestination > radiusM) continue
            val score = dOrigin + dDestination
            if (score < bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return bestIdx
    }
}

/**
 * 高德请求参数对应的原始缓存 key。
 *
 * 站点 POI 的 key 故意不含半径：半径改为按「已缓存半径 ≥ 请求半径」覆盖复用。
 */
internal object RawRequestKeys {
    fun transit(origin: Place, destination: Place, strategy: Int, alternatives: Int): String =
        "t|${origin.location.toAmap()}|${origin.cityCode}|${origin.poiId.orEmpty()}" +
            "|${destination.location.toAmap()}|${destination.cityCode}|${destination.poiId.orEmpty()}" +
            "|$strategy|$alternatives"

    fun bicycle(from: LatLng, to: LatLng, alternatives: Int): String =
        "b|${from.toAmap()}|${to.toAmap()}|$alternatives"

    fun poi(kind: String, center: LatLng, offset: Int): String =
        "p|$kind|${center.toAmap()}|$offset"
}

/**
 * 在真实 [RouteDataSource] 外包一层原始数据缓存：
 * - 命中快照时直接返回，不发网络请求；
 * - 未命中才调用 [delegate]，成功响应（含空列表）写入快照，失败不写；
 * - 周边站点 POI 按「已缓存半径 ≥ 请求半径」直接复用，只有请求更大半径才重新请求。
 *
 * 这样跨方案类型、修改骑行参数时都能用同一份原始数据本地重算，
 * 只对缺失的请求访问高德。
 */
class CachingRouteDataSource(
    private val delegate: RouteDataSource,
    initial: RawPlanSnapshot,
) : RouteDataSource {

    private data class PoiCache(val radiusM: Int, val stops: List<TransitStop>)

    private val base = initial
    private val transitCache = LinkedHashMap<String, List<Route>>()
    private val bicycleCache = LinkedHashMap<String, List<Route>>()
    private val poiCache = LinkedHashMap<String, PoiCache>()

    /** 实际发到高德（[delegate]）的请求次数，纯缓存重放时为 0。 */
    var networkCalls: Int = 0
        private set

    /** 本次规划是否拿到了新的成功响应（需要回写原始缓存）。 */
    var changed: Boolean = false
        private set

    init {
        initial.transit.forEach { transitCache[it.key] = it.routes }
        initial.bicycle.forEach { bicycleCache[it.key] = it.routes }
        initial.pois.forEach { poiCache[it.key] = PoiCache(it.radiusM, it.stops) }
    }

    override suspend fun transit(
        origin: Place,
        destination: Place,
        strategy: Int,
        alternatives: Int,
    ): AmapResult<List<Route>> {
        val key = RawRequestKeys.transit(origin, destination, strategy, alternatives)
        transitCache[key]?.let { return AmapResult.Ok(it) }
        networkCalls++
        val result = delegate.transit(origin, destination, strategy, alternatives)
        if (result is AmapResult.Ok) {
            transitCache[key] = result.value
            changed = true
        }
        return result
    }

    override suspend fun bicycling(
        origin: LatLng,
        destination: LatLng,
        alternatives: Int,
    ): AmapResult<List<Route>> {
        val key = RawRequestKeys.bicycle(origin, destination, alternatives)
        bicycleCache[key]?.let { return AmapResult.Ok(it) }
        networkCalls++
        val result = delegate.bicycling(origin, destination, alternatives)
        if (result is AmapResult.Ok) {
            bicycleCache[key] = result.value
            changed = true
        }
        return result
    }

    override suspend fun metroStationsAround(
        center: LatLng,
        radiusM: Int,
        offset: Int,
    ): AmapResult<List<TransitStop>> =
        poiAround("m", center, radiusM, offset) {
            delegate.metroStationsAround(center, radiusM, offset)
        }

    override suspend fun busStopsAround(
        center: LatLng,
        radiusM: Int,
        offset: Int,
    ): AmapResult<List<TransitStop>> =
        poiAround("b", center, radiusM, offset) {
            delegate.busStopsAround(center, radiusM, offset)
        }

    private suspend fun poiAround(
        kind: String,
        center: LatLng,
        radiusM: Int,
        offset: Int,
        fetch: suspend () -> AmapResult<List<TransitStop>>,
    ): AmapResult<List<TransitStop>> {
        val key = RawRequestKeys.poi(kind, center, offset)
        val cached = poiCache[key]
        if (cached != null && cached.radiusM >= radiusM) return AmapResult.Ok(cached.stops)
        networkCalls++
        val result = fetch()
        if (result is AmapResult.Ok) {
            poiCache[key] = PoiCache(radiusM, result.value)
            changed = true
        }
        return result
    }

    /** 导出包含本次新增数据的快照，保留基础快照的 id / 起终点 / 创建时间。 */
    fun toSnapshot(): RawPlanSnapshot = base.copy(
        transit = transitCache.map { RawTransitEntry(it.key, it.value) },
        bicycle = bicycleCache.map { RawBicycleEntry(it.key, it.value) },
        pois = poiCache.map { RawPoiEntry(it.key, it.value.radiusM, it.value.stops) },
    )
}

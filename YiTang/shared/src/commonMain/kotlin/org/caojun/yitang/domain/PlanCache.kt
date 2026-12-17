package org.caojun.yitang.domain

/** 一条缓存下来的规划结果：起终点 + 当时的骑行参数 + 完整方案。 */
data class PlanCacheEntry(
    val id: String,
    val origin: Place,
    val destination: Place,
    val settings: RideSettings,
    val result: PlanResult,
    val createdAtMs: Long,
)

/**
 * 规划结果永久缓存（无有效期、无条数上限，由用户手动清空）。
 *
 * 匹配规则：
 * - 只有 `settings == 当前 RideSettings` 的条目才可能命中；
 * - 起终点分别与缓存相距 ≤ [radiusM]（[radiusM] = 0 表示坐标完全相同）；
 * - 多条命中时取起终点距离之和最小的一条。
 */
class PlanCache(initial: List<PlanCacheEntry> = emptyList()) {

    private val entries = ArrayList<PlanCacheEntry>(initial)

    fun all(): List<PlanCacheEntry> = entries.toList()

    fun add(entry: PlanCacheEntry) {
        entries.add(entry)
    }

    fun entryById(id: String): PlanCacheEntry? = entries.firstOrNull { it.id == id }

    /** 按条目 id 删除一条缓存；不存在返回 false。分组由条目动态得出，删空后参数分组自然消失。 */
    fun removeById(id: String): Boolean = entries.removeAll { it.id == id }

    /**
     * 删除起终点都在匹配半径内的所有最终结果缓存（不区分参数）。
     * 强制刷新成功后调用，避免旧参数/其它方案类型的结果继续命中。
     */
    fun removeMatching(origin: Place, destination: Place, radiusM: Int): Int {
        val before = entries.size
        entries.removeAll { entry ->
            MixedRoutePlanner.haversineMeters(entry.origin.location, origin.location) <= radiusM &&
                MixedRoutePlanner.haversineMeters(entry.destination.location, destination.location) <= radiusM
        }
        return before - entries.size
    }

    /**
     * 写入新结果：同参数且在 [replaceRadiusM] 内已有旧条目时替换它（保留位置），否则追加。
     * 用于「强制刷新」成功后更新旧缓存，避免列表里堆重复条目。
     */
    fun put(entry: PlanCacheEntry, replaceRadiusM: Int) {
        val idx = bestMatchIndex(
            entry.origin,
            entry.destination,
            entry.settings,
            replaceRadiusM,
        )
        if (idx >= 0) entries[idx] = entry else entries.add(entry)
    }

    fun clear() {
        entries.clear()
    }

    /** 按骑行参数分组：缓存里实际出现过的参数组合，按首次出现顺序。 */
    fun settingsGroups(): List<RideSettings> = entries.map { it.settings }.distinct()

    /** 某组参数下的缓存，按创建时间倒序。 */
    fun entriesFor(settings: RideSettings): List<PlanCacheEntry> =
        entries.filter { it.settings == settings }.sortedByDescending { it.createdAtMs }

    /** 当前参数下匹配起终点的缓存；未命中返回 null。 */
    fun find(
        origin: Place,
        destination: Place,
        settings: RideSettings,
        radiusM: Int,
    ): PlanCacheEntry? {
        val idx = bestMatchIndex(origin, destination, settings, radiusM)
        return if (idx >= 0) entries[idx] else null
    }

    /** 返回同参数且起终点距离之和最小的条目下标；无命中返回 -1。 */
    private fun bestMatchIndex(
        origin: Place,
        destination: Place,
        settings: RideSettings,
        radiusM: Int,
    ): Int {
        var bestIdx = -1
        var bestScore = Double.MAX_VALUE
        for ((i, entry) in entries.withIndex()) {
            if (entry.settings != settings) continue
            val dOrigin = MixedRoutePlanner.haversineMeters(entry.origin.location, origin.location)
            val dDest = MixedRoutePlanner.haversineMeters(
                entry.destination.location, destination.location
            )
            if (dOrigin > radiusM || dDest > radiusM) continue
            val score = dOrigin + dDest
            if (score < bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return bestIdx
    }
}

package org.caojun.yitang.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.caojun.yitang.data.AmapApi
import org.caojun.yitang.data.AmapRouteDataSource
import org.caojun.yitang.data.CacheSettingsStore
import org.caojun.yitang.data.CityStore
import org.caojun.yitang.data.PlanCacheStore
import org.caojun.yitang.data.RawPlanCacheStore
import org.caojun.yitang.data.RideSettingsStore
import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.CacheSettings
import org.caojun.yitang.domain.CachingRouteDataSource
import org.caojun.yitang.domain.City
import org.caojun.yitang.domain.MixedRoutePlanner
import org.caojun.yitang.domain.PlanCache
import org.caojun.yitang.domain.PlanCacheEntry
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.PlanResult
import org.caojun.yitang.domain.PlannerConfig
import org.caojun.yitang.domain.Poi
import org.caojun.yitang.domain.RawPlanCache
import org.caojun.yitang.domain.RawPlanSnapshot
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.domain.TransportMode
import org.caojun.yitang.R
import java.util.UUID
import java.util.concurrent.Executors

sealed interface PlanUiState {
    data object Idle : PlanUiState
    data object Loading : PlanUiState
    data class Success(
        val result: PlanResult,
        /** true 表示直接复用了缓存，没有请求高德 */
        val fromCache: Boolean = false,
    ) : PlanUiState
    data class Error(val info: String, val message: String) : PlanUiState
}

/**
 * 规划页的状态与控制：骑行参数、当前城市、缓存设置、规划请求与缓存命中。
 */
class PlanController(
    private val api: AmapApi,
    private val settingsStore: RideSettingsStore,
    private val context: Context,
) {

    var planState by mutableStateOf<PlanUiState>(PlanUiState.Idle)
        private set

    /** 用户可调的骑行参数，持久化在本地。 */
    var rideSettings by mutableStateOf(settingsStore.load())
        private set

    private val cacheSettingsStore = CacheSettingsStore(context)
    private val cacheStore = PlanCacheStore(context)
    // 方案类型固定都查：旧版本单查地铁/公交的最终结果缓存不再可达，加载时过滤掉
    private val planCache = PlanCache(
        cacheStore.load().filter { it.settings.transportMode == TransportMode.ALL }
    )
    private val rawCacheStore = RawPlanCacheStore(context)
    private val rawCache = RawPlanCache(rawCacheStore.load())

    // 缓存文件写入串行化，防止连续写入/清空时后发先至
    private val cacheSaveDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val cacheSaveScope = CoroutineScope(SupervisorJob() + cacheSaveDispatcher)

    /** 缓存设置（是否启用、太近不规划、匹配半径），持久化在本地。 */
    var cacheSettings by mutableStateOf(cacheSettingsStore.load())
        private set

    /** 当前缓存条目（所有骑行参数下的，供缓存页分组展示）。 */
    var cacheEntries by mutableStateOf(planCache.all())
        private set

    /** 当前展示的规划结果对应哪条缓存；没有对应缓存（缓存关闭/已删除/重置）时为 null。 */
    var currentCacheEntryId by mutableStateOf<String?>(null)
        private set

    private val cityStore = CityStore(context)

    /** 当前城市（默认上海 021），可通过定位或手动搜索修改，持久化在本地。 */
    var city by mutableStateOf(cityStore.load())
        private set

    var candidates by mutableStateOf<List<Poi>>(emptyList())
        private set

    var searching by mutableStateOf(false)
        private set

    var searchError by mutableStateOf<String?>(null)
        private set

    /** 城市搜索候选/状态（手动切换城市） */
    var cityCandidates by mutableStateOf<List<City>>(emptyList())
        private set

    var citySearching by mutableStateOf(false)
        private set

    var cityError by mutableStateOf<String?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var planJob: Job? = null
    private var searchJob: Job? = null
    private var citySearchJob: Job? = null

    /** 更新当前城市并落盘。 */
    fun updateCity(newCity: City) {
        val name = newCity.name.trim()
        val code = newCity.code.trim()
        if (name.isEmpty() || code.isEmpty()) return
        val normalized = City(name, code)
        if (normalized == city) return
        city = normalized
        cityStore.save(normalized)
    }

    /** 更新骑行参数，越界值会被钳制，并立即落盘；方案类型固定都查。 */
    fun updateRideSettings(settings: RideSettings) {
        val sanitized = settings.sanitized().copy(transportMode = TransportMode.ALL)
        rideSettings = sanitized
        settingsStore.save(sanitized)
    }

    /** 更新缓存设置，越界值会被钳制，并立即落盘。 */
    fun updateCacheSettings(settings: CacheSettings) {
        val sanitized = settings.sanitized()
        cacheSettings = sanitized
        cacheSettingsStore.save(sanitized)
    }

    /** 清空全部骑行参数下的最终结果缓存与原始数据缓存并落盘。 */
    fun clearCache() {
        planCache.clear()
        rawCache.clear()
        currentCacheEntryId = null
        cacheEntries = emptyList()
        persistCache()
        persistRawCache()
    }

    /** 删除当前展示结果对应的那条缓存；屏幕上的方案保留，只是不再算作缓存。 */
    fun deleteCurrentCache() {
        val id = currentCacheEntryId ?: return
        deleteCacheEntry(id)
    }

    /** 按条目 id 删除缓存并落盘；同时删掉匹配的原始数据快照，参数分组随条目删空自动消失。 */
    fun deleteCacheEntry(id: String) {
        val target = planCache.entryById(id)
        if (!planCache.removeById(id)) return
        cacheEntries = planCache.all()
        if (target != null) {
            val radiusM = cacheSettings.effectiveMatchRadiusM
            if (rawCache.removeMatching(target.origin, target.destination, radiusM) > 0) {
                persistRawCache()
            }
        }
        if (currentCacheEntryId == id) {
            currentCacheEntryId = null
            val state = planState
            if (state is PlanUiState.Success && state.fromCache) {
                planState = state.copy(fromCache = false)
            }
        }
        persistCache()
    }

    private fun persistCache() {
        val snapshot = planCache.all()
        cacheSaveScope.launch { cacheStore.save(snapshot) }
    }

    private fun persistRawCache() {
        val snapshot = rawCache.all()
        cacheSaveScope.launch { rawCacheStore.save(snapshot) }
    }

    /**
     * 发起一次混合方案规划。
     *
     * 缓存分两层：
     * 1. 先按完整 [RideSettings] 查最终结果缓存，命中直接返回；
     * 2. 未命中时若存在同起终点的原始数据快照，用快照重放规划（已有的高德响应本地复用，
     *    只补缺失请求并回写快照），再按当前模式/参数得到最终结果并写最终缓存。
     *
     * [forceRefresh] 为 true 时跳过两层缓存强制重新请求高德，成功后替换原始快照并清理同起终点的旧结果。
     */
    fun plan(origin: Place, dest: Place, forceRefresh: Boolean = false) {
        planJob?.cancel()
        currentCacheEntryId = null
        val settings = rideSettings
        val cs = cacheSettings
        val radiusM = cs.effectiveMatchRadiusM

        val minTripM = cs.effectiveMinTripM
        if (minTripM > 0 &&
            MixedRoutePlanner.haversineMeters(origin.location, dest.location) < minTripM
        ) {
            planState = PlanUiState.Error(
                info = "",
                message = context.getString(R.string.error_too_close, minTripM),
            )
            return
        }

        if (!forceRefresh && cs.cacheEnabled) {
            val cached = planCache.find(
                origin = origin,
                destination = dest,
                settings = settings,
                radiusM = radiusM,
            )
            if (cached != null) {
                currentCacheEntryId = cached.id
                planState = PlanUiState.Success(cached.result, fromCache = true)
                return
            }
        }

        // 未命中最终结果缓存：有同起终点的原始数据快照就拿来重放，缺失的请求才调高德
        val existingRaw = if (cs.cacheEnabled && !forceRefresh) {
            rawCache.find(origin, dest, radiusM)
        } else {
            null
        }

        planState = PlanUiState.Loading
        val config = settings.toPlannerConfig()
        planJob = scope.launch {
            val execution = withContext(Dispatchers.IO) {
                runPlan(
                    origin = origin,
                    dest = dest,
                    config = config,
                    cacheEnabled = cs.cacheEnabled,
                    existingRaw = existingRaw,
                )
            }
            if (cs.cacheEnabled) {
                execution.snapshot?.let { snapshot ->
                    if (forceRefresh) {
                        // 刷新成功才替换旧原始快照；失败保留旧缓存
                        if (execution.result is AmapResult.Ok) {
                            rawCache.put(snapshot, radiusM)
                            persistRawCache()
                        }
                    } else if (execution.rawChanged) {
                        rawCache.put(snapshot, radiusM)
                        persistRawCache()
                    }
                }
            }
            planState = when (val result = execution.result) {
                is AmapResult.Ok -> {
                    if (cs.cacheEnabled) {
                        if (forceRefresh) {
                            // 原始数据已更新：清掉同起终点的旧最终结果（含其它参数/方案类型）
                            planCache.removeMatching(origin, dest, radiusM)
                        }
                        // 强制刷新时已清掉匹配旧条目；普通新增/替换维持 put 语义
                        val entry = PlanCacheEntry(
                            id = UUID.randomUUID().toString(),
                            origin = origin,
                            destination = dest,
                            settings = settings,
                            result = result.value,
                            createdAtMs = System.currentTimeMillis(),
                        )
                        planCache.put(entry, replaceRadiusM = radiusM)
                        currentCacheEntryId = entry.id
                        cacheEntries = planCache.all()
                        persistCache()
                    }
                    PlanUiState.Success(
                        result.value,
                        fromCache = execution.usedRawCache && execution.networkCalls == 0,
                    )
                }
                is AmapResult.Err -> PlanUiState.Error(
                    info = result.info,
                    message = friendlyMessage(result),
                )
            }
        }
    }

    private data class PlanExecution(
        val result: AmapResult<PlanResult>,
        val snapshot: RawPlanSnapshot?,
        val rawChanged: Boolean,
        val usedRawCache: Boolean,
        val networkCalls: Int,
    )

    private suspend fun runPlan(
        origin: Place,
        dest: Place,
        config: PlannerConfig,
        cacheEnabled: Boolean,
        existingRaw: RawPlanSnapshot?,
    ): PlanExecution {
        val apiSource = AmapRouteDataSource(api)
        if (!cacheEnabled) {
            val result = MixedRoutePlanner(apiSource, config).plan(origin, dest)
            return PlanExecution(result, null, rawChanged = false, usedRawCache = false, networkCalls = 0)
        }
        val base = existingRaw ?: RawPlanSnapshot(
            id = UUID.randomUUID().toString(),
            origin = origin,
            destination = dest,
            createdAtMs = System.currentTimeMillis(),
        )
        val source = CachingRouteDataSource(apiSource, base)
        val result = MixedRoutePlanner(source, config).plan(origin, dest)
        return PlanExecution(
            result = result,
            snapshot = source.toSnapshot(),
            rawChanged = source.changed,
            usedRawCache = existingRaw != null,
            networkCalls = source.networkCalls,
        )
    }

    /** 关键字搜索起终点候选。 */
    fun search(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            candidates = emptyList()
            return
        }
        searchJob?.cancel()
        searching = true
        searchError = null
        searchJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                api.searchPoi(trimmed, city = city.code)
            }
            searching = false
            when (result) {
                is AmapResult.Ok -> {
                    candidates = result.value
                    if (result.value.isEmpty()) {
                        searchError = context.getString(R.string.error_place_not_found)
                    }
                }
                is AmapResult.Err -> {
                    candidates = emptyList()
                    searchError = friendlyMessage(result)
                }
            }
        }
    }

    fun clearCandidates() {
        searchJob?.cancel()
        candidates = emptyList()
        searching = false
        searchError = null
    }

    /** 按城市名搜索城市（手动切换当前城市）。 */
    fun searchCity(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            cityCandidates = emptyList()
            cityError = null
            return
        }
        citySearchJob?.cancel()
        citySearching = true
        cityError = null
        citySearchJob = scope.launch {
            val result = withContext(Dispatchers.IO) { api.searchCity(trimmed) }
            citySearching = false
            when (result) {
                is AmapResult.Ok -> {
                    cityCandidates = result.value
                    if (result.value.isEmpty()) {
                        cityError = context.getString(R.string.city_not_found)
                    }
                }
                is AmapResult.Err -> {
                    cityCandidates = emptyList()
                    cityError = friendlyMessage(result)
                }
            }
        }
    }

    fun clearCitySearch() {
        citySearchJob?.cancel()
        cityCandidates = emptyList()
        citySearching = false
        cityError = null
    }

    fun resetPlan() {
        planJob?.cancel()
        currentCacheEntryId = null
        planState = PlanUiState.Idle
    }

    fun dispose() {
        scope.cancel()
        cacheSaveScope.cancel()
        cacheSaveDispatcher.close()
    }

    /** 把高德错误码翻译成能看懂的提示。分类互斥，由 [AmapErrorKind] 保证优先级。 */
    private fun friendlyMessage(err: AmapResult.Err): String = when (err.kind) {
        AmapErrorKind.KEY -> context.getString(R.string.error_key, err.info)
        AmapErrorKind.QUOTA -> context.getString(R.string.error_quota, err.info)
        AmapErrorKind.NETWORK -> context.getString(R.string.error_network, err.info)
        AmapErrorKind.MALFORMED -> context.getString(R.string.error_malformed)
        // QPS 超限已由 AmapApi 内部重试一次，走到这里说明重试也没成功
        AmapErrorKind.RATE_LIMIT, AmapErrorKind.OTHER ->
            context.getString(R.string.error_plan, err.info)
    }
}

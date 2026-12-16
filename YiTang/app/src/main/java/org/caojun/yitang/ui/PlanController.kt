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
import org.caojun.yitang.data.RideSettingsStore
import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.CacheSettings
import org.caojun.yitang.domain.City
import org.caojun.yitang.domain.MixedRoutePlanner
import org.caojun.yitang.domain.PlanCache
import org.caojun.yitang.domain.PlanCacheEntry
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.PlanResult
import org.caojun.yitang.domain.Poi
import org.caojun.yitang.domain.RideSettings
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
    private val planCache = PlanCache(cacheStore.load())

    // 缓存文件写入串行化，防止连续写入/清空时后发先至
    private val cacheSaveDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val cacheSaveScope = CoroutineScope(SupervisorJob() + cacheSaveDispatcher)

    /** 缓存设置（是否启用、太近不规划、匹配半径），持久化在本地。 */
    var cacheSettings by mutableStateOf(cacheSettingsStore.load())
        private set

    /** 当前缓存条目（所有骑行参数下的，供缓存页分组展示）。 */
    var cacheEntries by mutableStateOf(planCache.all())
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

    /** 更新骑行参数，越界值会被钳制，并立即落盘。 */
    fun updateRideSettings(settings: RideSettings) {
        val sanitized = settings.sanitized()
        rideSettings = sanitized
        settingsStore.save(sanitized)
    }

    /** 更新缓存设置，越界值会被钳制，并立即落盘。 */
    fun updateCacheSettings(settings: CacheSettings) {
        val sanitized = settings.sanitized()
        cacheSettings = sanitized
        cacheSettingsStore.save(sanitized)
    }

    /** 清空全部骑行参数下的缓存并落盘。 */
    fun clearCache() {
        planCache.clear()
        cacheEntries = emptyList()
        persistCache()
    }

    private fun persistCache() {
        val snapshot = planCache.all()
        cacheSaveScope.launch { cacheStore.save(snapshot) }
    }

    /**
     * 发起一次混合方案规划。
     *
     * 先做「起终点太近不规划」拦截与缓存命中，都未命中（或 [forceRefresh]）才消耗配额请求高德；
     * 成功后写入永久缓存并落盘。会消耗 1 次公交 + 最多 [PlannerConfig.maxRideCalls] 次骑行配额。
     */
    fun plan(origin: Place, dest: Place, forceRefresh: Boolean = false) {
        planJob?.cancel()
        val settings = rideSettings
        val cs = cacheSettings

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
                radiusM = cs.effectiveMatchRadiusM,
            )
            if (cached != null) {
                planState = PlanUiState.Success(cached.result, fromCache = true)
                return
            }
        }

        planState = PlanUiState.Loading
        val config = settings.toPlannerConfig()
        planJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                MixedRoutePlanner(AmapRouteDataSource(api), config).plan(origin, dest)
            }
            planState = when (result) {
                is AmapResult.Ok -> {
                    if (cs.cacheEnabled) {
                        // 强制刷新时替换匹配的旧缓存条目，普通新增才追加
                        planCache.put(
                            PlanCacheEntry(
                                id = UUID.randomUUID().toString(),
                                origin = origin,
                                destination = dest,
                                settings = settings,
                                result = result.value,
                                createdAtMs = System.currentTimeMillis(),
                            ),
                            replaceRadiusM = cs.effectiveMatchRadiusM,
                        )
                        cacheEntries = planCache.all()
                        persistCache()
                    }
                    PlanUiState.Success(result.value)
                }
                is AmapResult.Err -> PlanUiState.Error(
                    info = result.info,
                    message = friendlyMessage(result),
                )
            }
        }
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

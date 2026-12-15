package org.caojun.yitang.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.caojun.yitang.data.AmapApi
import org.caojun.yitang.data.AmapRouteDataSource
import org.caojun.yitang.data.CityStore
import org.caojun.yitang.data.RideSettingsStore
import org.caojun.yitang.domain.AmapErrorKind
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.City
import org.caojun.yitang.domain.MixedRoutePlanner
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.PlanResult
import org.caojun.yitang.domain.Poi
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.R

sealed interface PlanUiState {
    data object Idle : PlanUiState
    data object Loading : PlanUiState
    data class Success(val result: PlanResult) : PlanUiState
    data class Error(val info: String, val message: String) : PlanUiState
}

/**
 * 规划页的状态与控制。
 *
 * 第一版**只支持上海**（citycode `021`）——起终点搜索都带上这个城市限制，
 * 避免搜到外地同名地点。后续可改成从定位拿到城市后动态设置。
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

    /**
     * 发起一次混合方案规划。会消耗 1 次公交 + 最多 [PlannerConfig.maxRideCalls] 次骑行配额。
     */
    fun plan(origin: Place, dest: Place) {
        planJob?.cancel()
        planState = PlanUiState.Loading
        val config = rideSettings.toPlannerConfig()
        planJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                MixedRoutePlanner(AmapRouteDataSource(api), config).plan(origin, dest)
            }
            planState = when (result) {
                is AmapResult.Ok -> PlanUiState.Success(result.value)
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

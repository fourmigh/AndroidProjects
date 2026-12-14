package org.caojun.yitang.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.caojun.yitang.data.AmapApi
import org.caojun.yitang.data.AmapRouteDataSource
import org.caojun.yitang.domain.AmapResult
import org.caojun.yitang.domain.MixedRoutePlanner
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.PlanResult
import org.caojun.yitang.domain.Poi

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
class PlanController(private val api: AmapApi) {

    var planState by mutableStateOf<PlanUiState>(PlanUiState.Idle)
        private set

    var candidates by mutableStateOf<List<Poi>>(emptyList())
        private set

    var searching by mutableStateOf(false)
        private set

    var searchError by mutableStateOf<String?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var planJob: Job? = null
    private var searchJob: Job? = null

    /**
     * 发起一次混合方案规划。会消耗 1 次公交 + 最多 [PlannerConfig.maxRideCalls] 次骑行配额。
     */
    fun plan(origin: Place, dest: Place) {
        planJob?.cancel()
        planState = PlanUiState.Loading
        planJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                MixedRoutePlanner(AmapRouteDataSource(api)).plan(origin, dest)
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
                api.searchPoi(trimmed, city = CITY_CODE)
            }
            searching = false
            when (result) {
                is AmapResult.Ok -> {
                    candidates = result.value
                    if (result.value.isEmpty()) searchError = "没有找到这个地点"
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

    fun resetPlan() {
        planJob?.cancel()
        planState = PlanUiState.Idle
    }

    fun dispose() {
        scope.cancel()
    }

    /** 把高德错误码翻译成能看懂的提示。 */
    private fun friendlyMessage(err: AmapResult.Err): String = when {
        err.isKeyProblem -> "高德 Key 无效或平台类型不匹配（${err.info}）"
        err.isQuota -> "今日配额已用尽，请明天再试（${err.info}）"
        err.isNetwork -> "网络请求失败，请检查网络（${err.info}）"
        err.isMalformed -> "接口返回异常，请稍后重试"
        else -> "规划失败：${err.info}"
    }

    companion object {
        /** 第一版固定上海 */
        const val CITY_CODE = "021"
        const val CITY_NAME = "上海"
    }
}

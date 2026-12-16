@file:OptIn(ExperimentalJsExport::class)

package org.caojun.yitang.api

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.promise
import org.caojun.yitang.data.PlanJson
import org.caojun.yitang.data.installHttpHandler
import kotlin.js.ExperimentalJsExport
import kotlin.js.Promise

/**
 * Kotlin/JS 导出给小程序（或浏览器）的算法门面。
 *
 * 定位：
 * - 只导出 JSON 字符串进出的函数，避免 Kotlin data class / 集合直接跨 JS 边界；
 * - 所有函数返回 Promise，内部走共享的 suspend 网络与规划逻辑；
 * - HTTP 由宿主注入：JS 启动时调用 `setHttpTransport(url => Promise<string>)`，
 *   小程序可传基于 `wx.request` 的适配器；
 * - `plan` 内部捕获异常并返回 `{ok:false,...}`，不让裸 Kotlin 异常穿透到 JS。
 */
@JsExport
fun setHttpTransport(handler: Any?) {
    installHttpHandler(handler)
}

@JsExport
fun defaultRideSettingsJson(): String = PlanJson.defaultRideSettingsJson()

@JsExport
fun transportModesJson(): String = PlanJson.transportModesJson()

@JsExport
fun plan(requestJson: String): Promise<String> =
    bridgeScope.promise { PlanJson.plan(requestJson) }

private val bridgeScope = CoroutineScope(Dispatchers.Default)

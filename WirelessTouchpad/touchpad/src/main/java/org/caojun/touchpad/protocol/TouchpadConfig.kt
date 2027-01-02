package org.caojun.touchpad.protocol

import org.caojun.touchpad.core.TouchpadAction
import org.json.JSONObject

/**
 * Mac 端通过 `touchpad/config` 协商下发的执行配置：
 * - `protocolVersion`：动作协议版本，不符时回退默认配置；
 * - `seekRangeSeconds`：整屏宽度对应的快进/快退秒数，供界面提示使用；
 * - `supportedActions`：Mac 支持的动作名，控制器会过滤掉不支持的动作。
 *
 * 老版本 Mac 未注册该路由、或返回非法 JSON 时统一回退 [DEFAULT]，
 * 保持对现有 `touchpad/control` 动作协议兼容。
 */
data class TouchpadConfig(
    val protocolVersion: Int = TouchpadCodec.VERSION.toInt(),
    val seekRangeSeconds: Float = DEFAULT_SEEK_RANGE_SECONDS,
    val supportedActions: Set<String> = ALL_ACTION_NAMES,
) {
    fun supports(action: TouchpadAction): Boolean = actionName(action) in supportedActions

    companion object {
        const val ROUTE = "touchpad/config"
        const val DEFAULT_SEEK_RANGE_SECONDS = 120f

        val ALL_ACTION_NAMES: Set<String> = setOf(
            "brightnessDelta",
            "volumeDelta",
            "seekBegin",
            "seekMove",
            "seekEnd",
            "playPause",
            "fullScreen",
            "minimizeWindow",
            "closeWindow",
            "mouseMove",
            "leftClick",
            "rightClick",
            "mouseScroll",
        )

        val DEFAULT = TouchpadConfig()

        fun parse(bytes: ByteArray): TouchpadConfig {
            return try {
                val json = JSONObject(String(bytes, Charsets.UTF_8))
                val version = json.optInt("protocolVersion", TouchpadCodec.VERSION.toInt())
                if (version != TouchpadCodec.VERSION.toInt()) return DEFAULT
                val rawRange = json.optDouble(
                    "seekRangeSeconds",
                    DEFAULT_SEEK_RANGE_SECONDS.toDouble(),
                )
                val seekRange = if (rawRange.isFinite() && rawRange > 0.0) {
                    rawRange.toFloat()
                } else {
                    DEFAULT_SEEK_RANGE_SECONDS
                }
                val actionsJson = json.optJSONArray("supportedActions")
                val actions = if (actionsJson == null) {
                    ALL_ACTION_NAMES
                } else {
                    buildSet {
                        for (index in 0 until actionsJson.length()) {
                            val name = actionsJson.optString(index).trim()
                            if (name.isNotEmpty()) add(name)
                        }
                    }.ifEmpty { ALL_ACTION_NAMES }
                }
                TouchpadConfig(
                    protocolVersion = version,
                    seekRangeSeconds = seekRange,
                    supportedActions = actions,
                )
            } catch (_: Throwable) {
                DEFAULT
            }
        }

        fun actionName(action: TouchpadAction): String = when (action) {
            is TouchpadAction.BrightnessDelta -> "brightnessDelta"
            is TouchpadAction.VolumeDelta -> "volumeDelta"
            TouchpadAction.SeekBegin -> "seekBegin"
            is TouchpadAction.SeekMove -> "seekMove"
            is TouchpadAction.SeekEnd -> "seekEnd"
            TouchpadAction.PlayPause -> "playPause"
            is TouchpadAction.FullScreen -> "fullScreen"
            TouchpadAction.MinimizeWindow -> "minimizeWindow"
            TouchpadAction.CloseWindow -> "closeWindow"
            is TouchpadAction.MouseMove -> "mouseMove"
            TouchpadAction.LeftClick -> "leftClick"
            TouchpadAction.RightClick -> "rightClick"
            is TouchpadAction.MouseScroll -> "mouseScroll"
        }
    }
}

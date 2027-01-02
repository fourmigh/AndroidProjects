package org.caojun.touchpad

import org.caojun.touchpad.core.TouchPoint
import org.caojun.touchpad.core.TouchpadAction
import org.caojun.touchpad.core.TouchpadGestureEngine
import org.caojun.touchpad.core.TouchpadMode
import org.caojun.touchpad.core.TouchpadMouseGestureEngine
import org.caojun.touchpad.protocol.TouchpadConfig
import org.caojun.touchpad.transport.TouchpadTarget
import org.caojun.touchpad.transport.TouchpadTransport

enum class TouchpadConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    FAILED,
}

data class TouchpadUiState(
    val connection: TouchpadConnectionState = TouchpadConnectionState.DISCONNECTED,
    val targetName: String? = null,
    val message: String? = null,
    val mode: TouchpadMode = TouchpadMode.PLAYER,
    val config: TouchpadConfig = TouchpadConfig.DEFAULT,
)

/**
 * 触摸板控制器：在播放器手势和鼠标模式之间切换，
 * 把手势引擎产生的动作经过节流后交给传输层，并维护连接状态。
 *
 * 连续动作（亮度、音量、快进比例、鼠标移动、滚动）按 [throttleIntervalMs] 节流合并：
 * 间隔内的亮度/音量/鼠标位移增量会累加、进度只保留最新值，下一帧或抬手时补发，
 * 避免把每个触摸采样都发成网络包。离散动作（双击、点击、全屏、关闭、最小化、开始/结束进度）立即发送。
 */
class TouchpadController(
    private val transport: TouchpadTransport,
    private val engine: TouchpadGestureEngine = TouchpadGestureEngine(),
    private val mouseEngine: TouchpadMouseGestureEngine = TouchpadMouseGestureEngine(),
    private val throttleIntervalMs: Long = 33L,
) : TouchpadTransport.Listener {
    var mode: TouchpadMode = TouchpadMode.PLAYER
        private set

    var uiState: TouchpadUiState = TouchpadUiState(mode = mode)
        private set

    /** 当前连接协商到的 Mac 配置，界面按它计算快进提示和过滤动作。 */
    var config: TouchpadConfig = TouchpadConfig.DEFAULT
        private set

    var onUiStateChanged: ((TouchpadUiState) -> Unit)? = null

    /** 每个真正发出的动作回调（连续动作是合并后的值），界面用来显示手势提示。 */
    var onAction: ((TouchpadAction) -> Unit)? = null

    private var pendingBrightness = 0f
    private var pendingVolume = 0f
    private var pendingSeekRatio: Float? = null
    private var pendingMouseMoveX = 0f
    private var pendingMouseMoveY = 0f
    private var pendingMouseScrollX = 0f
    private var pendingMouseScrollY = 0f
    private var lastContinuousSendMs: Long? = null

    val isConnected: Boolean
        get() = uiState.connection == TouchpadConnectionState.CONNECTED

    fun connect(target: TouchpadTarget) {
        clearPending()
        config = TouchpadConfig.DEFAULT
        updateState(
            TouchpadUiState(
                connection = TouchpadConnectionState.CONNECTING,
                targetName = target.deviceName,
                message = null,
                mode = mode,
                config = config,
            ),
        )
        transport.connect(target, this)
    }

    fun disconnect() {
        transport.disconnect()
        clearPending()
        updateState(
            uiState.copy(
                connection = TouchpadConnectionState.DISCONNECTED,
                message = null,
            ),
        )
    }

    /**
     * 切换手势/鼠标模式。进行中的快进/快退会取消，未发出的连续动作先补发；
     * 两个手势引擎都会重置，切换后必须重新落指才会产生新动作。
     */
    fun setMode(newMode: TouchpadMode, timeMs: Long) {
        if (newMode == mode) return
        val cancelActions = when (mode) {
            TouchpadMode.PLAYER -> engine.cancel()
            TouchpadMode.MOUSE -> {
                mouseEngine.cancel()
                emptyList()
            }
        }
        process(cancelActions, timeMs, forceFlush = true)
        engine.cancel()
        mouseEngine.cancel()
        pendingBrightness = 0f
        pendingVolume = 0f
        pendingSeekRatio = null
        pendingMouseMoveX = 0f
        pendingMouseMoveY = 0f
        pendingMouseScrollX = 0f
        pendingMouseScrollY = 0f
        lastContinuousSendMs = null
        mode = newMode
        updateState(uiState.copy(mode = newMode))
    }

    fun toggleMode(timeMs: Long) {
        setMode(
            if (mode == TouchpadMode.PLAYER) TouchpadMode.MOUSE else TouchpadMode.PLAYER,
            timeMs,
        )
    }

    fun onTouchDown(points: List<TouchPoint>, timeMs: Long) {
        val actions = when (mode) {
            TouchpadMode.PLAYER -> engine.onTouchDown(points, timeMs)
            TouchpadMode.MOUSE -> mouseEngine.onTouchDown(points, timeMs)
        }
        process(actions, timeMs, forceFlush = false)
    }

    fun onTouchMove(points: List<TouchPoint>, timeMs: Long) {
        val actions = when (mode) {
            TouchpadMode.PLAYER -> engine.onTouchMove(points, timeMs)
            TouchpadMode.MOUSE -> mouseEngine.onTouchMove(points, timeMs)
        }
        process(actions, timeMs, forceFlush = false)
    }

    fun onTouchUp(points: List<TouchPoint>, timeMs: Long) {
        val actions = when (mode) {
            TouchpadMode.PLAYER -> engine.onTouchUp(points, timeMs)
            TouchpadMode.MOUSE -> mouseEngine.onTouchUp(points, timeMs)
        }
        process(actions, timeMs, forceFlush = true)
    }

    /** 触摸被系统取消时调用，进行中的快进/快退会取消而不是提交。 */
    fun cancelGesture(timeMs: Long) {
        val actions = when (mode) {
            TouchpadMode.PLAYER -> engine.cancel()
            TouchpadMode.MOUSE -> {
                mouseEngine.cancel()
                emptyList()
            }
        }
        otherEngineCancel()
        process(actions, timeMs, forceFlush = true)
    }

    override fun onConnected() {
        config = transport.config()
        updateState(
            uiState.copy(
                connection = TouchpadConnectionState.CONNECTED,
                message = null,
                config = config,
            ),
        )
    }

    override fun onDisconnected(reason: String?) {
        clearPending()
        updateState(
            uiState.copy(
                connection = TouchpadConnectionState.DISCONNECTED,
                message = reason,
            ),
        )
    }

    override fun onError(message: String) {
        clearPending()
        updateState(
            uiState.copy(
                connection = TouchpadConnectionState.FAILED,
                message = message,
            ),
        )
    }

    private fun otherEngineCancel() {
        when (mode) {
            TouchpadMode.PLAYER -> mouseEngine.cancel()
            TouchpadMode.MOUSE -> engine.cancel()
        }
    }

    private fun process(
        actions: List<TouchpadAction>,
        timeMs: Long,
        forceFlush: Boolean,
    ) {
        for (action in actions) {
            when (action) {
                is TouchpadAction.BrightnessDelta -> {
                    if (isConnected) {
                        pendingBrightness += action.delta
                        flushContinuousIfDue(timeMs)
                    }
                }
                is TouchpadAction.VolumeDelta -> {
                    if (isConnected) {
                        pendingVolume += action.delta
                        flushContinuousIfDue(timeMs)
                    }
                }
                is TouchpadAction.SeekMove -> {
                    if (isConnected) {
                        pendingSeekRatio = action.ratio
                        flushContinuousIfDue(timeMs)
                    }
                }
                is TouchpadAction.MouseMove -> {
                    if (isConnected) {
                        pendingMouseMoveX += action.dx
                        pendingMouseMoveY += action.dy
                        flushContinuousIfDue(timeMs)
                    }
                }
                is TouchpadAction.MouseScroll -> {
                    if (isConnected) {
                        pendingMouseScrollX += action.deltaX
                        pendingMouseScrollY += action.deltaY
                        flushContinuousIfDue(timeMs)
                    }
                }
                is TouchpadAction.SeekEnd -> {
                    if (isConnected) {
                        if (!action.commit) pendingSeekRatio = null
                        flushContinuous(timeMs)
                        dispatch(action)
                    }
                }
                else -> {
                    if (isConnected) {
                        flushContinuous(timeMs)
                        dispatch(action)
                    }
                }
            }
        }
        if (forceFlush && isConnected) {
            flushContinuous(timeMs)
        }
    }

    private fun flushContinuousIfDue(timeMs: Long) {
        val last = lastContinuousSendMs
        if (last == null || timeMs < last || timeMs - last >= throttleIntervalMs) {
            flushContinuous(timeMs)
        }
    }

    private fun flushContinuous(timeMs: Long) {
        if (!isConnected) {
            clearPending()
            return
        }
        var sent = false
        if (pendingBrightness != 0f) {
            val delta = pendingBrightness
            pendingBrightness = 0f
            dispatch(TouchpadAction.BrightnessDelta(delta))
            sent = true
        }
        if (pendingVolume != 0f) {
            val delta = pendingVolume
            pendingVolume = 0f
            dispatch(TouchpadAction.VolumeDelta(delta))
            sent = true
        }
        val seekRatio = pendingSeekRatio
        if (seekRatio != null) {
            pendingSeekRatio = null
            dispatch(TouchpadAction.SeekMove(seekRatio))
            sent = true
        }
        if (pendingMouseMoveX != 0f || pendingMouseMoveY != 0f) {
            val dx = pendingMouseMoveX
            val dy = pendingMouseMoveY
            pendingMouseMoveX = 0f
            pendingMouseMoveY = 0f
            dispatch(TouchpadAction.MouseMove(dx, dy))
            sent = true
        }
        if (pendingMouseScrollX != 0f || pendingMouseScrollY != 0f) {
            val dx = pendingMouseScrollX
            val dy = pendingMouseScrollY
            pendingMouseScrollX = 0f
            pendingMouseScrollY = 0f
            dispatch(TouchpadAction.MouseScroll(dx, dy))
            sent = true
        }
        if (sent) {
            lastContinuousSendMs = timeMs
        }
    }

    private fun dispatch(action: TouchpadAction) {
        if (!isConnected) return
        if (!config.supports(action)) return
        transport.send(action)
        onAction?.invoke(action)
    }

    private fun clearPending() {
        pendingBrightness = 0f
        pendingVolume = 0f
        pendingSeekRatio = null
        pendingMouseMoveX = 0f
        pendingMouseMoveY = 0f
        pendingMouseScrollX = 0f
        pendingMouseScrollY = 0f
        lastContinuousSendMs = null
    }

    private fun updateState(state: TouchpadUiState) {
        uiState = state
        onUiStateChanged?.invoke(state)
    }
}

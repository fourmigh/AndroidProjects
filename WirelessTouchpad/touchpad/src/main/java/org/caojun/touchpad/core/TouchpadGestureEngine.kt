package org.caojun.touchpad.core

import kotlin.math.abs
import kotlin.math.hypot

/**
 * 手机无线触摸板的手势状态机，不依赖 Android，可直接在 JVM 单元测试中驱动。
 *
 * 手势映射（手机端比 Mac 触控板少一指）：
 * - 单指上下滑：起点在左半区调亮度，右半区调音量
 * - 单指左右滑：快进/快退（整屏宽度对应 120 秒）
 * - 单指双击：暂停/播放
 * - 双指张开/捏合：进入/退出全屏
 * - 双指上滑：关闭播放器；双指下滑：最小化窗口
 *
 * 规则：
 * - 单指移动超过 [axisLockThreshold] 后锁定主方向，中途不切换动作。
 * - 双指捏合与上下滑同时跟踪，哪项先达到阈值就触发哪项，一次手势只触发一次。
 * - 多指手势开始后，必须等所有手指抬起才允许下一次单指手势。
 * - 全屏/关闭/最小化有 0.6 秒防抖（全屏与窗口滑动分别计时）。
 *
 * 坐标均为归一化坐标：x 向右 0..1，y 向下 0..1。
 */
class TouchpadGestureEngine(
    private val axisLockThreshold: Float = 0.015f,
    private val tapSlop: Float = 0.025f,
    private val tapMaxDurationMs: Long = 300L,
    private val doubleTapIntervalMs: Long = 320L,
    private val doubleTapDistance: Float = 0.08f,
    private val verticalDeltaScale: Float = 1f,
    private val pinchThreshold: Float = 0.20f,
    private val twoFingerSwipeThreshold: Float = 0.18f,
    private val windowActionDebounceMs: Long = 600L,
) {
    private enum class State {
        IDLE,
        SINGLE,
        TWO,
        LOCKED,
    }

    private enum class SingleMode {
        NONE,
        BRIGHTNESS,
        VOLUME,
        SEEK,
    }

    private var state = State.IDLE

    // 单指
    private var singleStart = TouchPoint(0, 0f, 0f)
    private var singleDownTimeMs = 0L
    private var singleMode = SingleMode.NONE
    private var singleMoved = false
    private var singleLastY = 0f

    // 单指双击
    private var lastTapTimeMs: Long? = null
    private var lastTapX = 0f
    private var lastTapY = 0f

    // 双指
    private var twoStartCentroidY = 0f
    private var twoStartSpan = 0f
    private var twoTriggered = false

    // 窗口动作防抖
    private var lastFullScreenTriggerMs: Long? = null
    private var lastSwipeTriggerMs: Long? = null

    /**
     * 按下事件。[points] 是当前所有仍按下的手指；从一指变成两指时传两指。
     */
    fun onTouchDown(points: List<TouchPoint>, timeMs: Long): List<TouchpadAction> {
        val actions = mutableListOf<TouchpadAction>()
        when {
            points.isEmpty() -> Unit
            points.size == 1 -> {
                if (state == State.IDLE) {
                    beginSingle(points[0], timeMs)
                }
            }
            points.size == 2 -> {
                when (state) {
                    State.IDLE -> {
                        beginTwo(points)
                        state = State.TWO
                        lastTapTimeMs = null
                    }
                    State.SINGLE -> {
                        if (singleMode == SingleMode.SEEK) {
                            actions += TouchpadAction.SeekEnd(commit = false)
                        }
                        resetSingle()
                        beginTwo(points)
                        state = State.TWO
                        lastTapTimeMs = null
                    }
                    State.TWO, State.LOCKED -> {
                        // 多指过程中又变化，忽略并等待全部抬起
                        resetTwo()
                        state = State.LOCKED
                    }
                }
            }
            else -> {
                if (state == State.SINGLE && singleMode == SingleMode.SEEK) {
                    actions += TouchpadAction.SeekEnd(commit = false)
                }
                resetSingle()
                resetTwo()
                state = State.LOCKED
                lastTapTimeMs = null
            }
        }
        return actions
    }

    /** 移动事件。[points] 是当前所有仍按下的手指。 */
    fun onTouchMove(points: List<TouchPoint>, timeMs: Long): List<TouchpadAction> {
        val actions = mutableListOf<TouchpadAction>()
        when (state) {
            State.SINGLE -> {
                if (points.size == 1) {
                    handleSingleMove(points[0], actions)
                } else if (!points.isEmpty()) {
                    resetSingle()
                    state = State.LOCKED
                }
            }
            State.TWO -> {
                if (points.size == 2) {
                    handleTwoMove(points, timeMs, actions)
                } else if (!points.isEmpty()) {
                    resetTwo()
                    state = State.LOCKED
                }
            }
            State.IDLE, State.LOCKED -> Unit
        }
        return actions
    }

    /**
     * 抬起事件。[points] 是抬起后仍按下的手指；全部抬起时为空。
     */
    fun onTouchUp(points: List<TouchPoint>, timeMs: Long): List<TouchpadAction> {
        val actions = mutableListOf<TouchpadAction>()
        when (state) {
            State.SINGLE -> {
                if (points.isEmpty()) {
                    when (singleMode) {
                        SingleMode.SEEK -> actions += TouchpadAction.SeekEnd(commit = true)
                        SingleMode.NONE -> {
                            if (!singleMoved) {
                                registerTap(timeMs, actions)
                            } else {
                                lastTapTimeMs = null
                            }
                        }
                        SingleMode.BRIGHTNESS, SingleMode.VOLUME -> lastTapTimeMs = null
                    }
                    resetSingle()
                    state = State.IDLE
                } else {
                    if (singleMode == SingleMode.SEEK) {
                        actions += TouchpadAction.SeekEnd(commit = false)
                    }
                    resetSingle()
                    state = State.LOCKED
                }
            }
            State.TWO, State.LOCKED -> {
                resetTwo()
                state = if (points.isEmpty()) State.IDLE else State.LOCKED
            }
            State.IDLE -> Unit
        }
        return actions
    }

    /** 触摸被取消（来电、切换应用等）：结束当前手势，进行中的快进/快退不提交。 */
    fun cancel(): List<TouchpadAction> {
        val actions = mutableListOf<TouchpadAction>()
        if (state == State.SINGLE && singleMode == SingleMode.SEEK) {
            actions += TouchpadAction.SeekEnd(commit = false)
        }
        resetSingle()
        resetTwo()
        state = State.IDLE
        lastTapTimeMs = null
        return actions
    }

    private fun beginSingle(point: TouchPoint, timeMs: Long) {
        state = State.SINGLE
        singleStart = point
        singleDownTimeMs = timeMs
        singleMode = SingleMode.NONE
        singleMoved = false
        singleLastY = point.y
    }

    private fun beginTwo(points: List<TouchPoint>) {
        val first = points[0]
        val second = points[1]
        twoStartCentroidY = (first.y + second.y) / 2f
        twoStartSpan = hypot(
            (first.x - second.x).toDouble(),
            (first.y - second.y).toDouble(),
        ).toFloat()
        twoTriggered = false
    }

    private fun handleSingleMove(point: TouchPoint, actions: MutableList<TouchpadAction>) {
        val dx = point.x - singleStart.x
        val dy = point.y - singleStart.y
        if (abs(dx) > tapSlop || abs(dy) > tapSlop) {
            singleMoved = true
        }
        if (singleMode == SingleMode.NONE) {
            if (hypot(dx.toDouble(), dy.toDouble()) < axisLockThreshold) return
            singleMoved = true
            if (abs(dx) > abs(dy)) {
                singleMode = SingleMode.SEEK
                actions += TouchpadAction.SeekBegin
                actions += TouchpadAction.SeekMove(dx.coerceIn(-1f, 1f))
                return
            }
            singleMode = if (singleStart.x < 0.5f) SingleMode.BRIGHTNESS else SingleMode.VOLUME
            singleLastY = singleStart.y
        }

        when (singleMode) {
            SingleMode.BRIGHTNESS -> {
                val delta = (singleLastY - point.y) * verticalDeltaScale
                if (abs(delta) > 1e-6f) {
                    actions += TouchpadAction.BrightnessDelta(delta)
                    singleLastY = point.y
                }
            }
            SingleMode.VOLUME -> {
                val delta = (singleLastY - point.y) * verticalDeltaScale
                if (abs(delta) > 1e-6f) {
                    actions += TouchpadAction.VolumeDelta(delta)
                    singleLastY = point.y
                }
            }
            SingleMode.SEEK -> {
                actions += TouchpadAction.SeekMove((point.x - singleStart.x).coerceIn(-1f, 1f))
            }
            SingleMode.NONE -> Unit
        }
    }

    private fun handleTwoMove(
        points: List<TouchPoint>,
        timeMs: Long,
        actions: MutableList<TouchpadAction>,
    ) {
        if (twoTriggered) return
        val first = points[0]
        val second = points[1]
        val centroidY = (first.y + second.y) / 2f
        val span = hypot(
            (first.x - second.x).toDouble(),
            (first.y - second.y).toDouble(),
        ).toFloat()
        val spanRatio = if (twoStartSpan > 1e-4f) {
            (span - twoStartSpan) / twoStartSpan
        } else {
            0f
        }
        val swipeDy = centroidY - twoStartCentroidY
        val pinchProgress = abs(spanRatio) / pinchThreshold
        val swipeProgress = abs(swipeDy) / twoFingerSwipeThreshold
        if (pinchProgress < 1f && swipeProgress < 1f) return

        twoTriggered = true
        val pinchWins = pinchProgress >= 1f &&
            (swipeProgress < 1f || pinchProgress >= swipeProgress)
        if (pinchWins) {
            val enter = spanRatio > 0f
            if (canTrigger(lastFullScreenTriggerMs, timeMs)) {
                lastFullScreenTriggerMs = timeMs
                actions += TouchpadAction.FullScreen(enter)
            }
        } else {
            val close = swipeDy < 0f
            if (canTrigger(lastSwipeTriggerMs, timeMs)) {
                lastSwipeTriggerMs = timeMs
                actions += if (close) {
                    TouchpadAction.CloseWindow
                } else {
                    TouchpadAction.MinimizeWindow
                }
            }
        }
    }

    private fun registerTap(timeMs: Long, actions: MutableList<TouchpadAction>) {
        if (timeMs - singleDownTimeMs > tapMaxDurationMs) {
            lastTapTimeMs = null
            return
        }
        val previousTime = lastTapTimeMs
        if (previousTime != null &&
            timeMs - previousTime <= doubleTapIntervalMs &&
            hypot(
                (singleStart.x - lastTapX).toDouble(),
                (singleStart.y - lastTapY).toDouble(),
            ) <= doubleTapDistance
        ) {
            actions += TouchpadAction.PlayPause
            lastTapTimeMs = null
        } else {
            lastTapTimeMs = timeMs
            lastTapX = singleStart.x
            lastTapY = singleStart.y
        }
    }

    private fun canTrigger(last: Long?, now: Long): Boolean =
        last == null || now < last || now - last >= windowActionDebounceMs

    private fun resetSingle() {
        singleMode = SingleMode.NONE
        singleMoved = false
        singleLastY = 0f
    }

    private fun resetTwo() {
        twoTriggered = false
        twoStartSpan = 0f
        twoStartCentroidY = 0f
    }

    companion object {
        const val DEFAULT_SEEK_RANGE_SECONDS = 120f
    }
}

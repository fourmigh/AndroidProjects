package org.caojun.touchpad.core

import kotlin.math.abs
import kotlin.math.hypot

/**
 * 鼠标模式手势状态机，不依赖 Android。
 *
 * 手势映射：
 * - 单指移动：相对移动鼠标光标
 * - 单指轻触：左键单击
 * - 双指轻触：右键单击
 * - 双指滑动：滚轮滚动
 *
 * 坐标均为归一化坐标：x 向右 0..1，y 向下 0..1。
 * 单指/双指手指数量变化与播放器手势引擎保持同样的锁定规则：
 * 双指开始后必须等全部手指抬起，才允许下一次单指操作。
 */
class TouchpadMouseGestureEngine(
    private val moveSlop: Float = 0.006f,
    private val tapMaxDurationMs: Long = 300L,
    private val scrollSlop: Float = 0.012f,
) {
    private enum class State {
        IDLE,
        SINGLE,
        TWO,
        LOCKED,
    }

    private var state = State.IDLE

    // 单指
    private var singleStart = TouchPoint(0, 0f, 0f)
    private var singleDownTimeMs = 0L
    private var singleMoved = false
    private var singleLastX = 0f
    private var singleLastY = 0f

    // 双指
    private var twoStartCentroidX = 0f
    private var twoStartCentroidY = 0f
    private var twoDownTimeMs = 0L
    private var twoLastCentroidX = 0f
    private var twoLastCentroidY = 0f
    private var twoScrolling = false
    private var twoSuppressClick = false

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
                        beginTwo(points, timeMs, suppressClick = false)
                        state = State.TWO
                    }
                    State.SINGLE -> {
                        // 单指已经在移动时落下第二指，视为打断而不是双击右键
                        beginTwo(points, timeMs, suppressClick = singleMoved)
                        state = State.TWO
                    }
                    State.TWO, State.LOCKED -> {
                        resetTwo()
                        state = State.LOCKED
                    }
                }
            }
            else -> {
                resetSingle()
                resetTwo()
                state = State.LOCKED
            }
        }
        return actions
    }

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
                    handleTwoMove(points, actions)
                } else if (!points.isEmpty()) {
                    resetTwo()
                    state = State.LOCKED
                }
            }
            State.IDLE, State.LOCKED -> Unit
        }
        return actions
    }

    fun onTouchUp(points: List<TouchPoint>, timeMs: Long): List<TouchpadAction> {
        val actions = mutableListOf<TouchpadAction>()
        when (state) {
            State.SINGLE -> {
                if (points.isEmpty()) {
                    if (!singleMoved && timeMs - singleDownTimeMs <= tapMaxDurationMs) {
                        actions += TouchpadAction.LeftClick
                    }
                    resetSingle()
                    state = State.IDLE
                } else {
                    resetSingle()
                    state = State.LOCKED
                }
            }
            State.TWO -> {
                if (points.isEmpty()) {
                    if (!twoSuppressClick &&
                        !twoScrolling &&
                        timeMs - twoDownTimeMs <= tapMaxDurationMs
                    ) {
                        actions += TouchpadAction.RightClick
                    }
                    resetTwo()
                    state = State.IDLE
                } else {
                    resetTwo()
                    state = State.LOCKED
                }
            }
            State.LOCKED -> {
                resetSingle()
                resetTwo()
                state = if (points.isEmpty()) State.IDLE else State.LOCKED
            }
            State.IDLE -> Unit
        }
        return actions
    }

    fun cancel() {
        resetSingle()
        resetTwo()
        state = State.IDLE
    }

    private fun beginSingle(point: TouchPoint, timeMs: Long) {
        state = State.SINGLE
        singleStart = point
        singleDownTimeMs = timeMs
        singleMoved = false
        singleLastX = point.x
        singleLastY = point.y
    }

    private fun beginTwo(
        points: List<TouchPoint>,
        timeMs: Long,
        suppressClick: Boolean,
    ) {
        val first = points[0]
        val second = points[1]
        twoStartCentroidX = (first.x + second.x) / 2f
        twoStartCentroidY = (first.y + second.y) / 2f
        twoLastCentroidX = twoStartCentroidX
        twoLastCentroidY = twoStartCentroidY
        twoDownTimeMs = timeMs
        twoScrolling = false
        twoSuppressClick = suppressClick
    }

    private fun handleSingleMove(point: TouchPoint, actions: MutableList<TouchpadAction>) {
        if (!singleMoved) {
            val dx = point.x - singleStart.x
            val dy = point.y - singleStart.y
            if (hypot(dx.toDouble(), dy.toDouble()) < moveSlop) return
            singleMoved = true
            singleLastX = singleStart.x
            singleLastY = singleStart.y
        }
        val dx = point.x - singleLastX
        val dy = point.y - singleLastY
        if (abs(dx) > 1e-6f || abs(dy) > 1e-6f) {
            actions += TouchpadAction.MouseMove(dx, dy)
            singleLastX = point.x
            singleLastY = point.y
        }
    }

    private fun handleTwoMove(points: List<TouchPoint>, actions: MutableList<TouchpadAction>) {
        val first = points[0]
        val second = points[1]
        val centroidX = (first.x + second.x) / 2f
        val centroidY = (first.y + second.y) / 2f
        if (!twoScrolling) {
            val dx = centroidX - twoStartCentroidX
            val dy = centroidY - twoStartCentroidY
            if (hypot(dx.toDouble(), dy.toDouble()) < scrollSlop) return
            twoScrolling = true
            twoLastCentroidX = twoStartCentroidX
            twoLastCentroidY = twoStartCentroidY
        }
        val dx = centroidX - twoLastCentroidX
        val dy = centroidY - twoLastCentroidY
        if (abs(dx) > 1e-6f || abs(dy) > 1e-6f) {
            actions += TouchpadAction.MouseScroll(dx, dy)
            twoLastCentroidX = centroidX
            twoLastCentroidY = centroidY
        }
    }

    private fun resetSingle() {
        singleMoved = false
    }

    private fun resetTwo() {
        twoScrolling = false
        twoSuppressClick = false
    }
}

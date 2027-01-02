package org.caojun.touchpad.core

/** 归一化触摸点：x 向右 0..1，y 向下 0..1，相对整个触摸区域。 */
data class TouchPoint(
    val id: Int,
    val x: Float,
    val y: Float,
)

/** 触摸板工作模式：播放器手势（默认）或遥控鼠标。 */
enum class TouchpadMode {
    PLAYER,
    MOUSE,
}

/**
 * 触摸板手势产生的动作，由传输层序列化后发给 Mac 端。
 * 连续动作（亮度、音量、快进比例）在控制器里会做节流合并。
 */
sealed interface TouchpadAction {
    /** 亮度增量，正值变亮；整屏高度对应 1.0。 */
    data class BrightnessDelta(val delta: Float) : TouchpadAction

    /** 音量增量，正值变大；整屏高度对应 1.0。 */
    data class VolumeDelta(val delta: Float) : TouchpadAction

    /** 开始一次进度预览。 */
    data object SeekBegin : TouchpadAction

    /**
     * 更新进度预览：累计横向位移比例，范围 -1..1。
     * 整屏宽度对应 [TouchpadGestureEngine.DEFAULT_SEEK_RANGE_SECONDS] 秒。
     */
    data class SeekMove(val ratio: Float) : TouchpadAction

    /** 结束进度预览；commit=false 表示取消并回到原进度。 */
    data class SeekEnd(val commit: Boolean) : TouchpadAction

    data object PlayPause : TouchpadAction

    data class FullScreen(val enter: Boolean) : TouchpadAction

    data object MinimizeWindow : TouchpadAction

    data object CloseWindow : TouchpadAction

    /** 鼠标模式：光标相对移动，dx 向右为正，dy 向下为正，单位是触摸区域归一化尺寸。 */
    data class MouseMove(val dx: Float, val dy: Float) : TouchpadAction

    /** 鼠标模式：左键单击。 */
    data object LeftClick : TouchpadAction

    /** 鼠标模式：右键单击。 */
    data object RightClick : TouchpadAction

    /** 鼠标模式：滚轮/滚动增量，dx 向右为正，dy 向下为正，单位是触摸区域归一化尺寸。 */
    data class MouseScroll(val deltaX: Float, val deltaY: Float) : TouchpadAction
}

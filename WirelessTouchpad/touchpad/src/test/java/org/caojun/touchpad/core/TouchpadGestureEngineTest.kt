package org.caojun.touchpad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchpadGestureEngineTest {
    private val engine = TouchpadGestureEngine()

    private fun p(id: Int, x: Float, y: Float) = TouchPoint(id, x, y)

    private fun down(x: Float, y: Float, timeMs: Long): List<TouchpadAction> =
        engine.onTouchDown(listOf(p(1, x, y)), timeMs)

    private fun move(x: Float, y: Float, timeMs: Long): List<TouchpadAction> =
        engine.onTouchMove(listOf(p(1, x, y)), timeMs)

    private fun up(timeMs: Long): List<TouchpadAction> =
        engine.onTouchUp(emptyList(), timeMs)

    private fun twoDown(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        timeMs: Long,
    ): List<TouchpadAction> =
        engine.onTouchDown(listOf(p(1, x1, y1), p(2, x2, y2)), timeMs)

    private fun twoMove(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        timeMs: Long,
    ): List<TouchpadAction> =
        engine.onTouchMove(listOf(p(1, x1, y1), p(2, x2, y2)), timeMs)

    @Test
    fun singleFingerLeftVerticalAdjustsBrightness() {
        assertTrue(down(0.25f, 0.5f, 0).isEmpty())
        assertEquals(
            listOf(TouchpadAction.BrightnessDelta(0.5f - 0.45f)),
            move(0.25f, 0.45f, 10),
        )
        assertEquals(
            listOf(TouchpadAction.BrightnessDelta(0.45f - 0.35f)),
            move(0.25f, 0.35f, 20),
        )
        assertTrue(up(30).isEmpty())
    }

    @Test
    fun singleFingerRightVerticalAdjustsVolume() {
        assertTrue(down(0.75f, 0.5f, 0).isEmpty())
        assertEquals(
            listOf(TouchpadAction.VolumeDelta(0.5f - 0.6f)),
            move(0.75f, 0.6f, 10),
        )
        assertEquals(
            listOf(TouchpadAction.VolumeDelta(0.6f - 0.7f)),
            move(0.75f, 0.7f, 20),
        )
        assertTrue(up(30).isEmpty())
    }

    @Test
    fun singleFingerZoneIsDecidedByStartPosition() {
        // 起点在左半区，即使滑到右半区也继续调亮度
        down(0.3f, 0.5f, 0)
        move(0.3f, 0.4f, 10)
        val actions = move(0.8f, 0.3f, 20)
        assertEquals(
            listOf(TouchpadAction.BrightnessDelta(0.4f - 0.3f)),
            actions,
        )
        up(30)
    }

    @Test
    fun singleFingerHorizontalSeeksAndCommitsOnLift() {
        assertTrue(down(0.4f, 0.5f, 0).isEmpty())
        assertEquals(
            listOf(
                TouchpadAction.SeekBegin,
                TouchpadAction.SeekMove(0.5f - 0.4f),
            ),
            move(0.5f, 0.5f, 10),
        )
        assertEquals(
            listOf(TouchpadAction.SeekMove(0.7f - 0.4f)),
            move(0.7f, 0.52f, 20),
        )
        assertEquals(listOf(TouchpadAction.SeekEnd(commit = true)), up(30))
    }

    @Test
    fun singleFingerHorizontalSeekBackward() {
        down(0.6f, 0.5f, 0)
        assertEquals(
            listOf(
                TouchpadAction.SeekBegin,
                TouchpadAction.SeekMove(0.4f - 0.6f),
            ),
            move(0.4f, 0.5f, 10),
        )
        assertEquals(listOf(TouchpadAction.SeekEnd(commit = true)), up(20))
    }

    @Test
    fun singleFingerDoubleTapTriggersPlayPause() {
        down(0.4f, 0.4f, 0)
        assertTrue(up(50).isEmpty())
        down(0.42f, 0.42f, 150)
        assertEquals(listOf(TouchpadAction.PlayPause), up(190))
        // 双击后清空计时，第三下不会再次触发
        down(0.4f, 0.4f, 250)
        assertTrue(up(280).isEmpty())
    }

    @Test
    fun slowTapDoesNotTriggerPlayPause() {
        down(0.4f, 0.4f, 0)
        assertTrue(up(350).isEmpty())
        down(0.4f, 0.4f, 400)
        assertTrue(up(430).isEmpty())
    }

    @Test
    fun dragBreaksDoubleTapSequence() {
        down(0.4f, 0.4f, 0)
        up(40)
        down(0.4f, 0.4f, 100)
        move(0.4f, 0.38f, 110)
        up(120)
        down(0.4f, 0.4f, 160)
        assertTrue(up(190).isEmpty())
    }

    @Test
    fun twoFingerSpreadEntersFullScreen() {
        assertTrue(twoDown(0.4f, 0.5f, 0.6f, 0.5f, 0).isEmpty())
        assertEquals(
            listOf(TouchpadAction.FullScreen(enter = true)),
            twoMove(0.35f, 0.5f, 0.65f, 0.5f, 10),
        )
        // 同一次手势只触发一次
        assertTrue(twoMove(0.3f, 0.5f, 0.7f, 0.5f, 20).isEmpty())
        assertTrue(up(30).isEmpty())
    }

    @Test
    fun twoFingerPinchExitsFullScreen() {
        assertTrue(twoDown(0.35f, 0.5f, 0.65f, 0.5f, 0).isEmpty())
        assertEquals(
            listOf(TouchpadAction.FullScreen(enter = false)),
            twoMove(0.42f, 0.5f, 0.58f, 0.5f, 10),
        )
        assertTrue(up(20).isEmpty())
    }

    @Test
    fun twoFingerSwipeUpClosesPlayer() {
        assertTrue(twoDown(0.4f, 0.5f, 0.6f, 0.5f, 0).isEmpty())
        assertEquals(
            listOf(TouchpadAction.CloseWindow),
            twoMove(0.4f, 0.3f, 0.6f, 0.3f, 10),
        )
        assertTrue(twoMove(0.4f, 0.2f, 0.6f, 0.2f, 20).isEmpty())
        assertTrue(up(30).isEmpty())
    }

    @Test
    fun twoFingerSwipeDownMinimizesWindow() {
        assertTrue(twoDown(0.4f, 0.5f, 0.6f, 0.5f, 0).isEmpty())
        assertEquals(
            listOf(TouchpadAction.MinimizeWindow),
            twoMove(0.4f, 0.7f, 0.6f, 0.7f, 10),
        )
        assertTrue(up(20).isEmpty())
    }

    @Test
    fun swipeWinsWhenItsThresholdIsReachedFirst() {
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 0)
        assertEquals(
            listOf(TouchpadAction.CloseWindow),
            twoMove(0.4f, 0.31f, 0.6f, 0.31f, 10),
        )
        // 已经触发滑动，后续再张开不再触发全屏
        assertTrue(twoMove(0.1f, 0.31f, 0.9f, 0.31f, 20).isEmpty())
        up(30)
    }

    @Test
    fun pinchWinsWhenBothThresholdsCrossInSameEvent() {
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 0)
        assertEquals(
            listOf(TouchpadAction.FullScreen(enter = true)),
            twoMove(0.35f, 0.4f, 0.65f, 0.4f, 10),
        )
        up(20)
    }

    @Test
    fun swipeWinsWhenItsProgressIsLargerInSameEvent() {
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 0)
        // 张开进度 0.4/0.20 = 2.0，上滑进度 0.5/0.18 ≈ 2.78
        assertEquals(
            listOf(TouchpadAction.CloseWindow),
            twoMove(0.36f, 0.0f, 0.64f, 0.0f, 10),
        )
        up(20)
    }

    @Test
    fun fullScreenAndSwipeDebounceIndependently() {
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 0)
        assertEquals(
            listOf(TouchpadAction.CloseWindow),
            twoMove(0.4f, 0.3f, 0.6f, 0.3f, 100),
        )
        up(110)

        // 600ms 内的下一次窗口滑动被防抖吞掉
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 200)
        assertTrue(twoMove(0.4f, 0.3f, 0.6f, 0.3f, 300).isEmpty())
        up(310)

        // 全屏与滑动分别计时，滑动防抖期间捏合仍可触发
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 350)
        assertEquals(
            listOf(TouchpadAction.FullScreen(enter = true)),
            twoMove(0.35f, 0.5f, 0.65f, 0.5f, 360),
        )
        up(370)

        // 距离第一次滑动已超过 600ms
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 650)
        assertEquals(
            listOf(TouchpadAction.CloseWindow),
            twoMove(0.4f, 0.3f, 0.6f, 0.3f, 700),
        )
        up(710)
    }

    @Test
    fun secondFingerCancelsSingleFingerSeek() {
        down(0.4f, 0.5f, 0)
        assertEquals(
            listOf(
                TouchpadAction.SeekBegin,
                TouchpadAction.SeekMove(0.5f - 0.4f),
            ),
            move(0.5f, 0.5f, 10),
        )
        val actions = engine.onTouchDown(
            listOf(p(1, 0.5f, 0.5f), p(2, 0.8f, 0.5f)),
            20,
        )
        assertEquals(listOf(TouchpadAction.SeekEnd(commit = false)), actions)

        // 两指手势从第二指落下时的位置重新开始
        assertEquals(
            listOf(TouchpadAction.CloseWindow),
            twoMove(0.5f, 0.3f, 0.8f, 0.3f, 30),
        )
        up(40)
    }

    @Test
    fun remainingFingerAfterTwoFingerGestureIsIgnoredUntilAllUp() {
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 0)
        assertEquals(
            listOf(TouchpadAction.CloseWindow),
            twoMove(0.4f, 0.3f, 0.6f, 0.3f, 10),
        )
        // 抬起一根，还剩一根：不能立刻变成单指调亮度
        assertTrue(engine.onTouchUp(listOf(p(1, 0.4f, 0.3f)), 20).isEmpty())
        assertTrue(engine.onTouchMove(listOf(p(1, 0.4f, 0.1f)), 30).isEmpty())
        assertTrue(up(40).isEmpty())

        // 全部抬起后新单指手势正常
        down(0.3f, 0.5f, 50)
        assertEquals(
            listOf(TouchpadAction.BrightnessDelta(0.5f - 0.4f)),
            move(0.3f, 0.4f, 60),
        )
        up(70)
    }

    @Test
    fun remainingFingerAfterUntriggeredTwoFingerGestureIsIgnored() {
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 0)
        twoMove(0.4f, 0.45f, 0.6f, 0.45f, 10)
        assertTrue(engine.onTouchUp(listOf(p(1, 0.4f, 0.45f)), 20).isEmpty())
        assertTrue(engine.onTouchMove(listOf(p(1, 0.4f, 0.1f)), 30).isEmpty())
        assertTrue(up(40).isEmpty())
        assertTrue(engine.onTouchDown(listOf(p(1, 0.3f, 0.5f)), 50).isEmpty())
        assertEquals(
            listOf(TouchpadAction.BrightnessDelta(0.5f - 0.4f)),
            engine.onTouchMove(listOf(p(1, 0.3f, 0.4f)), 60),
        )
    }

    @Test
    fun threeFingersAreIgnored() {
        val three = listOf(p(1, 0.3f, 0.5f), p(2, 0.5f, 0.5f), p(3, 0.7f, 0.5f))
        assertTrue(engine.onTouchDown(three, 0).isEmpty())
        assertTrue(
            engine.onTouchMove(
                listOf(p(1, 0.3f, 0.2f), p(2, 0.5f, 0.2f), p(3, 0.7f, 0.2f)),
                10,
            ).isEmpty(),
        )
        assertTrue(engine.onTouchUp(listOf(p(1, 0.3f, 0.2f)), 20).isEmpty())
        assertTrue(engine.onTouchUp(emptyList(), 30).isEmpty())

        down(0.3f, 0.5f, 40)
        assertEquals(
            listOf(TouchpadAction.BrightnessDelta(0.5f - 0.4f)),
            move(0.3f, 0.4f, 50),
        )
    }

    @Test
    fun cancelDuringSeekEmitsUncommittedSeekEnd() {
        down(0.4f, 0.5f, 0)
        move(0.5f, 0.5f, 10)
        assertEquals(listOf(TouchpadAction.SeekEnd(commit = false)), engine.cancel())
        assertTrue(up(20).isEmpty())
    }

    @Test
    fun brightnessGestureCancelEmitsNothing() {
        down(0.25f, 0.5f, 0)
        move(0.25f, 0.45f, 10)
        assertTrue(engine.cancel().isEmpty())
    }
}

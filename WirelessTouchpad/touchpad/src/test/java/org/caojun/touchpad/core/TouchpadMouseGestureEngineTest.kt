package org.caojun.touchpad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchpadMouseGestureEngineTest {
    private val engine = TouchpadMouseGestureEngine()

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

    private fun assertAction(
        expected: TouchpadAction,
        actual: List<TouchpadAction>,
    ) {
        assertEquals("动作数量", 1, actual.size)
        val action = actual.first()
        when {
            expected is TouchpadAction.MouseMove && action is TouchpadAction.MouseMove -> {
                assertEquals(expected.dx.toDouble(), action.dx.toDouble(), 1e-4)
                assertEquals(expected.dy.toDouble(), action.dy.toDouble(), 1e-4)
            }
            expected is TouchpadAction.MouseScroll && action is TouchpadAction.MouseScroll -> {
                assertEquals(expected.deltaX.toDouble(), action.deltaX.toDouble(), 1e-4)
                assertEquals(expected.deltaY.toDouble(), action.deltaY.toDouble(), 1e-4)
            }
            else -> assertEquals(expected, action)
        }
    }

    @Test
    fun singleFingerMoveEmitsRelativeMouseMoves() {
        assertTrue(down(0.5f, 0.5f, 0).isEmpty())
        // 超过 moveSlop 后从起点开始补发位移
        assertAction(
            TouchpadAction.MouseMove(0.51f - 0.5f, 0f),
            move(0.51f, 0.5f, 10),
        )
        assertAction(
            TouchpadAction.MouseMove(0.53f - 0.51f, 0.48f - 0.5f),
            move(0.53f, 0.48f, 20),
        )
        // 移动过的手势抬起不会触发左键
        assertTrue(up(30).isEmpty())
    }

    @Test
    fun singleFingerTapEmitsLeftClick() {
        down(0.5f, 0.5f, 0)
        // 小于 moveSlop 的抖动不算移动
        assertTrue(move(0.502f, 0.5f, 10).isEmpty())
        assertEquals(listOf(TouchpadAction.LeftClick), up(50))
    }

    @Test
    fun slowSingleFingerTapDoesNotClick() {
        down(0.5f, 0.5f, 0)
        assertTrue(up(350).isEmpty())
    }

    @Test
    fun smallMoveBelowSlopStillCountsAsTap() {
        down(0.5f, 0.5f, 0)
        assertTrue(move(0.503f, 0.503f, 10).isEmpty())
        assertEquals(listOf(TouchpadAction.LeftClick), up(60))
    }

    @Test
    fun twoFingerTapEmitsRightClick() {
        assertTrue(down(0.4f, 0.5f, 0).isEmpty())
        assertTrue(twoDown(0.4f, 0.5f, 0.6f, 0.5f, 20).isEmpty())
        assertEquals(listOf(TouchpadAction.RightClick), up(80))
    }

    @Test
    fun twoFingerMoveBelowSlopThenLiftStillRightClicks() {
        down(0.4f, 0.5f, 0)
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 20)
        assertTrue(twoMove(0.4f, 0.495f, 0.6f, 0.495f, 40).isEmpty())
        assertEquals(listOf(TouchpadAction.RightClick), up(120))
    }

    @Test
    fun twoFingerScrollEmitsIncrementalScrollDeltas() {
        down(0.4f, 0.5f, 0)
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 10)
        assertAction(
            TouchpadAction.MouseScroll(0f, 0.47f - 0.5f),
            twoMove(0.4f, 0.47f, 0.6f, 0.47f, 20),
        )
        assertAction(
            TouchpadAction.MouseScroll(0f, 0.42f - 0.47f),
            twoMove(0.4f, 0.42f, 0.6f, 0.42f, 30),
        )
        // 滚动过的手势抬起不会触发右键
        assertTrue(up(40).isEmpty())
    }

    @Test
    fun twoFingerHorizontalScrollEmitsScrollDeltaX() {
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 0)
        assertAction(
            TouchpadAction.MouseScroll(0.43f - 0.4f, 0f),
            twoMove(0.43f, 0.5f, 0.63f, 0.5f, 10),
        )
        up(20)
    }

    @Test
    fun twoFingerTapWithOneFingerLiftingFirstDoesNotRightClick() {
        down(0.4f, 0.5f, 0)
        twoDown(0.4f, 0.5f, 0.6f, 0.5f, 20)
        // 先抬起一根，剩余手指不能再触发点击或移动
        assertTrue(engine.onTouchUp(listOf(p(1, 0.4f, 0.5f)), 50).isEmpty())
        assertTrue(engine.onTouchMove(listOf(p(1, 0.55f, 0.5f)), 60).isEmpty())
        assertTrue(up(70).isEmpty())
    }

    @Test
    fun secondFingerDuringSingleMoveSuppressesRightClick() {
        down(0.4f, 0.5f, 0)
        move(0.45f, 0.5f, 10)
        // 单指已经移动过，第二指落下不应当作双指轻触
        assertTrue(twoDown(0.45f, 0.5f, 0.6f, 0.5f, 20).isEmpty())
        assertTrue(up(50).isEmpty())
    }

    @Test
    fun threeFingersAreIgnoredAndSingleWorksAfterAllUp() {
        val three = listOf(p(1, 0.3f, 0.5f), p(2, 0.5f, 0.5f), p(3, 0.7f, 0.5f))
        assertTrue(engine.onTouchDown(three, 0).isEmpty())
        assertTrue(
            engine.onTouchMove(
                listOf(p(1, 0.3f, 0.4f), p(2, 0.5f, 0.4f), p(3, 0.7f, 0.4f)),
                10,
            ).isEmpty(),
        )
        assertTrue(engine.onTouchUp(listOf(p(1, 0.3f, 0.4f)), 20).isEmpty())
        assertTrue(engine.onTouchUp(emptyList(), 30).isEmpty())

        down(0.5f, 0.5f, 40)
        assertEquals(listOf(TouchpadAction.LeftClick), up(80))
    }

    @Test
    fun cancelResetsGestureWithoutClick() {
        down(0.5f, 0.5f, 0)
        engine.cancel()
        assertTrue(up(50).isEmpty())
        down(0.5f, 0.5f, 100)
        assertEquals(listOf(TouchpadAction.LeftClick), up(130))
    }
}

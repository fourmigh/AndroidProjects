package org.caojun.touchpad

import org.caojun.touchpad.core.TouchPoint
import org.caojun.touchpad.core.TouchpadAction
import org.caojun.touchpad.core.TouchpadMode
import org.caojun.touchpad.protocol.TouchpadConfig
import org.caojun.touchpad.transport.FakeTouchpadTransport
import org.caojun.touchpad.transport.TouchpadTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchpadControllerTest {
    private val target = TouchpadTarget(
        deviceId = "mac-1",
        deviceName = "我的 Mac",
        host = "192.168.1.10",
        port = 51888,
    )
    private val transport = FakeTouchpadTransport()
    private val controller = TouchpadController(
        transport = transport,
        throttleIntervalMs = 33L,
    )

    private fun p(id: Int, x: Float, y: Float) = TouchPoint(id, x, y)

    private fun connect() {
        controller.connect(target)
    }

    private fun assertActions(
        expected: List<TouchpadAction>,
        actual: List<TouchpadAction>,
    ) {
        assertEquals("动作数量", expected.size, actual.size)
        expected.zip(actual).forEach { (expectedAction, actualAction) ->
            when {
                expectedAction is TouchpadAction.BrightnessDelta &&
                    actualAction is TouchpadAction.BrightnessDelta ->
                    assertEquals(
                        expectedAction.delta.toDouble(),
                        actualAction.delta.toDouble(),
                        1e-4,
                    )
                expectedAction is TouchpadAction.VolumeDelta &&
                    actualAction is TouchpadAction.VolumeDelta ->
                    assertEquals(
                        expectedAction.delta.toDouble(),
                        actualAction.delta.toDouble(),
                        1e-4,
                    )
                expectedAction is TouchpadAction.SeekMove &&
                    actualAction is TouchpadAction.SeekMove ->
                    assertEquals(
                        expectedAction.ratio.toDouble(),
                        actualAction.ratio.toDouble(),
                        1e-4,
                    )
                expectedAction is TouchpadAction.MouseMove &&
                    actualAction is TouchpadAction.MouseMove -> {
                    assertEquals(
                        expectedAction.dx.toDouble(),
                        actualAction.dx.toDouble(),
                        1e-4,
                    )
                    assertEquals(
                        expectedAction.dy.toDouble(),
                        actualAction.dy.toDouble(),
                        1e-4,
                    )
                }
                expectedAction is TouchpadAction.MouseScroll &&
                    actualAction is TouchpadAction.MouseScroll -> {
                    assertEquals(
                        expectedAction.deltaX.toDouble(),
                        actualAction.deltaX.toDouble(),
                        1e-4,
                    )
                    assertEquals(
                        expectedAction.deltaY.toDouble(),
                        actualAction.deltaY.toDouble(),
                        1e-4,
                    )
                }
                else -> assertEquals(expectedAction, actualAction)
            }
        }
    }

    @Test
    fun connectUpdatesStateAndNotifiesListener() {
        val states = mutableListOf<TouchpadUiState>()
        controller.onUiStateChanged = { states += it }
        connect()
        assertEquals(
            listOf(
                TouchpadConnectionState.CONNECTING,
                TouchpadConnectionState.CONNECTED,
            ),
            states.map { it.connection },
        )
        assertEquals("我的 Mac", controller.uiState.targetName)
        assertTrue(controller.isConnected)
    }

    @Test
    fun negotiatedConfigUpdatesStateAndFiltersUnsupportedActions() {
        val config = TouchpadConfig(
            protocolVersion = 1,
            seekRangeSeconds = 60f,
            supportedActions = setOf("seekMove"),
        )
        val configuredTransport = FakeTouchpadTransport(negotiatedConfig = config)
        val configuredController = TouchpadController(
            transport = configuredTransport,
            throttleIntervalMs = 33L,
        )
        configuredController.connect(target)
        assertEquals(config, configuredController.config)
        assertEquals(config, configuredController.uiState.config)

        // 亮度不在支持列表内：手势照常识别，但不发送
        configuredController.onTouchDown(listOf(p(1, 0.25f, 0.5f)), 0)
        configuredController.onTouchMove(listOf(p(1, 0.25f, 0.4f)), 0)
        configuredController.onTouchUp(emptyList(), 10)
        assertTrue(configuredTransport.sentActions.isEmpty())

        // 快进 SeekMove 在支持列表内：发送，SeekBegin/SeekEnd 被过滤
        configuredController.onTouchDown(listOf(p(1, 0.2f, 0.5f)), 100)
        configuredController.onTouchMove(listOf(p(1, 0.5f, 0.5f)), 110)
        configuredController.onTouchUp(emptyList(), 120)
        assertEquals(1, configuredTransport.sentActions.size)
        assertTrue(configuredTransport.sentActions.single() is TouchpadAction.SeekMove)
    }

    @Test
    fun disconnectedControllerOnlyUpdatesConnectionState() {
        controller.connect(target)
        transport.simulateDisconnected("对端关闭")
        assertEquals(TouchpadConnectionState.DISCONNECTED, controller.uiState.connection)
        assertEquals("对端关闭", controller.uiState.message)

        // 未连接时手势不发送
        controller.onTouchDown(listOf(p(1, 0.25f, 0.5f)), 0)
        controller.onTouchMove(listOf(p(1, 0.25f, 0.4f)), 10)
        controller.onTouchUp(emptyList(), 20)
        assertTrue(transport.sentActions.isEmpty())

        transport.simulateError("握手失败")
        assertEquals(TouchpadConnectionState.FAILED, controller.uiState.connection)
        assertEquals("握手失败", controller.uiState.message)
    }

    @Test
    fun brightnessDeltasAreThrottledAndAccumulated() {
        connect()
        controller.onTouchDown(listOf(p(1, 0.25f, 0.5f)), 0)
        // t=10：首次立即发送
        controller.onTouchMove(listOf(p(1, 0.25f, 0.45f)), 10)
        // t=20：间隔不足 33ms，先累计
        controller.onTouchMove(listOf(p(1, 0.25f, 0.40f)), 20)
        assertActions(
            listOf(TouchpadAction.BrightnessDelta(0.05f)),
            transport.sentActions,
        )
        // t=50：累计 0.05 + 0.10 一起发送
        controller.onTouchMove(listOf(p(1, 0.25f, 0.30f)), 50)
        assertActions(
            listOf(
                TouchpadAction.BrightnessDelta(0.05f),
                TouchpadAction.BrightnessDelta(0.15f),
            ),
            transport.sentActions,
        )
        controller.onTouchUp(emptyList(), 60)
    }

    @Test
    fun pendingContinuousDeltaIsFlushedOnTouchUp() {
        connect()
        controller.onTouchDown(listOf(p(1, 0.75f, 0.5f)), 0)
        controller.onTouchMove(listOf(p(1, 0.75f, 0.4f)), 0)
        assertActions(
            listOf(TouchpadAction.VolumeDelta(0.1f)),
            transport.sentActions,
        )
        // 下一帧被节流，抬手时必须补发
        controller.onTouchMove(listOf(p(1, 0.75f, 0.3f)), 10)
        controller.onTouchUp(emptyList(), 15)
        assertActions(
            listOf(
                TouchpadAction.VolumeDelta(0.1f),
                TouchpadAction.VolumeDelta(0.1f),
            ),
            transport.sentActions,
        )
    }

    @Test
    fun seekThrottleKeepsLatestRatioAndCommitsOnLift() {
        connect()
        controller.onTouchDown(listOf(p(1, 0.4f, 0.5f)), 0)
        controller.onTouchMove(listOf(p(1, 0.5f, 0.5f)), 0)
        assertActions(
            listOf(
                TouchpadAction.SeekBegin,
                TouchpadAction.SeekMove(0.1f),
            ),
            transport.sentActions,
        )
        // 间隔内两次移动只保留最新比例，抬手前补发
        controller.onTouchMove(listOf(p(1, 0.6f, 0.5f)), 10)
        controller.onTouchMove(listOf(p(1, 0.7f, 0.5f)), 20)
        controller.onTouchUp(emptyList(), 25)
        assertActions(
            listOf(
                TouchpadAction.SeekBegin,
                TouchpadAction.SeekMove(0.1f),
                TouchpadAction.SeekMove(0.3f),
                TouchpadAction.SeekEnd(commit = true),
            ),
            transport.sentActions,
        )
    }

    @Test
    fun secondFingerCancelsPendingSeekWithoutFlushingLatestRatio() {
        connect()
        controller.onTouchDown(listOf(p(1, 0.4f, 0.5f)), 0)
        controller.onTouchMove(listOf(p(1, 0.5f, 0.5f)), 0)
        // 被节流的 SeekMove(0.3) 不应在取消时发出
        controller.onTouchMove(listOf(p(1, 0.7f, 0.5f)), 10)
        controller.onTouchDown(
            listOf(p(1, 0.7f, 0.5f), p(2, 0.8f, 0.5f)),
            15,
        )
        assertActions(
            listOf(
                TouchpadAction.SeekBegin,
                TouchpadAction.SeekMove(0.1f),
                TouchpadAction.SeekEnd(commit = false),
            ),
            transport.sentActions,
        )
        controller.onTouchUp(emptyList(), 20)
    }

    @Test
    fun discreteActionsAreSentImmediately() {
        connect()
        // 双击暂停/播放
        controller.onTouchDown(listOf(p(1, 0.4f, 0.4f)), 0)
        controller.onTouchUp(emptyList(), 30)
        controller.onTouchDown(listOf(p(1, 0.4f, 0.4f)), 100)
        controller.onTouchUp(emptyList(), 130)
        assertActions(listOf(TouchpadAction.PlayPause), transport.sentActions)

        transport.sentActions.clear()
        // 双指上滑关闭播放器（与上一次窗口滑动没有时间冲突）
        controller.onTouchDown(
            listOf(p(1, 0.4f, 0.5f), p(2, 0.6f, 0.5f)),
            1000,
        )
        controller.onTouchMove(
            listOf(p(1, 0.4f, 0.3f), p(2, 0.6f, 0.3f)),
            1010,
        )
        assertActions(listOf(TouchpadAction.CloseWindow), transport.sentActions)
        controller.onTouchUp(emptyList(), 1020)
    }

    @Test
    fun onActionCallbackReceivesSentActions() {
        val delivered = mutableListOf<TouchpadAction>()
        controller.onAction = { delivered += it }
        controller.onTouchDown(listOf(p(1, 0.25f, 0.5f)), 0)
        controller.onTouchMove(listOf(p(1, 0.25f, 0.4f)), 10)
        // 未连接时既不发送，也不触发提示回调
        assertTrue(delivered.isEmpty())

        connect()
        controller.onTouchMove(listOf(p(1, 0.25f, 0.3f)), 50)
        assertEquals(transport.sentActions, delivered)
    }

    @Test
    fun cancelGestureCancelsSeek() {
        connect()
        controller.onTouchDown(listOf(p(1, 0.4f, 0.5f)), 0)
        controller.onTouchMove(listOf(p(1, 0.5f, 0.5f)), 0)
        controller.onTouchMove(listOf(p(1, 0.6f, 0.5f)), 10)
        controller.cancelGesture(15)
        assertActions(
            listOf(
                TouchpadAction.SeekBegin,
                TouchpadAction.SeekMove(0.1f),
                TouchpadAction.SeekEnd(commit = false),
            ),
            transport.sentActions,
        )
        assertNull(controller.uiState.message)
    }

    @Test
    fun disconnectClearsPendingActions() {
        connect()
        controller.onTouchDown(listOf(p(1, 0.25f, 0.5f)), 0)
        controller.onTouchMove(listOf(p(1, 0.25f, 0.4f)), 0)
        controller.onTouchMove(listOf(p(1, 0.25f, 0.3f)), 10)
        transport.sentActions.clear()
        transport.simulateDisconnected()
        controller.onTouchMove(listOf(p(1, 0.25f, 0.2f)), 20)
        controller.onTouchUp(emptyList(), 30)
        assertTrue(transport.sentActions.isEmpty())
        assertNull(controller.uiState.message)
    }

    @Test
    fun setModeUpdatesUiStateAndToggleSwitchesBack() {
        connect()
        val modes = mutableListOf<TouchpadMode>()
        controller.onUiStateChanged = { modes += it.mode }
        controller.setMode(TouchpadMode.MOUSE, 0)
        controller.toggleMode(10)
        assertEquals(
            listOf(TouchpadMode.MOUSE, TouchpadMode.PLAYER),
            modes,
        )
        assertEquals(TouchpadMode.PLAYER, controller.uiState.mode)
        assertEquals(TouchpadMode.PLAYER, controller.mode)
    }

    @Test
    fun mouseModeMovesAreThrottledAndFlushedOnTouchUp() {
        connect()
        controller.setMode(TouchpadMode.MOUSE, 0)
        controller.onTouchDown(listOf(p(1, 0.5f, 0.5f)), 0)
        // 首次移动立即发送
        controller.onTouchMove(listOf(p(1, 0.51f, 0.5f)), 10)
        assertActions(
            listOf(TouchpadAction.MouseMove(0.01f, 0f)),
            transport.sentActions,
        )
        // 33ms 内的移动先累计
        controller.onTouchMove(listOf(p(1, 0.53f, 0.48f)), 20)
        controller.onTouchMove(listOf(p(1, 0.55f, 0.46f)), 30)
        assertActions(
            listOf(TouchpadAction.MouseMove(0.01f, 0f)),
            transport.sentActions,
        )
        // t=50 时合并发送累计位移
        controller.onTouchMove(listOf(p(1, 0.57f, 0.44f)), 50)
        assertActions(
            listOf(
                TouchpadAction.MouseMove(0.01f, 0f),
                TouchpadAction.MouseMove(0.06f, -0.06f),
            ),
            transport.sentActions,
        )
        // 移动过的单指抬手不产生左键
        controller.onTouchUp(emptyList(), 60)
        assertEquals(2, transport.sentActions.size)

        // 新一次移动：抬手时补发最后一小段位移
        transport.sentActions.clear()
        controller.onTouchDown(listOf(p(1, 0.5f, 0.5f)), 100)
        controller.onTouchMove(listOf(p(1, 0.51f, 0.5f)), 110)
        controller.onTouchMove(listOf(p(1, 0.53f, 0.5f)), 120)
        controller.onTouchUp(emptyList(), 125)
        assertActions(
            listOf(
                TouchpadAction.MouseMove(0.01f, 0f),
                TouchpadAction.MouseMove(0.02f, 0f),
            ),
            transport.sentActions,
        )
    }

    @Test
    fun mouseModeClicksAreSentImmediately() {
        connect()
        controller.setMode(TouchpadMode.MOUSE, 0)
        // 单指轻触 → 左键
        controller.onTouchDown(listOf(p(1, 0.5f, 0.5f)), 100)
        controller.onTouchUp(emptyList(), 130)
        // 双指轻触 → 右键
        controller.onTouchDown(listOf(p(1, 0.4f, 0.5f)), 200)
        controller.onTouchDown(
            listOf(p(1, 0.4f, 0.5f), p(2, 0.6f, 0.5f)),
            210,
        )
        controller.onTouchUp(emptyList(), 250)
        assertActions(
            listOf(TouchpadAction.LeftClick, TouchpadAction.RightClick),
            transport.sentActions,
        )
    }

    @Test
    fun mouseModeScrollIsThrottledAndFlushedOnTouchUp() {
        connect()
        controller.setMode(TouchpadMode.MOUSE, 0)
        controller.onTouchDown(listOf(p(1, 0.4f, 0.5f)), 0)
        controller.onTouchDown(
            listOf(p(1, 0.4f, 0.5f), p(2, 0.6f, 0.5f)),
            10,
        )
        controller.onTouchMove(
            listOf(p(1, 0.4f, 0.45f), p(2, 0.6f, 0.45f)),
            20,
        )
        // 间隔内滚动累计，抬手前补发
        controller.onTouchMove(
            listOf(p(1, 0.4f, 0.40f), p(2, 0.6f, 0.40f)),
            30,
        )
        controller.onTouchUp(emptyList(), 35)
        assertActions(
            listOf(
                TouchpadAction.MouseScroll(0f, -0.05f),
                TouchpadAction.MouseScroll(0f, -0.05f),
            ),
            transport.sentActions,
        )
    }

    @Test
    fun switchingModeCancelsSeekAndResetsOldEngine() {
        connect()
        controller.setMode(TouchpadMode.MOUSE, 0)
        controller.setMode(TouchpadMode.PLAYER, 10)

        controller.onTouchDown(listOf(p(1, 0.4f, 0.5f)), 100)
        controller.onTouchMove(listOf(p(1, 0.5f, 0.5f)), 110)
        controller.onTouchMove(listOf(p(1, 0.7f, 0.5f)), 120)
        // 切换模式时取消进行中的快进，未发出的 SeekMove 不补发
        controller.setMode(TouchpadMode.MOUSE, 125)
        assertActions(
            listOf(
                TouchpadAction.SeekBegin,
                TouchpadAction.SeekMove(0.1f),
                TouchpadAction.SeekEnd(commit = false),
            ),
            transport.sentActions,
        )
        assertEquals(TouchpadMode.MOUSE, controller.uiState.mode)

        // 切换到鼠标后单指移动是光标移动而不是亮度
        transport.sentActions.clear()
        controller.onTouchDown(listOf(p(1, 0.5f, 0.5f)), 200)
        controller.onTouchMove(listOf(p(1, 0.52f, 0.5f)), 210)
        controller.onTouchUp(emptyList(), 220)
        assertActions(
            listOf(TouchpadAction.MouseMove(0.02f, 0f)),
            transport.sentActions,
        )
    }

    @Test
    fun touchInProgressDuringModeSwitchIsIgnoredUntilNewDown() {
        connect()
        controller.onTouchDown(listOf(p(1, 0.5f, 0.5f)), 0)
        controller.setMode(TouchpadMode.MOUSE, 10)
        // 切换前已经按下的手指继续移动不应发出鼠标位移或点击
        controller.onTouchMove(listOf(p(1, 0.52f, 0.5f)), 20)
        controller.onTouchUp(emptyList(), 30)
        assertTrue(transport.sentActions.isEmpty())
    }
}

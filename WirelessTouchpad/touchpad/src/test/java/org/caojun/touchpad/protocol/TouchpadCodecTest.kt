package org.caojun.touchpad.protocol

import org.caojun.touchpad.core.TouchpadAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TouchpadCodecTest {
    @Test
    fun roundTripAllActions() {
        val actions = listOf(
            TouchpadAction.BrightnessDelta(0.125f),
            TouchpadAction.BrightnessDelta(-0.5f),
            TouchpadAction.VolumeDelta(0.75f),
            TouchpadAction.VolumeDelta(-0.0625f),
            TouchpadAction.SeekBegin,
            TouchpadAction.SeekMove(0.33f),
            TouchpadAction.SeekMove(-1f),
            TouchpadAction.SeekEnd(commit = true),
            TouchpadAction.SeekEnd(commit = false),
            TouchpadAction.PlayPause,
            TouchpadAction.FullScreen(enter = true),
            TouchpadAction.FullScreen(enter = false),
            TouchpadAction.MinimizeWindow,
            TouchpadAction.CloseWindow,
            TouchpadAction.MouseMove(0.25f, -0.125f),
            TouchpadAction.MouseMove(-1f, 1f),
            TouchpadAction.LeftClick,
            TouchpadAction.RightClick,
            TouchpadAction.MouseScroll(0.5f, -0.5f),
            TouchpadAction.MouseScroll(-0.75f, 0.125f),
        )
        for (action in actions) {
            assertEquals(action, TouchpadCodec.decode(TouchpadCodec.encode(action)))
        }
    }

    @Test
    fun encodingIsBigEndianAndStable() {
        // 版本 1 + 类型 0x01 + 大端 float 0.5f（0x3F000000）
        assertEquals(
            listOf(0x01, 0x01, 0x3F, 0x00, 0x00, 0x00),
            TouchpadCodec.encode(TouchpadAction.BrightnessDelta(0.5f)).map { it.toInt() and 0xFF },
        )
        assertEquals(
            listOf(0x01, 0x04, 0xBF, 0x00, 0x00, 0x00),
            TouchpadCodec.encode(TouchpadAction.SeekMove(-0.5f)).map { it.toInt() and 0xFF },
        )
        assertEquals(
            listOf(0x01, 0x05, 0x01),
            TouchpadCodec.encode(TouchpadAction.SeekEnd(commit = true)).map { it.toInt() and 0xFF },
        )
        assertEquals(
            listOf(0x01, 0x07, 0x00),
            TouchpadCodec.encode(TouchpadAction.FullScreen(enter = false)).map { it.toInt() and 0xFF },
        )
        assertEquals(
            listOf(0x01, 0x06),
            TouchpadCodec.encode(TouchpadAction.PlayPause).map { it.toInt() and 0xFF },
        )
        // 鼠标模式：版本 1 + 类型 + 两个大端 float
        assertEquals(
            listOf(0x01, 0x0A, 0x3F, 0x00, 0x00, 0x00, 0xBF, 0x00, 0x00, 0x00),
            TouchpadCodec.encode(TouchpadAction.MouseMove(0.5f, -0.5f)).map { it.toInt() and 0xFF },
        )
        assertEquals(
            listOf(0x01, 0x0B),
            TouchpadCodec.encode(TouchpadAction.LeftClick).map { it.toInt() and 0xFF },
        )
        assertEquals(
            listOf(0x01, 0x0C),
            TouchpadCodec.encode(TouchpadAction.RightClick).map { it.toInt() and 0xFF },
        )
        assertEquals(
            listOf(0x01, 0x0D, 0x3F, 0x00, 0x00, 0x00, 0xBF, 0x00, 0x00, 0x00),
            TouchpadCodec.encode(TouchpadAction.MouseScroll(0.5f, -0.5f)).map { it.toInt() and 0xFF },
        )
    }

    @Test
    fun routeNameIsStable() {
        assertEquals("touchpad/control", TouchpadCodec.ROUTE)
    }

    @Test
    fun rejectsMalformedFrames() {
        assertThrows(IllegalArgumentException::class.java) {
            TouchpadCodec.decode(byteArrayOf())
        }
        assertThrows(IllegalArgumentException::class.java) {
            TouchpadCodec.decode(byteArrayOf(0x01))
        }
        // 版本不对
        assertThrows(IllegalArgumentException::class.java) {
            TouchpadCodec.decode(byteArrayOf(0x02, 0x06))
        }
        // 未知动作
        assertThrows(IllegalArgumentException::class.java) {
            TouchpadCodec.decode(byteArrayOf(0x01, 0x7F))
        }
        // 长度不对
        assertThrows(IllegalArgumentException::class.java) {
            TouchpadCodec.decode(byteArrayOf(0x01, 0x01, 0x3F, 0x00))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TouchpadCodec.decode(byteArrayOf(0x01, 0x06, 0x00))
        }
        // 非法布尔值
        assertThrows(IllegalArgumentException::class.java) {
            TouchpadCodec.decode(byteArrayOf(0x01, 0x05, 0x02))
        }
        // 鼠标动作长度不对
        assertThrows(IllegalArgumentException::class.java) {
            TouchpadCodec.decode(byteArrayOf(0x01, 0x0A, 0x3F, 0x00, 0x00, 0x00))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TouchpadCodec.decode(byteArrayOf(0x01, 0x0D, 0x3F, 0x00, 0x00, 0x00))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TouchpadCodec.decode(byteArrayOf(0x01, 0x0B, 0x00))
        }
    }
}

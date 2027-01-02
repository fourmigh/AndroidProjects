package org.caojun.touchpad.protocol

import org.caojun.touchpad.core.TouchpadAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchpadConfigTest {
    @Test
    fun parsesValidConfig() {
        val config = TouchpadConfig.parse(
            """{
                "protocolVersion": 1,
                "seekRangeSeconds": 60,
                "supportedActions": ["brightnessDelta", "seekMove", "leftClick"],
                "unknownField": true
            }""".toByteArray(),
        )
        assertEquals(1, config.protocolVersion)
        assertEquals(60f, config.seekRangeSeconds, 0f)
        assertEquals(setOf("brightnessDelta", "seekMove", "leftClick"), config.supportedActions)
        assertTrue(config.supports(TouchpadAction.BrightnessDelta(0.1f)))
        assertTrue(config.supports(TouchpadAction.SeekMove(0.5f)))
        assertTrue(config.supports(TouchpadAction.LeftClick))
        assertFalse(config.supports(TouchpadAction.RightClick))
        assertFalse(config.supports(TouchpadAction.CloseWindow))
    }

    @Test
    fun defaultsWhenFieldsMissing() {
        val config = TouchpadConfig.parse("""{"protocolVersion":1}""".toByteArray())
        assertEquals(TouchpadCodec.VERSION.toInt(), config.protocolVersion)
        assertEquals(TouchpadConfig.DEFAULT_SEEK_RANGE_SECONDS, config.seekRangeSeconds, 0f)
        assertEquals(TouchpadConfig.ALL_ACTION_NAMES, config.supportedActions)
    }

    @Test
    fun fallsBackToDefaultForInvalidConfig() {
        val invalid = listOf(
            "not json",
            """{"protocolVersion":2,"seekRangeSeconds":30}""",
            """{"protocolVersion":1,"seekRangeSeconds":0}""",
            """{"protocolVersion":1,"seekRangeSeconds":-10}""",
            """{"protocolVersion":1,"supportedActions":[]}""",
        )
        for (json in invalid) {
            val config = TouchpadConfig.parse(json.toByteArray())
            assertEquals(json, TouchpadConfig.DEFAULT, config)
        }
    }

    @Test
    fun actionNamesMatchProtocolVocab() {
        val actions = listOf(
            TouchpadAction.BrightnessDelta(0.1f),
            TouchpadAction.VolumeDelta(-0.1f),
            TouchpadAction.SeekBegin,
            TouchpadAction.SeekMove(0.2f),
            TouchpadAction.SeekEnd(commit = true),
            TouchpadAction.PlayPause,
            TouchpadAction.FullScreen(enter = true),
            TouchpadAction.MinimizeWindow,
            TouchpadAction.CloseWindow,
            TouchpadAction.MouseMove(0.1f, 0.2f),
            TouchpadAction.LeftClick,
            TouchpadAction.RightClick,
            TouchpadAction.MouseScroll(0.1f, -0.2f),
        )
        val names = actions.map { TouchpadConfig.actionName(it) }
        assertEquals(actions.size, names.toSet().size)
        assertEquals(TouchpadConfig.ALL_ACTION_NAMES, names.toSet())
    }
}

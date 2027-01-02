package org.caojun.touchpad.protocol

import org.caojun.touchpad.core.TouchpadAction
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 触摸板业务协议的编解码。
 *
 * 每个动作编码成一帧不透明字节，交给 LanLink 的 `touchpad/control` 路由发送：
 * ```
 * byte 0: 协议版本（当前 1）
 * byte 1: 动作类型
 * 之后:   动作参数（大端 float32 / bool 单字节），无参数动作到此结束
 * ```
 * 与 LanLink 一样使用大端字节序，后续 Mac 端按同一格式解析。
 */
object TouchpadCodec {
    const val ROUTE = "touchpad/control"
    const val VERSION: Byte = 1

    private const val TYPE_BRIGHTNESS_DELTA: Byte = 0x01
    private const val TYPE_VOLUME_DELTA: Byte = 0x02
    private const val TYPE_SEEK_BEGIN: Byte = 0x03
    private const val TYPE_SEEK_MOVE: Byte = 0x04
    private const val TYPE_SEEK_END: Byte = 0x05
    private const val TYPE_PLAY_PAUSE: Byte = 0x06
    private const val TYPE_FULL_SCREEN: Byte = 0x07
    private const val TYPE_MINIMIZE_WINDOW: Byte = 0x08
    private const val TYPE_CLOSE_WINDOW: Byte = 0x09
    private const val TYPE_MOUSE_MOVE: Byte = 0x0A
    private const val TYPE_LEFT_CLICK: Byte = 0x0B
    private const val TYPE_RIGHT_CLICK: Byte = 0x0C
    private const val TYPE_MOUSE_SCROLL: Byte = 0x0D

    fun encode(action: TouchpadAction): ByteArray = when (action) {
        is TouchpadAction.BrightnessDelta -> encodeFloat(TYPE_BRIGHTNESS_DELTA, action.delta)
        is TouchpadAction.VolumeDelta -> encodeFloat(TYPE_VOLUME_DELTA, action.delta)
        TouchpadAction.SeekBegin -> encodeTypeOnly(TYPE_SEEK_BEGIN)
        is TouchpadAction.SeekMove -> encodeFloat(TYPE_SEEK_MOVE, action.ratio)
        is TouchpadAction.SeekEnd -> encodeBool(TYPE_SEEK_END, action.commit)
        TouchpadAction.PlayPause -> encodeTypeOnly(TYPE_PLAY_PAUSE)
        is TouchpadAction.FullScreen -> encodeBool(TYPE_FULL_SCREEN, action.enter)
        TouchpadAction.MinimizeWindow -> encodeTypeOnly(TYPE_MINIMIZE_WINDOW)
        TouchpadAction.CloseWindow -> encodeTypeOnly(TYPE_CLOSE_WINDOW)
        is TouchpadAction.MouseMove -> encodeFloatPair(TYPE_MOUSE_MOVE, action.dx, action.dy)
        TouchpadAction.LeftClick -> encodeTypeOnly(TYPE_LEFT_CLICK)
        TouchpadAction.RightClick -> encodeTypeOnly(TYPE_RIGHT_CLICK)
        is TouchpadAction.MouseScroll -> encodeFloatPair(
            TYPE_MOUSE_SCROLL,
            action.deltaX,
            action.deltaY,
        )
    }

    fun decode(bytes: ByteArray): TouchpadAction {
        require(bytes.size >= 2) { "触摸板协议帧过短：${bytes.size} 字节" }
        require(bytes[0] == VERSION) { "不支持的触摸板协议版本：${bytes[0].toInt() and 0xFF}" }
        val type = bytes[1]
        return when (type) {
            TYPE_BRIGHTNESS_DELTA -> {
                requireSize(bytes, 6)
                TouchpadAction.BrightnessDelta(readFloat(bytes))
            }
            TYPE_VOLUME_DELTA -> {
                requireSize(bytes, 6)
                TouchpadAction.VolumeDelta(readFloat(bytes))
            }
            TYPE_SEEK_BEGIN -> {
                requireSize(bytes, 2)
                TouchpadAction.SeekBegin
            }
            TYPE_SEEK_MOVE -> {
                requireSize(bytes, 6)
                TouchpadAction.SeekMove(readFloat(bytes))
            }
            TYPE_SEEK_END -> {
                requireSize(bytes, 3)
                TouchpadAction.SeekEnd(commit = readBool(bytes))
            }
            TYPE_PLAY_PAUSE -> {
                requireSize(bytes, 2)
                TouchpadAction.PlayPause
            }
            TYPE_FULL_SCREEN -> {
                requireSize(bytes, 3)
                TouchpadAction.FullScreen(enter = readBool(bytes))
            }
            TYPE_MINIMIZE_WINDOW -> {
                requireSize(bytes, 2)
                TouchpadAction.MinimizeWindow
            }
            TYPE_CLOSE_WINDOW -> {
                requireSize(bytes, 2)
                TouchpadAction.CloseWindow
            }
            TYPE_MOUSE_MOVE -> {
                requireSize(bytes, 10)
                TouchpadAction.MouseMove(
                    dx = readFloat(bytes, 2),
                    dy = readFloat(bytes, 6),
                )
            }
            TYPE_LEFT_CLICK -> {
                requireSize(bytes, 2)
                TouchpadAction.LeftClick
            }
            TYPE_RIGHT_CLICK -> {
                requireSize(bytes, 2)
                TouchpadAction.RightClick
            }
            TYPE_MOUSE_SCROLL -> {
                requireSize(bytes, 10)
                TouchpadAction.MouseScroll(
                    deltaX = readFloat(bytes, 2),
                    deltaY = readFloat(bytes, 6),
                )
            }
            else -> throw IllegalArgumentException(
                "未知的触摸板动作类型：0x${(type.toInt() and 0xFF).toString(16)}",
            )
        }
    }

    private fun encodeTypeOnly(type: Byte): ByteArray =
        byteArrayOf(VERSION, type)

    private fun encodeFloat(type: Byte, value: Float): ByteArray =
        ByteBuffer.allocate(6)
            .order(ByteOrder.BIG_ENDIAN)
            .put(VERSION)
            .put(type)
            .putFloat(value)
            .array()

    private fun encodeFloatPair(type: Byte, first: Float, second: Float): ByteArray =
        ByteBuffer.allocate(10)
            .order(ByteOrder.BIG_ENDIAN)
            .put(VERSION)
            .put(type)
            .putFloat(first)
            .putFloat(second)
            .array()

    private fun encodeBool(type: Byte, value: Boolean): ByteArray =
        byteArrayOf(VERSION, type, if (value) 1 else 0)

    private fun readFloat(bytes: ByteArray, offset: Int = 2): Float =
        ByteBuffer.wrap(bytes, offset, 4)
            .order(ByteOrder.BIG_ENDIAN)
            .float

    private fun readBool(bytes: ByteArray): Boolean = when (bytes[2].toInt()) {
        0 -> false
        1 -> true
        else -> throw IllegalArgumentException("非法的布尔参数：${bytes[2].toInt() and 0xFF}")
    }

    private fun requireSize(bytes: ByteArray, expected: Int) {
        require(bytes.size == expected) {
            "触摸板协议帧长度不正确：期望 $expected 字节，实际 ${bytes.size} 字节"
        }
    }
}

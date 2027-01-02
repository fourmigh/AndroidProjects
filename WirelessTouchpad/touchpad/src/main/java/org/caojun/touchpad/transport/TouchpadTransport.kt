package org.caojun.touchpad.transport

import org.caojun.touchpad.core.TouchpadAction
import org.caojun.touchpad.protocol.TouchpadConfig

/** 触摸板要连接的 Mac 设备（地址来自 LanLink 已配对/发现的设备信息）。 */
data class TouchpadTarget(
    val deviceId: String,
    val deviceName: String,
    val host: String,
    val port: Int,
)

/**
 * 触摸板动作传输抽象。
 *
 * 第一阶段只提供 [FakeTouchpadTransport]；后续接入 LanLink 持久加密会话时实现真实传输，
 * 无需改动手势引擎、控制器和界面。
 */
interface TouchpadTransport {
    interface Listener {
        fun onConnected()

        /** 对端断开或连接意外中断；主动调用 [disconnect] 时不需要回调。 */
        fun onDisconnected(reason: String?)

        fun onError(message: String)
    }

    fun connect(target: TouchpadTarget, listener: Listener)

    /** 当前连接协商到的 Mac 配置；假传输或对端不支持配置协商时返回默认值。 */
    fun config(): TouchpadConfig = TouchpadConfig.DEFAULT

    /** 提交一个动作；实现不应阻塞主线程。仅当处于已连接状态时调用。 */
    fun send(action: TouchpadAction)

    fun disconnect()
}

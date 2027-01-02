package org.caojun.touchpad.transport

import org.caojun.touchpad.core.TouchpadAction
import org.caojun.touchpad.protocol.TouchpadConfig

/**
 * 本地假传输：立即连接并记录发送的动作，用于单元测试和 Compose 预览。
 */
class FakeTouchpadTransport(
    private val autoConnect: Boolean = true,
    private val negotiatedConfig: TouchpadConfig = TouchpadConfig.DEFAULT,
) : TouchpadTransport {
    override fun config(): TouchpadConfig = negotiatedConfig

    val sentActions: MutableList<TouchpadAction> = mutableListOf()

    var connectedTarget: TouchpadTarget? = null
        private set

    var isConnected: Boolean = false
        private set

    private var listener: TouchpadTransport.Listener? = null

    override fun connect(target: TouchpadTarget, listener: TouchpadTransport.Listener) {
        connectedTarget = target
        this.listener = listener
        if (autoConnect) {
            isConnected = true
            listener.onConnected()
        }
    }

    override fun send(action: TouchpadAction) {
        check(isConnected) { "FakeTouchpadTransport 未连接，不能发送 $action" }
        sentActions += action
    }

    override fun disconnect() {
        isConnected = false
    }

    /** 测试用：让挂起的连接完成。 */
    fun simulateConnected() {
        if (!isConnected) {
            isConnected = true
            listener?.onConnected()
        }
    }

    /** 测试用：模拟对端断开或连接中断。 */
    fun simulateDisconnected(reason: String? = null) {
        if (isConnected) {
            isConnected = false
            listener?.onDisconnected(reason)
        }
    }

    /** 测试用：模拟连接失败。 */
    fun simulateError(message: String) {
        isConnected = false
        listener?.onError(message)
    }
}

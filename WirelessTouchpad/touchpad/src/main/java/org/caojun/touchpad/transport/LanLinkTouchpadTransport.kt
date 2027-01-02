package org.caojun.touchpad.transport

import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import org.caojun.lanlink.LanLinkClient
import org.caojun.lanlink.LanLinkException
import org.caojun.lanlink.LanLinkReason
import org.caojun.lanlink.LanLinkSession
import org.caojun.lanlink.MainThreadExecutor
import org.caojun.lanlink.SessionListener
import org.caojun.touchpad.core.TouchpadAction
import org.caojun.touchpad.protocol.TouchpadCodec
import org.caojun.touchpad.protocol.TouchpadConfig

/**
 * 基于 LanLink 持久加密会话的真实传输：
 * - [connect] 在后台线程完成一次加密握手，之后复用同一条连接连续发送单向 NOTIFY 帧；
 * - 每个 [TouchpadAction] 编码成 `touchpad/control` 路由负载，按动作顺序在单个后台线程发送，
 *   不阻塞界面线程；
 * - 对端断开/连接异常时通知 [TouchpadTransport.Listener.onDisconnected]，并按退避自动重连；
 *   重连多次失败后通知 [TouchpadTransport.Listener.onError]；
 * - [disconnect] 主动关闭会话，不触发断开回调，也不会自动重连。
 *
 * @param callbackExecutor 连接状态回调的执行位置，默认 Android 主线程；单元测试可传直接执行器。
 */
class LanLinkTouchpadTransport(
    private val client: LanLinkClient,
    private val callbackExecutor: Executor = MainThreadExecutor(),
    private val connectTimeoutMs: Long = 10_000L,
    private val reconnectDelayMs: Long = 1_000L,
    private val maxReconnectAttempts: Int = 3,
) : TouchpadTransport {
    private val lock = Any()
    private var generation = 0L
    private var active = false
    private var connected = false
    private var listener: TouchpadTransport.Listener? = null
    private var target: TouchpadTarget? = null
    private var session: LanLinkSession? = null
    private var reconnectAttempts = 0
    private var retryTask: ScheduledFuture<*>? = null
    @Volatile
    private var negotiatedConfig: TouchpadConfig = TouchpadConfig.DEFAULT

    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "touchpad-lanlink-io").apply { isDaemon = true }
    }
    private val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "touchpad-lanlink-retry").apply { isDaemon = true }
    }

    override fun connect(target: TouchpadTarget, listener: TouchpadTransport.Listener) {
        val old: LanLinkSession?
        val gen: Long
        synchronized(lock) {
            generation += 1
            gen = generation
            active = true
            connected = false
            this.listener = listener
            this.target = target
            negotiatedConfig = TouchpadConfig.DEFAULT
            reconnectAttempts = 0
            retryTask?.cancel(false)
            retryTask = null
            old = session
            session = null
        }
        old?.close()
        io.execute { openSession(gen, isRetry = false) }
    }

    override fun config(): TouchpadConfig = negotiatedConfig

    override fun send(action: TouchpadAction) {
        val payload = TouchpadCodec.encode(action)
        val gen = synchronized(lock) {
            if (!active || !connected || session == null) return
            generation
        }
        io.execute {
            val current = synchronized(lock) {
                if (generation == gen && active && connected) session else null
            } ?: return@execute
            try {
                current.send(TouchpadCodec.ROUTE, payload)
            } catch (error: LanLinkException) {
                onSessionClosed(gen, error)
            } catch (error: Throwable) {
                onSessionClosed(
                    gen,
                    LanLinkException(LanLinkReason.INTERNAL, error.message ?: "发送失败"),
                )
            }
        }
    }

    override fun disconnect() {
        val old: LanLinkSession?
        synchronized(lock) {
            generation += 1
            active = false
            connected = false
            listener = null
            target = null
            retryTask?.cancel(false)
            retryTask = null
            old = session
            session = null
        }
        old?.close()
    }

    /** 释放后台线程；宿主销毁触摸板管理器时调用。 */
    fun shutdown() {
        disconnect()
        io.shutdownNow()
        scheduler.shutdownNow()
    }

    private fun openSession(gen: Long, isRetry: Boolean) {
        val currentTarget = synchronized(lock) {
            if (!active || generation != gen) return
            target
        } ?: return
        val fetchedConfig = fetchConfig(currentTarget)
        val configAccepted = synchronized(lock) {
            if (!active || generation != gen) {
                false
            } else {
                negotiatedConfig = fetchedConfig
                true
            }
        }
        if (!configAccepted) return
        try {
            val opened = client.openSession(
                host = currentTarget.host,
                port = currentTarget.port,
                timeoutMs = connectTimeoutMs,
                listener = object : SessionListener {
                    override fun onClosed(error: LanLinkException?) {
                        onSessionClosed(gen, error)
                    }
                },
            )
            val accepted = synchronized(lock) {
                if (!active || generation != gen) {
                    false
                } else {
                    session = opened
                    connected = true
                    reconnectAttempts = 0
                    true
                }
            }
            if (!accepted) {
                opened.close()
                return
            }
            notifyListener(gen) { it.onConnected() }
        } catch (error: Throwable) {
            if (!isActive(gen)) return
            val mapped = error as? LanLinkException
                ?: LanLinkException(LanLinkReason.INTERNAL, error.message ?: "连接失败")
            if (isRetry) {
                handleRetryFailure(gen, mapped)
            } else {
                synchronized(lock) {
                    if (generation == gen) {
                        active = false
                        connected = false
                    }
                }
                notifyListener(gen) { it.onError(mapped.message.orEmpty()) }
            }
        }
    }

    /**
     * 连接前向 Mac 请求 `touchpad/config`。老版本 Mac 未注册路由、超时或返回非法数据时
     * 回退默认配置，不阻塞后续会话建立。
     */
    private fun fetchConfig(target: TouchpadTarget): TouchpadConfig {
        return try {
            val payload = client.request(
                host = target.host,
                port = target.port,
                route = TouchpadConfig.ROUTE,
                payload = ByteArray(0),
                timeoutMs = minOf(connectTimeoutMs, 3_000L),
            )
            TouchpadConfig.parse(payload)
        } catch (_: Throwable) {
            TouchpadConfig.DEFAULT
        }
    }

    private fun onSessionClosed(gen: Long, error: LanLinkException?) {
        val old: LanLinkSession?
        synchronized(lock) {
            if (generation != gen || !active || !connected) return
            connected = false
            old = session
            session = null
        }
        old?.close()
        notifyListener(gen) {
            it.onDisconnected(error?.message?.takeIf { message -> message.isNotBlank() })
        }
        scheduleReconnect(gen)
    }

    private fun scheduleReconnect(gen: Long) {
        val attempt: Int
        synchronized(lock) {
            if (generation != gen || !active) return
            if (reconnectAttempts >= maxReconnectAttempts) {
                active = false
                return
            }
            reconnectAttempts += 1
            attempt = reconnectAttempts
        }
        val task = scheduler.schedule(
            {
                if (isActive(gen)) {
                    io.execute { openSession(gen, isRetry = true) }
                }
            },
            reconnectDelayMs * attempt,
            TimeUnit.MILLISECONDS,
        )
        synchronized(lock) {
            if (generation == gen && active) {
                retryTask = task
            } else {
                task.cancel(false)
            }
        }
    }

    private fun handleRetryFailure(gen: Long, error: LanLinkException) {
        val canRetry: Boolean
        synchronized(lock) {
            if (generation != gen || !active) return
            canRetry = reconnectAttempts < maxReconnectAttempts
            if (!canRetry) {
                active = false
                connected = false
            }
        }
        if (canRetry) {
            scheduleReconnect(gen)
        } else {
            notifyListener(gen) { it.onError(error.message.orEmpty()) }
        }
    }

    private fun isActive(gen: Long): Boolean = synchronized(lock) {
        active && generation == gen
    }

    private fun notifyListener(gen: Long, block: (TouchpadTransport.Listener) -> Unit) {
        callbackExecutor.execute {
            val current = synchronized(lock) {
                if (generation == gen) listener else null
            }
            if (current != null) runCatching { block(current) }
        }
    }
}

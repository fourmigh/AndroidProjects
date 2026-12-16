@file:OptIn(ExperimentalJsExport::class)

package org.caojun.yitang.data

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.js.ExperimentalJsExport
import kotlin.js.Promise

/**
 * 宿主（微信小程序 / 浏览器 / Node）注入的 HTTP GET 实现：
 * `(url: string) => Promise<string>`，返回响应体文本。
 * 由 `org.caojun.yitang.api.setHttpTransport` 设置。
 */
private var httpHandler: dynamic = null

internal fun installHttpHandler(handler: Any?) {
    httpHandler = handler
}

/**
 * JS 默认传输：不隐式发起网络请求，必须由宿主通过 [setHttpTransport] 注入。
 * 传输实现是 suspend 的，通过 `Promise.then` 桥接，不阻塞 JS 线程。
 */
actual fun defaultHttpTransport(): HttpTransport = HttpTransport { url ->
    val handler = httpHandler
        ?: throw IllegalStateException("HTTP transport not configured; call setHttpTransport(fn) first")
    suspendCoroutine { cont ->
        handler(url).unsafeCast<Promise<Any?>>().then(
            onFulfilled = { value ->
                cont.resume((value as? String) ?: value.toString())
            },
            onRejected = { err ->
                cont.resumeWithException(err)
            },
        )
    }
}

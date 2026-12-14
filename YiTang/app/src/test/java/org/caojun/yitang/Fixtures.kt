package org.caojun.yitang

import java.io.File

/** 读取 `app/src/test/resources/` 下的真实响应 fixture。 */
internal fun fixture(name: String): String {
    val url = checkNotNull(Thread.currentThread().contextClassLoader?.getResource(name)) {
        "找不到 fixture：$name（应位于 app/src/test/resources/）"
    }
    return File(url.toURI()).readText(Charsets.UTF_8)
}

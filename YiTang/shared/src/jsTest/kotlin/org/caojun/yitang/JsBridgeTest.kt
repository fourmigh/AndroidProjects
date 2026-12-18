package org.caojun.yitang

import org.caojun.yitang.api.defaultRideSettingsJson
import org.caojun.yitang.api.plan
import org.caojun.yitang.api.setHttpTransport
import org.caojun.yitang.api.transportModesJson
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Kotlin/JS 导出桥接测试：验证 `setHttpTransport` 注入的 JS 风格 Promise 能被
 * suspend 传输层消费，`plan` 导出返回 Promise 且内容是 JSON 字符串。
 */
class JsBridgeTest {

    @Test
    fun setHttpTransportAndPlanBridge(): Promise<Unit> {
        setHttpTransport { url: String ->
            Promise { resolve, _ -> resolve(fakeHttpBody(url)) }
        }
        return plan(PLAN_REQUEST_JSON).then { raw ->
            assertTrue(raw.contains("\"ok\":true"), raw)
            assertTrue(raw.contains("\"RIDE\""), raw)
            assertFalse(raw.contains("\"ok\":false"), raw)
        }
    }

    @Test
    fun exportedDefaultsAndModes() {
        val settings = defaultRideSettingsJson()
        assertTrue(settings.contains("\"minWalkM\":800"), settings)
        assertTrue(settings.contains("\"transportMode\":\"ALL\""), settings)
        assertTrue(settings.contains("\"connectionPreference\":\"SHORTEST_DURATION\""), settings)
        assertEquals("[\"METRO\",\"BUS\",\"ALL\"]", transportModesJson())
    }
}

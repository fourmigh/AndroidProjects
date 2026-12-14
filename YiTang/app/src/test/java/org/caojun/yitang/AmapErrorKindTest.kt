package org.caojun.yitang

import org.caojun.yitang.domain.AmapErrorKind
import org.junit.Assert.assertEquals
import org.junit.Test

/** 错误码分类，保证 UI 分支与 QPS 重试用的是同一套判断。 */
class AmapErrorKindTest {

    @Test
    fun `Key 类错误`() {
        assertEquals(AmapErrorKind.KEY, AmapErrorKind.of("INVALID_USER_KEY"))
        assertEquals(AmapErrorKind.KEY, AmapErrorKind.of("INVALID_USER_SCODE"))
        assertEquals(AmapErrorKind.KEY, AmapErrorKind.of("USERKEY_PLAT_NOMATCH"))
    }

    @Test
    fun `配额类错误`() {
        assertEquals(AmapErrorKind.QUOTA, AmapErrorKind.of("DAILY_QUERY_OVER_LIMIT"))
        assertEquals(AmapErrorKind.QUOTA, AmapErrorKind.of("ACCESS_TOO_MANY_OVER_LIMIT"))
    }

    @Test
    fun `QPS 超限单独一类`() {
        assertEquals(AmapErrorKind.RATE_LIMIT, AmapErrorKind.of("CUQPS_HAS_EXCEEDED_THE_LIMIT"))
    }

    @Test
    fun `网络与畸形`() {
        assertEquals(AmapErrorKind.NETWORK, AmapErrorKind.of("NETWORK_IOException"))
        assertEquals(AmapErrorKind.MALFORMED, AmapErrorKind.of("MALFORMED_BODY"))
    }

    @Test
    fun `其他错误归 OTHER`() {
        assertEquals(AmapErrorKind.OTHER, AmapErrorKind.of("INVALID_PARAMS"))
        assertEquals(AmapErrorKind.OTHER, AmapErrorKind.of(""))
    }
}

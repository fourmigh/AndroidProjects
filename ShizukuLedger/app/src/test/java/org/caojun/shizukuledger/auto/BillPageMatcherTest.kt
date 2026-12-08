package org.caojun.shizukuledger.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BillPageMatcherTest {

    @Test
    fun matchesPaymentSuccessPage() {
        val text = """
            支付成功
            ¥25.80
            收款方 便利店
            支付方式 零钱
        """.trimIndent()
        assertTrue(BillPageMatcher.match(text))
    }

    @Test
    fun matchesBillDetailPage() {
        val text = """
            账单详情
            -25.80
            支付时间 2026-12-08 10:14:23
            订单号 2026120812345678
        """.trimIndent()
        assertTrue(BillPageMatcher.match(text))
    }

    @Test
    fun ignoresBillListPage() {
        val text = """
            全部账单
            -25.80
            -12.00
            本月支出 37.80
        """.trimIndent()
        assertFalse(BillPageMatcher.match(text))
    }

    @Test
    fun ignoresFailedPayment() {
        val text = """
            支付失败
            ¥25.80
            余额不足
        """.trimIndent()
        assertFalse(BillPageMatcher.match(text))
    }

    @Test
    fun ignoresHomePageWithBalance() {
        val text = """
            首页
            余额 ¥1000.00
            扫一扫
        """.trimIndent()
        assertFalse(BillPageMatcher.match(text))
    }

    @Test
    fun amountLessThanTwentyIsNotTreatedAsYear() {
        assertEquals("20.00", BillPageMatcher.firstAmount("支付成功 20.00"))
    }

    @Test
    fun yearLikeDecimalIsNotTreatedAsAmount() {
        assertNull(BillPageMatcher.firstAmount("2026.12"))
    }

    @Test
    fun fingerprintStableForSamePage() {
        val a = BillPageMatcher.fingerprint(
            "com.tencent.mm",
            "支付成功 ¥25.80 订单号 A123456"
        )
        val b = BillPageMatcher.fingerprint(
            "com.tencent.mm",
            "支付成功\n¥25.80\n订单号 A123456\n完成"
        )
        assertEquals(a, b)
    }
}

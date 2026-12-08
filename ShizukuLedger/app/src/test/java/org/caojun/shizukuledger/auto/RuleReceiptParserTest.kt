package org.caojun.shizukuledger.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuleReceiptParserTest {

    private val alipayDetail = """
        账单详情
        杭州深度求索
        -9.94
        交易成功
        订单金额
        10.00
        网商银行福利金抵扣
        -0.06
        支付时间
        2026-12-08 11:30:28
        付款方式
        网商银行储蓄卡(3841)
        商品说明
        DeepSeek-API服务(138******76)
        收款方全称
        杭州深度求索人工智能基础技术研究有限公司
        订单号
        2026120823001465011626369523
        商家订单号
        商家可扫码退款或查询交易
        100426120811291799815969
    """.trimIndent()

    @Test
    fun parsesAlipayDetail() {
        val data = RuleReceiptParser.parse(alipayDetail, "com.eg.android.AlipayGphone")
        requireNotNull(data)
        assertEquals(9.94, data.amount!!, 0.001)
        assertEquals(10.0, data.originalAmount!!, 0.001)
        assertEquals(0.06, data.discount!!, 0.001)
        assertEquals("杭州深度求索", data.storeName)
        assertEquals("2026-12-08 11:30:28", data.paymentTime)
        assertEquals("网商银行储蓄卡(3841)", data.paymentMethod)
        assertEquals("2026120823001465011626369523", data.orderNumber)
        assertEquals("支付宝", data.sourceApp)
    }

    @Test
    fun parsesWechatPaymentSuccess() {
        val text = """
            支付成功
            ¥25.80
            便利店
        """.trimIndent()
        val data = RuleReceiptParser.parse(text, "com.tencent.mm")
        requireNotNull(data)
        assertEquals(25.80, data.amount!!, 0.001)
        assertEquals("便利店", data.storeName)
        assertNull(data.originalAmount)
        assertNull(data.discount)
        assertNull(data.paymentTime)
        assertNull(data.orderNumber)
        assertEquals("微信", data.sourceApp)
    }

    @Test
    fun parsesWechatMerchantBelowAmount() {
        val text = """
            ¥25.80
            支付成功
            便利店
        """.trimIndent()
        val data = RuleReceiptParser.parse(text, "com.tencent.mm")
        requireNotNull(data)
        assertEquals(25.80, data.amount!!, 0.001)
        assertEquals("便利店", data.storeName)
    }

    @Test
    fun ignoresPageWithoutAmount() {
        val text = """
            账单详情
            杭州深度求索
            交易成功
        """.trimIndent()
        assertNull(RuleReceiptParser.parse(text, "com.eg.android.AlipayGphone"))
    }

    @Test
    fun doesNotUseOrderAmountAsPaidAmount() {
        val text = """
            交易成功
            订单金额
            10.00
        """.trimIndent()
        assertNull(RuleReceiptParser.parse(text, "com.eg.android.AlipayGphone"))
    }
}

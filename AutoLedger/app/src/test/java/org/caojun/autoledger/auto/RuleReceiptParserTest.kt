package org.caojun.autoledger.auto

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
    fun sumsAllDiscountsAndValidatesAmounts() {
        val text = """
            返回
            账单详情
            千里香馄饨王
            -13.93
            交易成功
            订单金额 15.00
            网商银行福利金抵扣 -0.84
            到店支付立减券 -0.23
            支付时间 2026-12-09 07:11:22
            付款方式 网商银行储蓄卡(3841)
            商品说明 收钱码收款
            支付奖励 已领取4积分
            收款方全称 **华(个人)
            推荐服务
            领银行卡立减金，支付就可用 去查看
            订单号 2026120923001465011633038594
            商家订单号 17967714716002374665014
            我的消费图鉴
            账单管理
            账单分类 餐饮美食
            标签 请选择
        """.trimIndent()
        val data = RuleReceiptParser.parse(text, "com.eg.android.AlipayGphone")
        requireNotNull(data)
        assertEquals(13.93, data.amount!!, 0.001)
        assertEquals(15.00, data.originalAmount!!, 0.001)
        assertEquals(1.07, data.discount!!, 0.001)
        assertEquals(data.originalAmount!!, data.amount!! + data.discount!!, 0.001)
        assertEquals("2026120923001465011633038594", data.orderNumber)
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
    fun parsesWechatPaymentCompleteNativePage() {
        val text = """
            肯德基
            -39.30
            原价 ¥39.90
            优惠 摇优惠·银行卡多笔立减优惠¥0.60
            当前状态 支付成功
            支付时间 2026年12月6日 08:38:07
            商品 KFC_PREWX10012704629406524989780
            商户全称 上海肯德基有限公司
            收单机构 财付通支付科技有限公司
            支付方式 中国银行信用卡(7957)
            交易单号 4500000651202612064329982506
            商户单号 WX10012704629406524989780
        """.trimIndent()

        val data = RuleReceiptParser.parse(text, "com.tencent.mm")
        requireNotNull(data)

        assertEquals(39.30, data.amount!!, 0.001)
        assertEquals(39.90, data.originalAmount!!, 0.001)
        assertEquals(0.60, data.discount!!, 0.001)
        assertEquals("肯德基", data.storeName)
        assertEquals("2026-12-06 08:38:07", data.paymentTime)
        assertEquals("中国银行信用卡(7957)", data.paymentMethod)
        assertEquals("4500000651202612064329982506", data.orderNumber)
        assertEquals("微信", data.sourceApp)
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

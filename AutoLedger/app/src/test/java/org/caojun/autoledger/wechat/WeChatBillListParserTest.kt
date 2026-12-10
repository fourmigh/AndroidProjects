package org.caojun.autoledger.wechat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeChatBillListParserTest {

    private fun node(text: String = "", desc: String = "") =
        WeChatNode(className = "", text = text, contentDescription = desc)

    @Test
    fun parsesExpenseWithOriginalAmount() {
        val nodes = listOf(
            node(text = "2026年12月"),
            node(desc = "肯德基,12月6日8点38分,支出39.30元,原价39.90元,按钮。点按两次并按住可长按"),
            node(desc = "淘宝平台商户,12月6日8点28分,支出21.20元,原价21.80元,按钮。点按两次并按住可长按")
        )
        val items = WeChatBillListParser.parse(nodes)

        assertEquals(2, items.size)
        assertEquals("肯德基", items[0].merchant)
        assertEquals(39.30, items[0].amount, 0.001)
        assertEquals(39.90, items[0].originalAmount!!, 0.001)
        assertEquals("2026-12-06 08:38:00", items[0].paymentTime)
        assertEquals("支出", items[0].direction)
    }

    @Test
    fun skipsIncomeWhenTakingFirstExpense() {
        val nodes = listOf(
            node(text = "2026年12月"),
            node(desc = "商家转账-来自苏苏爱种草wy,12月8日18点26分,收入2.81元,按钮。点按两次并按住可长按"),
            node(desc = "肯德基,12月6日8点38分,支出39.30元,原价39.90元,按钮。点按两次并按住可长按")
        )

        val item = WeChatBillListParser.firstExpense(nodes)

        assertEquals("肯德基", item?.merchant)
        assertEquals(39.30, item!!.amount, 0.001)
    }

    @Test
    fun parsesExpenseWithoutOriginalAmount() {
        val nodes = listOf(
            node(text = "2026年12月"),
            node(desc = "微信红包-发出群红包,12月4日17点9分,支出200.00元,按钮。点按两次并按住可长按")
        )

        val item = WeChatBillListParser.firstExpense(nodes)

        assertEquals("微信红包-发出群红包", item?.merchant)
        assertEquals(200.0, item!!.amount, 0.001)
        assertNull(item.originalAmount)
        assertEquals("2026-12-04 17:09:00", item.paymentTime)
    }

    @Test
    fun rollsBackYearAcrossGroupBoundary() {
        val nodes = listOf(
            node(text = "2026年1月"),
            node(desc = "肯德基,12月31日23点59分,支出10.00元,按钮。点按两次并按住可长按")
        )

        val item = WeChatBillListParser.firstExpense(nodes)

        assertEquals("2025-12-31 23:59:00", item?.paymentTime)
    }

    @Test
    fun ignoresNonBillRows() {
        val nodes = listOf(
            node(text = "2026年12月"),
            node(text = "支出"),
            node(text = "￥264.70"),
            node(text = "筛选交易"),
            node(desc = "肯德基,12月6日8点38分,支出39.30元,原价39.90元")
        )

        assertEquals(1, WeChatBillListParser.parse(nodes).size)
    }
}

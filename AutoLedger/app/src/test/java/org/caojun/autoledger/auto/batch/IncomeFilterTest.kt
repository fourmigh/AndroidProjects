package org.caojun.autoledger.auto.batch

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomeFilterTest {

    @Test
    fun detectsPositiveAmountAsIncome() {
        assertTrue(IncomeFilter.isIncome("收款成功 +25.00"))
        assertTrue(IncomeFilter.isIncome("＋¥ 3.20 已到账"))
    }

    @Test
    fun detectsRefundLabelsAsIncome() {
        assertTrue(IncomeFilter.isIncome("退款成功 12.00"))
        assertTrue(IncomeFilter.isIncome("退款到账"))
        assertTrue(IncomeFilter.isIncome("已退款"))
    }

    @Test
    fun normalExpenseIsNotIncome() {
        assertFalse(IncomeFilter.isIncome("账单详情 肯德基 -39.30 交易成功"))
        assertFalse(IncomeFilter.isIncome("订单金额 15.00 优惠 1.07 实付 13.93"))
    }

    @Test
    fun ignoresBatchOverlayText() {
        assertFalse(
            IncomeFilter.isIncome(
                "批量识别 已处理 2 收入 0\n账单详情 -13.93"
            )
        )
    }
}

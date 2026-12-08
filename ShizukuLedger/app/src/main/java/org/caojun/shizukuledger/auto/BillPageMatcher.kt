package org.caojun.shizukuledger.auto

/** 判断当前页面是否像一个可记账的支付成功页/账单详情页。 */
object BillPageMatcher {

    private val SUCCESS = listOf(
        "支付成功",
        "付款成功",
        "交易成功",
        "转账成功",
        "已支付"
    )

    private val DETAIL = listOf(
        "账单详情",
        "交易详情"
    )

    private val FAIL = listOf(
        "支付失败",
        "付款失败",
        "待支付",
        "已取消",
        "余额不足",
        "交易关闭"
    )

    private val MONEY = Regex(
        """[¥￥]\s*[+-]?\d+(?:,\d{3})*(?:\.\d{1,2})?"""
    )

    private val MONEY_PLAIN = Regex(
        """[+-]?\d+(?:,\d{3})*\.\d{1,2}"""
    )

    private val ORDER = Regex(
        """(?:订单号|交易单号|商户单号|订单编号)\s*[:：]?\s*([A-Za-z0-9]+)"""
    )

    private val TIME = Regex("""\d{1,2}:\d{2}(?::\d{2})?""")

    fun match(text: String): Boolean {
        if (text.isBlank()) return false
        if (FAIL.any(text::contains)) return false
        if (firstAmount(text) == null) return false
        return SUCCESS.any(text::contains) || DETAIL.any(text::contains)
    }

    fun firstAmount(text: String): String? {
        MONEY.find(text)?.let { return it.value }
        return MONEY_PLAIN.findAll(text)
            .firstOrNull { candidate ->
                val value = candidate.value
                value.length in 3..16 &&
                    !(value.length >= 7 && value.startsWith("20"))
            }
            ?.value
    }

    fun firstOrder(text: String): String? =
        ORDER.find(text)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

    /** 同一页面识别结果稳定：优先用金额+订单号+时间，缺失时退回文本前缀。 */
    fun fingerprint(pkg: String, text: String): String {
        val amount = firstAmount(text).orEmpty()
        val order = firstOrder(text).orEmpty()
        val time = TIME.find(text)?.value.orEmpty()
        val key = listOf(pkg, amount, order, time).joinToString("|")
        return if (amount.isNotBlank()) key else "$pkg|${text.take(160).hashCode()}"
    }
}

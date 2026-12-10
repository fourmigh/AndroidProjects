package org.caojun.autoledger.auto

import kotlin.math.abs
import kotlin.math.round

/**
 * 从 uiautomator 节点文本里按标签和位置提取账单字段，不依赖本地大模型。
 *
 * 支付宝账单详情是标签化布局；微信支付成功页主要靠“金额上方/下方的商户名”。
 * 规则只针对自用场景，字段缺失时返回 null 或留空，由确认页人工补齐。
 */
object RuleReceiptParser {

    private val MONEY_SYMBOL = Regex("""[¥￥]\s*[+-]?\d+(?:,\d{3})*(?:\.\d{1,2})?""")
    private val MONEY_SIGNED = Regex("""[+-]\s*\d+(?:,\d{3})*\.\d{1,2}""")
    private val MONEY_PLAIN = Regex("""\d+(?:,\d{3})*\.\d{1,2}""")
    private val DATE_TIME = Regex("""\d{4}-\d{2}-\d{2}\s+\d{1,2}:\d{2}(?::\d{2})?""")
    private val CN_DATE_TIME = Regex(
        """(\d{4})年(\d{1,2})月(\d{1,2})日\s*(\d{1,2}):(\d{2})(?::(\d{2}))?"""
    )
    private val ORDER_NO = Regex("""[A-Za-z0-9]{8,}""")
    private val NUMERIC = Regex("""^[+\-¥￥\d,.:\s]+$""")

    private val PAID_LABELS = listOf("实付金额", "实付", "付款金额", "支付金额", "实际支付")
    private val ORIGINAL_LABELS = listOf("订单金额", "商品金额", "原价", "订单总额")
    private val DISCOUNT_LABELS = listOf("优惠", "立减", "抵扣", "红包")
    private val MERCHANT_LABELS = listOf("收款方全称", "商户全称", "收款方", "交易对方", "商户名称", "收款人")
    private val TIME_LABELS = listOf("支付时间", "付款时间", "交易时间", "创建时间", "转账时间")
    private val METHOD_LABELS = listOf("付款方式", "支付方式", "付款账户")
    private val ORDER_LABELS = listOf("交易单号", "商户单号", "订单号", "订单编号", "交易流水号")

    private val NOISE = listOf(
        "账单详情", "账单管理", "我的消费图鉴", "账单分类",
        "交易成功", "支付成功", "付款成功", "转账成功",
        "订单金额", "付款方式", "支付方式", "商品说明",
        "收款方全称", "订单号", "商家订单号", "商户单号",
        "收单机构", "清算机构", "推荐服务", "查看购物详情",
        "返回", "标签", "请选择", "为您推荐", "计入收支",
        "备注", "添加", "查看往来记录", "对此订单有疑问",
        "商家可扫码退款或查询交易", "领银行卡立减金", "去查看"
    )

    fun parse(rawText: String, pkg: String): RuleReceipt? {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        val paid = (
            moneyAfterLabels(lines, PAID_LABELS)
                ?: firstSignedMoney(lines)
                ?: firstSymbolMoney(lines)
                ?: firstPlainMoney(lines)
            )
            ?.let { abs(it) }
            ?.takeIf { it >= 0.0 }
            ?: return null

        val originalRaw = moneyAfterLabels(lines, ORIGINAL_LABELS)?.let { abs(it) }
        val discountItems = moneyValuesAfterLabels(lines, DISCOUNT_LABELS)
            .map { abs(it) }
            .filter { it > 0.0 }
        val amounts = reconcileAmounts(paid, originalRaw, discountItems)

        val merchant = merchantNearAmount(lines) ?: valueAfterLabel(lines, MERCHANT_LABELS)
        val time = valueAfterLabel(lines, TIME_LABELS)?.let { normalizeTime(it) ?: it.trim() }
            ?: normalizeTime(rawText)
        val method = valueAfterLabel(lines, METHOD_LABELS)?.trim()
        val order = valueAfterLabel(lines, ORDER_LABELS)?.let { ORDER_NO.find(it)?.value }

        return RuleReceipt(
            amount = amounts.paid,
            discount = amounts.discount,
            originalAmount = amounts.original,
            storeName = merchant?.let(::cleanMerchant),
            paymentTime = time?.trim()?.takeIf { it.isNotEmpty() },
            paymentMethod = method?.takeIf { it.isNotEmpty() },
            orderNumber = order,
            rawText = rawText,
            sourceApp = sourceLabel(pkg)
        )
    }

    private data class Amounts(
        val paid: Double,
        val original: Double?,
        val discount: Double?
    )

    private fun reconcileAmounts(
        paid: Double,
        originalRaw: Double?,
        discountItems: List<Double>
    ): Amounts {
        val itemSum = discountItems
            .sum()
            .takeIf { it > 0.0 }
            ?.let(::round2)
        var original = originalRaw?.let(::round2)
        var discount = itemSum

        if (original != null) {
            val diff = round2(original - paid)
            if (diff > 0.005) {
                discount = if (itemSum != null && abs(itemSum - diff) <= 0.01) {
                    itemSum
                } else {
                    diff
                }
            } else {
                discount = null
            }
        } else if (discount != null) {
            original = round2(paid + discount)
        }

        return Amounts(
            paid = round2(paid),
            original = original,
            discount = discount
        )
    }

    private fun moneyValuesAfterLabels(
        lines: List<String>,
        labels: List<String>
    ): List<Double> {
        val values = mutableListOf<Double>()
        for ((index, line) in lines.withIndex()) {
            val label = labels.firstOrNull { line.contains(it) } ?: continue
            val at = line.indexOf(label)
            if (at < 0) continue
            if (isSellerOrderLabel(line, label)) continue
            val rest = line.substring(at + label.length).trim().trimStart(':', '：').trim()
            val value = parseMoney(rest) ?: parseMoney(lines.getOrNull(index + 1))
            if (value != null) values.add(value)
        }
        return values
    }

    private fun round2(value: Double): Double =
        round(value * 100.0) / 100.0

    private fun moneyAfterLabels(lines: List<String>, labels: List<String>): Double? {
        for ((index, line) in lines.withIndex()) {
            for (label in labels) {
                val at = line.indexOf(label)
                if (at < 0) continue
                if (isSellerOrderLabel(line, label)) continue
                val rest = line.substring(at + label.length).trim().trimStart(':', '：').trim()
                parseMoney(rest)?.let { return it }
                parseMoney(lines.getOrNull(index + 1))?.let { return it }
            }
        }
        return null
    }

    private fun valueAfterLabel(lines: List<String>, labels: List<String>): String? {
        for ((index, line) in lines.withIndex()) {
            for (label in labels) {
                val at = line.indexOf(label)
                if (at < 0) continue
                if (isSellerOrderLabel(line, label)) continue
                val rest = line.substring(at + label.length).trim().trimStart(':', '：').trim()
                if (rest.isNotEmpty() && !rest.matches(Regex("""\d{1,2}"""))) return rest
                val next = lines.getOrNull(index + 1)?.trim()
                if (!next.isNullOrEmpty()) return next
            }
        }
        return null
    }

    private fun isSellerOrderLabel(line: String, label: String): Boolean =
        label == "订单号" && (
            line.startsWith("商家订单号") ||
                line.startsWith("商户订单号") ||
                line.startsWith("商家订单编号")
            )

    private fun firstSignedMoney(lines: List<String>): Double? =
        lines.firstNotNullOfOrNull { line -> parseMoney(MONEY_SIGNED.find(line)?.value) }

    private fun firstSymbolMoney(lines: List<String>): Double? =
        lines.firstNotNullOfOrNull { line -> parseMoney(MONEY_SYMBOL.find(line)?.value) }

    private fun firstPlainMoney(lines: List<String>): Double? {
        var skipNext = false
        for (line in lines) {
            if (skipNext) {
                skipNext = false
                continue
            }
            if (line.containsAny(ORIGINAL_LABELS) || line.containsAny(DISCOUNT_LABELS)) {
                if (MONEY_PLAIN.find(line) == null) skipNext = true
                continue
            }
            val candidate = MONEY_PLAIN.find(line)?.value ?: continue
            if (candidate.length >= 7 && candidate.startsWith("20")) continue
            parseMoney(candidate)?.let { if (it > 0) return it }
        }
        return null
    }

    private fun merchantNearAmount(lines: List<String>): String? {
        val amountIndex = lines.indexOfFirst { line ->
            MONEY_SIGNED.containsMatchIn(line) || MONEY_SYMBOL.containsMatchIn(line)
        }
        if (amountIndex < 0) return null

        for (i in amountIndex - 1 downTo 0) {
            val candidate = merchantCandidate(lines[i]) ?: continue
            return candidate
        }
        for (i in amountIndex + 1 until lines.size) {
            val candidate = merchantCandidate(lines[i]) ?: continue
            return candidate
        }
        return null
    }

    private fun merchantCandidate(line: String): String? {
        val value = line.trim()
        if (value.isBlank()) return null
        if (NOISE.any(value::contains)) return null
        if (NUMERIC.matches(value)) return null
        return value
    }

    private fun cleanMerchant(value: String): String? {
        val cleaned = value.trim()
            .replace(Regex("""\s*\(\d{3}\*+.*?\)\s*"""), "")
            .trim()
        return cleaned.takeIf { it.isNotEmpty() }?.take(40)
    }

    private fun normalizeTime(text: String): String? {
        DATE_TIME.find(text)?.value?.let { return it }
        CN_DATE_TIME.find(text)?.let { match ->
            val year = match.groupValues[1].toInt()
            val month = match.groupValues[2].toInt()
            val day = match.groupValues[3].toInt()
            val hour = match.groupValues[4].toInt()
            val minute = match.groupValues[5].toInt()
            val second = match.groupValues[6].ifBlank { "0" }.toInt()
            return "%04d-%02d-%02d %02d:%02d:%02d"
                .format(year, month, day, hour, minute, second)
        }
        return null
    }

    private fun parseMoney(text: String?): Double? {
        if (text.isNullOrBlank()) return null
        val match = MONEY_SYMBOL.find(text)
            ?: MONEY_SIGNED.find(text)
            ?: MONEY_PLAIN.find(text)
            ?: return null
        return match.value
            .replace("¥", "")
            .replace("￥", "")
            .replace(",", "")
            .replace(" ", "")
            .toDoubleOrNull()
    }

    private fun String.containsAny(labels: List<String>): Boolean =
        labels.any { contains(it) }

    private fun sourceLabel(pkg: String): String = when (pkg) {
        "com.eg.android.AlipayGphone" -> "支付宝"
        "com.tencent.mm" -> "微信"
        else -> pkg
    }
}

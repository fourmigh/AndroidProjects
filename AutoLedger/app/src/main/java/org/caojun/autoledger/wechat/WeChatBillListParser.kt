package org.caojun.autoledger.wechat

import java.util.Calendar
import kotlin.math.round

/** 微信账单列表页里的一项，来自 WebView Button 的 contentDescription。 */
data class WeChatBillItem(
    val merchant: String,
    val amount: Double,
    val originalAmount: Double?,
    val paymentTime: String,
    val direction: String
)

/** 无障碍节点里需要的最小字段。 */
data class WeChatNode(
    val className: String,
    val text: String,
    val contentDescription: String
)

/**
 * 解析微信账单列表页。
 *
 * 列表项 contentDescription 形如：
 * 肯德基,12月6日8点38分,支出39.30元,原价39.90元,按钮。点按两次并按住可长按
 *
 * 分组标题 Button 的 text 形如：2026年12月
 */
object WeChatBillListParser {

    private val ITEM = Regex(
        """^(?<merchant>.+?),(?<month>\d{1,2})月(?<day>\d{1,2})日""" +
            """(?<hour>\d{1,2})点(?<minute>\d{1,2})分,""" +
            """(?<dir>支出|收入)(?<amount>[\d,]+(?:\.\d{1,2})?)元""" +
            """(?:,原价(?<original>[\d,]+(?:\.\d{1,2})?)元)?"""
    )

    private val GROUP = Regex("""^(?<year>\d{4})年(?<month>\d{1,2})月$""")

    fun parse(nodes: List<WeChatNode>): List<WeChatBillItem> {
        val items = mutableListOf<WeChatBillItem>()
        val now = Calendar.getInstance()
        var groupYear = now.get(Calendar.YEAR)
        var groupMonth = now.get(Calendar.MONTH) + 1

        for (node in nodes) {
            val text = node.text.trim()
            val desc = node.contentDescription.trim()

            val group = GROUP.find(text)
            if (group != null) {
                groupYear = group.groupValues[1].toInt()
                groupMonth = group.groupValues[2].toInt()
                continue
            }

            val match = ITEM.find(desc) ?: continue
            val groups = match.groups
            val month = groups["month"]?.value?.toIntOrNull() ?: continue
            val day = groups["day"]?.value?.toIntOrNull() ?: continue
            val hour = groups["hour"]?.value?.toIntOrNull() ?: continue
            val minute = groups["minute"]?.value?.toIntOrNull() ?: continue
            val amount = groups["amount"]?.value
                ?.replace(",", "")
                ?.toDoubleOrNull() ?: continue
            val original = groups["original"]?.value
                ?.replace(",", "")
                ?.toDoubleOrNull()
            val merchant = groups["merchant"]?.value?.trim().orEmpty()

            if (merchant.isEmpty() || amount <= 0.0) continue

            var year = groupYear
            if (month > groupMonth) year -= 1

            items.add(
                WeChatBillItem(
                    merchant = merchant,
                    amount = round2(amount),
                    originalAmount = original?.let(::round2),
                    paymentTime = "%04d-%02d-%02d %02d:%02d:00"
                        .format(year, month, day, hour, minute),
                    direction = groups["dir"]?.value ?: "支出"
                )
            )
        }
        return items
    }

    /** 取列表里第一条支出，收入账单当前模型不支持。 */
    fun firstExpense(nodes: List<WeChatNode>): WeChatBillItem? =
        parse(nodes).firstOrNull { it.direction == "支出" }

    private fun round2(value: Double): Double = round(value * 100.0) / 100.0
}

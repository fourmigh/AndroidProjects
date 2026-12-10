package org.caojun.autoledger.wechat

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.caojun.autoledger.Diagnostics
import org.caojun.autoledger.auto.AutoRecordNotifier
import org.caojun.autoledger.auto.BillPageMatcher
import org.caojun.autoledger.auto.RuleReceipt
import org.caojun.autoledger.auto.RuleReceiptParser
import kotlin.math.round

/**
 * 微信账单只读无障碍服务。
 *
 * 两条识别路径：
 * 1. 支付完成页 / 订单页：native 页面，节点可读，交给 RuleReceiptParser 提取完整字段；
 * 2. 账单列表页：WebView 节点树本身读不到，但 event.source 里的账单项 Button
 *    带有完整 contentDescription，由 WeChatBillListParser 解析。
 *
 * 只读，不点击，不上传。
 */
class WeChatBillAccessibilityService : AccessibilityService() {

    private companion object {
        private const val TAG = "AutoLedger/WeChat"
        private const val TARGET_PKG = "com.tencent.mm"
        private const val THROTTLE_MS = 100L
        private const val SAME_PAGE_COOLDOWN_MS = 3 * 60_000L
        private const val MAX_NODES = 4000
        private const val MAX_DEPTH = 60
        private const val SAME_ROW_GAP = 12
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lastAt = 0L
    private val processed = mutableMapOf<String, Long>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        Diagnostics.init(applicationContext)
        Diagnostics.log("wechat_a11y_connected")
        Log.i(TAG, "connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg != TARGET_PKG) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastAt < THROTTLE_MS) return
        lastAt = now

        Diagnostics.log(
            "wechat_event",
            "type" to event.eventType,
            "class" to event.className,
            "pkg" to pkg
        )

        val source = runCatching { event.source }.getOrNull()
        if (source == null) {
            Diagnostics.warn("wechat_event_no_source", "type" to event.eventType)
            return
        }
        val nodes = mutableListOf<WeChatNode>()
        val lines = mutableListOf<String>()
        try {
            collect(source, 0, nodes, lines)
        } finally {
            runCatching { source.recycle() }
        }
        Diagnostics.log("wechat_event_nodes", "nodes" to nodes.size, "lines" to lines.size)
        if (nodes.isEmpty()) return

        val rawText = lines.joinToString("\n")
        if (rawText.isBlank()) return

        // 1) 支付完成页 / 订单页：native 节点，走通用规则
        if (isPaymentPage(rawText)) {
            val fingerprint = BillPageMatcher.fingerprint(TARGET_PKG, rawText)
            if (isCoolingDown(fingerprint, now)) return
            processed[fingerprint] = now
            prune(now)

            val receipt = RuleReceiptParser.parse(rawText, TARGET_PKG)
            Diagnostics.raw(
                "wechat_payment_page",
                rawText,
                "amount" to receipt?.amount,
                "store" to receipt?.storeName,
                "order" to receipt?.orderNumber
            )
            if (receipt != null) {
                scope.launch { AutoRecordNotifier.handle(this@WeChatBillAccessibilityService, receipt, rawText, "微信") }
            } else {
                Diagnostics.warn("wechat_payment_parse_failed")
            }
            return
        }

        // 2) 账单列表页：解析账单项 contentDescription，只取第一条支出
        val item = WeChatBillListParser.firstExpense(nodes) ?: return
        val fingerprint = "list|${item.merchant}|${item.amount}|${item.paymentTime}"
        if (isCoolingDown(fingerprint, now)) return
        processed[fingerprint] = now
        prune(now)

        val itemRaw = nodes.firstOrNull {
            it.contentDescription.isNotBlank() && it.contentDescription.contains(item.merchant)
        }?.contentDescription ?: rawText
        val receipt = item.toReceipt(itemRaw)
        Diagnostics.raw(
            "wechat_list_page",
            itemRaw,
            "amount" to receipt.amount,
            "store" to receipt.storeName,
            "time" to receipt.paymentTime
        )
        scope.launch { AutoRecordNotifier.handle(this@WeChatBillAccessibilityService, receipt, itemRaw, "微信") }
    }

    private fun isCoolingDown(fingerprint: String, now: Long): Boolean {
        val last = processed[fingerprint] ?: return false
        return now - last < SAME_PAGE_COOLDOWN_MS
    }

    private fun prune(now: Long) {
        processed.entries.removeAll { now - it.value >= SAME_PAGE_COOLDOWN_MS }
    }

    private fun isPaymentPage(text: String): Boolean {
        if (BillPageMatcher.match(text)) return true
        val hasOrder = text.contains("交易单号") || text.contains("商户单号") || text.contains("订单号")
        val hasMethod = text.contains("支付方式") || text.contains("付款方式")
        return (hasOrder || hasMethod) && BillPageMatcher.firstAmount(text) != null
    }

    private fun collect(
        node: AccessibilityNodeInfo,
        depth: Int,
        nodes: MutableList<WeChatNode>,
        lines: MutableList<String>
    ) {
        if (depth > MAX_DEPTH || nodes.size >= MAX_NODES) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() || desc.isNotEmpty()) {
            nodes.add(
                WeChatNode(
                    className = node.className?.toString().orEmpty(),
                    text = text,
                    contentDescription = desc
                )
            )
            if (text.isNotEmpty()) lines.add(text)
            if (desc.isNotEmpty() && desc != text) lines.add(desc)
        }

        for (i in 0 until node.childCount) {
            node.getChild(i)?.let {
                collect(it, depth + 1, nodes, lines)
                it.recycle()
            }
        }
    }

    private fun WeChatBillItem.toReceipt(rawText: String): RuleReceipt {
        val discount = originalAmount
            ?.let { round2(it - amount) }
            ?.takeIf { it > 0.005 }
        return RuleReceipt(
            amount = amount,
            discount = discount,
            originalAmount = originalAmount,
            storeName = merchant,
            paymentTime = paymentTime,
            paymentMethod = null,
            orderNumber = null,
            rawText = rawText,
            sourceApp = "微信"
        )
    }

    private fun round2(value: Double): Double = round(value * 100.0) / 100.0

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

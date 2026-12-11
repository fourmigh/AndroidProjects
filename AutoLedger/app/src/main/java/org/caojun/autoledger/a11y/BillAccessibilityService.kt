package org.caojun.autoledger.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
import org.caojun.autoledger.wechat.WeChatBillListParser
import org.caojun.autoledger.wechat.WeChatBillItem
import org.caojun.autoledger.wechat.WeChatNode
import kotlin.math.round

/**
 * 账单页面只读无障碍服务，同时服务支付宝和微信。
 *
 * 微信：
 *  - 支付完成页/订单页：节点可读，交给 RuleReceiptParser；
 *  - 账单列表页：WebView 根节点为空，用 event.source 里的账单项 contentDescription。
 *
 * 支付宝：
 *  - 批量导入时由 AlipayBatchService 主动读取 rootInActiveWindow 节点快照；
 *  - 这里只提供 dump，不做自动识别。
 *
 * 只读，不点击，不上传。
 */
class BillAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "AutoLedger/A11y"
        private const val WECHAT_PKG = "com.tencent.mm"
        private const val THROTTLE_MS = 100L
        private const val SAME_PAGE_COOLDOWN_MS = 3 * 60_000L
        private const val MAX_NODES = 4000
        private const val MAX_DEPTH = 60
        private const val TAP_DURATION_MS = 40

        @Volatile
        var instance: BillAccessibilityService? = null
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lastAt = 0L
    private val processed = mutableMapOf<String, Long>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Diagnostics.init(applicationContext)
        Diagnostics.log("bill_a11y_connected")
        Log.i(TAG, "connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        // 支付宝只提供节点快照，不在这里做自动识别。
        if (pkg != WECHAT_PKG) return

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
            val fingerprint = BillPageMatcher.fingerprint(WECHAT_PKG, rawText)
            if (isCoolingDown(fingerprint, now)) return
            processed[fingerprint] = now
            prune(now)

            val receipt = RuleReceiptParser.parse(rawText, WECHAT_PKG)
            Diagnostics.raw(
                "wechat_payment_page",
                rawText,
                "amount" to receipt?.amount,
                "store" to receipt?.storeName,
                "order" to receipt?.orderNumber
            )
            if (receipt != null) {
                scope.launch { AutoRecordNotifier.handle(this@BillAccessibilityService, receipt, rawText, "微信") }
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
        scope.launch { AutoRecordNotifier.handle(this@BillAccessibilityService, receipt, itemRaw, "微信") }
    }

    /** 当前焦点窗口包名，取不到返回 null。 */
    fun currentPackage(): String? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        return try {
            root.packageName?.toString()
        } finally {
            runCatching { root.recycle() }
        }
    }

    /** 点击屏幕坐标，用无障碍手势注入，不依赖 Shizuku。 */
    fun tapAt(x: Int, y: Int): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return dispatch(path, TAP_DURATION_MS)
    }

    /** 滑动，用无障碍手势注入，不依赖 Shizuku。 */
    fun swipeAt(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        return dispatch(path, durationMs.coerceAtLeast(TAP_DURATION_MS))
    }

    /** 返回键。 */
    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    /** 列表向下滚一屏（看更早的账单）。 */
    fun scrollForward(): Boolean = scrollNode(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)

    /** 列表向上滚一屏（回顶部）。 */
    fun scrollBackward(): Boolean = scrollNode(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)

    private fun scrollNode(action: Int): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            val target = findLargestScrollable(root) ?: return false
            target.performAction(action)
        } finally {
            runCatching { root.recycle() }
        }
    }

    private fun findLargestScrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0L
        val rect = Rect()

        fun visit(current: AccessibilityNodeInfo) {
            if (current.isScrollable) {
                current.getBoundsInScreen(rect)
                val area = rect.width().toLong() * rect.height()
                if (area > bestArea) {
                    best = current
                    bestArea = area
                }
            }
            for (i in 0 until current.childCount) {
                current.getChild(i)?.let {
                    visit(it)
                    it.recycle()
                }
            }
        }
        visit(node)
        return best
    }

    private fun dispatch(path: Path, durationMs: Int): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0,
                    durationMs.toLong()
                )
            )
            .build()
        val callback = object : GestureResultCallback() {
            override fun onCompleted(description: GestureDescription?) {
                ok = true
                latch.countDown()
            }

            override fun onCancelled(description: GestureDescription?) {
                ok = false
                latch.countDown()
            }
        }
        val dispatched = runCatching { dispatchGesture(gesture, callback, null) }
            .getOrDefault(false)
        if (!dispatched) {
            Diagnostics.warn("a11y_gesture_failed", "reason" to "DISPATCH")
            return false
        }
        val finished = latch.await(durationMs + 2_000L, TimeUnit.MILLISECONDS)
        if (!finished) Diagnostics.warn("a11y_gesture_timeout")
        return ok
    }

    /** 给支付宝批量导入读取当前活动窗口节点，格式与 uiautomator dump 一致。 */
    fun dumpCurrentWindow(): String? = dumpOnMain()

    private fun dumpOnMain(): String? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        return try {
            val sb = StringBuilder()
            sb.append("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n")
            sb.append("<hierarchy rotation=\"0\">\n")
            writeNode(root, 0, sb)
            sb.append("</hierarchy>\n")
            sb.toString()
        } catch (t: Throwable) {
            Log.w(TAG, "dumpCurrentWindow failed", t)
            null
        } finally {
            runCatching { root.recycle() }
        }
    }

    private fun writeNode(node: AccessibilityNodeInfo, depth: Int, sb: StringBuilder) {
        if (depth > MAX_DEPTH) return
        val bounds = Rect().also(node::getBoundsInScreen)
        sb.append("  ".repeat(depth + 1))
            .append("<node")
            .append(" text=\"").append(escape(node.text?.toString().orEmpty())).append("\"")
            .append(" content-desc=\"").append(escape(node.contentDescription?.toString().orEmpty())).append("\"")
            .append(" class=\"").append(node.className?.toString().orEmpty()).append("\"")
            .append(" package=\"").append(node.packageName?.toString().orEmpty()).append("\"")
            .append(" clickable=\"").append(node.isClickable).append("\"")
            .append(" scrollable=\"").append(node.isScrollable).append("\"")
            .append(" bounds=\"[").append(bounds.left).append(",").append(bounds.top)
            .append("][").append(bounds.right).append(",").append(bounds.bottom).append("]\"")
            .append(">\n")

        for (i in 0 until node.childCount) {
            node.getChild(i)?.let {
                writeNode(it, depth + 1, sb)
                it.recycle()
            }
        }

        sb.append("  ".repeat(depth + 1)).append("</node>\n")
    }

    private fun escape(value: String): String = value
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\n", " ")
        .replace("\r", "")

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
        if (instance === this) instance = null
        scope.cancel()
        super.onDestroy()
    }
}

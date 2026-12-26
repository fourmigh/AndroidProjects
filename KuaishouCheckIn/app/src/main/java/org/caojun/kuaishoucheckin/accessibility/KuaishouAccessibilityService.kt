package org.caojun.kuaishoucheckin.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 只读探测用的无障碍服务：导出当前活动窗口的节点文字、bounds 和可点击信息。
 *
 * 目前不参与正式自动化执行，只用于验证快手 WebView 任务页是否暴露了
 * 可用的无障碍节点；验证通过后再接入 ScreenScanner。
 */
class KuaishouAccessibilityService : AccessibilityService() {

    data class NodeDump(
        val depth: Int,
        val packageName: String,
        val className: String,
        val viewId: String,
        val text: String,
        val contentDesc: String,
        val clickable: Boolean,
        val visible: Boolean,
        val bounds: Rect
    ) {
        val label: String get() = text.ifBlank { contentDesc }
        val hasLabel: Boolean get() = label.isNotBlank()

        fun toLine(): String = buildString {
            append("  ".repeat(depth.coerceAtMost(12)))
            append("[").append(bounds.left).append(",").append(bounds.top)
            append("][").append(bounds.right).append(",").append(bounds.bottom).append("]")
            if (clickable) append(" click")
            if (!visible) append(" invisible")
            append(" ").append(className.substringAfterLast('.'))
            if (text.isNotBlank()) append(" text=\"").append(escape(text)).append("\"")
            if (contentDesc.isNotBlank()) append(" desc=\"").append(escape(contentDesc)).append("\"")
            if (viewId.isNotBlank()) append(" id=\"").append(viewId).append("\"")
        }

        private fun escape(value: String): String =
            value.replace("\n", "\\n").replace("\"", "\\\"")
    }

    data class Snapshot(
        val packageName: String,
        val windowTitle: String,
        val nodes: List<NodeDump>
    ) {
        val labelledNodes: List<NodeDump> get() = nodes.filter { it.hasLabel }
        val clickableLabelledNodes: List<NodeDump> get() = nodes.filter { it.hasLabel && it.clickable }

        fun toReport(): String = buildString {
            appendLine("package=$packageName")
            appendLine("windowTitle=$windowTitle")
            appendLine("nodes=${nodes.size}")
            appendLine("labelledNodes=${labelledNodes.size}")
            appendLine("clickableLabelledNodes=${clickableLabelledNodes.size}")
            appendLine("---- labelled nodes ----")
            labelledNodes.forEach { appendLine(it.toLine()) }
            appendLine("---- full tree ----")
            nodes.forEach { appendLine(it.toLine()) }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            _connected.value = false
        }
        super.onDestroy()
    }

    private fun captureOnMain(): Snapshot? {
        val root = rootInActiveWindow ?: return null
        val nodes = mutableListOf<NodeDump>()
        val maxNodes = 1500
        val maxDepth = 40

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || nodes.size >= maxNodes || depth > maxDepth) return
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            nodes.add(
                NodeDump(
                    depth = depth,
                    packageName = node.packageName?.toString().orEmpty(),
                    className = node.className?.toString().orEmpty(),
                    viewId = node.viewIdResourceName.orEmpty(),
                    text = node.text?.toString().orEmpty().trim(),
                    contentDesc = node.contentDescription?.toString().orEmpty().trim(),
                    clickable = node.isClickable,
                    visible = node.isVisibleToUser,
                    bounds = bounds
                )
            )
            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                visit(child, depth + 1)
            }
        }

        visit(root, 0)
        return Snapshot(
            packageName = root.packageName?.toString().orEmpty(),
            windowTitle = root.window?.title?.toString().orEmpty(),
            nodes = nodes
        )
    }

    companion object {
        @Volatile
        private var instance: KuaishouAccessibilityService? = null
        private val mainHandler = Handler(Looper.getMainLooper())
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected

        fun isConnected(): Boolean = instance != null

        fun capture(): Snapshot? {
            val service = instance ?: return null
            if (Looper.myLooper() == Looper.getMainLooper()) {
                return service.captureOnMain()
            }
            var result: Snapshot? = null
            val latch = CountDownLatch(1)
            mainHandler.post {
                result = runCatching { service.captureOnMain() }.getOrNull()
                latch.countDown()
            }
            latch.await(3, TimeUnit.SECONDS)
            return result
        }
    }
}

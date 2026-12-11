package org.caojun.autoledger.auto.batch

import java.time.YearMonth
import kotlin.math.abs
import org.caojun.autoledger.Diagnostics
import org.caojun.autoledger.auto.UiBounds
import org.caojun.autoledger.auto.UiNode

data class BatchRow(
    val bounds: UiBounds,
    val signature: String,
    val text: String
)

/**
 * 支付宝账单列表的 UI 结构启发式。
 * 只依赖 bill list 的通用特征：可滚动容器、包含金额的可点击行、详情页锚点。
 */
object AlipayBatchProfile {

    const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"

    private const val MAX_ROWS = 40
    private val DETAIL_ANCHORS = listOf(
        "账单详情",
        "账单管理",
        "创建时间",
        "商品说明",
        "查看往来记录",
        "对此订单有疑问",
        "订单号",
        "交易成功",
        "付款方式"
    )
    private val SUMMARY_MARKERS = listOf(
        "月度小结",
        "支出分类",
        "省钱建议",
        "月支出均值",
        "本月已解锁",
        "有投资理财交易"
    )
    private val SUMMARY_ROW_MARKERS = listOf(
        "查看统计",
        "收支分析",
        "月度小结",
        "支出分类",
        "省钱建议",
        "月支出均值"
    )
    private val SUMMARY_COUNT = Regex("""共\s*\d+\s*笔""")
    private val MONEY = Regex(
        """[+-]\s*[¥￥]?\s*\d+(?:,\d{3})*\.\d{1,2}""" +
            """|[¥￥]\s*\d+(?:,\d{3})*(?:\.\d{1,2})?""" +
            """|\d+(?:,\d{3})*\.\d{1,2}"""
    )
    private val YEAR_MONTH = Regex("""(\d{4})\s*年\s*(\d{1,2})\s*月""")
    private val YEAR_MONTH_DASH = Regex("""(\d{4})[-/.](\d{1,2})(?!\d)""")
    private val MONTH_ONLY = Regex("""^(\d{1,2})\s*月(?:份)?(?:账单)?$""")
    private val MONTH_HEADING = Regex("""^(\d{1,2})\s*月(?:份)?(?:账单)?""")
    private val ROW_FULL_DATE = Regex("""(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})""")
    private val ROW_MONTH_DAY = Regex("""(?<![\d.])(\d{1,2})-(\d{1,2})(?![\d.])""")
    private val ROW_MONTH_DAY_CN = Regex("""(\d{1,2})月(\d{1,2})日""")

    /**
     * 从账单列表行文本里取月份，用于判断是否已经滚出目标月。
     * 支持 "12-09"、"12月11日"，不认 "11月-电费" 这类商户名。
     */
    fun rowMonth(text: String): Int? {
        ROW_FULL_DATE.find(text)?.let {
            val month = it.groupValues[2].toIntOrNull() ?: return@let
            if (month in 1..12) return month
        }
        ROW_MONTH_DAY_CN.find(text)?.let {
            val month = it.groupValues[1].toIntOrNull() ?: return@let
            if (month in 1..12) return month
        }
        ROW_MONTH_DAY.find(text)?.let {
            val month = it.groupValues[1].toIntOrNull() ?: return@let
            if (month in 1..12) return month
        }
        return null
    }

    fun findRows(root: UiNode, density: Float): List<BatchRow> {
        val listBounds = root.bounds ?: findScrollable(root) ?: return emptyList()
        if (listBounds.width <= 0 || listBounds.height <= 0) return emptyList()
        if (isSummaryPage(root.allTexts().joinToString(" "))) return emptyList()

        val minHeight = 40f * density
        val maxHeight = 320f * density
        val rows = mutableListOf<BatchRow>()
        val seen = mutableSetOf<String>()

        fun add(bounds: UiBounds, text: String) {
            val signature = normalize(text)
            if (signature.isBlank() || !seen.add(signature)) return
            rows.add(BatchRow(bounds, signature, text))
        }

        val clickableNodes = mutableListOf<UiNode>()
        fun visit(node: UiNode) {
            val bounds = node.bounds
            if (bounds != null && bounds.width > 0 && bounds.height > 0 &&
                listBounds.contains(bounds) &&
                (node.clickable || !node.contentDesc.isNullOrBlank())
            ) {
                clickableNodes.add(node)
            }
            node.children.forEach(::visit)
        }
        visit(root)
        Diagnostics.log(
            "alipay_find_rows",
            "clickable" to clickableNodes.size,
            "texts" to root.allTexts().size
        )

        for (node in clickableNodes) {
            val bounds = node.bounds ?: continue
            if (bounds.height < minHeight || bounds.height > maxHeight) continue
            if (bounds.width < listBounds.width * 0.5f) continue
            val text = node.allTexts().joinToString(" ")
            if (!MONEY.containsMatchIn(text)) continue
            add(bounds, text)
        }

        if (rows.isEmpty()) {
            addRowFromLeafText(root, listBounds, density, ::add)
        }

        return rows.sortedBy { it.bounds.top }.take(MAX_ROWS)
    }

    /** 部分列表没有可点击行节点，只暴露金额文本；按纵坐标把相邻文本聚成一行。 */
    private fun addRowFromLeafText(
        root: UiNode,
        listBounds: UiBounds,
        density: Float,
        add: (UiBounds, String) -> Unit
    ) {
        data class Group(var bounds: UiBounds, val texts: MutableList<String>)

        val groups = mutableListOf<Group>()
        val tolerance = 24f * density

        fun collect(node: UiNode) {
            val bounds = node.bounds
            val text = node.text?.trim()
            if (bounds != null && !text.isNullOrEmpty() && listBounds.contains(bounds) &&
                MONEY.containsMatchIn(text)
            ) {
                val group = groups.firstOrNull { abs(it.bounds.centerY - bounds.centerY) <= tolerance }
                if (group == null) {
                    groups.add(Group(bounds, mutableListOf(text)))
                } else {
                    group.bounds = group.bounds.union(bounds)
                    group.texts.add(text)
                }
            }
            node.children.forEach(::collect)
        }
        collect(root)

        groups.forEach { add(it.bounds, it.texts.joinToString(" ")) }
    }

    fun findScrollable(root: UiNode): UiBounds? {
        var best: UiBounds? = null
        fun visit(node: UiNode) {
            val bounds = node.bounds
            if (node.scrollable && bounds != null && bounds.area > (best?.area ?: 0L)) {
                best = bounds
            }
            node.children.forEach(::visit)
        }
        visit(root)
        return best
    }

    fun isDetailPage(root: UiNode): Boolean {
        val texts = root.allTexts().joinToString(" ")
        return !isSummaryPage(texts) && containsDetailText(texts)
    }

    fun containsDetailText(text: String): Boolean =
        DETAIL_ANCHORS.any { text.contains(it) }

    fun isSummaryPage(text: String): Boolean =
        SUMMARY_MARKERS.any { text.contains(it) }

    fun isSummaryRow(text: String): Boolean =
        SUMMARY_ROW_MARKERS.any { text.contains(it) } ||
            SUMMARY_COUNT.containsMatchIn(text)

    /** 只在屏幕上部找月份标题，避免把列表中的日期误当成月份。 */
    fun monthFromRoot(root: UiNode, screenHeight: Int): YearMonth? {
        var result: YearMonth? = null
        val maxTop = screenHeight * 0.5f

        fun visit(node: UiNode) {
            if (result != null) return
            val bounds = node.bounds
            val text = node.text?.trim()?.takeIf { it.isNotEmpty() }
                ?: node.contentDesc?.trim()?.takeIf { it.isNotEmpty() }
            if (bounds != null && text != null && text.length <= 32 && bounds.top <= maxTop) {
                parseMonth(text)?.let {
                    result = it
                    return
                }
            }
            node.children.forEach(::visit)
        }
        visit(root)
        return result
    }

    internal fun parseMonth(text: String): YearMonth? {        YEAR_MONTH.find(text)?.let {
            val year = it.groupValues[1].toIntOrNull() ?: return null
            val month = it.groupValues[2].toIntOrNull() ?: return null
            if (year in 2000..2100 && month in 1..12) return YearMonth.of(year, month)
        }
        YEAR_MONTH_DASH.find(text)?.let {
            val year = it.groupValues[1].toIntOrNull() ?: return null
            val month = it.groupValues[2].toIntOrNull() ?: return null
            if (year in 2000..2100 && month in 1..12) return YearMonth.of(year, month)
        }
        if (text.contains("本月") || text.contains("当月")) return YearMonth.now()
        val monthMatch = MONTH_ONLY.matchEntire(text) ?: MONTH_HEADING.find(text)
        monthMatch?.let {
            val month = it.groupValues[1].toIntOrNull() ?: return null
            if (month in 1..12) return YearMonth.of(YearMonth.now().year, month)
        }
        return null
    }

    private fun normalize(text: String): String = text.replace(Regex("\\s+"), " ").trim()
}

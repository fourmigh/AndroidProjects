package org.caojun.shizukuledger.auto

import kotlin.math.abs

/**
 * 把 uiautomator dump 的节点树转成与 OCR 相近的逐行文本：
 * 按 bounds 从上到下、从左到右排序，同一行的节点合并。
 */
object NodeTextExtractor {

    private const val SAME_ROW_GAP = 12

    fun extract(xml: String): String {
        val root = UiTreeParser.parse(xml) ?: return ""
        val items = mutableListOf<Item>()
        collect(root, items)
        if (items.isEmpty()) return ""

        val rows = mutableListOf<MutableList<Item>>()
        for (item in items.sortedWith(compareBy({ it.top }, { it.left }))) {
            val lastRow = rows.lastOrNull()
            if (lastRow != null && abs(item.top - lastRow.first().top) <= SAME_ROW_GAP) {
                lastRow.add(item)
            } else {
                rows.add(mutableListOf(item))
            }
        }

        return rows
            .map { row -> row.sortedBy { it.left }.joinToString(" ") { it.text } }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")
    }

    private fun collect(node: UiNode, out: MutableList<Item>) {
        val text = node.text?.trim().orEmpty()
            .ifBlank { node.contentDesc?.trim().orEmpty() }
        val bounds = node.bounds
        if (text.isNotBlank() && bounds != null && bounds.width > 0 && bounds.height > 0) {
            out.add(Item(text, bounds.top, bounds.left))
        }
        node.children.forEach { collect(it, out) }
    }

    private data class Item(
        val text: String,
        val top: Int,
        val left: Int
    )
}

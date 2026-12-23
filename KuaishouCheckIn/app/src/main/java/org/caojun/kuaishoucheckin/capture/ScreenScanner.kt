package org.caojun.kuaishoucheckin.capture

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.roundToInt
import org.caojun.ai.ocr.api.OcrEngine
import org.caojun.kuaishoucheckin.logic.Bounds
import org.caojun.kuaishoucheckin.logic.Rules
import org.caojun.kuaishoucheckin.logic.ScreenElement
import org.caojun.shizuku.automation.ShizukuUiAutomationSession

data class ScreenScan(
    val elements: List<ScreenElement>,
    val uiCount: Int,
    val ocrCount: Int,
    val ocrError: String?,
    val screenWidth: Int,
    val screenHeight: Int
)

/**
 * 读取当前屏幕文字：UI 树 + 截图 OCR 合并。
 *
 * 快手部分页面使用自定义绘制/WebView，UI 树可能拿不到倒计时和任务标题，
 * 因此实际执行时每次扫描都带 OCR；UI 树优先用于去重（保留 clickable 信息）。
 */
class ScreenScanner(
    private val session: ShizukuUiAutomationSession,
    private val ocrEngine: OcrEngine,
    private val ownPackage: String,
    private val density: Float
) {

    suspend fun scan(useOcr: Boolean = true): ScreenScan {
        val uiElements = runCatching { collectUiTree() }.getOrDefault(emptyList())
        var ocrElements: List<ScreenElement> = emptyList()
        var ocrError: String? = null
        var width = 0
        var height = 0

        if (useOcr) {
            val screenshot = runCatching { session.screenshot() }.getOrNull()
            if (screenshot == null) {
                ocrError = "截图失败"
            } else {
                width = screenshot.width
                height = screenshot.height
                try {
                    ocrElements = collectOcr(screenshot)
                } catch (t: Throwable) {
                    ocrError = t.message ?: t.javaClass.simpleName
                } finally {
                    if (!screenshot.isRecycled) screenshot.recycle()
                }
            }
        }

        val merged = dedupe(uiElements + ocrElements)
            .sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
            .take(MAX_ITEMS)

        return ScreenScan(
            elements = merged,
            uiCount = uiElements.size,
            ocrCount = ocrElements.size,
            ocrError = ocrError,
            screenWidth = width,
            screenHeight = height
        )
    }

    private suspend fun collectUiTree(): List<ScreenElement> {
        val xml = session.dumpUi() ?: return emptyList()
        val root = UiTreeParser.parse(xml) ?: return emptyList()
        val result = mutableListOf<ScreenElement>()

        fun visit(node: UiNode) {
            if (node.packageName == ownPackage) return
            val bounds = node.bounds
            val label = node.text?.replace('\n', ' ')?.trim()?.takeIf { it.isNotEmpty() }
                ?: node.contentDesc?.replace('\n', ' ')?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { stripAccessibilitySuffix(it) }
            if (bounds != null && label != null) {
                val cleaned = label.trim()
                if (cleaned.length <= MAX_TEXT_LENGTH &&
                    bounds.width > 0 &&
                    bounds.height > 0
                ) {
                    result.add(
                        ScreenElement(
                            text = cleaned,
                            bounds = bounds,
                            clickable = node.clickable,
                            fromOcr = false
                        )
                    )
                }
            }
            node.children.forEach { visit(it) }
        }

        visit(root)
        return dedupe(result)
    }

    private suspend fun collectOcr(bitmap: Bitmap): List<ScreenElement> {
        val results = ocrEngine.detect(bitmap)
        val result = mutableListOf<ScreenElement>()
        for (item in results) {
            val text = item.text.replace('\n', ' ').trim()
            if (text.isEmpty() || text.length > MAX_TEXT_LENGTH) continue
            val left = item.box.left.roundToInt()
            val top = item.box.top.roundToInt()
            val right = item.box.right.roundToInt()
            val bottom = item.box.bottom.roundToInt()
            if (right <= left || bottom <= top) continue
            result.add(
                ScreenElement(
                    text = text,
                    bounds = Bounds(left, top, right, bottom),
                    clickable = false,
                    fromOcr = true
                )
            )
        }
        return dedupe(result)
    }

    private fun dedupe(elements: List<ScreenElement>): List<ScreenElement> {
        val tolX = 45f * density
        val tolY = 18f * density
        val result = mutableListOf<ScreenElement>()

        for (element in elements) {
            val normalized = Rules.compact(element.text)
            if (normalized.isEmpty()) continue
            val duplicate = result.any { existing ->
                val existingText = Rules.compact(existing.text)
                if (existingText.isEmpty()) return@any false
                val closeX = abs(existing.bounds.centerX - element.bounds.centerX) <= tolX
                val closeY = abs(existing.bounds.centerY - element.bounds.centerY) <= tolY
                if (!closeX || !closeY) return@any false
                existingText == normalized ||
                    existingText.contains(normalized) ||
                    normalized.contains(existingText)
            }
            if (!duplicate) result.add(element)
        }
        return result
    }

    /** 部分控件的 content-desc 会带上“按钮/双击激活”等无障碍后缀，去掉后再参与规则匹配。 */
    private fun stripAccessibilitySuffix(raw: String): String {
        val suffixes = listOf(
            "，按钮", "、按钮", ",按钮", ", 按钮", " 按钮", "按钮",
            "，双击激活", ",双击激活", "双击激活", "双击即可激活"
        )
        var text = raw.trim()
        var changed = true
        while (changed) {
            changed = false
            for (suffix in suffixes) {
                if (text.endsWith(suffix) && text.length > suffix.length) {
                    text = text.removeSuffix(suffix).trim()
                    changed = true
                    break
                }
            }
        }
        return text.ifEmpty { raw }
    }

    companion object {
        const val MAX_ITEMS = 240
        private const val MAX_TEXT_LENGTH = 80
    }
}

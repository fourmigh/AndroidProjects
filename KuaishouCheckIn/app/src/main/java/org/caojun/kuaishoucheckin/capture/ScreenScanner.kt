package org.caojun.kuaishoucheckin.capture

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.roundToInt
import org.caojun.ai.ocr.api.OcrEngine
import org.caojun.kuaishoucheckin.accessibility.KuaishouAccessibilityService
import org.caojun.kuaishoucheckin.automation.AppConfig
import org.caojun.kuaishoucheckin.logic.Bounds
import org.caojun.kuaishoucheckin.logic.CountdownParser
import org.caojun.kuaishoucheckin.logic.Rules
import org.caojun.kuaishoucheckin.logic.ScreenElement
import org.caojun.shizuku.automation.ShizukuUiAutomationSession

data class ScreenScan(
    val elements: List<ScreenElement>,
    val uiCount: Int,
    val ocrCount: Int,
    val accessibilityCount: Int = 0,
    val ocrError: String?,
    val screenWidth: Int,
    val screenHeight: Int
)

/**
 * 读取当前屏幕文字：UI 树 + 截图 OCR 合并。
 *
 * 快手任务页是持续有动画的 WebView，`uiautomator dump` 经常要等十几秒后
 * 报 “could not get idle state”，所以正常扫描以截图 OCR 为主、速度更快；
 * 只有截图或 OCR 失败时才回退到 UI 树（`uiautomator dump`）。
 * 这样也避免扫描被 WebView 的持续动画拖住。
 */
class ScreenScanner(
    private val session: ShizukuUiAutomationSession,
    private val ocrEngine: OcrEngine,
    private val ownPackage: String,
    private val density: Float
) {

    suspend fun scan(useOcr: Boolean = true): ScreenScan {
        var uiElements: List<ScreenElement> = emptyList()
        var ocrElements: List<ScreenElement> = emptyList()
        var ocrError: String? = null
        var width = 0
        var height = 0

        if (useOcr) {
            val screenshot = runCatching { session.screenshot() }.getOrNull()
            if (screenshot == null) {
                ocrError = "截图失败"
                uiElements = runCatching { collectUiTree() }.getOrDefault(emptyList())
            } else {
                width = screenshot.width
                height = screenshot.height
                try {
                    ocrElements = collectOcr(screenshot)
                    // 整屏长边会被 OCR 检测模型缩到 640，角落里的“倒计时 34:00”
                    // 这种小号悬浮标容易漏检。整屏没找到倒计时时，分别裁剪左上角和
                    // 右上角区域（广告倒计时常在左上角，视频任务倒计时常在右上角）
                    // 再识别一次。
                    if (CountdownParser.extract(ocrElements) == null && width > 0 && height > 0) {
                        val cropBottom = (height * 0.30f).toInt().coerceAtLeast(1)
                        val cropWidth = (width * 0.38f).toInt().coerceAtLeast(1)
                        val cropLefts = listOf(0, (width - cropWidth).coerceAtLeast(0))
                        for (cropLeft in cropLefts) {
                            val actualWidth = cropWidth.coerceAtMost(width - cropLeft)
                            if (actualWidth <= 0) continue
                            val crop = runCatching {
                                Bitmap.createBitmap(screenshot, cropLeft, 0, actualWidth, cropBottom)
                            }.getOrNull() ?: continue
                            try {
                                val cornerElements = collectOcr(crop, cropLeft, 0)
                                ocrElements = dedupe(ocrElements + cornerElements)
                            } finally {
                                if (!crop.isRecycled) crop.recycle()
                            }
                        }
                    }
                } catch (t: Throwable) {
                    ocrError = t.message ?: t.javaClass.simpleName
                    uiElements = runCatching { collectUiTree() }.getOrDefault(emptyList())
                } finally {
                    if (!screenshot.isRecycled) screenshot.recycle()
                }
            }
        } else {
            uiElements = runCatching { collectUiTree() }.getOrDefault(emptyList())
        }

        // 无障碍节点树只在任务页/方式选择弹窗等可识别的任务界面启用，
        // 广告、视频信息流仍走 OCR，避免信息流页面的大量节点干扰倒计时/页面判断。
        val accessibilityElements = collectAccessibility(width, height)
        val merged = dedupe(accessibilityElements + uiElements + ocrElements)
            .sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
            .take(MAX_ITEMS)

        return ScreenScan(
            elements = merged,
            uiCount = uiElements.size,
            ocrCount = ocrElements.size,
            accessibilityCount = accessibilityElements.size,
            ocrError = ocrError,
            screenWidth = width,
            screenHeight = height
        )
    }

    private fun collectAccessibility(width: Int, height: Int): List<ScreenElement> {
        if (!KuaishouAccessibilityService.isConnected()) return emptyList()
        val snapshot = runCatching { KuaishouAccessibilityService.capture() }.getOrNull()
            ?: return emptyList()
        if (snapshot.packageName != AppConfig.TARGET_PACKAGE) return emptyList()

        val visibleLabelled = snapshot.labelledNodes.filter { it.visible }
        val looksLikeTaskUi = visibleLabelled.any { node ->
            val text = Rules.normalize(node.label)
            TASK_UI_CUES.any { text.contains(it) }
        }
        if (!looksLikeTaskUi) return emptyList()

        return visibleLabelled.mapNotNull { node ->
            if (node.packageName == ownPackage) return@mapNotNull null
            val label = node.label.replace('\n', ' ').trim()
            if (label.isEmpty() || label.length > MAX_TEXT_LENGTH) return@mapNotNull null
            val b = node.bounds
            if (b.width() <= 0 || b.height() <= 0) return@mapNotNull null
            val bounds = Bounds(b.left, b.top, b.right, b.bottom)
            if (width > 0 && height > 0) {
                if (bounds.right <= 0 || bounds.left >= width ||
                    bounds.bottom <= 0 || bounds.top >= height
                ) {
                    return@mapNotNull null
                }
            }
            ScreenElement(
                text = label,
                bounds = bounds,
                clickable = node.clickable,
                fromOcr = false,
                fromAccessibility = true
            )
        }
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

    private suspend fun collectOcr(
        bitmap: Bitmap,
        offsetX: Int = 0,
        offsetY: Int = 0
    ): List<ScreenElement> {
        val results = ocrEngine.detect(bitmap)
        val result = mutableListOf<ScreenElement>()
        for (item in results) {
            val text = item.text.replace('\n', ' ').trim()
            if (text.isEmpty() || text.length > MAX_TEXT_LENGTH) continue
            val left = item.box.left.roundToInt() + offsetX
            val top = item.box.top.roundToInt() + offsetY
            val right = item.box.right.roundToInt() + offsetX
            val bottom = item.box.bottom.roundToInt() + offsetY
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
            val duplicateIndex = result.indexOfFirst { existing ->
                val existingText = Rules.compact(existing.text)
                if (existingText.isEmpty()) return@indexOfFirst false
                val closeX = abs(existing.bounds.centerX - element.bounds.centerX) <= tolX
                val closeY = abs(existing.bounds.centerY - element.bounds.centerY) <= tolY
                if (!closeX || !closeY) return@indexOfFirst false
                existingText == normalized ||
                    existingText.contains(normalized) ||
                    normalized.contains(existingText)
            }
            if (duplicateIndex < 0) {
                result.add(element)
                continue
            }
            val existing = result[duplicateIndex]
            // 无障碍节点可能把“快速通”角标和按钮文字合并，不能让它把干净的 OCR
            // “去观看/去完成”节点去重掉；此时保留原节点位置，换回精确动作文字。
            if (!Rules.isActionLabel(existing.text)) {
                val action = Rules.actionLabelOf(element.text)
                if (action != null) {
                    result[duplicateIndex] = existing.copy(
                        text = action,
                        clickable = existing.clickable || element.clickable
                    )
                }
            }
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

        private val TASK_UI_CUES = listOf(
            "今日打卡任务", "打卡任务", "连续打卡", "白拿好礼",
            "展开更多任务", "收起更多任务",
            "可任选一方式", "跳过今日任务", "今日视频任务", "今日广告任务",
            "观看热门内容"
        )
    }
}

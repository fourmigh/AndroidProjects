package org.caojun.kuaishoucheckin.logic

import kotlin.math.abs

data class CompletionStatus(
    val allDone: Boolean,
    val message: String = ""
)

/**
 * 识别“今日打卡任务已全部完成”的页面状态。
 *
 * 例如“今日任务 4/4”或“已完成 4/4”，同时页面上已经没有任何“去完成”等操作按钮。
 * 调用方应先确认当前没有可操作任务卡，再使用这里的结果，避免把“连续打卡 7/7 天”
 * 之类的其他进度误判成任务全部完成。
 */
object CompletionDetector {

    private val PROGRESS = Regex("(\\d{1,2})\\s*[/／]\\s*(\\d{1,2})")
    private val BARE_PROGRESS = Regex("^\\d{1,2}\\s*[/／]\\s*\\d{1,2}$")

    private val EXPLICIT_CUES = listOf(
        "今日已打卡",
        "今日任务已完成",
        "今日打卡已完成",
        "今日打卡任务已完成",
        "已完成今日任务",
        "打卡任务已完成",
        "任务已全部完成",
        "今日任务全部完成",
        "今日打卡任务已全部完成"
    )

    private val PROGRESS_LINE_CUES = listOf("已完成", "已打卡", "完成任务", "任务")

    fun detect(elements: List<ScreenElement>): CompletionStatus {
        // 无障碍节点树里“今日打卡任务”和“5/5”可能是两个独立节点，
        // 先按节点坐标解析顶部进度，再看显式完成文案。
        val progress = parseProgress(elements)
        if (progress != null && progress.first == progress.second) {
            return CompletionStatus(
                true,
                "今日打卡任务已全部完成（${progress.first}/${progress.second}）"
            )
        }
        return detectTexts(elements.map { it.text })
    }

    /**
     * 解析任务页顶部进度，例如“今日打卡任务 3/5” → (3, 5)。
     *
     * 兼容两种形态：
     * - OCR 合并成一行：“今日打卡任务3/5”；
     * - 无障碍节点分开：“今日打卡任务” + “5/5”。
     * 只接受带“任务/打卡”语义的进度行，避免把任务卡里的“观看广告（0/10）”当成总进度。
     */
    fun parseProgress(elements: List<ScreenElement>): Pair<Int, Int>? {
        val normalized = elements
            .map { it.text to Rules.normalize(it.text) }
            .filter { it.second.isNotEmpty() }
        var result: Pair<Int, Int>? = null
        for ((_, text) in normalized) {
            if (!text.contains("任务") && !text.contains("打卡")) continue
            for (match in PROGRESS.findAll(text)) {
                val done = match.groupValues[1].toIntOrNull() ?: continue
                val total = match.groupValues[2].toIntOrNull() ?: continue
                if (total in 1..50 && done in 0..total) {
                    if (result == null || total > result!!.second) {
                        result = done to total
                    }
                }
            }
        }
        if (result != null) return result

        // 进度单独成节点时，找离“今日打卡任务”标题最近（同排优先）的“X/Y”节点。
        val header = elements.firstOrNull { element ->
            val text = Rules.normalize(element.text)
            text.contains("今日打卡任务") || text.contains("打卡任务") || text.contains("今日任务")
        } ?: return null
        data class BareProgress(val done: Int, val total: Int, val score: Int)

        val candidates = elements.mapNotNull { element ->
            val text = Rules.normalize(element.text)
            if (!BARE_PROGRESS.matches(text)) return@mapNotNull null
            val match = PROGRESS.find(text) ?: return@mapNotNull null
            val done = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val total = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            if (total !in 1..50 || done !in 0..total) return@mapNotNull null
            val vertical = abs(element.bounds.centerY - header.bounds.centerY)
            val horizontalPenalty = if (element.bounds.centerX >= header.bounds.left) 0 else 10_000
            BareProgress(done, total, vertical * 2 + horizontalPenalty)
        }
        val best = candidates.minByOrNull { it.score } ?: return null
        return best.done to best.total
    }

    fun detectTexts(texts: List<String>): CompletionStatus {
        val normalized = texts
            .map { Rules.normalize(it) }
            .filter { it.isNotEmpty() }
        if (normalized.isEmpty()) return CompletionStatus(false)

        for (text in normalized) {
            val cue = EXPLICIT_CUES.firstOrNull { text.contains(it) }
            if (cue != null) {
                return CompletionStatus(true, "今日打卡任务已全部完成")
            }
        }

        // 进度与任务/完成字样在同一行，例如“今日任务4/4”“已完成4/4”。
        for (text in normalized) {
            if (PROGRESS_LINE_CUES.none { text.contains(it) }) continue
            for (match in PROGRESS.findAll(text)) {
                val done = match.groupValues[1].toIntOrNull() ?: continue
                val total = match.groupValues[2].toIntOrNull() ?: continue
                if (total in 1..50 && done == total) {
                    return CompletionStatus(
                        true,
                        "今日打卡任务已全部完成（$done/$total）"
                    )
                }
            }
        }

        // 进度单独显示为一行“4/4”，同时页面上已有“已完成”按钮。
        val hasDoneLabel = normalized.any { Rules.isDoneLabel(it) }
        if (hasDoneLabel) {
            for (text in normalized) {
                if (!BARE_PROGRESS.matches(text)) continue
                val match = PROGRESS.find(text) ?: continue
                val done = match.groupValues[1].toIntOrNull() ?: continue
                val total = match.groupValues[2].toIntOrNull() ?: continue
                if (total in 1..50 && done == total) {
                    return CompletionStatus(
                        true,
                        "今日打卡任务已全部完成（$done/$total）"
                    )
                }
            }
        }

        return CompletionStatus(false)
    }
}

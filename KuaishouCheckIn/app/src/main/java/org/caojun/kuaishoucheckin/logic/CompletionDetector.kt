package org.caojun.kuaishoucheckin.logic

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

    fun detect(elements: List<ScreenElement>): CompletionStatus =
        detectTexts(elements.map { it.text })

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

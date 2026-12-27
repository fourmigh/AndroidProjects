package org.caojun.kuaishoucheckin.logic

object CountdownParser {

    private const val COUNT_PREFIX = "(?:倒计时|倒记时|倒计吋|还需|剩余|还剩)"

    // 视频任务倒计时可能长达 35 分钟以上（例如 34:00 = 2040 秒）。
    private const val MAX_COUNTDOWN_SECONDS = 3600

    private val COLON = Regex("(?<!\\d)(\\d{1,2})[:：](\\d{2})(?!\\d)")
    private val SECONDS = Regex("(?<![A-Za-z0-9])(\\d{1,3})\\s*(?:秒|s|S)(?![A-Za-z])")
    private val COUNT_NUMBER = Regex("$COUNT_PREFIX\\D{0,4}(\\d{1,3})(?!\\d|[:：.])")
    // OCR 可能把“倒计时 32:24”里的冒号漏掉/识别成点，变成“倒计时3224”。
    private val COUNT_MMSS = Regex("$COUNT_PREFIX\\D{0,4}(\\d{1,2})[.:：]?(\\d{2})(?!\\d)")
    // 广告右上角/按钮上的“跳过 3s”“关闭广告 5s”是跳过等待时间，不是任务奖励倒计时。
    private val SKIP_TIMER = Regex("(?:跳过(?:广告)?|关闭广告)\\D{0,4}\\d{1,3}\\s*(?:秒|s|S)?", RegexOption.IGNORE_CASE)

    private val HIGH_CUES = listOf(
        "倒计", "后可", "还需", "剩余", "还剩", "观看", "领取", "奖励",
        "关闭", "广告", "即可", "完成"
    )
    private val STRONG_CUES = listOf("倒计", "后可", "还需", "剩余", "还剩")

    /**
     * 从屏幕文字中提取倒计时秒数。
     *
     * 同一屏可能同时出现“剩余 15 秒”和“跳过 3s”，带倒计时语义的行优先，
     * 并取其中的最大值，避免把“跳过 3s”误当成任务总倒计时而提前退出。
     */
    fun extract(elements: List<ScreenElement>): Int? = extractTexts(elements.map { it.text })

    fun extractTexts(texts: List<String>): Int? {
        data class Candidate(val seconds: Int, val priority: Int)

        val candidates = mutableListOf<Candidate>()
        for (raw in texts) {
            val text = Rules.normalize(raw.replace(SKIP_TIMER, ""))
            if (text.isEmpty()) continue
            val priority = when {
                STRONG_CUES.any { text.contains(it) } -> 3
                HIGH_CUES.any { text.contains(it) } -> 2
                else -> 1
            }

            COLON.findAll(text).forEach { match ->
                val minutes = match.groupValues[1].toIntOrNull() ?: return@forEach
                val seconds = match.groupValues[2].toIntOrNull() ?: return@forEach
                val total = minutes * 60 + seconds
                if (total in 0..MAX_COUNTDOWN_SECONDS) candidates.add(Candidate(total, priority))
            }
            SECONDS.findAll(text).forEach { match ->
                val seconds = match.groupValues[1].toIntOrNull() ?: return@forEach
                if (seconds in 0..MAX_COUNTDOWN_SECONDS) candidates.add(Candidate(seconds, priority))
            }
            COUNT_NUMBER.findAll(text).forEach { match ->
                val seconds = match.groupValues[1].toIntOrNull() ?: return@forEach
                if (seconds in 0..MAX_COUNTDOWN_SECONDS) candidates.add(Candidate(seconds, priority))
            }
            COUNT_MMSS.findAll(text).forEach { match ->
                val minutes = match.groupValues[1].toIntOrNull() ?: return@forEach
                val seconds = match.groupValues[2].toIntOrNull() ?: return@forEach
                val total = minutes * 60 + seconds
                if (total in 0..MAX_COUNTDOWN_SECONDS) candidates.add(Candidate(total, priority))
            }
        }

        if (candidates.isEmpty()) return null
        val bestPriority = candidates.maxOf { it.priority }
        return candidates.filter { it.priority == bestPriority }.maxOf { it.seconds }
    }
}

/**
 * 记录倒计时最后一次发生变化的时间，用来判断“倒计时停滞”而不是盲目按固定时长等待。
 */
class CountdownTracker {
    private var lastValue: Int? = null
    private var lastChangeAt: Long = 0L

    /** 返回当前值已经连续多久没有变化（毫秒）。 */
    fun observe(value: Int, now: Long): Long {
        if (lastValue != value) {
            lastValue = value
            lastChangeAt = now
        }
        return (now - lastChangeAt).coerceAtLeast(0L)
    }

    /** 刚做过上滑等动作后重新给一个观察窗口。 */
    fun markAction(now: Long) {
        lastChangeAt = now
    }

    fun reset() {
        lastValue = null
        lastChangeAt = 0L
    }
}

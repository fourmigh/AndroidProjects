package org.caojun.kuaishoucheckin.logic

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 从任务页的屏幕元素中找出“操作按钮 + 同卡片标题”。
 *
 * 快手任务卡的常见布局是：标题在按钮左侧同一行，或者标题在按钮上方。
 * 这里用“上一张卡片的按钮底部 / 最近一个已完成标记”作为本卡片的上边界，
 * 避免把上一张卡片的“看视频”标题误认成当前付费任务的标题。
 */
object TaskExtractor {

    private data class RawCandidate(
        val element: ScreenElement,
        val sameRow: Boolean,
        val distance: Int
    )

    fun extract(
        elements: List<ScreenElement>,
        screenWidth: Int,
        screenHeight: Int,
        density: Float
    ): List<TaskCard> {
        val d = if (density > 0f) density else 1f
        fun dp(value: Float): Float = value * d
        fun dpInt(value: Float): Int = (value * d).roundToInt()

        val usable = elements.filter { Rules.normalize(it.text).isNotEmpty() }
        val buttons = dedupeActionButtons(usable.filter { Rules.isActionLabel(it.text) }, d)
            .sortedWith(compareBy({ it.bounds.centerY }, { it.bounds.centerX }))
        if (buttons.isEmpty()) return emptyList()

        val doneMarkers = usable.filter { Rules.isDoneLabel(it.text) }
        val result = mutableListOf<TaskCard>()

        buttons.forEachIndexed { index, button ->
            val btn = button.bounds
            val previousButton = buttons.getOrNull(index - 1)
                ?.takeIf { it.bounds.centerY < btn.centerY - dp(4f) }
            val nearestDone = doneMarkers
                .filter { it.bounds.centerY < btn.centerY - dp(6f) }
                .maxByOrNull { it.bounds.centerY }

            val rawBoundary = max(
                previousButton?.bounds?.bottom?.plus(dpInt(2f)) ?: 0,
                nearestDone?.bounds?.centerY ?: 0
            )
            val boundary = rawBoundary.coerceAtMost(btn.top)
            val maxUp = dpInt(240f)
            val rowTolerance = max(btn.height, dpInt(28f)) / 2f + dp(10f)

            // 任务卡偶尔会两列并排：用同一行相邻按钮的中点把候选标题限制在本列，
            // 避免右列任务 OCR 漏掉标题时把左列的“看视频”错误归到右列按钮上。
            val sameRowButtons = buttons.filter {
                it !== button && abs(it.bounds.centerY - btn.centerY) <= rowTolerance
            }
            val constrainColumn = sameRowButtons.isNotEmpty()
            val colLeft = sameRowButtons
                .filter { it.bounds.centerX < btn.centerX }
                .maxOfOrNull { (it.bounds.centerX + btn.centerX) / 2 } ?: 0
            val colRight = sameRowButtons
                .filter { it.bounds.centerX > btn.centerX }
                .minOfOrNull { (it.bounds.centerX + btn.centerX) / 2 }
                ?: if (screenWidth > 0) screenWidth else Int.MAX_VALUE

            val raw = mutableListOf<RawCandidate>()
            for (el in usable) {
                if (el === button) continue
                if (Rules.isActionLabel(el.text) || Rules.isDoneLabel(el.text)) continue
                if (Rules.isChromeLabel(el.text) || Rules.isContextNoise(el.text)) continue

                val b = el.bounds
                if (constrainColumn && (b.centerX < colLeft || b.centerX > colRight)) continue
                if (b.centerY <= boundary) continue
                if (b.centerY < btn.top - maxUp) continue
                if (b.centerY > btn.bottom + dp(8f)) continue

                val sameRowLeft = abs(b.centerY - btn.centerY) <= rowTolerance &&
                    b.centerX < btn.left + dp(4f) &&
                    b.width > 0
                val above = b.centerY < btn.top - dp(2f) && b.centerY >= btn.top - maxUp

                if (!sameRowLeft && !above) continue

                val distance = if (sameRowLeft) {
                    max(0, btn.left - b.right)
                } else {
                    max(0, btn.top - b.bottom)
                }
                raw.add(RawCandidate(el, sameRowLeft, distance))
            }

            val sortedRaw = raw.sortedWith(
                compareBy<RawCandidate> { if (it.sameRow) 0 else 1 }
                    .thenBy { it.distance }
                    .thenByDescending { it.element.bounds.bottom }
            )

            val titleCandidates = sortedRaw
                .filter { !Rules.isRewardOnly(it.element.text) }
                .distinctBy { Rules.compact(it.element.text) }
                .take(3)

            val context = titleCandidates.map { Rules.normalize(it.element.text) }
            val classification = TaskClassifier.classify(context)
            val primaryTitle = context.firstOrNull().orEmpty()

            val joinedTitle = context.joinToString(" / ")
            val title = if (joinedTitle.isEmpty()) "（未识别标题）" else joinedTitle
            val action = Rules.normalize(button.text)
            // key 只取离按钮最近的标题，保证上下滑动后同一张卡片仍得到相同 key。
            val key = if (context.isNotEmpty()) {
                Rules.compact(context.first()) + "|" + Rules.compact(action) +
                    "|" + classification.decision.name
            } else {
                "unknown|${Rules.compact(action)}|${btn.centerY}|${btn.centerX}"
            }

            result.add(
                TaskCard(
                    key = key,
                    title = title,
                    primaryTitle = primaryTitle,
                    context = context,
                    action = action,
                    button = button,
                    classification = classification
                )
            )
        }

        return result
    }

    private fun dedupeActionButtons(
        buttons: List<ScreenElement>,
        density: Float
    ): List<ScreenElement> {
        val tolX = 36f * density
        val tolY = 20f * density
        val result = mutableListOf<ScreenElement>()
        for (button in buttons) {
            val duplicate = result.any { existing ->
                Rules.compact(existing.text) == Rules.compact(button.text) &&
                    abs(existing.bounds.centerX - button.bounds.centerX) <= tolX &&
                    abs(existing.bounds.centerY - button.bounds.centerY) <= tolY
            }
            if (!duplicate) result.add(button)
        }
        return result
    }
}

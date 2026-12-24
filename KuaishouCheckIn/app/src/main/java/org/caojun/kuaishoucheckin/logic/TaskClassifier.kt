package org.caojun.kuaishoucheckin.logic

object TaskClassifier {

    /**
     * @param context 按“离操作按钮由近到远”排序的任务卡文字。
     */
    fun classify(context: List<String>): TaskClassification {
        val lines = context
            .map { Rules.normalize(it) }
            .filter { it.isNotEmpty() }
            .take(4)

        if (lines.isEmpty()) {
            return TaskClassification(null, TaskDecision.SKIP_UNKNOWN, "没有识别到任务标题")
        }

        // 黑名单在所有邻近文字里检查；宁可把含付费字样的卡片整张跳过。
        for (line in lines) {
            Rules.containsAny(line, Rules.PAID_KEYWORDS)?.let { keyword ->
                return TaskClassification(
                    null,
                    TaskDecision.SKIP_PAID,
                    "命中付费/开通字样「$keyword」"
                )
            }
            Rules.containsAny(line, Rules.UNSAFE_KEYWORDS)?.let { keyword ->
                return TaskClassification(
                    null,
                    TaskDecision.SKIP_UNSAFE,
                    "命中高风险字样「$keyword」"
                )
            }
        }

        // 白名单只认离按钮最近的一行标题。
        // 这样即使上一张已完成卡片的标题残留在附近，也不会把当前“逛一逛”任务误判成看视频。
        val nearest = lines.first()
        // 同一行里既有“广告”又有“视频”时，按广告处理（广告页通常不适用上滑规则）。
        Rules.containsAny(nearest, Rules.AD_KEYWORDS)?.let { keyword ->
            return TaskClassification(
                TaskMode.AD,
                TaskDecision.ELIGIBLE,
                "命中「$keyword」"
            )
        }
        Rules.containsAny(nearest, Rules.VIDEO_KEYWORDS)?.let { keyword ->
            return TaskClassification(
                TaskMode.VIDEO,
                TaskDecision.ELIGIBLE,
                "命中「$keyword」"
            )
        }
        Rules.containsAny(nearest, Rules.SIGN_IN_KEYWORDS)?.let { keyword ->
            return TaskClassification(
                TaskMode.SIGN_IN,
                TaskDecision.ELIGIBLE,
                "命中「$keyword」"
            )
        }

        return TaskClassification(
            null,
            TaskDecision.SKIP_NOT_TARGET,
            "最近标题不是看视频/看广告任务"
        )
    }
}

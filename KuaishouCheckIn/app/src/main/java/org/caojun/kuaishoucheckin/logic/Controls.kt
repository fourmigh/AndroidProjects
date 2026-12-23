package org.caojun.kuaishoucheckin.logic

/** 按关键词优先级查找可点击文字。 */
object Controls {

    val CONTINUE_WATCHING = listOf("继续观看")
    val REWARD = listOf("领取奖励", "立即领取", "开心收下", "收下奖励", "领取", "完成", "好的", "知道了")

    /** 点击任务后若先出现“去观看”引导页，再点一次进入真正的视频/广告页。 */
    val START_WATCHING = listOf(
        "去观看", "立即观看", "开始观看", "去看视频", "去广告", "立即播放", "开始播放"
    )

    /** 视频任务弹出“放弃奖励”时选择继续。 */
    val ABANDON_CONTINUE = listOf(
        "继续观看", "继续任务", "继续领取", "再看一会儿", "再看一会", "再等等", "取消", "继续"
    )

    /** 清理阶段确实要退出时，才允许确认放弃。 */
    val ABANDON_CONFIRM = listOf(
        "放弃奖励", "狠心放弃", "仍要放弃", "确定放弃", "放弃", "确定"
    )

    /** 直播间挽留弹窗：选择离开，不选“继续观看/取消”。 */
    val EXIT_LIVE = listOf(
        "确定离开", "确认退出", "仍要离开", "狠心离开", "离开直播间", "退出直播",
        "离开", "退出", "确定"
    )

    val PAY_CANCEL = listOf("取消", "关闭", "暂不", "以后再说", "不了", "放弃支付", "不买了")

    val REWARD_READY = REWARD + CONTINUE_WATCHING

    private val FREE_START_CUES = listOf(
        "看视频", "观看视频", "看广告", "观看广告", "免费观看", "免费看",
        "免费领", "免费拿", "免费参与"
    )

    fun find(elements: List<ScreenElement>, labels: List<String>): ScreenElement? {
        for (label in labels) {
            val target = Rules.normalize(label)
            elements.firstOrNull { Rules.normalize(it.text) == target }?.let { return it }
        }
        return null
    }

    /**
     * 在“看视频免费领 / 支付 0.x 元立得”这类二选一弹窗里找免费选项。
     *
     * 必须同时满足：长度较短、含明确免费/观看字样、且不含任何付费或高风险字样。
     * 找不到就返回 null，宁可不点。
     */
    fun findFreeWatchOption(elements: List<ScreenElement>): ScreenElement? {
        val candidates = elements.filter { element ->
            val text = Rules.normalize(element.text)
            if (text.isEmpty() || text.length > 24) return@filter false
            if (FREE_START_CUES.none { text.contains(it) }) return@filter false
            if (Rules.containsAny(text, Rules.PAID_KEYWORDS) != null) return@filter false
            if (Rules.containsAny(text, Rules.UNSAFE_KEYWORDS) != null) return@filter false
            !text.contains("支付") && !text.contains("元") && !text.contains("开通") && !text.contains("会员")
        }
        return candidates.firstOrNull { Rules.normalize(it.text).contains("免费") }
            ?: candidates.firstOrNull()
    }

    fun containsAny(elements: List<ScreenElement>, labels: List<String>): Boolean {
        val texts = elements.map { Rules.normalize(it.text) }
        return labels.any { label ->
            val target = Rules.normalize(label)
            texts.any { it == target }
        }
    }
}

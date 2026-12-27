package org.caojun.kuaishoucheckin.logic

/** 按关键词优先级查找可点击文字。 */
object Controls {

    val CONTINUE_WATCHING = listOf("继续观看")
    // 广告/任务页上可能本来就有“完成/好的/知道了”等普通按钮，不能当作领奖按钮乱点。
    val REWARD = listOf("领取奖励", "立即领取", "开心收下", "收下奖励", "领取")

    /** 点击任务后若先出现“去观看”引导页，再点一次进入真正的视频/广告页。 */
    val START_WATCHING = listOf(
        "去观看", "立即观看", "开始观看", "去看视频", "去广告", "立即播放", "开始播放"
    )

    /** 快手“任务中心”页里重新进入“连续打卡 白拿好礼”活动页的入口按钮。 */
    val ENTER_ACTIVITY = listOf("去打卡")

    /**
     * 活动任务页的“展开更多任务”入口。
     *
     * 只有当前确实显示“展开更多任务”且没有“收起更多任务”时才返回，
     * 避免把已经展开的列表又收起来。
     */
    fun findExpandTasks(elements: List<ScreenElement>): ScreenElement? {
        val normalized = elements.map { Rules.normalize(it.text) }
        if (normalized.any { text -> COLLAPSE_TASK_CUES.any { text.contains(it) } }) {
            return null
        }
        return elements.firstOrNull { element ->
            val text = Rules.normalize(element.text)
            EXPAND_TASK_CUES.any { text.contains(it) }
        }
    }

    /** 免费观看 / 付费快速通方式选择弹窗里的“确认”按钮。 */
    val OPTION_CONFIRM = listOf(
        "去看视频", "去看广告", "立即观看", "开始观看", "去观看", "继续观看", "去完成"
    )

    /** 签到任务页里可用于完成签到的安全按钮。 */
    val SIGN_IN = listOf(
        "立即签到", "点击签到", "去签到", "签到领奖励", "签到领金币", "签到",
        "立即领取", "领取奖励", "领取", "完成", "好的", "知道了"
    )

    val SIGN_IN_SUCCESS_CUES = listOf(
        "签到成功", "已签到", "签到完成", "今日已签到", "明天再来", "明日再来"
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

    private val CONFIRM_FUZZY_HINTS = listOf("视频", "视屏", "广告", "厂告", "完成", "观看")

    private val AD_CLOSE_LABELS = listOf(
        "关闭广告", "关闭", "跳过广告", "跳过", "×", "✕", "✖", "x", "X"
    )

    private val EXPAND_TASK_CUES = listOf(
        "展开更多任务", "展开全部任务", "展开更多", "展开全部"
    )
    private val COLLAPSE_TASK_CUES = listOf(
        "收起更多任务", "收起全部任务", "收起更多", "收起全部"
    )

    private val AD_REWARD_BANNER_CUES = listOf(
        "已成功领取奖励", "成功领取奖励", "成功领取", "领取成功",
        "奖励已到账", "奖励领取成功"
    )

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

    /** 是否出现“已成功领取奖励 / 领取成功 / 奖励已到账”等顶部奖励横幅。 */
    fun hasRewardSuccessBanner(elements: List<ScreenElement>, screenHeight: Int): Boolean {
        if (screenHeight <= 0) return false
        return elements.any { element ->
            val text = Rules.normalize(element.text)
            element.bounds.centerY <= screenHeight * 0.35f &&
                AD_REWARD_BANNER_CUES.any { text.contains(it) }
        }
    }

    /**
     * 广告播放结束后的安全关闭位置。
     *
     * 激励广告播放结束后会出现“已成功领取奖励 ×”这类顶部横幅，返回键常被广告页忽略，
     * 需要点横幅右侧的关闭符；找不到时返回 null，由调用方继续用返回键处理。
     * 不会返回“了解详情/立即下载”等广告跳转按钮。
     */
    fun findClosePoint(
        elements: List<ScreenElement>,
        screenWidth: Int,
        screenHeight: Int
    ): Pair<Int, Int>? {
        if (screenWidth <= 0 || screenHeight <= 0) return null

        for (label in AD_CLOSE_LABELS) {
            val target = Rules.normalize(label)
            elements.firstOrNull {
                Rules.normalize(it.text) == target &&
                    it.bounds.centerY <= screenHeight * 0.45f
            }?.let { return it.bounds.centerX to it.bounds.centerY }
        }

        // OCR 可能把横幅和后面的大号广告标题合并成同一行，因此不限制文本长度；
        // 若同时存在多个候选，选宽度最小的那个。
        val banner = elements
            .filter { element ->
                val text = Rules.normalize(element.text)
                element.bounds.centerY <= screenHeight * 0.35f &&
                    AD_REWARD_BANNER_CUES.any { text.contains(it) }
            }
            .minByOrNull { it.bounds.width }
            ?: return null

        val box = banner.bounds
        val text = Rules.normalize(banner.text)
        val closeSymbol = listOf("×", "✕", "✖").firstOrNull { text.contains(it) }
        val isMergedWideLine = box.width > screenWidth * 0.5f
        val closeX = when {
            // 合并后的整行横跨大半屏幕，按角色比例算不准；实测奖励横幅的
            // 关闭符固定在屏幕宽度约 40.5% 的位置。
            isMergedWideLine -> (screenWidth * 0.405f).toInt()

            closeSymbol != null -> {
                val index = text.indexOf(closeSymbol).coerceAtLeast(0)
                (box.left + box.width * (index + 0.5f) / text.length.coerceAtLeast(1)).toInt()
            }

            // OCR 只读到横幅文字、没读到关闭符时，关闭符紧挨在文字右侧。
            else -> box.right + (box.height * 0.7f).toInt()
        }
        return closeX.coerceIn(0, screenWidth - 1) to box.centerY
    }

    /**
     * 方式选择弹窗底部的确认按钮。只接受屏幕下方 20% 区域内的候选，
     * 避免误点付费选项、查看规则链接或被遮暗背景里的“去观看”。
     * 同时兼容 OCR 把“去看视频”读成“去着视频”等一字之差。
     */
    fun findOptionConfirm(elements: List<ScreenElement>, screenHeight: Int): ScreenElement? {
        if (screenHeight <= 0) return null
        val minY = screenHeight * 0.80f
        for (label in OPTION_CONFIRM) {
            val target = Rules.normalize(label)
            elements
                .filter {
                    Rules.normalize(it.text) == target && it.bounds.centerY >= minY
                }
                .minByOrNull { it.bounds.centerY }
                ?.let { return it }
        }
        return elements
            .filter { element ->
                val text = Rules.normalize(element.text)
                element.bounds.centerY >= minY &&
                    text.length in 2..10 &&
                    CONFIRM_FUZZY_HINTS.any { text.contains(it) } &&
                    Rules.containsAny(text, Rules.PAID_KEYWORDS) == null &&
                    Rules.containsAny(text, Rules.UNSAFE_KEYWORDS) == null
            }
            .minByOrNull { it.bounds.centerY }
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

    private val AD_TOP_LABELS = setOf("广告", "赞助", "推广", "广告创意")
    private val AD_LANDING_CUES = listOf(
        "立即下载", "了解详情", "查看详情", "立即查看", "打开应用",
        "立即打开", "去打开", "下载应用", "去下载", "去安装", "立即安装",
        "立即体验"
    )
    private val AD_REWARD_COUNTDOWN_CUES = listOf(
        "后可领取奖励", "后可获得奖励", "后可领奖励", "后可关闭广告", "后可关闭"
    )
    private val CHOICE_DIALOG_CUES = listOf(
        "可任选一方式", "任选一种方式", "选择一种方式"
    )

    /** 是否是激励广告/广告落地页，避免把广告素材上的按钮当成任务操作按钮点击。 */
    fun looksLikeRewardedAdPage(elements: List<ScreenElement>, screenHeight: Int): Boolean {
        if (hasRewardSuccessBanner(elements, screenHeight)) return true
        val texts = elements.map { Rules.normalize(it.text) }.filter { it.isNotEmpty() }
        if (texts.any { text -> AD_REWARD_COUNTDOWN_CUES.any { text.contains(it) } }) return true

        val hasTaskSkipCue = texts.any { text ->
            text.contains("跳过今日任务") || text.contains("跳过本次任务")
        }
        val hasSkipTimer = !hasTaskSkipCue && texts.any { text ->
            text.contains("跳过") && !text.contains("跳过今日任务")
        }
        val hasLandingCue = texts.any { text ->
            AD_LANDING_CUES.any { text.contains(it) }
        }
        val topHasAdLabel = screenHeight > 0 && elements.any { element ->
            element.bounds.centerY <= screenHeight * 0.35f &&
                Rules.normalize(element.text) in AD_TOP_LABELS
        }
        val hasCountdown = CountdownParser.extract(elements) != null
        return (topHasAdLabel && (hasSkipTimer || hasLandingCue || hasCountdown)) ||
            (hasSkipTimer && hasCountdown && !hasTaskSkipCue)
    }

    /** 免费/付费二选一弹窗：只有明确弹窗语境才允许点“免费看视频”选项。 */
    fun hasFreeChoiceDialog(elements: List<ScreenElement>): Boolean {
        val texts = elements.map { Rules.normalize(it.text) }.filter { it.isNotEmpty() }
        if (texts.any { text -> CHOICE_DIALOG_CUES.any { text.contains(it) } }) return true
        if (texts.any { text -> Rules.containsAny(text, Rules.PAID_KEYWORDS) != null }) {
            return findFreeWatchOption(elements) != null
        }
        return false
    }

    fun containsAny(elements: List<ScreenElement>, labels: List<String>): Boolean {
        val texts = elements.map { Rules.normalize(it.text) }
        return labels.any { label ->
            val target = Rules.normalize(label)
            texts.any { it == target }
        }
    }
}

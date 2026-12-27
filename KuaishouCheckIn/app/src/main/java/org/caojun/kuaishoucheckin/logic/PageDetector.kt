package org.caojun.kuaishoucheckin.logic

object PageDetector {

    private val PAY_STRONG_CUES = listOf(
        "确认支付", "立即支付", "去支付", "确认付款", "同意并支付", "确认开通",
        "立即开通", "确认下单", "提交订单", "支付密码", "请输入支付密码"
    )

    private val AUTH_CUES = listOf(
        "验证码", "实名认证", "人脸识别", "身份验证", "安全验证", "滑块验证",
        "请先登录", "请登录后", "登录后继续", "登录后即可", "手机号登录"
    )

    private val LIVE_EXIT_STRONG = listOf(
        "离开直播", "退出直播", "确定离开", "仍要离开", "狠心离开"
    )

    private val LIVE_STRONG_CUES = listOf(
        "直播中", "说点什么", "在线观众", "人看过", "人正在看", "加入粉丝团",
        "小时榜", "魅力值", "为主播点赞", "直播间", "在线人数"
    )
    private val LIVE_WEAK_CUES = listOf(
        "关注", "粉丝团", "礼物", "连麦", "主播", "点赞", "分享", "排行榜", "在线"
    )

    private val TASK_CONTEXT_WORDS = listOf(
        "任务", "打卡", "金币", "奖励", "连续", "观看", "视频", "广告", "热门内容", "签到"
    )

    private val OPTION_SHEET_CUES = listOf(
        "可任选一方式", "任选一种方式", "选择一种方式", "跳过今日任务", "跳过本次任务"
    )

    /**
     * @param expectingList 调用方已经确认过这是任务列表上下文（返回/校验/主循环中），
     * 此时允许“标题滚出屏幕、只剩一张任务卡”的页面仍被识别为任务列表。
     * 初次等待活动页和观看任务时必须为 false，避免把广告页的“去完成”按钮误认成任务列表。
     */
    fun detect(elements: List<ScreenElement>, expectingList: Boolean = false): PageKind {
        val texts = elements
            .map { Rules.normalize(it.text) }
            .filter { it.isNotEmpty() }
        if (texts.isEmpty()) return PageKind.UNKNOWN

        if (isLiveExit(texts)) return PageKind.LIVE_EXIT_DIALOG

        if (isAbandon(texts)) return PageKind.ABANDON_DIALOG

        // 任务方式选择弹窗（免费观看 / 支付快速通）会以半透明遮罩盖在任务列表上，
        // 背景任务列表仍可能被 OCR 读到，必须在任务列表判定之前识别出来。
        if (isOptionSheet(texts)) return PageKind.OPTION_SHEET

        // 快手首页的“任务中心”里也有一行“连续打卡 白拿好礼 / 去打卡”，
        // 它本身不是活动任务页，必须先于任务列表识别出来。
        if (isTaskCenter(texts, expectingList)) return PageKind.TASK_CENTER

        if (isTaskList(elements, texts, expectingList)) return PageKind.TASK_LIST

        if (isAuth(texts)) return PageKind.AUTH_DIALOG

        if (isPay(texts)) return PageKind.PAY_DIALOG

        if (isLive(texts)) return PageKind.LIVE_ROOM

        return PageKind.UNKNOWN
    }

    private fun isLiveExit(texts: List<String>): Boolean {
        return texts.any { text ->
            LIVE_EXIT_STRONG.any { text.contains(it) }
        }
    }

    private fun isAbandon(texts: List<String>): Boolean {
        return texts.any { text ->
            text.contains("放弃奖励") ||
                text.contains("放弃本次") ||
                text.contains("放弃领取") ||
                text.contains("放弃任务") ||
                text.contains("狠心放弃") ||
                (text.contains("放弃") && text.contains("奖励"))
        }
    }

    private fun isTaskList(
        elements: List<ScreenElement>,
        texts: List<String>,
        expectingList: Boolean
    ): Boolean {
        val actionCount = texts.count { Rules.isActionLabel(it) }
        val doneCount = texts.count { Rules.isDoneLabel(it) }
        val signals = actionCount + doneCount
        val hasAnchor = texts.any { text ->
            Rules.PAGE_ANCHORS.any { text.contains(it) }
        }
        val hasCountdown = CountdownParser.extract(elements) != null

        // 任务详情/广告页也可能有“去看看”和一个倒计时，有倒计时时提高判定门槛。
        if (hasCountdown) return hasAnchor && signals >= 2

        if (hasAnchor && signals >= 1) return true
        if (signals >= 2) return true
        if (signals == 1) {
            if (texts.any { it.contains("任务") || it.contains("打卡") }) return true
            if (expectingList) {
                val hasTaskContext = texts.any { text ->
                    TASK_CONTEXT_WORDS.any { text.contains(it) }
                }
                val hasLiveCue = isLive(texts)
                if (hasTaskContext && !hasLiveCue) return true
            }
        }
        return false
    }

    private fun isOptionSheet(texts: List<String>): Boolean =
        texts.any { text -> OPTION_SHEET_CUES.any { text.contains(it) } }

    private fun isTaskCenter(texts: List<String>, expectingList: Boolean): Boolean {
        val hasCenterCue = texts.any { text ->
            text.contains("任务中心") || text.contains("日常任务") || text.contains("金币商城")
        }
        val hasActivityRow = texts.any { text ->
            text.contains("连续打卡") || text.contains("去打卡")
        }
        // 今日连续打卡全部完成后，任务中心里的“连续打卡 白拿好礼”入口会消失。
        // 已经处于返回/校验阶段时，仍要把只剩任务中心特征的页面认出来，避免继续按返回退出快手。
        return hasCenterCue && (hasActivityRow || expectingList)
    }

    private fun isAuth(texts: List<String>): Boolean =
        texts.any { text -> AUTH_CUES.any { text.contains(it) } }

    private fun isPay(texts: List<String>): Boolean =
        texts.any { text -> PAY_STRONG_CUES.any { text.contains(it) } }

    private fun isLive(texts: List<String>): Boolean {
        if (texts.any { it.contains("说点什么") }) return true

        val strong = texts.count { text -> LIVE_STRONG_CUES.any { text.contains(it) } }
        val weak = texts.count { text -> LIVE_WEAK_CUES.any { text.contains(it) } }
        return strong >= 2 || (strong >= 1 && weak >= 1)
    }
}

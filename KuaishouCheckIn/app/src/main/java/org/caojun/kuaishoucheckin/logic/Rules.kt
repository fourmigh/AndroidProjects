package org.caojun.kuaishoucheckin.logic

/**
 * 所有文字规则集中在这里，方便快手改版后统一调整。
 *
 * 原则：免费任务采用白名单（标题必须明确出现看视频/看广告），
 * 付费和高风险字样采用黑名单，命中任意一个就跳过。
 */
object Rules {

    private val WHITESPACE = Regex("\\s+")
    private const val EDGE_CHARS =
        "✓✔√•·>›»→，,。.!！?？:：;；、|｜()（）[]【】\"'“”‘’"

    fun normalize(text: String): String =
        text.replace(WHITESPACE, "").trim(*EDGE_CHARS.toCharArray())

    fun compact(text: String): String = normalize(text).lowercase()

    val PAID_KEYWORDS = listOf(
        "先用后付", "自动续费", "免密支付", "确认支付", "立即支付", "支付密码",
        "支付", "付款", "下单", "购买", "开通", "充值", "免密", "花呗", "白条",
        "分期", "月付", "会员", "订阅", "预存", "定金", "尾款", "付费", "借钱",
        "贷款", "投保", "保险", "理财", "办卡", "免广告", "特权", "扣款",
        "元购", "抢购", "确认订单", "提交订单", "收银台", "去结算", "补签"
    )

    val UNSAFE_KEYWORDS = listOf(
        "下载", "安装", "注册", "授权", "登录", "实名", "绑定", "银行卡",
        "预约", "留资", "表单", "问卷", "加盟", "咨询", "客服", "加微信",
        "跳转", "小程序", "打开应用", "打开APP"
    )

    val VIDEO_KEYWORDS = listOf(
        "观看视频", "看视频", "刷视频", "看短视频", "短视频", "视频",
        "观看热门内容", "热门内容"
    )
    val AD_KEYWORDS = listOf("观看广告", "看广告", "广告")
    val SIGN_IN_KEYWORDS = listOf("签到")

    val ACTION_LABELS = setOf(
        "去完成", "立即完成", "去观看", "去看看", "立即观看", "去打卡", "立即打卡",
        "去参与", "立即参与", "去浏览", "去体验", "去查看", "立即查看", "去签到",
        // 下载/安装类任务只用于识别并记录“跳过”，不会真正执行（标题含“下载/安装”会被黑名单拦截）。
        "去下载", "去安装"
    )

    private val ACTION_LABELS_BY_LENGTH = ACTION_LABELS.sortedByDescending { it.length }
    private val ACTION_BADGES = listOf("快速通", "极速通", "极速", "限时", "专享", "优先", "推荐")

    val DONE_LABELS = setOf(
        "已完成", "已领取", "已打卡", "已完成打卡", "已签到", "已观看", "已结束",
        "已参与", "已浏览", "已体验", "已完成任务", "已领奖"
    )

    val PAGE_ANCHORS = listOf(
        "连续打卡", "白拿好礼", "今日打卡", "今日任务", "打卡任务", "任务列表",
        "每日任务", "做任务", "打卡专区", "打卡挑战", "连续签到"
    )

    private val CHROME_LABELS = setOf(
        "规则", "活动规则", "奖励记录", "打卡记录", "我的奖励", "今日已打卡",
        "已连续打卡", "明天再来", "更多", "分享", "返回", "关闭", "首页", "朋友",
        "消息", "我", "金币", "现金", "提现", "去提现", "邀请好友", "开宝箱",
        "立即签到", "查看明细", "任务中心", "赚钱", "去赚钱", "签到", "活动说明",
        "查看规则", "展开", "收起", "历史记录", "我的奖品", "我的金币"
    )

    private val PURE_NUMBER = Regex("^[+＋\\-]?\\d+([.,]\\d+)?$")
    private val REWARD_VALUE = Regex("^[+＋\\-]?\\d+([.,]\\d+)?(金币|元|现金|零钱|红包|g|G)?$")
    private val DAY_LABEL = Regex("^(第)?\\d+天.*$")
    private val PROGRESS_LABEL = Regex("^已完成\\d+/\\d+.*$")
    private val GET_REWARD = Regex("^得\\d.*$")

    private val REWARD_PREFIXES = listOf(
        "最高", "可得", "可获得", "可领", "已得", "再得", "累计", "奖励", "金币",
        "现金", "零钱", "红包", "福利", "收益", "额外", "预计", "获得", "今日", "每天"
    )

    fun containsAny(text: String, keywords: List<String>): String? {
        val value = normalize(text)
        if (value.isEmpty()) return null
        return keywords.firstOrNull { value.contains(it, ignoreCase = true) }
    }

    /**
     * 返回规范化的操作按钮文字。
     *
     * OCR 偶尔会在“去观看”等按钮文字前多识别出 1～2 个杂字（例如“這去观看”），
     * 这里允许末尾命中标准按钮文字且前面只多出最多 2 个字符。
     */
    fun actionLabelOf(text: String): String? {
        val raw = normalize(text)
        if (raw in ACTION_LABELS) return raw

        // 任务按钮上可能叠着“快速通”等角标，无障碍节点会把角标文字和按钮文字合并，
        // 例如“快速通去观看”“去观看快速通”。去掉这些已知修饰后再按动作按钮识别。
        var value = raw
        var changed = true
        while (changed) {
            changed = false
            for (badge in ACTION_BADGES) {
                if (value.startsWith(badge) && value.length > badge.length) {
                    value = value.removePrefix(badge)
                    changed = true
                }
                if (value.endsWith(badge) && value.length > badge.length) {
                    value = value.removeSuffix(badge)
                    changed = true
                }
            }
        }
        if (value in ACTION_LABELS) return value
        if (value.length > 10) return null
        return ACTION_LABELS_BY_LENGTH.firstOrNull { label ->
            value.endsWith(label) && value.length - label.length in 1..2
        }
    }

    fun isActionLabel(text: String): Boolean = actionLabelOf(text) != null

    fun isDoneLabel(text: String): Boolean = normalize(text) in DONE_LABELS

    fun isChromeLabel(text: String): Boolean {
        val value = normalize(text)
        if (value.isEmpty()) return true
        if (value in CHROME_LABELS) return true
        if (PAGE_ANCHORS.any { value.contains(it) }) return true
        if (PROGRESS_LABEL.matches(value)) return true
        return false
    }

    /** 只有奖励数字、进度、日期等，不含任务动作和付费字样。 */
    fun isRewardOnly(text: String): Boolean {
        val value = normalize(text)
        if (value.isEmpty()) return true
        if (containsAny(value, VIDEO_KEYWORDS) != null) return false
        if (containsAny(value, AD_KEYWORDS) != null) return false
        if (containsAny(value, PAID_KEYWORDS) != null) return false
        if (containsAny(value, UNSAFE_KEYWORDS) != null) return false
        if (value.length > 30) return false
        if (PURE_NUMBER.matches(value) ||
            REWARD_VALUE.matches(value) ||
            DAY_LABEL.matches(value) ||
            GET_REWARD.matches(value)
        ) {
            return true
        }
        val rewardHints = listOf(
            "金币", "现金", "零钱", "红包", "奖励", "福利", "收益", "最高", "可得",
            "已得", "再得", "元", "金币数", "累计"
        )
        if (rewardHints.none { value.contains(it) }) return false
        return REWARD_PREFIXES.any { value.startsWith(it) }
    }

    /** 不能进入任务标题上下文的噪音行。 */
    fun isContextNoise(text: String): Boolean {
        val value = normalize(text)
        if (value.isEmpty()) return true
        if (isActionLabel(value) || isDoneLabel(value)) return true
        if (isChromeLabel(value)) return true
        if (!value.any { it.isLetterOrDigit() || it.code > 0x2E80 }) return true
        return false
    }
}

package org.caojun.shizukuledger.auto

/**
 * 调用方提供的推荐应用前缀。AppPicker 只负责按前缀分组和排序，不包含业务规则。
 */
object PaymentAppHeuristics {

    val RECOMMENDED_PREFIXES = setOf(
        // 支付 / 钱包
        "com.eg.android.AlipayGphone",
        "com.tencent.mm",
        "com.unionpay",

        // 电商 / 生活服务
        "com.jingdong",
        "com.jd.",
        "com.sankuai.meituan",
        "com.taobao",
        "com.tmall",
        "com.xunmeng.pinduoduo",
        "com.MobileTicket",
        "com.sdu.didi",
        "me.ele",
        "ctrip.",

        // 抖音系
        "com.ss.android.ugc.aweme",
        "com.ss.android.ugc.live",
        "com.zhiliaoapp.musically",

        // 银行
        "com.icbc",
        "com.chinamworld",
        "com.android.bankabc",
        "cmb.pb",
        "cn.com.spdb",
        "com.cib",
        "com.cmbc",
        "com.pingan",
        "com.psbc",
        "com.cebbank",
        "com.hxb",
        "com.ecitic",
        "com.bankcomm"
    )
}

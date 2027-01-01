package org.caojun.webfilm.web

import org.caojun.webfilm.model.VideoLine

/** 原生列表/网格中的一张影片卡片（从站点 HTML 提取，与网页布局解耦）。 */
data class SiteVideoCard(
    val videoId: String,
    val sid: String,
    val title: String,
    val posterUrl: String?,
    val quality: String,
    val baseUrl: String,
) {
    val id: String get() = "$videoId/$sid"
    val pageUrl: String
        get() = "${baseUrl.trimEnd('/')}/p/$videoId/$sid/0"
}

/** 原生详情页数据：标题、海报、简介与选集/线路。 */
data class SiteDetail(
    val pageUrl: String,
    val videoId: String,
    val sid: String,
    val title: String,
    val posterUrl: String?,
    val summary: String,
    val score: String,
    val type: String,
    val region: String,
    val year: String,
    val actors: String,
    val director: String,
    val updated: String,
    val popularity: String,
    val lines: List<VideoLine>,
)

/** 原生浏览路由。 */
sealed class SiteRoute {
    data object Home : SiteRoute()
    data class Category(val path: String, val title: String) : SiteRoute()
    data class Search(val keyword: String) : SiteRoute()
    data class Detail(val card: SiteVideoCard) : SiteRoute()
}

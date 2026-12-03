package org.caojun.player

/** 播放器请求宿主重新搜索并替换失效的站点源。 */
data class PlayerRepairRequest(
    val historyKey: String,
    val episodeKey: String,
    val title: String,
    val episodeName: String,
)

/**
 * PlayerKit 只负责发现源失效；真正的搜索、验证和写历史由宿主实现。
 * 宿主设置 [repair]，播放器在源失效/下载失败时调用。
 */
object PlayerRepairBus {
    var repair: ((PlayerRepairRequest, (Boolean) -> Unit) -> Unit)? = null
}

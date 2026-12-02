package org.caojun.player

/** 宿主实现这个接口，把播放器进度写进自己的观看历史。 */
interface PlayerProgressListener {
    fun onProgress(
        key: String,
        episodeKey: String,
        episodeName: String,
        positionMs: Long,
        durationMs: Long,
    )

    fun onLastPlayerChanged(key: String, player: PlayerType)

    fun onVideoUrl(key: String, videoUrl: String, episodeKey: String = "")

    /** Media3 播放列表切到另一集时回调；historyKey 是那一集对应的历史条目。 */
    fun onEpisodeChanged(key: String, episodeKey: String, episodeName: String) = Unit
}

/** 播放器模块 -> 宿主的同进程回调。 */
object PlayerProgressBus {
    var listener: PlayerProgressListener? = null
}

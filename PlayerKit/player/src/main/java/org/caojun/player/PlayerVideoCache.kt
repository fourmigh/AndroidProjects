package org.caojun.player

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * 播放器和离线下载共用的视频缓存。
 *
 * 缓存目录放在 `filesDir`，系统不会因为存储紧张或 APK 更新自动清空；
 * 不自动淘汰，避免已下载内容被 LRU 清掉。需要清理时由设置页手动清空。
 */
object PlayerVideoCache {

    private var cache: SimpleCache? = null

    @Synchronized
    fun get(context: Context): SimpleCache {
        cache?.let { return it }
        val dir = File(context.filesDir, "media3")
        val created = SimpleCache(
            dir,
            NoOpCacheEvictor(),
            StandaloneDatabaseProvider(context.applicationContext),
        )
        cache = created
        return created
    }

    /** 当前缓存占用（字节）。 */
    @Synchronized
    fun size(): Long = cache?.cacheSpace ?: 0L

    /** 清空缓存内容，保留缓存实例。 */
    @Synchronized
    fun clear() {
        val current = cache ?: return
        current.keys.forEach { key ->
            runCatching { current.removeResource(key) }
        }
    }

    /** 进程退出或需要重建缓存时调用。 */
    @Synchronized
    fun release() {
        cache?.release()
        cache = null
    }
}

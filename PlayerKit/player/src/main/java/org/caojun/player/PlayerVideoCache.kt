package org.caojun.player

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * 播放器和离线下载共用的视频缓存。
 *
 * 缓存目录放在 `cacheDir`，上限按设备可用空间自适应：
 * 可用空间的 10%，限制在 256 MB ～ 4 GB。
 */
object PlayerVideoCache {

    private const val MIN_BYTES = 256L * 1024 * 1024
    private const val MAX_BYTES = 4L * 1024 * 1024 * 1024

    private var cache: SimpleCache? = null

    @Synchronized
    fun get(context: Context): SimpleCache {
        cache?.let { return it }
        val dir = File(context.cacheDir, "media3")
        val evictor = LeastRecentlyUsedCacheEvictor(maxBytes(context))
        val created = SimpleCache(
            dir,
            evictor,
            StandaloneDatabaseProvider(context.applicationContext),
        )
        cache = created
        return created
    }

    /** 自适应上限：可用空间的 10%，限制在 256 MB ～ 4 GB。 */
    fun maxBytes(context: Context): Long {
        val usable = context.cacheDir.usableSpace.coerceAtLeast(0L)
        return (usable / 10).coerceIn(MIN_BYTES, MAX_BYTES)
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

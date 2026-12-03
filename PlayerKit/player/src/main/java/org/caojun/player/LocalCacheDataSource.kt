package org.caojun.player

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import java.io.IOException

/** 下载已暂停，等待用户确认继续。 */
class DownloadPausedException : IOException("DOWNLOAD_PAUSED")

/** 移动网络下载关闭，等待用户确认仅本次使用移动网络。 */
class MobileDownloadDisabledException : IOException("MOBILE_DOWNLOAD_DISABLED")

/** 下载任务失败，等待用户重新下载。 */
class DownloadFailedException(reason: String) : IOException("DOWNLOAD_FAILED:$reason")

/** 下载记录存在但缓存内容已经丢失。 */
class DownloadInvalidException : IOException("DOWNLOAD_INVALID")

/** 当前集没有下载任务。 */
class DownloadNoTaskException : IOException("DOWNLOAD_NO_TASK")

/** 下载长时间没有进度。 */
class DownloadStalledException : IOException("DOWNLOAD_STALLED")

/**
 * 等待下载器把分片写入缓存，然后只从缓存读取。
 *
 * 缓存命中时直接读本地；未命中时按下载状态等待或抛出对应异常，
 * 永远不会通过上游数据源访问网络。
 */
class LocalCacheDataSource(
    private val context: Context,
    private val cache: Cache,
    private val delegate: DataSource,
    private val episodeUrl: String,
) : DataSource {

    private var lastBytes = -1L
    private var lastProgressAt = System.currentTimeMillis()
    private var noTaskSince = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        delegate.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val key = dataSpec.key ?: dataSpec.uri.toString()
        while (!isRangeCached(key, dataSpec.position, dataSpec.length)) {
            when (val status = PlayerDownloads.status(context, episodeUrl)) {
                is PlayerDownloads.DownloadStatus.Downloading -> {
                    if (status.bytes != lastBytes) {
                        lastBytes = status.bytes
                        lastProgressAt = System.currentTimeMillis()
                    }
                    if (System.currentTimeMillis() - lastProgressAt > STALL_TIMEOUT_MS) {
                        throw DownloadStalledException()
                    }
                    Thread.sleep(POLL_INTERVAL_MS)
                }

                PlayerDownloads.DownloadStatus.Preparing -> Thread.sleep(POLL_INTERVAL_MS)
                PlayerDownloads.DownloadStatus.Paused -> throw DownloadPausedException()
                PlayerDownloads.DownloadStatus.WaitingForNetwork ->
                    throw MobileDownloadDisabledException()
                is PlayerDownloads.DownloadStatus.Failed ->
                    throw DownloadFailedException(status.reason)
                PlayerDownloads.DownloadStatus.Invalid -> throw DownloadInvalidException()
                PlayerDownloads.DownloadStatus.Completed -> throw DownloadInvalidException()
                PlayerDownloads.DownloadStatus.None -> {
                    // ensureDownload 是异步的，任务可能还没写进 DownloadIndex，稍等一下。
                    if (noTaskSince == 0L) noTaskSince = System.currentTimeMillis()
                    if (System.currentTimeMillis() - noTaskSince > NO_TASK_TIMEOUT_MS) {
                        throw DownloadNoTaskException()
                    }
                    Thread.sleep(POLL_INTERVAL_MS)
                }
            }
        }
        return delegate.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate.read(buffer, offset, length)

    override fun getUri(): Uri? = delegate.uri

    override fun close() {
        delegate.close()
    }

    /**
     * HLS 分片的 DataSpec.length 经常是 -1，Cache.isCached 对这种请求可能一直返回 false。
     * 额外检查是否有已完成的 span 覆盖当前位置。
     */
    private fun isRangeCached(key: String, position: Long, length: Long): Boolean {
        if (runCatching { cache.isCached(key, position, length) }.getOrDefault(false)) {
            return true
        }
        if (length >= 0) return false
        return runCatching {
            cache.getCachedSpans(key).any { span ->
                span.isCached &&
                    span.position <= position &&
                    span.position + span.length > position
            }
        }.getOrDefault(false)
    }

    private companion object {
        const val POLL_INTERVAL_MS = 250L
        const val STALL_TIMEOUT_MS = 30_000L
        const val NO_TASK_TIMEOUT_MS = 5_000L
    }
}

/** 为一集创建 [LocalCacheDataSource]。 */
class LocalCacheDataSourceFactory(
    private val context: Context,
    private val cache: Cache,
    private val cacheDataSourceFactory: CacheDataSource.Factory,
    private val episodeUrl: String,
) : DataSource.Factory {

    override fun createDataSource(): DataSource = LocalCacheDataSource(
        context = context,
        cache = cache,
        delegate = cacheDataSourceFactory.createDataSource(),
        episodeUrl = episodeUrl,
    )
}

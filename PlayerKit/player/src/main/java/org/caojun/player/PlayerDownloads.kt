package org.caojun.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

/** 视频离线下载：下载任务、缓存和列表查询。 */
object PlayerDownloads {

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    /** 自定义暂停原因，与 Media3 的 STOP_REASON_NONE 区分。 */
    private const val STOP_REASON_PAUSED = 1

    private var manager: DownloadManager? = null
    private var httpFactory: DefaultHttpDataSource.Factory? = null

    @Synchronized
    fun get(context: Context): DownloadManager {
        manager?.let { return it }
        val appContext = context.applicationContext
        val databaseProvider = StandaloneDatabaseProvider(appContext)
        val cache = PlayerVideoCache.get(appContext)
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(mapOf("User-Agent" to DEFAULT_UA))
        val dataSourceFactory = DefaultDataSource.Factory(appContext, http)
        val created = DownloadManager(
            appContext,
            databaseProvider,
            cache,
            dataSourceFactory,
            Executors.newFixedThreadPool(4),
        )
        httpFactory = http
        manager = created
        return created
    }

    /** 下载站点视频前设置 Referer，避免分片请求被拒。 */
    @Synchronized
    fun setReferer(context: Context, referer: String) {
        get(context)
        httpFactory?.setDefaultRequestProperties(
            mapOf(
                "Referer" to referer,
                "User-Agent" to DEFAULT_UA,
            )
        )
    }

    fun enqueue(context: Context, request: DownloadRequest) {
        DownloadService.sendAddDownload(
            context,
            PlayerDownloadService::class.java,
            request,
            false,
        )
    }

    fun enqueue(context: Context, url: String, title: String, episode: String) {
        enqueue(context, request(url, title, episode))
    }

    fun remove(context: Context, id: String) {
        DownloadService.sendRemoveDownload(
            context,
            PlayerDownloadService::class.java,
            id,
            false,
        )
    }

    fun pause(context: Context, id: String) {
        DownloadService.sendSetStopReason(
            context,
            PlayerDownloadService::class.java,
            id,
            STOP_REASON_PAUSED,
            false,
        )
    }

    fun resume(context: Context, id: String) {
        DownloadService.sendSetStopReason(
            context,
            PlayerDownloadService::class.java,
            id,
            Download.STOP_REASON_NONE,
            false,
        )
    }

    fun isPaused(download: Download): Boolean =
        download.state == Download.STATE_STOPPED &&
            download.stopReason == STOP_REASON_PAUSED

    fun clearAll(context: Context) {
        DownloadService.sendRemoveAllDownloads(
            context,
            PlayerDownloadService::class.java,
            false,
        )
    }

    fun list(context: Context): List<Download> {
        val cursor = get(context).downloadIndex.getDownloads()
        return buildList {
            try {
                while (cursor.moveToNext()) add(cursor.download)
            } finally {
                cursor.close()
            }
        }
    }

    /** 已有下载任务的 ID 集合，供宿主过滤重复入队。 */
    fun ids(context: Context): Set<String> {
        val cursor = get(context).downloadIndex.getDownloads()
        return buildSet {
            try {
                while (cursor.moveToNext()) add(cursor.download.request.id)
            } finally {
                cursor.close()
            }
        }
    }

    /** 用视频地址生成稳定的下载 ID，并带上标题和集名。 */
    fun request(
        url: String,
        title: String,
        episode: String,
    ): DownloadRequest {
        val data = JSONObject().apply {
            put("title", title)
            put("episode", episode)
        }.toString().toByteArray()
        return DownloadRequest.Builder(idFor(url), Uri.parse(url))
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setData(data)
            .build()
    }

    fun idFor(url: String): String =
        UUID.nameUUIDFromBytes(url.toByteArray()).toString()

    fun titleOf(download: Download): String {
        val data = runCatching { JSONObject(String(download.request.data)) }.getOrNull()
        val title = data?.optString("title").orEmpty()
        val episode = data?.optString("episode").orEmpty()
        return listOf(title, episode)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { download.request.id }
    }
}

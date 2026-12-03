package org.caojun.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.MimeTypes
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

/** 视频离线下载：下载任务、缓存和列表查询。 */
object PlayerDownloads {

    private const val TAG = "PlayerDownloads"

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    /** 自定义暂停原因，与 Media3 的 STOP_REASON_NONE 区分。 */
    private const val STOP_REASON_PAUSED = 1

    /** 当前播放集插队时，其他任务使用的暂停原因。 */
    private const val STOP_REASON_PRIORITY = 2

    private const val PRIORITY_PREFS = "player_download_priority"
    private const val KEY_PRIORITY_OWNER = "owner"

    private var manager: DownloadManager? = null
    private var httpFactory: DefaultHttpDataSource.Factory? = null

    /** 「仅本次」允许移动网络下载；只对当前播放集有效。 */
    @Volatile
    private var allowMobileOnce = false
    private var mobileOnceOwner: String? = null

    /** 当前播放/下载任务的状态，供播放器等待页使用。 */
    sealed interface DownloadStatus {
        data class Downloading(val percent: Float, val bytes: Long) : DownloadStatus
        data object Preparing : DownloadStatus
        data object Paused : DownloadStatus
        data object WaitingForNetwork : DownloadStatus
        data class Failed(val reason: String) : DownloadStatus
        data object Invalid : DownloadStatus
        data object Completed : DownloadStatus
        data object None : DownloadStatus
    }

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
        created.addListener(
            object : DownloadManager.Listener {
                override fun onDownloadChanged(
                    downloadManager: DownloadManager,
                    download: Download,
                    finalException: Exception?,
                ) {
                    if (download.state != Download.STATE_COMPLETED &&
                        download.state != Download.STATE_FAILED
                    ) {
                        return
                    }
                    if (download.request.id != priorityOwner(appContext)) return
                    clearPriorityOwner(appContext)
                    clearMobileOnce(appContext)
                    resumePriorityPaused(appContext)
                }

                override fun onDownloadRemoved(
                    downloadManager: DownloadManager,
                    download: Download,
                ) {
                    if (download.request.id != priorityOwner(appContext)) return
                    clearPriorityOwner(appContext)
                    clearMobileOnce(appContext)
                    resumePriorityPaused(appContext)
                }
            }
        )
        applyRequirements(appContext)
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
        runCatching {
            DownloadService.sendAddDownload(
                context,
                PlayerDownloadService::class.java,
                request,
                false,
            )
        }.onFailure { Log.w(TAG, "enqueue download failed", it) }
    }

    fun enqueue(context: Context, url: String, title: String, episode: String) {
        val request = runCatching { request(url, title, episode) }
            .onFailure { Log.w(TAG, "build download request failed", it) }
            .getOrNull() ?: return
        enqueue(context, request)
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

    private fun pause(context: Context, id: String, reason: Int) {
        DownloadService.sendSetStopReason(
            context,
            PlayerDownloadService::class.java,
            id,
            reason,
            false,
        )
    }

    /**
     * 当前播放集插队：暂停其他下载，恢复当前任务。
     * 当前任务下载完成后会恢复被插队暂停的任务。
     */
    @Synchronized
    fun focus(context: Context, id: String) {
        val appContext = context.applicationContext
        val downloads = list(appContext)
        val target = downloads.firstOrNull { it.request.id == id } ?: return
        if (target.state == Download.STATE_COMPLETED ||
            target.state == Download.STATE_FAILED
        ) {
            return
        }
        // 用户看新的一集时，「仅本次移动网络」失效。
        if (mobileOnceOwner != null && mobileOnceOwner != id) {
            clearMobileOnce(appContext)
        }
        downloads.forEach { download ->
            if (download.request.id == id) return@forEach
            if (download.state == Download.STATE_DOWNLOADING ||
                download.state == Download.STATE_QUEUED
            ) {
                pause(appContext, download.request.id, STOP_REASON_PRIORITY)
            }
        }
        setPriorityOwner(appContext, id)
        if (target.state == Download.STATE_STOPPED &&
            target.stopReason == STOP_REASON_PAUSED
        ) {
            // 用户手动暂停，等 UI 提示是否继续。
            return
        }
        resume(appContext, id)
    }

    /** 恢复所有被当前播放插队暂停的任务。 */
    fun resumePriorityPaused(context: Context) {
        val appContext = context.applicationContext
        list(appContext).forEach { download ->
            if (download.state == Download.STATE_STOPPED &&
                download.stopReason == STOP_REASON_PRIORITY
            ) {
                resume(appContext, download.request.id)
            }
        }
    }

    /** 仅本次允许移动网络下载，只对当前集有效。 */
    fun allowMobileOnceFor(context: Context, id: String) {
        allowMobileOnce = true
        mobileOnceOwner = id
        applyRequirements(context)
    }

    fun clearMobileOnce(context: Context) {
        if (!allowMobileOnce && mobileOnceOwner == null) return
        allowMobileOnce = false
        mobileOnceOwner = null
        applyRequirements(context)
    }

    /** 根据设置应用下载网络要求：移动网络默认只允许 WiFi。 */
    fun applyRequirements(context: Context) {
        val appContext = context.applicationContext
        val allowMobile = PlayerPreferences(appContext).downloadOnMobileData ||
            allowMobileOnce
        val requirements = Requirements(
            if (allowMobile) Requirements.NETWORK else Requirements.NETWORK_UNMETERED,
        )
        runCatching {
            DownloadService.sendSetRequirements(
                appContext,
                PlayerDownloadService::class.java,
                requirements,
                false,
            )
        }
    }

    private fun priorityOwner(context: Context): String? =
        context.getSharedPreferences(PRIORITY_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PRIORITY_OWNER, null)

    private fun setPriorityOwner(context: Context, id: String) {
        context.getSharedPreferences(PRIORITY_PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_PRIORITY_OWNER, id).apply()
    }

    private fun clearPriorityOwner(context: Context) {
        context.getSharedPreferences(PRIORITY_PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_PRIORITY_OWNER).apply()
    }

    /** 查询某一集当前的下载状态。 */
    fun status(context: Context, url: String): DownloadStatus {
        val download = list(context).firstOrNull {
            it.request.id == idFor(url) || it.request.uri.toString() == url
        } ?: return DownloadStatus.None
        return when (download.state) {
            Download.STATE_DOWNLOADING -> DownloadStatus.Downloading(
                percent = download.percentDownloaded,
                bytes = download.bytesDownloaded,
            )
            Download.STATE_QUEUED,
            Download.STATE_RESTARTING -> DownloadStatus.Preparing
            Download.STATE_COMPLETED -> if (isContentAvailable(context, download)) {
                DownloadStatus.Completed
            } else {
                DownloadStatus.Invalid
            }
            Download.STATE_FAILED -> DownloadStatus.Failed(failureText(download))
            Download.STATE_STOPPED -> when (download.stopReason) {
                STOP_REASON_PAUSED -> DownloadStatus.Paused
                STOP_REASON_PRIORITY -> DownloadStatus.Preparing
                else -> DownloadStatus.WaitingForNetwork
            }
            else -> DownloadStatus.None
        }
    }

    fun failureText(download: Download): String = when (download.failureReason) {
        Download.FAILURE_REASON_UNKNOWN -> "下载失败，可能是网络或源站异常"
        else -> "下载失败"
    }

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

    /**
     * 查找与这一集对应的下载任务（不限制状态）。
     * 先按 URL，再按「标题 + 集名」兜底，兼容历史里换过线路、URL 已经变化的情况。
     */
    fun find(
        context: Context,
        url: String,
        title: String,
        episode: String,
    ): Download? {
        val downloads = list(context)
        downloads.firstOrNull {
            it.request.id == idFor(url) || it.request.uri.toString() == url
        }?.let { return it }
        if (title.isBlank() || episode.isBlank()) return null
        return downloads
            .filter { download ->
                val data = runCatching {
                    JSONObject(String(download.request.data))
                }.getOrNull() ?: return@filter false
                data.optString("title") == title && data.optString("episode") == episode
            }
            .maxByOrNull { it.updateTimeMs }
    }

    /**
     * 找到与这一集对应的已完成下载。
     * 先按 URL，再按「标题 + 集名」兜底，兼容历史里换过线路、URL 已经变化的情况。
     */
    fun completed(
        context: Context,
        url: String,
        title: String,
        episode: String,
    ): Download? = find(context, url, title, episode)
        ?.takeIf { it.state == Download.STATE_COMPLETED }

    /** 只返回任务 ID，避免宿主直接依赖 Media3 的 Download 类型。 */
    fun findId(
        context: Context,
        url: String,
        title: String,
        episode: String,
    ): String? = find(context, url, title, episode)?.request?.id

    /** 下载任务对应的清单是否还在缓存里。 */
    fun isContentAvailable(context: Context, download: Download): Boolean {
        val cache = PlayerVideoCache.get(context)
        return listOfNotNull(
            download.request.customCacheKey,
            download.request.uri.toString(),
        ).any { key ->
            runCatching { cache.isCached(key, 0L, 1L) }.getOrDefault(false)
        }
    }

    /**
     * 清理「下载记录还在、缓存内容已经丢失」的任务。
     * 缓存目录调整、系统清理、旧版本缓存都可能导致这种状态。
     */
    @Synchronized
    fun reconcile(context: Context) {
        val appContext = context.applicationContext
        list(appContext).forEach { download ->
            if (download.state != Download.STATE_COMPLETED) return@forEach
            if (isContentAvailable(appContext, download)) return@forEach
            Log.w(TAG, "remove invalid download: ${download.request.uri}")
            remove(appContext, download.request.id)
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

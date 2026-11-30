package org.caojun.player

import android.app.Notification
import androidx.media3.common.util.NotificationUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler

/** 视频下载前台服务。 */
@UnstableApi
class PlayerDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.download_channel_name,
    R.string.download_notification_title,
) {

    override fun onCreate() {
        super.onCreate()
        NotificationUtil.createNotificationChannel(
            this,
            CHANNEL_ID,
            R.string.download_channel_name,
            R.string.download_notification_title,
            NotificationUtil.IMPORTANCE_LOW,
        )
    }

    override fun getDownloadManager(): DownloadManager = PlayerDownloads.get(this)

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int,
    ): Notification =
        DownloadNotificationHelper(this, CHANNEL_ID)
            .buildProgressNotification(
                this,
                R.drawable.ic_download_notification,
                null,
                null,
                downloads,
                notMetRequirements,
            )

    companion object {
        const val CHANNEL_ID = "video_downloads"
        const val NOTIFICATION_ID = 1001
    }
}

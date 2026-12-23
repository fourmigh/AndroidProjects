package org.caojun.kuaishoucheckin.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.caojun.ai.ocr.api.OcrEngine
import org.caojun.ai.ocr.api.OcrProviderInfo
import org.caojun.kuaishoucheckin.automation.AppConfig
import org.caojun.kuaishoucheckin.automation.CheckInConfig
import org.caojun.kuaishoucheckin.automation.CheckInRunner
import org.caojun.kuaishoucheckin.automation.RunLog
import org.caojun.kuaishoucheckin.automation.RunLogEntry
import org.caojun.kuaishoucheckin.automation.ResultNotice
import org.caojun.kuaishoucheckin.automation.RunLogStore
import org.caojun.kuaishoucheckin.automation.RunTaskRecord
import org.caojun.kuaishoucheckin.capture.ScreenScanner
import org.caojun.kuaishoucheckin.ui.MainActivity
import org.caojun.shizuku.RikkaShizukuGateway
import org.caojun.shizuku.automation.ShizukuUiAutomation

class CheckInService : LifecycleService() {

    companion object {
        const val ACTION_STOP = "org.caojun.kuaishoucheckin.action.STOP"

        private const val CHANNEL_ID = "checkin_run"
        private const val NOTIFICATION_ID = 3001

        @Volatile
        private var running = false

        fun isRunning(): Boolean = running
    }

    @Volatile
    private var stopRequested = false

    private var started = false
    private var bubble: StopBubble? = null
    private var ocr: OcrEngine? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("正在准备…", ongoing = true),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_STOP) {
            stopRequested = true
            if (started) {
                updateNotification("正在停止…", ongoing = true)
            } else {
                markInactive()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        if (!started) {
            started = true
            val dryRun = intent?.getBooleanExtra(AppConfig.EXTRA_DRY_RUN, false) ?: false
            lifecycleScope.launch { runCheckIn(dryRun) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopRequested = true
        bubble?.hide()
        bubble = null
        runCatching { ocr?.release() }
        ocr = null
        markInactive()
        super.onDestroy()
    }

    private suspend fun runCheckIn(dryRun: Boolean) {
        running = true
        getSharedPreferences(AppConfig.PREFS_RUN, MODE_PRIVATE)
            .edit()
            .putBoolean(AppConfig.PREF_DRY_RUN, dryRun)
            .apply()

        val startedAtWall = System.currentTimeMillis()
        val startedAtElapsed = SystemClock.elapsedRealtime()
        var message = "执行异常"
        var records: List<RunTaskRecord> = emptyList()
        var debugLines: List<String> = emptyList()
        var stoppedByUser = false
        var durationMs = 0L

        try {
            val gateway = RikkaShizukuGateway(this)
            check(gateway.isRunning()) { "Shizuku 未启动，请先回到助手启动 Shizuku" }
            check(gateway.isPermissionGranted()) { "Shizuku 未授权" }
            check(Settings.canDrawOverlays(this)) { "缺少悬浮窗权限，无法显示停止按钮" }
            check(OcrProviderInfo.isInstalled(this)) { "未安装 OnDeviceOcr，请先安装并打开一次" }
            check(isTargetInstalled()) { "未检测到${AppConfig.TARGET_APP_NAME}（${AppConfig.TARGET_PACKAGE}）" }

            val stopBubble = StopBubble(this) {
                stopRequested = true
                updateNotification("正在停止…", ongoing = true)
            }
            check(stopBubble.show()) { "无法显示悬浮停止按钮，请检查悬浮窗权限" }
            bubble = stopBubble

            updateNotification("正在连接 OCR 服务…", ongoing = true)
            val engine = OcrEngine(this)
            try {
                withContext(Dispatchers.Default) { engine.initialize() }
            } catch (t: Throwable) {
                throw IllegalStateException("OCR 服务不可用，请先打开 OnDeviceOcr 完成初始化")
            }
            ocr = engine

            updateNotification("请切换到快手极速版并进入活动页", ongoing = true)
            val config = CheckInConfig(dryRun = dryRun)
            val metrics = resources.displayMetrics
            val result = ShizukuUiAutomation(this).withSession { session ->
                val scanner = ScreenScanner(
                    session = session,
                    ocrEngine = engine,
                    ownPackage = packageName,
                    density = metrics.density
                )
                CheckInRunner(
                    session = session,
                    scanner = scanner,
                    config = config,
                    ownPackage = packageName,
                    density = metrics.density,
                    fallbackWidth = metrics.widthPixels,
                    fallbackHeight = metrics.heightPixels,
                    isStopRequested = { stopRequested },
                    onStatus = { status -> updateNotification(status, ongoing = true) }
                ).run()
            }
            if (result == null) {
                throw IllegalStateException("Shizuku 会话建立失败，请确认 Shizuku 正在运行")
            }
            message = result.message
            records = result.records
            debugLines = result.debugLines
            stoppedByUser = result.stopped
        } catch (t: Throwable) {
            if (t is CancellationException) {
                message = "已取消"
                throw t
            }
            message = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            stoppedByUser = stopRequested
        } finally {
            durationMs = SystemClock.elapsedRealtime() - startedAtElapsed
            runCatching { ocr?.release() }
            ocr = null
            bubble?.hide()
            bubble = null

            val log = RunLog(
                timestamp = startedAtWall,
                dryRun = dryRun,
                message = message,
                durationMs = durationMs,
                entries = records.map { record ->
                    RunLogEntry(
                        title = record.title,
                        mode = record.mode?.label.orEmpty(),
                        status = record.status.label,
                        attempts = record.attempts,
                        detail = record.detail
                    )
                },
                debugLines = debugLines
            )
            RunLogStore.save(this, log)
            markInactive()
        }

        if (stoppedByUser && message == "执行异常") {
            message = "已手动停止"
        }

        ResultNotice.publish(this, message)
        updateNotification(message, ongoing = false)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
        openMainActivity()
        stopSelf()
    }

    private fun isTargetInstalled(): Boolean = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(AppConfig.TARGET_PACKAGE, 0)
    }.isSuccess

    private fun markInactive() {
        running = false
    }

    private fun openMainActivity() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    )
            )
        }
    }

    private fun updateNotification(text: String, ongoing: Boolean) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(text, ongoing))
    }

    private fun buildNotification(text: String, ongoing: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CheckInService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("快手打卡助手")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openIntent)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .apply {
                if (ongoing) addAction(0, "停止", stopIntent)
            }
            .build()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "打卡任务",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "自动执行打卡任务时的状态和停止按钮"
        }
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }
}

object CheckInStarter {

    fun start(context: Context, dryRun: Boolean): Boolean = runCatching {
        ContextCompat.startForegroundService(
            context.applicationContext,
            Intent(context.applicationContext, CheckInService::class.java)
                .putExtra(AppConfig.EXTRA_DRY_RUN, dryRun)
        )
    }.isSuccess

    @Suppress("UNUSED_PARAMETER")
    fun isActive(context: Context): Boolean = CheckInService.isRunning()
}

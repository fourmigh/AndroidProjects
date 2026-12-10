package org.caojun.autoledger.auto

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.caojun.apppicker.SelectedAppsStore
import org.caojun.autoledger.Diagnostics
import org.caojun.autoledger.MainActivity
import org.caojun.autoledger.R
import org.caojun.shizuku.automation.ShizukuUiAutomation
import org.caojun.shizuku.automation.ShizukuUiAutomationSession
import org.caojun.shotocr.accounting.AccountingManager
import org.caojun.shotocr.classification.repository.CategoryRuleRepository

/**
 * Shizuku 即时自动记账：
 * 轮询前台包名，只在支付宝前台时 dump 当前页面，
 * 页面文本命中支付成功/账单详情且含金额时，用规则解析并拉起确认页。
 *
 * 微信账单是 WebView，uiautomator dump 读不到，交给 [WeChatBillAccessibilityService]。
 * 不依赖 OCR 或本地大模型。
 */
class AutoRecordService : LifecycleService() {

    companion object {
        private const val CHANNEL_MONITOR = "auto_record_monitor"
        private const val ID_MONITOR = 2001

        private const val POLL_MS = 1500L
        private const val HOT_DUMP_MS = 1200L
        private const val SAME_PAGE_COOLDOWN_MS = 5 * 60_000L

        private const val ALIPAY = "com.eg.android.AlipayGphone"
        private const val WECHAT = "com.tencent.mm"

        const val PREFS_NAME = "auto_record_apps"
        val DEFAULT_TARGETS = setOf(ALIPAY, WECHAT)

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AutoRecordService::class.java)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AutoRecordService::class.java))
        }

        fun isRunning(context: Context): Boolean {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            @Suppress("DEPRECATION")
            for (service in manager.getRunningServices(Int.MAX_VALUE)) {
                if (AutoRecordService::class.java.name == service.service.className) {
                    return true
                }
            }
            return false
        }
    }

    @Volatile
    private var stopRequested = false

    private var started = false

    private val appStore by lazy {
        SelectedAppsStore(applicationContext, PREFS_NAME)
    }

    override fun onCreate() {
        super.onCreate()
        Diagnostics.init(applicationContext)
        AccountingManager.init(applicationContext)
        CategoryRuleRepository.init(applicationContext)
        createChannels()
        AutoRecordNotifier.createChannel(this)
        startForeground(ID_MONITOR, buildMonitorNotification(getString(R.string.auto_record_listening)))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (!started) {
            started = true
            lifecycleScope.launch { runWatcher() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopRequested = true
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private suspend fun runWatcher() {
        Diagnostics.log("auto_start")
        val automation = ShizukuUiAutomation(applicationContext)
        while (!stopRequested) {
            val bound = automation.withSession { session -> watchLoop(session) }
            if (stopRequested) break
            if (bound == null) {
                Diagnostics.warn("auto_session_unavailable")
                updateMonitorNotification(getString(R.string.auto_record_retry))
            }
            delay(2000)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun watchLoop(session: ShizukuUiAutomationSession) {
        updateMonitorNotification(getString(R.string.auto_record_listening))
        val processed = mutableMapOf<String, Long>()

        while (!stopRequested) {
            val targets = appStore.load(DEFAULT_TARGETS)
            if (targets.isEmpty()) {
                updateMonitorNotification(getString(R.string.auto_record_no_apps))
                delay(POLL_MS)
                continue
            }

            val pkg = session.foregroundPackage()
            if (pkg == null || pkg !in targets) {
                delay(POLL_MS)
                continue
            }

            // 微信账单是 WebView，uiautomator dump 读不到，交给 WeChatBillAccessibilityService。
            if (pkg == WECHAT) {
                delay(POLL_MS)
                continue
            }

            val xml = session.dumpUi()
            if (xml.isNullOrBlank()) {
                delay(HOT_DUMP_MS)
                continue
            }

            val rawText = withContext(Dispatchers.Default) { NodeTextExtractor.extract(xml) }
            if (rawText.isBlank()) {
                delay(HOT_DUMP_MS)
                continue
            }

            if (!BillPageMatcher.match(rawText)) {
                delay(HOT_DUMP_MS)
                continue
            }

            val fingerprint = BillPageMatcher.fingerprint(pkg, rawText)
            val now = SystemClock.elapsedRealtime()
            val last = processed[fingerprint]
            if (last != null && now - last < SAME_PAGE_COOLDOWN_MS) {
                delay(HOT_DUMP_MS)
                continue
            }

            processed[fingerprint] = now
            processed.entries.removeAll { now - it.value >= SAME_PAGE_COOLDOWN_MS }
            Diagnostics.raw("auto_page", rawText, "pkg" to pkg, "fp" to fingerprint)
            updateMonitorNotification(getString(R.string.auto_record_recognizing))

            val ruleData = withContext(Dispatchers.Default) {
                RuleReceiptParser.parse(rawText, pkg)
            }
            if (ruleData == null) {
                Diagnostics.warn("auto_rule_failed", "pkg" to pkg)
                updateMonitorNotification(getString(R.string.auto_record_failed))
                delay(HOT_DUMP_MS)
                continue
            }

            val sourceApp = labelOf(pkg)
            AutoRecordNotifier.handle(this, ruleData, rawText, sourceApp)
            updateMonitorNotification(getString(R.string.auto_record_listening))
            delay(HOT_DUMP_MS)
        }
    }

    private fun labelOf(pkg: String): String = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getApplicationInfo(
                pkg,
                PackageManager.ApplicationInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getApplicationInfo(pkg, 0)
        }
        packageManager.getApplicationLabel(info).toString()
    }.getOrDefault(pkg)

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MONITOR,
                getString(R.string.auto_record_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.auto_record_channel_desc)
            }
        )
    }

    private fun mainPendingIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE
    )

    private fun updateMonitorNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(
            ID_MONITOR,
            buildMonitorNotification(text)
        )
    }

    private fun buildMonitorNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_MONITOR)
            .setContentTitle(getString(R.string.auto_record_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(mainPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
}

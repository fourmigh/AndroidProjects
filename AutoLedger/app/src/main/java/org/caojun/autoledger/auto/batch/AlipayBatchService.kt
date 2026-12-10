package org.caojun.autoledger.auto.batch

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import java.time.YearMonth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.caojun.autoledger.Diagnostics
import org.caojun.autoledger.R
import org.caojun.autoledger.auto.AutoRecordNotifier
import org.caojun.autoledger.auto.AutoRecordService
import org.caojun.autoledger.auto.NodeTextExtractor
import org.caojun.autoledger.auto.RuleReceipt
import org.caojun.autoledger.auto.RuleReceiptParser
import org.caojun.autoledger.auto.UiNode
import org.caojun.autoledger.auto.UiTreeParser
import org.caojun.shizuku.automation.ShizukuUiAutomation
import org.caojun.shizuku.automation.ShizukuUiAutomationSession
import org.caojun.shotocr.accounting.AccountingManager
import org.caojun.shotocr.accounting.EditableReceipt
import org.caojun.shotocr.accounting.ui.BillListActivity
import org.caojun.shotocr.classification.classifier.CategoryClassifier
import org.caojun.shotocr.classification.repository.CategoryRuleRepository

/**
 * 支付宝账单批量导入：
 * 用户在支付宝账单页点开始后，Shizuku 自动逐条打开详情、dump 节点、用规则解析并保存。
 * 不使用 OCR，详情页字段直接来自控件文本。
 */
class AlipayBatchService : LifecycleService() {

    companion object {
        private const val CHANNEL_ID = "alipay_batch"
        private const val ID_PROGRESS = 2010
        private const val ID_RESULT = 2011
        private const val ACTION_STOP = "org.caojun.autoledger.action.STOP_ALIPAY_BATCH"
        const val EXTRA_YEAR = "extra_year"
        const val EXTRA_MONTH = "extra_month"
        const val EXTRA_ALL = "extra_all"
        const val EXTRA_PACKAGE = "extra_package"
        const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"

        private const val MAX_ITEMS_PER_MONTH = 200
        private const val ALL_MONTHS = 36
        private const val MAX_SCROLLS = 40
        private const val WAIT_LIST_TIMEOUT_MS = 60_000L
        private const val DETAIL_TIMEOUT_MS = 3_000L
        private const val DELAY_AFTER_TAP_MS = 900L
        private const val DELAY_AFTER_BACK_MS = 700L
        private const val DELAY_AFTER_SCROLL_MS = 800L

        private val ROW_MONEY = Regex("""([+-])?\s*[¥￥]?\s*(\d+(?:,\d{3})*\.\d{1,2})""")
        private val SKIP_CATEGORIES = listOf("投资理财", "退款")

        fun start(context: Context, pkg: String) {
            val now = YearMonth.now()
            start(context, pkg, now.year, now.monthValue)
        }

        fun start(context: Context, pkg: String, year: Int, month: Int) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AlipayBatchService::class.java)
                    .putExtra(EXTRA_PACKAGE, pkg)
                    .putExtra(EXTRA_YEAR, year)
                    .putExtra(EXTRA_MONTH, month)
            )
        }

        fun startAll(context: Context, pkg: String) {
            val now = YearMonth.now()
            ContextCompat.startForegroundService(
                context,
                Intent(context, AlipayBatchService::class.java)
                    .putExtra(EXTRA_ALL, true)
                    .putExtra(EXTRA_PACKAGE, pkg)
                    .putExtra(EXTRA_YEAR, now.year)
                    .putExtra(EXTRA_MONTH, now.monthValue)
            )
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, AlipayBatchService::class.java).setAction(ACTION_STOP)
            )
        }

        fun isRunning(context: Context): Boolean {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            @Suppress("DEPRECATION")
            for (service in manager.getRunningServices(Int.MAX_VALUE)) {
                if (AlipayBatchService::class.java.name == service.service.className) {
                    return true
                }
            }
            return false
        }
    }

    @Volatile
    private var stopRequested = false

    private var started = false

    override fun onCreate() {
        super.onCreate()
        Diagnostics.init(applicationContext)
        AccountingManager.init(applicationContext)
        CategoryRuleRepository.init(applicationContext)
        Diagnostics.log("alipay_batch_create")
        createChannel()
        startForeground(
            ID_PROGRESS,
            buildProgressNotification(getString(R.string.alipay_batch_waiting))
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_STOP) {
            stopRequested = true
            updateProgress(getString(R.string.alipay_batch_stopping))
            Diagnostics.log("alipay_batch_stop_requested")
            return START_NOT_STICKY
        }

        if (!started) {
            started = true
            val pkg = intent?.getStringExtra(EXTRA_PACKAGE).orEmpty()
            if (pkg.isNotEmpty() && pkg != ALIPAY_PACKAGE) {
                finish(getString(R.string.batch_import_unsupported, appLabel(pkg)))
                return START_NOT_STICKY
            }
            val year = intent?.getIntExtra(EXTRA_YEAR, 0) ?: 0
            val month = intent?.getIntExtra(EXTRA_MONTH, 0) ?: 0
            val all = intent?.getBooleanExtra(EXTRA_ALL, false) ?: false
            val target = if (year in 2000..2100 && month in 1..12) {
                YearMonth.of(year, month)
            } else {
                YearMonth.now()
            }
            Diagnostics.log("alipay_batch_target", "target" to target, "all" to all)
            lifecycleScope.launch { runBatch(target, all) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopRequested = true
        Diagnostics.log("alipay_batch_destroy")
        super.onDestroy()
    }

    private suspend fun runBatch(target: YearMonth, all: Boolean) {
        // 批量期间停掉单笔自动记账，避免多个 Shizuku 会话互相打断。
        AutoRecordService.stop(this)

        val targets = if (all) {
            (0 until ALL_MONTHS).map { target.minusMonths(it.toLong()) }
        } else {
            listOf(target)
        }
        Diagnostics.log(
            "alipay_batch_run",
            "target" to target,
            "all" to all,
            "months" to targets.size
        )

        val automation = ShizukuUiAutomation(applicationContext)
        val result = automation.withSession { session -> runBatchInner(session, targets) }

        if (result == null) {
            finish(getString(R.string.alipay_batch_shizuku_failed))
            return
        }
        if (result.waitFailed) {
            finish(getString(R.string.alipay_batch_list_not_found))
            return
        }
        if (result.monthFailed) {
            finish(
                getString(
                    R.string.alipay_batch_month_failed,
                    target.year,
                    target.monthValue
                )
            )
            return
        }
        finish(
            getString(
                R.string.alipay_batch_done,
                result.success,
                result.duplicate,
                result.income,
                result.skipped,
                result.failed
            )
        )
    }

    private suspend fun runBatchInner(
        session: ShizukuUiAutomationSession,
        targets: List<YearMonth>
    ): BatchResult {
        val result = BatchResult()
        val density = resources.displayMetrics.density
        val processed = mutableSetOf<String>()

        updateProgress(getString(R.string.alipay_batch_waiting))
        if (!waitForBillList(session, density)) {
            result.waitFailed = true
            return result
        }

        for ((index, target) in targets.withIndex()) {
            if (stopRequested) break
            if (targets.size > 1) {
                updateProgress(
                    getString(
                        R.string.alipay_batch_switching_month,
                        target.year,
                        target.monthValue
                    )
                )
                Diagnostics.log(
                    "alipay_batch_month_start",
                    "index" to (index + 1),
                    "target" to target,
                    "months" to targets.size
                )
            }

            if (!selectMonth(session, target)) {
                Diagnostics.warn(
                    "alipay_batch_month_failed",
                    "target" to target,
                    "index" to (index + 1)
                )
                if (targets.size == 1) {
                    result.monthFailed = true
                }
                break
            }
            delay(800)

            runMonth(session, target, result, processed, density)

            if (targets.size > 1) {
                Diagnostics.log(
                    "alipay_batch_month_done",
                    "target" to target,
                    "total" to result.total,
                    "success" to result.success
                )
            }
        }

        return result
    }

    private suspend fun runMonth(
        session: ShizukuUiAutomationSession,
        target: YearMonth,
        result: BatchResult,
        processed: MutableSet<String>,
        density: Float
    ) {
        var scrolls = 0
        var monthCount = 0

        while (!stopRequested && monthCount < MAX_ITEMS_PER_MONTH) {
            val xml = dumpWithRetry(session) ?: break
            val root = UiTreeParser.parse(xml) ?: break

            // 如果误入详情页，先返回列表。
            if (AlipayBatchProfile.isDetailPage(root)) {
                session.pressBack()
                delay(DELAY_AFTER_BACK_MS)
                continue
            }

            val rows = AlipayBatchProfile.findRows(root, density)
            val next = rows.firstOrNull {
                it.signature !in processed && !AlipayBatchProfile.isSummaryRow(it.text)
            }

            if (next == null) {
                if (scrolls >= MAX_SCROLLS) {
                    Diagnostics.log("alipay_batch_end", "reason" to "MAX_SCROLLS", "total" to result.total)
                    break
                }
                val listBounds = AlipayBatchProfile.findScrollable(root) ?: break
                val x = listBounds.centerX
                val ok = session.swipe(
                    x,
                    listBounds.bottom - 80,
                    x,
                    listBounds.top + 80,
                    500
                )
                if (!ok) {
                    Diagnostics.warn("alipay_batch_scroll_failed", "total" to result.total)
                    break
                }
                delay(DELAY_AFTER_SCROLL_MS)
                scrolls++
                continue
            }

            scrolls = 0
            processed += next.signature
            monthCount++
            result.total++
            updateProgress(
                getString(
                    R.string.alipay_batch_progress,
                    result.total,
                    result.success,
                    result.duplicate,
                    result.income,
                    result.failed
                )
            )

            // 先按分类过滤：投资理财、退款不记支出。
            if (SKIP_CATEGORIES.any { next.text.contains(it) }) {
                result.skipped++
                Diagnostics.log(
                    "alipay_batch_row_skip_category",
                    "index" to result.total,
                    "text" to next.text
                )
                continue
            }

            // 再用列表行的金额方向过滤：正数是收入/转入，0 元账单也不记。
            val rowMoney = lastRowMoney(next.text)
            if (rowMoney == null) {
                result.failed++
                Diagnostics.warn(
                    "alipay_batch_row_money_missing",
                    "index" to result.total,
                    "text" to next.text
                )
                continue
            }
            val (negative, _) = rowMoney
            if (!negative) {
                result.income++
                Diagnostics.log(
                    "alipay_batch_row_income",
                    "index" to result.total,
                    "text" to next.text
                )
                continue
            }

            if (stopRequested) break

            if (!session.tap(next.bounds.centerX, next.bounds.centerY)) {
                result.failed++
                Diagnostics.warn("alipay_batch_tap_failed", "index" to result.total)
                continue
            }
            delay(DELAY_AFTER_TAP_MS)

            val detailXml = waitForDetail(session)
            if (detailXml == null) {
                result.failed++
                Diagnostics.warn("alipay_batch_detail_failed", "index" to result.total)
                session.pressBack()
                delay(DELAY_AFTER_BACK_MS)
                continue
            }

            val rawText = NodeTextExtractor.extract(detailXml)
            val rule = RuleReceiptParser.parse(rawText, AlipayBatchProfile.ALIPAY_PACKAGE)
            if (rule == null) {
                result.failed++
                Diagnostics.raw("alipay_batch_parse_failed", rawText, "index" to result.total)
                session.pressBack()
                delay(DELAY_AFTER_BACK_MS)
                continue
            }

            if (IncomeFilter.isIncome(rawText)) {
                result.income++
                Diagnostics.log(
                    "alipay_batch_income",
                    "index" to result.total,
                    "amount" to rule.amount,
                    "store" to rule.storeName
                )
                session.pressBack()
                delay(DELAY_AFTER_BACK_MS)
                continue
            }

            val duplicate = AutoRecordNotifier.findDuplicate(this, rule, "支付宝")
            if (duplicate != null) {
                result.duplicate++
                Diagnostics.log(
                    "alipay_batch_duplicate",
                    "index" to result.total,
                    "id" to duplicate.id,
                    "order" to rule.orderNumber,
                    "time" to rule.paymentTime
                )
                session.pressBack()
                delay(DELAY_AFTER_BACK_MS)
                continue
            }

            save(rule, rawText)
            result.success++
            Diagnostics.log(
                "alipay_batch_saved",
                "index" to result.total,
                "amount" to rule.amount,
                "original" to rule.originalAmount,
                "discount" to rule.discount,
                "store" to rule.storeName,
                "time" to rule.paymentTime,
                "order" to rule.orderNumber
            )

            session.pressBack()
            delay(DELAY_AFTER_BACK_MS)
        }
    }

    private suspend fun waitForBillList(
        session: ShizukuUiAutomationSession,
        density: Float
    ): Boolean {
        val deadline = SystemClock.elapsedRealtime() + WAIT_LIST_TIMEOUT_MS
        while (!stopRequested && SystemClock.elapsedRealtime() < deadline) {
            if (session.foregroundPackage() == AlipayBatchProfile.ALIPAY_PACKAGE) {
                val xml = session.dumpUi()
                if (!xml.isNullOrBlank()) {
                    val root = UiTreeParser.parse(xml)
                    if (root != null &&
                        !AlipayBatchProfile.isDetailPage(root) &&
                        AlipayBatchProfile.findRows(root, density).isNotEmpty()
                    ) {
                        return true
                    }
                }
            }
            delay(1000)
        }
        return false
    }

    private suspend fun selectMonth(
        session: ShizukuUiAutomationSession,
        target: YearMonth
    ): Boolean {
        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels

        if (currentMonthMatches(session, target)) return true

        // 顶部月份区域，打开“月份选择”面板。
        session.tap((width * 0.10f).toInt(), (height * 0.18f).toInt())
        delay(900)

        if (!pickWheelValue(session, target.year.toString(), isYear = true, width = width)) {
            Diagnostics.warn("alipay_batch_month_year_failed", "target" to target)
            session.pressBack()
            return false
        }
        delay(300)

        if (!pickWheelValue(session, target.monthValue.toString(), isYear = false, width = width)) {
            Diagnostics.warn("alipay_batch_month_value_failed", "target" to target)
            session.pressBack()
            return false
        }
        delay(300)

        // “确定”是 WebView 画布，没有节点，按底部固定位置点击。
        session.tap(width / 2, (height * 0.92f).toInt())
        delay(1200)

        val ok = currentMonthMatches(session, target)
        Diagnostics.log("alipay_batch_month_switch", "target" to target, "ok" to ok)
        return ok
    }

    private suspend fun currentMonthMatches(
        session: ShizukuUiAutomationSession,
        target: YearMonth
    ): Boolean {
        val xml = session.dumpUi() ?: return false
        val root = UiTreeParser.parse(xml) ?: return false
        val text = root.allTexts().joinToString(" ")
        val month = target.monthValue.toString().padStart(2, '0')
        return text.contains("${target.year}-$month") ||
            text.contains("$month-") ||
            text.contains("${target.monthValue}月")
    }

    /**
     * 在滚轮里选年份/月份。目标不在可见范围时，按列滑动一档再找。
     */
    private suspend fun pickWheelValue(
        session: ShizukuUiAutomationSession,
        value: String,
        isYear: Boolean,
        width: Int
    ): Boolean {
        repeat(15) {
            val xml = session.dumpUi() ?: return@repeat
            val root = UiTreeParser.parse(xml) ?: return@repeat
            val clickable = mutableListOf<UiNode>()
            fun collect(node: UiNode) {
                if (node.clickable) clickable.add(node)
                node.children.forEach(::collect)
            }
            collect(root)

            val target = clickable.firstOrNull { node ->
                val text = node.text?.trim().orEmpty()
                val bounds = node.bounds ?: return@firstOrNull false
                text == value &&
                    if (isYear) bounds.centerX < width / 2 else bounds.centerX > width / 2
            }
            if (target != null) {
                val bounds = target.bounds ?: return false
                session.tap(bounds.centerX, bounds.centerY)
                return true
            }

            val column = clickable.filter { node ->
                val text = node.text?.trim().orEmpty()
                val bounds = node.bounds ?: return@filter false
                if (isYear) {
                    text.matches(Regex("""\d{4}""")) && bounds.centerX < width / 2
                } else {
                    text.matches(Regex("""\d{1,2}""")) && bounds.centerX > width / 2
                }
            }
            val values = column.mapNotNull { it.text?.trim()?.toIntOrNull() }
            val bounds = column.mapNotNull { it.bounds }
            val targetValue = value.toIntOrNull() ?: return false
            if (values.isEmpty() || bounds.isEmpty()) return false

            val union = bounds.reduce { a, b -> a.union(b) }
            val x = union.centerX
            when {
                targetValue > (values.maxOrNull() ?: return false) ->
                    session.swipe(x, union.bottom - 40, x, union.top + 40, 400)
                targetValue < (values.minOrNull() ?: return false) ->
                    session.swipe(x, union.top + 40, x, union.bottom - 40, 400)
                else -> return false
            }
            delay(500)
        }
        return false
    }

    private suspend fun waitForDetail(session: ShizukuUiAutomationSession): String? {
        val deadline = SystemClock.elapsedRealtime() + DETAIL_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            val xml = session.dumpUi()
            if (!xml.isNullOrBlank()) {
                val root = UiTreeParser.parse(xml)
                if (root != null && AlipayBatchProfile.isDetailPage(root)) {
                    return xml
                }
            }
            delay(300)
        }
        return null
    }

    private suspend fun dumpWithRetry(
        session: ShizukuUiAutomationSession,
        retries: Int = 2
    ): String? {
        repeat(retries + 1) {
            val xml = session.dumpUi()
            if (!xml.isNullOrBlank()) return xml
            delay(300)
        }
        return null
    }

    /** 取列表行最后一个金额，并返回是否有负号。 */
    private fun lastRowMoney(text: String): Pair<Boolean, Double>? {
        val last = ROW_MONEY.findAll(text).lastOrNull() ?: return null
        val negative = last.groupValues[1] == "-"
        val value = last.groupValues[2].replace(",", "").toDoubleOrNull() ?: return null
        return negative to value
    }

    private suspend fun save(rule: RuleReceipt, rawText: String) {
        val categoryId = CategoryClassifier.suggest(rule.storeName.orEmpty(), rawText)
            ?: EditableReceipt.DEFAULT_CATEGORY_ID
        AccountingManager.save(
            EditableReceipt(
                screenshotUri = Uri.EMPTY,
                screenshotImage = null,
                rawText = rawText,
                amount = rule.amount?.toString().orEmpty(),
                discount = rule.discount?.toString().orEmpty(),
                originalAmount = rule.originalAmount?.toString().orEmpty(),
                storeName = rule.storeName.orEmpty(),
                paymentTime = rule.paymentTime.orEmpty(),
                paymentMethod = rule.paymentMethod.orEmpty(),
                orderNumber = rule.orderNumber.orEmpty(),
                sourceApp = "支付宝",
                categoryId = categoryId,
                origin = EditableReceipt.ORIGIN_AUTO_BATCH
            )
        )
    }

    private fun appLabel(pkg: String): String = runCatching {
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

    private fun finish(message: String) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        updateProgress(message)
        postResult(message)
        stopSelf()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.alipay_batch_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.alipay_batch_channel_desc)
            }
        )
    }

    private fun buildProgressNotification(text: String): Notification {
        val stopIntent = Intent(this, AlipayBatchService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.alipay_batch_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.alipay_batch_stop), stopPending)
            .build()
    }

    private fun updateProgress(text: String) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                .notify(ID_PROGRESS, buildProgressNotification(text))
        }
    }

    private fun postResult(message: String) {
        val intent = Intent(this, BillListActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            ID_RESULT,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.alipay_batch_result_title))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching {
            getSystemService(NotificationManager::class.java).notify(ID_RESULT, notification)
        }
    }

    private data class BatchResult(
        var total: Int = 0,
        var success: Int = 0,
        var duplicate: Int = 0,
        var income: Int = 0,
        var skipped: Int = 0,
        var failed: Int = 0,
        var waitFailed: Boolean = false,
        var monthFailed: Boolean = false
    )
}

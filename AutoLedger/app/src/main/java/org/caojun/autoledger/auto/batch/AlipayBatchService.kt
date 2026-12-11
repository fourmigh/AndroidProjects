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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.caojun.autoledger.Diagnostics
import org.caojun.autoledger.R
import org.caojun.autoledger.a11y.BillAccessibilityService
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
        const val EXTRA_BATCH_RESULT = "extra_batch_result"
        const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"

        private const val MAX_ITEMS_PER_MONTH = 200
        private const val MAX_ALL_MONTHS = 120
        private const val MAX_SCROLLS = 60
        private const val WAIT_LIST_TIMEOUT_MS = 60_000L
        private const val DETAIL_TIMEOUT_MS = 3_000L
        private const val DELAY_AFTER_TAP_MS = 900L
        private const val DELAY_AFTER_BACK_MS = 700L

        private val ROW_MONEY = Regex("""([+-])?\s*[¥￥]?\s*(\d+(?:,\d{3})*\.\d{1,2})""")
        private val SKIP_CATEGORIES = listOf("投资理财", "退款")
        private val PAYMENT_TIME = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""")
        private val YEAR_TEXT = Regex("""\b20\d{2}\b""")
        private val YEAR_ONLY = Regex("""20\d{2}""")
        private val MONTH_ONLY = Regex("""\d{1,2}""")
        private val MONTH_LABEL = Regex("""^\d{1,2}\s*月""")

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

    /** 批量期间保持 CPU 唤醒，降低被系统冻结的概率。 */
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    /** 一个 1x1 透明悬浮窗，让系统把本进程当成可见进程，避免被冻结。 */
    private var overlayView: android.view.View? = null

    override fun onCreate() {
        super.onCreate()
        Diagnostics.init(applicationContext)
        AccountingManager.init(applicationContext)
        CategoryRuleRepository.init(applicationContext)
        Diagnostics.log("alipay_batch_create")

        acquireWakeLock()
        showKeepAliveOverlay()

        createChannel()
        startForeground(
            ID_PROGRESS,
            buildProgressNotification(getString(R.string.alipay_batch_waiting))
        )
    }

    private fun showKeepAliveOverlay() {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            Diagnostics.warn("alipay_batch_overlay", "permission" to false)
            return
        }
        runCatching {
            val wm = getSystemService(android.view.WindowManager::class.java)
            val view = android.view.View(this)
            val params = android.view.WindowManager.LayoutParams(
                2,
                2,
                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                android.graphics.PixelFormat.TRANSLUCENT
            ).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
                x = 0
                y = 0
                alpha = 0f
            }
            wm.addView(view, params)
            overlayView = view
            Diagnostics.log("alipay_batch_overlay", "permission" to true)
        }.onFailure { Diagnostics.warn("alipay_batch_overlay_failed") }
    }

    private fun hideKeepAliveOverlay() {
        runCatching {
            overlayView?.let {
                val wm = getSystemService(android.view.WindowManager::class.java)
                wm.removeView(it)
            }
        }
        overlayView = null
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            wakeLock = pm.newWakeLock(
                android.os.PowerManager.PARTIAL_WAKE_LOCK,
                "AutoLedger:alipay_batch"
            ).apply {
                setReferenceCounted(false)
                acquire(2 * 60 * 60 * 1000L)
            }
            Diagnostics.log("alipay_batch_wake_lock", "held" to (wakeLock?.isHeld == true))
        }.onFailure { Diagnostics.warn("alipay_batch_wake_lock_failed") }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_STOP) {
            if (!started) {
                Diagnostics.log("alipay_batch_stop_ignored", "reason" to "NOT_STARTED")
                return START_NOT_STICKY
            }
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
        releaseWakeLock()
        hideKeepAliveOverlay()
        Diagnostics.log("alipay_batch_destroy")
        super.onDestroy()
    }

    private suspend fun runBatch(target: YearMonth, all: Boolean) {
        // 批量期间停掉单笔自动记账，避免多个 Shizuku 会话互相打断。
        AutoRecordService.stop(this)

        val range = if (all) {
            getString(R.string.alipay_batch_range_from, target.year, target.monthValue)
        } else {
            getString(R.string.alipay_batch_range_month, target.year, target.monthValue)
        }

        val targets = if (all) {
            (0 until MAX_ALL_MONTHS).map { target.minusMonths(it.toLong()) }
        } else {
            listOf(target)
        }
        Diagnostics.log(
            "alipay_batch_run",
            "target" to target,
            "all" to all,
            "months" to targets.size
        )

        val a11y = BillAccessibilityService.instance
        val result = if (a11y != null) {
            Diagnostics.log("alipay_batch_input", "mode" to "a11y")
            runBatchInner(A11yBatchInput(a11y), targets)
        } else {
            Diagnostics.log("alipay_batch_input", "mode" to "shizuku")
            val automation = ShizukuUiAutomation(applicationContext)
            try {
                automation.withSession { session ->
                    runBatchInner(ShizukuBatchInput(session), targets)
                }
            } catch (t: Throwable) {
                Diagnostics.error("alipay_batch_session_failed", t)
                null
            }
        }

        if (result == null) {
            Diagnostics.warn("alipay_batch_input_unavailable")
            finish(getString(R.string.alipay_batch_shizuku_failed), range)
            return
        }
        if (result.waitFailed) {
            finish(getString(R.string.alipay_batch_list_not_found), range)
            return
        }
        if (result.readFailed) {
            finish(getString(R.string.alipay_batch_read_failed, result.success), range)
            return
        }
        if (result.monthFailed) {
            finish(
                getString(
                    R.string.alipay_batch_month_failed,
                    target.year,
                    target.monthValue
                ),
                range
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
            ),
            range
        )
    }

    private suspend fun runBatchInner(
        input: BatchInput,
        targets: List<YearMonth>
    ): BatchResult {
        val result = BatchResult()
        val density = resources.displayMetrics.density
        val processed = mutableSetOf<String>()

        updateProgress(getString(R.string.alipay_batch_opening))
        if (!autoNavigate(input, density)) {
            Diagnostics.warn("alipay_batch_nav_failed")
            updateProgress(getString(R.string.alipay_batch_waiting))
            if (!waitForBillList(input, density)) {
                result.waitFailed = true
                return result
            }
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

            if (!selectMonth(input, target, density)) {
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

            // 切月后确认从该月第一笔开始，已经在顶部就不滑动。
            scrollListToTop(input, target)

            runMonth(input, target, result, processed, density)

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
        input: BatchInput,
        target: YearMonth,
        result: BatchResult,
        processed: MutableSet<String>,
        density: Float
    ) {
        var scrolls = 0
        var monthCount = 0
        var detailBackAttempts = 0
        var dumpFailures = 0
        var lastPageSignature: String? = null
        var samePageCount = 0
        var lastPageSignatures: Set<String> = emptySet()
        var jumpRetries = 0

        while (!stopRequested && monthCount < MAX_ITEMS_PER_MONTH) {
            val xml = dumpWithRetry(input)
            if (xml.isNullOrBlank()) {
                dumpFailures++
                Diagnostics.warn(
                    "alipay_batch_dump_failed",
                    "count" to dumpFailures,
                    "total" to result.total
                )
                if (dumpFailures >= 3) {
                    result.readFailed = true
                    break
                }
                delay(1500)
                continue
            }
            dumpFailures = 0

            val root = UiTreeParser.parse(xml)
            if (root == null) {
                Diagnostics.warn("alipay_batch_parse_failed", "len" to xml.length)
                delay(500)
                continue
            }

            // 如果误入详情页，先返回列表。
            if (AlipayBatchProfile.isDetailPage(root)) {
                detailBackAttempts++
                if (detailBackAttempts > 3 || !backToList(input, density)) {
                    Diagnostics.warn("alipay_batch_detail_back_failed", "total" to result.total)
                    result.readFailed = true
                    break
                }
                continue
            }
            detailBackAttempts = 0

            val screenHeight = resources.displayMetrics.heightPixels
            val rows = AlipayBatchProfile.findRows(root, density)

            // 新一屏和上一屏完全无重叠，说明滚动跳过了内容，回退一步重来。
            val currentSignatures = rows.map { it.signature }
            if (lastPageSignatures.isNotEmpty() && currentSignatures.isNotEmpty()) {
                val overlap = currentSignatures.any { it in lastPageSignatures }
                if (!overlap && jumpRetries < 3) {
                    jumpRetries++
                    Diagnostics.warn(
                        "alipay_batch_scroll_jump",
                        "retry" to jumpRetries,
                        "total" to result.total
                    )
                    scrollListBack(input)
                    delay(800)
                    continue
                }
            }
            jumpRetries = 0
            lastPageSignatures = currentSignatures.toSet()

            val fullyVisible = rows.filter { it.bounds.bottom <= screenHeight - 80 }
            val next = fullyVisible.firstOrNull {
                it.signature !in processed && !AlipayBatchProfile.isSummaryRow(it.text)
            }

            if (next == null) {
                // 滚动后页面内容完全没变，说明已经到底，不再空转。
                val pageSignature = rows.joinToString("|") { it.signature }
                if (pageSignature == lastPageSignature) {
                    samePageCount++
                } else {
                    samePageCount = 0
                    lastPageSignature = pageSignature
                }
                if (samePageCount >= 2) {
                    Diagnostics.log(
                        "alipay_batch_end",
                        "reason" to "NO_MORE_ROWS",
                        "total" to result.total
                    )
                    break
                }
                if (scrolls >= MAX_SCROLLS) {
                    Diagnostics.log("alipay_batch_end", "reason" to "MAX_SCROLLS", "total" to result.total)
                    break
                }
                val ok = scrollList(input)
                if (!ok) {
                    Diagnostics.warn("alipay_batch_scroll_failed", "total" to result.total)
                    result.readFailed = true
                    break
                }
                delay(900)
                scrolls++
                continue
            }

            scrolls = 0
            lastPageSignature = null
            samePageCount = 0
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

            if (!input.tap(next.bounds.centerX, next.bounds.centerY)) {
                result.failed++
                Diagnostics.warn("alipay_batch_tap_failed", "index" to result.total)
                continue
            }
            delay(DELAY_AFTER_TAP_MS)

            val detailXml = waitForDetail(input)
            if (detailXml == null) {
                result.failed++
                Diagnostics.warn("alipay_batch_detail_failed", "index" to result.total)
                if (!backToList(input, density)) {
                result.readFailed = true
                break
            }
                continue
            }

            val rawText = NodeTextExtractor.extract(detailXml)
            val rule = RuleReceiptParser.parse(rawText, AlipayBatchProfile.ALIPAY_PACKAGE)
            if (rule == null) {
                result.failed++
                Diagnostics.raw("alipay_batch_parse_failed", rawText, "index" to result.total)
                if (!backToList(input, density)) {
                    result.readFailed = true
                    break
                }
                continue
            }

            // 月份归属以详情页的支付时间为准，列表行上的日期不可靠。
            val paymentMonth = paymentMonth(rule.paymentTime)
            if (paymentMonth != null && paymentMonth != target) {
                Diagnostics.log(
                    "alipay_batch_end",
                    "reason" to "PAYMENT_MONTH",
                    "paymentTime" to rule.paymentTime,
                    "target" to target,
                    "total" to result.total
                )
                if (!backToList(input, density)) {
                    result.readFailed = true
                }
                break
            }

            if (IncomeFilter.isIncome(rawText)) {
                result.income++
                Diagnostics.log(
                    "alipay_batch_income",
                    "index" to result.total,
                    "amount" to rule.amount,
                    "store" to rule.storeName
                )
                if (!backToList(input, density)) {
                    result.readFailed = true
                    break
                }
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
                if (!backToList(input, density)) {
                result.readFailed = true
                break
            }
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

            if (!backToList(input, density)) {
                result.readFailed = true
                break
            }
        }
    }

    private fun launchAlipay(): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(ALIPAY_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            ?: return false
        return runCatching { startActivity(intent) }.isSuccess
    }

    private suspend fun autoNavigate(
        input: BatchInput,
        density: Float
    ): Boolean {
        updateProgress(getString(R.string.alipay_batch_opening))
        if (!launchAlipay()) return false
        delay(3000)

        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels

        // 首页底部“我的”
        if (!clickNodeText(input, "我的", bottomOnly = true)) {
            input.tap((width * 0.89f).toInt(), (height * 0.95f).toInt())
        }
        delay(2000)

        // 可能已经在账单页，先确认一次。
        var billOk = waitForBillPage(input, density, 2_000)

        if (!billOk) {
            // 优先按节点找“账单”，位置不对时才轻滑一次，不要每次都在页面上拉一下。
            if (!clickNodeText(input, "账单")) {
                input.swipe(
                    (width * 0.5f).toInt(),
                    (height * 0.30f).toInt(),
                    (width * 0.5f).toInt(),
                    (height * 0.55f).toInt(),
                    800
                )
                delay(700)
                clickNodeText(input, "账单")
            }
            billOk = waitForBillPage(input, density, 8_000)

            // 找不到节点时，按固定位置尝试“账单”入口；失败不再乱点/返回。
            if (!billOk) {
                input.tap(
                    (width * 0.217f).toInt(),
                    (height * 0.32f).toInt()
                )
                billOk = waitForBillPage(input, density, 10_000)
            }
        }

        if (!billOk) {
            Diagnostics.warn("alipay_batch_nav_bill_failed")
            // 可能已经进入账单页但页面判断没命中，继续尝试点“支出”和等待列表。
        }

        // 账单页顶部“支出”筛选：节点找不到时按坐标兜底。
        var expenseClicked = false
        for (i in 0 until 2) {
            if (clickNodeText(input, "支出", topOnly = true)) {
                expenseClicked = true
                break
            }
            delay(500)
        }
        if (!expenseClicked) {
            // 账单页顶部“支出”tab 的固定位置，之前验证可用。
            expenseClicked = input.tap(
                (width * 0.25f).toInt(),
                (height * 0.13f).toInt()
            )
        }
        if (expenseClicked) {
            delay(1500)
        } else {
            Diagnostics.warn("alipay_batch_expense_tab_missing")
        }

        Diagnostics.log("alipay_batch_nav_ok")
        return waitForBillList(input, density)
    }

    private suspend fun clickNodeText(
        input: BatchInput,
        text: String,
        bottomOnly: Boolean = false,
        topOnly: Boolean = false
    ): Boolean {
        val xml = input.dump() ?: return false
        val root = UiTreeParser.parse(xml) ?: return false
        val height = resources.displayMetrics.heightPixels
        val candidates = mutableListOf<UiNode>()

        fun visit(node: UiNode) {
            val value = node.text?.trim().orEmpty()
            val desc = node.contentDesc?.trim().orEmpty()
            val bounds = node.bounds
            if ((value == text || desc == text) &&
                bounds != null && bounds.width > 0 && bounds.height > 0
            ) {
                val inRange = when {
                    bottomOnly -> bounds.top >= height * 0.8f
                    topOnly -> bounds.top <= height * 0.3f
                    else -> true
                }
                if (inRange) candidates.add(node)
            }
            node.children.forEach(::visit)
        }
        visit(root)

        val target = if (bottomOnly) {
            candidates.maxByOrNull { it.bounds?.top ?: Int.MIN_VALUE }
        } else {
            candidates.minByOrNull { it.bounds?.top ?: Int.MAX_VALUE }
        } ?: return false
        val bounds = target.bounds ?: return false
        return input.tap(bounds.centerX, bounds.centerY)
    }

    private suspend fun isBillPage(
        input: BatchInput,
        density: Float
    ): Boolean {
        val xml = input.dump() ?: return false
        val root = UiTreeParser.parse(xml) ?: return false
        if (root.packageName != ALIPAY_PACKAGE) return false
        val text = root.allTexts().joinToString(" ")
        if (text.contains("搜索交易记录") || text.contains("筛选")) return true
        return AlipayBatchProfile.findRows(root, density).isNotEmpty()
    }

    private suspend fun waitForBillPage(
        input: BatchInput,
        density: Float,
        timeoutMs: Long = 5_000L
    ): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isBillPage(input, density)) return true
            delay(500)
        }
        return false
    }

    private suspend fun backToList(
        input: BatchInput,
        density: Float
    ): Boolean {
        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels
        val backX = (width * 0.045f).toInt()
        val backY = (height * 0.048f).toInt()

        fun isListPage(xml: String?): Boolean {
            if (xml.isNullOrBlank()) return false
            val root = UiTreeParser.parse(xml) ?: return false
            return !AlipayBatchProfile.isDetailPage(root) &&
                AlipayBatchProfile.findRows(root, density).isNotEmpty()
        }

        repeat(2) { attempt ->
            val pkg = withTimeoutOrNull(3_000) { input.foregroundPackage() }
            if (pkg == null) {
                Diagnostics.warn("alipay_batch_back_failed", "reason" to "PKG_TIMEOUT", "attempt" to attempt)
                return false
            }
            if (pkg != ALIPAY_PACKAGE) {
                Diagnostics.warn(
                    "alipay_batch_back_failed",
                    "reason" to "LEFT_APP",
                    "pkg" to pkg,
                    "attempt" to attempt
                )
                return false
            }

            val xml = input.dump()
            if (xml.isNullOrBlank()) {
                Diagnostics.warn("alipay_batch_back_failed", "reason" to "DUMP_FAILED", "attempt" to attempt)
                return false
            }
            val root = UiTreeParser.parse(xml)
            if (root == null) {
                Diagnostics.warn("alipay_batch_back_failed", "reason" to "PARSE_FAILED", "attempt" to attempt)
                return false
            }
            if (!AlipayBatchProfile.isDetailPage(root) &&
                AlipayBatchProfile.findRows(root, density).isNotEmpty()
            ) {
                return true
            }

            // 优先点无障碍里的“返回”按钮，找不到再按左上角坐标。
            val back = findBackNode(root)
            Diagnostics.log(
                "alipay_batch_back",
                "attempt" to attempt,
                "node" to (back != null),
                "detail" to AlipayBatchProfile.isDetailPage(root),
                "rows" to AlipayBatchProfile.findRows(root, density).size
            )
            if (back?.bounds != null) {
                input.tap(back.bounds!!.centerX, back.bounds!!.centerY)
            } else {
                input.tap(backX, backY)
            }
            delay(1000)
            if (isListPage(input.dump())) return true

            // 点按钮没生效时补一次系统返回键。
            input.back()
            delay(1000)
            if (isListPage(input.dump())) return true
        }
        Diagnostics.warn("alipay_batch_back_failed", "reason" to "STILL_DETAIL")
        return false
    }

    private fun findBackNode(root: UiNode): UiNode? {
        val height = resources.displayMetrics.heightPixels
        var result: UiNode? = null
        fun visit(node: UiNode) {
            if (result != null) return
            val text = node.text?.trim().orEmpty()
            val desc = node.contentDesc?.trim().orEmpty()
            val bounds = node.bounds
            if (bounds != null && bounds.top <= height * 0.2f &&
                (text == "返回" || desc == "返回")
            ) {
                result = node
                return
            }
            node.children.forEach(::visit)
        }
        visit(root)
        return result
    }

    /** 小步慢滚，滚动幅度小于一屏，避免 WebView 惯性跳过账单。 */
    private suspend fun scrollList(input: BatchInput): Boolean {
        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels
        val x = width / 2
        val fromY = (height * 0.62f).toInt()
        val toY = (height * 0.40f).toInt()
        return withTimeoutOrNull(10_000) {
            input.swipe(x, fromY, x, toY, 1200)
        } ?: false
    }

    /** 回退一小步，用于滚动跳过头时找回丢失的行。 */
    private suspend fun scrollListBack(input: BatchInput): Boolean {
        val height = resources.displayMetrics.heightPixels
        val width = resources.displayMetrics.widthPixels
        val x = width / 2
        val fromY = (height * 0.40f).toInt()
        val toY = (height * 0.62f).toInt()
        return withTimeoutOrNull(10_000) {
            input.swipe(x, fromY, x, toY, 1200)
        } ?: false
    }

    /**
     * 进入某个月后确认从该月第一笔开始。
     * 支付宝切换月份后通常已经在该月顶部，所以先检查，确实不在顶部才轻滑，最多 2 次。
     */
    private suspend fun scrollListToTop(input: BatchInput, target: YearMonth) {
        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels
        val density = resources.displayMetrics.density
        val x = width / 2
        val fromY = (height * 0.34f).toInt()
        val toY = (height * 0.52f).toInt()

        repeat(2) { attempt ->
            val root = input.dump()?.let { UiTreeParser.parse(it) } ?: return
            val rows = AlipayBatchProfile.findRows(root, density)
            val firstMonth = rows.firstOrNull()?.let { AlipayBatchProfile.rowMonth(it.text) }
            Diagnostics.log(
                "alipay_batch_top_check",
                "attempt" to attempt,
                "firstMonth" to firstMonth,
                "target" to target,
                "rows" to rows.size
            )
            // 第一行已经是目标月，说明在当月顶部（列表按时间倒序）。
            if (firstMonth == null || firstMonth == target.monthValue) return

            withTimeoutOrNull(5_000) {
                input.swipe(x, fromY, x, toY, 1000)
            }
            delay(600)
        }
    }

    private suspend fun waitForBillList(
        input: BatchInput,
        density: Float
    ): Boolean {
        val deadline = SystemClock.elapsedRealtime() + WAIT_LIST_TIMEOUT_MS
        while (!stopRequested && SystemClock.elapsedRealtime() < deadline) {
            val xml = input.dump()
            if (!xml.isNullOrBlank()) {
                val root = UiTreeParser.parse(xml)
                if (root == null) {
                    Diagnostics.warn("alipay_batch_parse_failed", "len" to xml.length)
                } else {
                    val rows = AlipayBatchProfile.findRows(root, density)
                    Diagnostics.log(
                        "alipay_batch_rows",
                        "len" to xml.length,
                        "rows" to rows.size,
                        "detail" to AlipayBatchProfile.isDetailPage(root),
                        "summary" to AlipayBatchProfile.isSummaryPage(
                            root.allTexts().joinToString(" ")
                        )
                    )
                    if (!AlipayBatchProfile.isDetailPage(root) && rows.isNotEmpty()) {
                        return true
                    }
                }
            }
            delay(1000)
        }
        return false
    }

    private suspend fun selectMonth(
        input: BatchInput,
        target: YearMonth,
        density: Float
    ): Boolean {
        if (currentMonthMatches(input, target)) return true

        // 切回当前月：列表通常只是停在旧月份，滚回顶部就是最新，不必打开月份面板。
        if (target == YearMonth.now()) {
            scrollToLatest(input, density)
            if (currentMonthMatches(input, target)) return true
        }

        repeat(2) { attempt ->
            if (selectMonthOnce(input, target)) return true
            Diagnostics.warn(
                "alipay_batch_month_retry",
                "attempt" to attempt,
                "target" to target
            )
            // 失败后不要再按返回，避免退出账单页；先确认还在账单页再重试。
            if (!isBillPage(input, density)) {
                Diagnostics.warn("alipay_batch_month_left_bill_page", "target" to target)
                // 可能还停在月份选择页，先关掉再退出。
                if (hasMonthWheel(input)) {
                    if (!clickText(input, "取消")) input.back()
                    delay(800)
                }
                return false
            }
            delay(800)
        }
        return false
    }

    /** 一直向下滑到列表最新处（出现当前月的行），最多 15 次。 */
    private suspend fun scrollToLatest(input: BatchInput, density: Float) {
        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels
        val x = width / 2
        val fromY = (height * 0.32f).toInt()
        val toY = (height * 0.60f).toInt()
        val currentMonth = YearMonth.now().monthValue

        repeat(20) { step ->
            val root = input.dump()?.let { UiTreeParser.parse(it) } ?: return
            val rows = AlipayBatchProfile.findRows(root, density)
            val months = rows.mapNotNull { AlipayBatchProfile.rowMonth(it.text) }
            Diagnostics.log(
                "alipay_batch_scroll_latest",
                "step" to step,
                "months" to months.take(3),
                "texts" to rows.take(2).joinToString(" || ") { it.text.take(60) }
            )
            // 完全判断不出月份就停，交给月份面板。
            if (months.isEmpty()) return
            if (months.first() == currentMonth) return

            withTimeoutOrNull(5_000) {
                input.swipe(x, fromY, x, toY, 1000)
            }
            delay(500)
        }
    }

    private suspend fun selectMonthOnce(
        input: BatchInput,
        target: YearMonth
    ): Boolean {
        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels

        if (currentMonthMatches(input, target)) return true

        val monthX = (width * 0.10f).toInt()
        val monthY = (height * 0.18f).toInt()
        if (!hasMonthWheel(input)) {
            openMonthPanel(input)
            delay(1200)
        }
        if (!hasMonthWheel(input)) {
            Diagnostics.warn("alipay_batch_month_panel_retry", "target" to target)
            input.tap(monthX, monthY)
            delay(1400)
        }
        if (!hasMonthWheel(input)) {
            Diagnostics.warn("alipay_batch_month_panel_missing", "target" to target)
            return false
        }

        if (!pickWheelValue(input, target.year.toString(), isYear = true, width = width)) {
            Diagnostics.warn("alipay_batch_month_year_failed", "target" to target)
            return false
        }
        delay(300)

        if (!pickWheelValue(input, target.monthValue.toString(), isYear = false, width = width)) {
            Diagnostics.warn("alipay_batch_month_value_failed", "target" to target)
            return false
        }
        delay(300)

        // “确定”优先找节点，找不到再按底部固定位置点击。
        if (!clickText(input, "确定")) {
            input.tap(width / 2, (height * 0.92f).toInt())
        }

        // 切月后列表要重新加载，轮询确认，不能只等一次。
        var ok = false
        for (i in 0 until 5) {
            delay(800)
            if (currentMonthMatches(input, target)) {
                ok = true
                break
            }
        }

        // 面板没关掉就取消，避免停在选择页。
        if (hasMonthWheel(input)) {
            Diagnostics.warn("alipay_batch_month_panel_stuck", "target" to target)
            if (!clickText(input, "取消")) input.back()
            delay(1000)
        }

        Diagnostics.log("alipay_batch_month_switch", "target" to target, "ok" to ok)
        return ok
    }

    /** 点顶部 “12月 ▼” 打开月份面板，优先按节点找。 */
    private suspend fun openMonthPanel(input: BatchInput): Boolean {
        val xml = input.dump() ?: return false
        val root = UiTreeParser.parse(xml) ?: return false
        val height = resources.displayMetrics.heightPixels
        var target: UiNode? = null

        fun visit(node: UiNode) {
            if (target != null) return
            val bounds = node.bounds
            if (bounds != null && bounds.top < height * 0.26f) {
                val text = node.text?.trim().orEmpty()
                val desc = node.contentDesc?.trim().orEmpty()
                if (MONTH_LABEL.matches(text) || MONTH_LABEL.matches(desc)) {
                    target = node
                    return
                }
            }
            node.children.forEach(::visit)
        }
        visit(root)

        val bounds = target?.bounds ?: run {
            Diagnostics.warn("alipay_batch_month_label_missing")
            return false
        }
        return input.tap(bounds.centerX, bounds.centerY)
    }

    private suspend fun currentMonthMatches(
        input: BatchInput,
        target: YearMonth
    ): Boolean {
        val xml = input.dump() ?: return false
        val root = UiTreeParser.parse(xml) ?: return false

        // 只看列表行上的真实日期，"11月-电费" 这种商户名不能作为月份依据。
        val density = resources.displayMetrics.density
        val months = AlipayBatchProfile.findRows(root, density)
            .mapNotNull { AlipayBatchProfile.rowMonth(it.text) }
        if (months.isEmpty()) {
            // 第一屏只有“10:11”这种时间、没有日期，说明列表在本月顶部。
            return target == YearMonth.now()
        }
        return months.first() == target.monthValue
    }

    /**
     * 在 NumberPicker 滚轮里选年份/月份。
     * 滚轮只显示上/中/下三项，目标不可见时点击离目标最近的可见项，逐格靠近。
     */
    private suspend fun pickWheelValue(
        input: BatchInput,
        value: String,
        isYear: Boolean,
        width: Int
    ): Boolean {
        val targetValue = value.toIntOrNull() ?: return false

        repeat(15) {
            val xml = input.dump() ?: return@repeat
            val root = UiTreeParser.parse(xml) ?: return@repeat
            val nodes = mutableListOf<UiNode>()
            fun collect(node: UiNode) {
                nodes.add(node)
                node.children.forEach(::collect)
            }
            collect(root)

            val column = nodes.filter { node ->
                val text = node.text?.trim().orEmpty()
                val bounds = node.bounds ?: return@filter false
                bounds.width > 0 && bounds.height > 0 &&
                    if (isYear) {
                        text.matches(Regex("""\d{4}""")) && bounds.centerX < width / 2
                    } else {
                        text.matches(Regex("""\d{1,2}""")) && bounds.centerX > width / 2
                    }
            }
            if (column.isEmpty()) return false

            val values = column.mapNotNull { node ->
                node.text?.trim()?.toIntOrNull()?.let { it to node }
            }
            if (values.isEmpty()) return false

            val target = values.firstOrNull { it.first == targetValue }
            if (target != null) {
                val node = target.second
                // NumberPicker 里选中项是 TextView，未选中项是 Button。
                val selected = node.className?.toString()?.contains("TextView") == true
                if (selected) return true

                val bounds = node.bounds ?: return false
                input.tap(bounds.centerX, bounds.centerY)
                delay(500)
                return@repeat
            }

            val nearest = values.minByOrNull { ringDistance(it.first, targetValue, isYear) }
                ?: return false
            val bounds = nearest.second.bounds ?: return false
            input.tap(bounds.centerX, bounds.centerY)
            delay(600)
        }
        return false
    }

    /** 年份按直线距离，月份按 1-12 环形距离。 */
    private fun ringDistance(a: Int, b: Int, isYear: Boolean): Int {
        val diff = kotlin.math.abs(a - b)
        if (isYear) return diff
        val mod = diff % 12
        return kotlin.math.min(mod, 12 - mod)
    }

    /** 月份选择面板是否已打开：滚轮里同时有纯数字的年份和月份。 */
    private suspend fun hasMonthWheel(input: BatchInput): Boolean {
        val xml = input.dump() ?: return false
        val root = UiTreeParser.parse(xml) ?: return false
        var years = 0
        var months = 0

        fun visit(node: UiNode) {
            val text = node.text?.trim().orEmpty()
            if (node.bounds != null && text.isNotEmpty()) {
                if (YEAR_ONLY.matches(text)) years++
                if (MONTH_ONLY.matches(text)) months++
            }
            node.children.forEach(::visit)
        }
        visit(root)
        return years > 0 && months > 0
    }

    /** 按文本点击节点，找不到返回 false。 */
    private suspend fun clickText(input: BatchInput, text: String): Boolean {
        val xml = input.dump() ?: return false
        val root = UiTreeParser.parse(xml) ?: return false
        var target: UiNode? = null
        fun visit(node: UiNode) {
            if (target != null) return
            val value = node.text?.trim().orEmpty()
            val desc = node.contentDesc?.trim().orEmpty()
            if (value == text || desc == text) {
                target = node
                return
            }
            node.children.forEach(::visit)
        }
        visit(root)
        val bounds = target?.bounds ?: return false
        return input.tap(bounds.centerX, bounds.centerY)
    }

    private suspend fun waitForDetail(input: BatchInput): String? {
        val deadline = SystemClock.elapsedRealtime() + DETAIL_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            val xml = input.dump()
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
        input: BatchInput,
        retries: Int = 2
    ): String? {
        repeat(retries + 1) {
            val xml = input.dump()
            if (!xml.isNullOrBlank()) return xml
            delay(600)
        }
        return null
    }

    /** 从详情页支付时间 "2026-11-28 10:14:48" 取年月。 */
    private fun paymentMonth(time: String?): YearMonth? {
        if (time.isNullOrBlank()) return null
        val match = PAYMENT_TIME.find(time) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        if (year in 2000..2100 && month in 1..12) return YearMonth.of(year, month)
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

    private fun finish(message: String, range: String? = null) {
        val text = if (range != null) "$range\n$message" else message
        // 移除进度通知，只保留一条结果通知，避免通知栏出现两条相同内容。
        stopForeground(STOP_FOREGROUND_REMOVE)
        postResult(text)
        bringAppToFront(text)
        stopSelf()
    }

    /** 批量结束后自动回到自动记账，并把结果带回去弹窗展示。 */
    private fun bringAppToFront(message: String) {
        runCatching {
            startActivity(
                Intent(this, org.caojun.autoledger.MainActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                    putExtra(EXTRA_BATCH_RESULT, message)
                }
            )
            Diagnostics.log("alipay_batch_bring_front")
        }.onFailure { Diagnostics.warn("alipay_batch_bring_front_failed") }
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
        var monthFailed: Boolean = false,
        var readFailed: Boolean = false
    )
}

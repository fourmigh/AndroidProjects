package org.caojun.kuaishoucheckin.automation

import android.os.SystemClock
import kotlinx.coroutines.delay
import org.caojun.kuaishoucheckin.capture.ScreenScan
import org.caojun.kuaishoucheckin.capture.ScreenScanner
import org.caojun.kuaishoucheckin.logic.CompletionDetector
import org.caojun.kuaishoucheckin.logic.Controls
import org.caojun.kuaishoucheckin.logic.CountdownParser
import org.caojun.kuaishoucheckin.logic.CountdownTracker
import org.caojun.kuaishoucheckin.logic.PageDetector
import org.caojun.kuaishoucheckin.logic.PageKind
import org.caojun.kuaishoucheckin.logic.RecordStatus
import org.caojun.kuaishoucheckin.logic.Rules
import org.caojun.kuaishoucheckin.logic.ScreenElement
import org.caojun.kuaishoucheckin.logic.TaskCard
import org.caojun.kuaishoucheckin.logic.TaskDecision
import org.caojun.kuaishoucheckin.logic.TaskExtractor
import org.caojun.kuaishoucheckin.logic.TaskMode
import org.caojun.shizuku.automation.ShizukuUiAutomationSession

private enum class WatchKind {
    COMPLETED,
    RETURNED_TO_LIST,
    LIVE_ROOM_EXITED,
    TIMEOUT,
    EXTERNAL_BLOCKED,
    AUTH,
    PAY,
    STOPPED
}

private data class WatchOutcome(
    val kind: WatchKind,
    val detail: String
)

private enum class ReturnKind(val label: String) {
    LIST("已返回"),
    TASK_CENTER_DONE("任务中心今日入口已消失"),
    AUTH("需要登录/验证"),
    PAY_STUCK("支付弹窗无法关闭"),
    LOST("返回次数用完"),
    LEFT_APP("已切换到本应用"),
    STOPPED("已停止")
}

private enum class AttemptKind {
    DONE,
    UNVERIFIED,
    LIVE_RETRY,
    INCOMPLETE,
    STOPPED
}

private data class AttemptOutcome(
    val kind: AttemptKind,
    val detail: String,
    val fatal: Boolean = false
)

private enum class Presence {
    PRESENT,
    ABSENT,
    UNKNOWN
}

/**
 * “连续打卡白拿好礼”自动执行器。
 *
 * 进入时要求用户已经手动打开活动任务页；之后循环扫描任务卡、过滤付费/非目标任务、
 * 执行免费视频/广告任务、等待倒计时、处理直播间跳转、返回并校验，再执行下一个。
 */
class CheckInRunner(
    private val session: ShizukuUiAutomationSession,
    private val scanner: ScreenScanner,
    private val config: CheckInConfig,
    private val ownPackage: String,
    private val density: Float,
    private val fallbackWidth: Int,
    private val fallbackHeight: Int,
    private val isStopRequested: () -> Boolean,
    private val onStatus: (String) -> Unit
) {

    private data class Snapshot(
        val fg: String?,
        val scan: ScreenScan
    ) {
        val elements: List<ScreenElement> get() = scan.elements
        val width: Int get() = scan.screenWidth
        val height: Int get() = scan.screenHeight
    }

    private var lastStatus: String = ""
    private var latestDebugLines: List<String> = emptyList()
    private val actionLog = mutableListOf<String>()
    private var expandAttempts = 0

    suspend fun run(): RunnerResult {
        val startedAt = now()
        val records = LinkedHashMap<String, RunTaskRecord>()
        var lastDebug: List<String> = emptyList()
        actionLog.clear()
        expandAttempts = 0

        setStatus("请切换到快手极速版，进入“连续打卡白拿好礼”页面")
        val entered = waitForTaskPage()
        if (stopped()) return finish("已手动停止", records, lastDebug, stopped = true)
        if (!entered) {
            return finish(
                "等待进入活动页超时，请确认已打开“连续打卡白拿好礼”页面后重试",
                records,
                lastDebug
            )
        }

        if (config.dryRun) {
            return runDry(records)
        }

        return runAutomation(startedAt, records)
    }

    // ---------------------------------------------------------------- phases

    private suspend fun waitForTaskPage(): Boolean {
        val deadline = now() + config.waitTaskListMs
        while (!stopped() && now() < deadline) {
            val fg = foreground()
            if (fg == AppConfig.TARGET_PACKAGE || fg == null) {
                val scan = scanner.scan(useOcr = true)
                when (PageDetector.detect(scan.elements)) {
                    PageKind.TASK_LIST, PageKind.OPTION_SHEET -> return true
                    PageKind.TASK_CENTER -> {
                        // 如果用户停在快手“任务中心”，点“去打卡”进入连续打卡活动页。
                        val enter = Controls.find(scan.elements, Controls.ENTER_ACTIVITY)
                        if (enter != null) {
                            noteAction("tap '去打卡' @(${enter.bounds.centerX},${enter.bounds.centerY})")
                            session.tap(enter.bounds.centerX, enter.bounds.centerY)
                            delay(1_200)
                        }
                    }

                    else -> Unit
                }
            }
            delay(config.waitPollMs)
        }
        return false
    }

    private suspend fun runDry(records: LinkedHashMap<String, RunTaskRecord>): RunnerResult {
        var snap = scan()
        // 任务可能被“展开更多任务”折叠，演练前也先展开，避免只列出前几个任务。
        while (expandTasksIfNeeded(snap)) {
            delay(900)
            snap = scan()
        }
        val debug = debugLines(snap)
        if (PageDetector.detect(snap.elements) == PageKind.OPTION_SHEET) {
            return RunnerResult(
                message = "演练扫描：当前停留在任务方式选择弹窗，请先关闭弹窗回到任务列表再试",
                records = emptyList(),
                debugLines = debug,
                stopped = false
            )
        }
        val cards = extractCards(snap)
        val completion = CompletionDetector.detect(snap.elements)
        if (cards.isEmpty() && completion.allDone) {
            return RunnerResult(
                message = "演练扫描完成：${completion.message}，无需执行",
                records = emptyList(),
                debugLines = debug,
                stopped = false
            )
        }
        // 演练结果也按实际执行顺序展示：从最后一个任务开始，自下而上。
        cards.asReversed().forEachIndexed { index, card ->
            val status = if (card.eligible) RecordStatus.DRY_ELIGIBLE else RecordStatus.DRY_SKIPPED
            val detail = if (card.eligible) {
                "${card.mode?.label.orEmpty()}，${card.classification.reason}"
            } else {
                card.classification.reason
            }
            records["${card.key}#$index"] = RunTaskRecord(
                key = card.key,
                title = card.title,
                mode = card.mode,
                status = status,
                attempts = 0,
                detail = detail
            )
        }
        val eligible = cards.count { it.eligible }
        val message = if (cards.isEmpty()) {
            "演练扫描完成：当前屏幕没有识别到带“去完成”等按钮的任务卡"
        } else {
            "演练扫描完成：识别到 ${cards.size} 个任务，其中会执行 $eligible 个"
        }
        return RunnerResult(message, records.values.toList(), debug, stopped = false)
    }

    private suspend fun runAutomation(
        startedAt: Long,
        records: LinkedHashMap<String, RunTaskRecord>
    ): RunnerResult {
        val terminal = mutableSetOf<String>()
        var lastDebug: List<String> = emptyList()
        var scrolls = 0
        var atBottom = false
        var totalAttempts = 0
        var message = ""
        var stoppedByUser = false

        while (true) {
            if (stopped()) {
                message = "已手动停止"
                stoppedByUser = true
                break
            }
            if (now() - startedAt >= config.maxTotalMs) {
                message = "已达到总时长上限，已停止"
                break
            }

            val snap = scan()
            lastDebug = debugLines(snap)
            val fg = snap.fg

            if (fg == ownPackage) {
                message = "检测到已切换到本助手，自动停止"
                break
            }
            if (fg != null && fg != AppConfig.TARGET_PACKAGE) {
                setStatus("检测到其他应用，尝试返回快手")
                if (!recoverExternal()) {
                    message = "被其他应用打断，无法自动返回快手，已停止"
                    break
                }
                continue
            }

            when (PageDetector.detect(snap.elements, expectingList = true)) {
                PageKind.AUTH_DIALOG -> {
                    message = "检测到登录/验证页面，已停止，需要手动处理"
                    break
                }

                PageKind.PAY_DIALOG -> {
                    message = "检测到支付/开通页面，已停止"
                    break
                }

                PageKind.TASK_CENTER -> {
                    val enter = Controls.find(snap.elements, Controls.ENTER_ACTIVITY)
                    if (enter == null) {
                        // 今日连续打卡全部完成后，任务中心里的活动入口会消失。
                        message = if (records.values.none {
                                it.status == RecordStatus.PENDING || it.status == RecordStatus.FAILED
                            }
                        ) {
                            "今日打卡任务已全部完成（任务中心今日入口已消失）"
                        } else {
                            summaryMessage(records)
                        }
                        break
                    }
                    setStatus("进入连续打卡活动页")
                    tap(enter)
                    delay(1_200)
                    continue
                }

                PageKind.TASK_LIST -> {
                    // 必须先展开“更多任务”再提取/判断完成，否则折叠在下面的任务会漏掉。
                    if (expandTasksIfNeeded(snap)) {
                        delay(1_000)
                        continue
                    }
                    val cards = extractCards(snap)
                    if (cards.isEmpty()) {
                        val completion = CompletionDetector.detect(snap.elements)
                        if (completion.allDone) {
                            resolveAllPendingDone(records, terminal)
                            message = completion.message
                            break
                        }
                    }
                    recordIneligible(cards, records, terminal)
                    resolveMissingPending(cards, records, terminal)

                    val pendingKeys = records.values
                        .filter { it.status == RecordStatus.PENDING && it.key !in terminal }
                        .map { it.key }
                        .toSet()
                    // 执行顺序：同一屏任务从最后一个（最下方）开始，自下而上。
                    val pendingCard = cards.lastOrNull { it.key in pendingKeys && it.eligible }
                    val freshCard = cards.lastOrNull {
                        it.eligible && it.key !in terminal && it.key !in records.keys
                    }
                    val card = pendingCard ?: freshCard

                    if (card == null) {
                        if (atBottom || scrolls >= config.maxScrolls) {
                            message = listFinishedMessage(records, snap, cards)
                            break
                        }

                        val before = listSignature(snap.elements)
                        setStatus("向下滑动查找更多任务")
                        if (!scrollList(snap)) {
                            message = "滑动失败，已停止"
                            break
                        }
                        scrolls++
                        delay(1_100)

                        val afterSnap = scan()
                        lastDebug = debugLines(afterSnap)
                        if (PageDetector.detect(afterSnap.elements, expectingList = true) != PageKind.TASK_LIST) {
                            continue
                        }
                        if (listSignature(afterSnap.elements) == before) {
                            atBottom = true
                        }
                        continue
                    }

                    if (totalAttempts >= config.maxTotalAttempts) {
                        message = "已达到最大任务尝试次数（${config.maxTotalAttempts}），已停止"
                        break
                    }
                    totalAttempts++

                    val existing = records[card.key]
                    val attempt = (existing?.attempts ?: 0) + 1
                    records[card.key] = RunTaskRecord(
                        key = card.key,
                        title = card.title,
                        mode = card.mode,
                        status = RecordStatus.PENDING,
                        attempts = attempt,
                        detail = "第 $attempt 次尝试"
                    )
                    setStatus("执行任务：${card.primaryTitle.take(18)}（第 $attempt 次）")

                    val outcome = executeAttempt(card)
                    val current = records[card.key] ?: return finish(
                        "内部状态异常，已停止", records, lastDebug
                    )

                    val limit = attemptLimit(card)
                    if (outcome.kind == AttemptKind.STOPPED || stopped()) {
                        records[card.key] = current.copy(
                            status = RecordStatus.PENDING,
                            detail = "已手动停止"
                        )
                        message = "已手动停止"
                        stoppedByUser = true
                        break
                    }

                    if (outcome.fatal) {
                        records[card.key] = current.copy(
                            status = RecordStatus.FAILED,
                            detail = outcome.detail
                        )
                        message = outcome.detail.ifBlank { "执行中断，已停止" }
                        break
                    }

                    when (outcome.kind) {
                        AttemptKind.DONE -> {
                            records[card.key] = current.copy(
                                status = RecordStatus.DONE,
                                detail = outcome.detail
                            )
                            terminal.add(card.key)
                        }

                        AttemptKind.UNVERIFIED -> {
                            records[card.key] = current.copy(
                                status = RecordStatus.UNVERIFIED,
                                detail = outcome.detail
                            )
                            terminal.add(card.key)
                        }

                        AttemptKind.LIVE_RETRY -> {
                            if (attempt >= limit) {
                                records[card.key] = current.copy(
                                    status = RecordStatus.SKIPPED,
                                    detail = "${outcome.detail}（已尝试 $attempt 次）"
                                )
                                terminal.add(card.key)
                            } else {
                                records[card.key] = current.copy(
                                    status = RecordStatus.PENDING,
                                    detail = "${outcome.detail}，准备重试"
                                )
                            }
                        }

                        AttemptKind.INCOMPLETE -> {
                            if (attempt >= limit) {
                                records[card.key] = current.copy(
                                    status = RecordStatus.SKIPPED,
                                    detail = "${outcome.detail}（已尝试 $attempt 次）"
                                )
                                terminal.add(card.key)
                            } else {
                                records[card.key] = current.copy(
                                    status = RecordStatus.PENDING,
                                    detail = "${outcome.detail}，准备重试"
                                )
                            }
                        }

                        AttemptKind.STOPPED -> Unit
                    }
                }

                else -> {
                    setStatus("正在返回任务列表")
                    when (val ret = returnToList(forceExit = true)) {
                        ReturnKind.LIST -> Unit
                        ReturnKind.AUTH -> {
                            message = "检测到登录/验证页面，已停止，需要手动处理"
                            return finish(message, records, lastDebug)
                        }

                        ReturnKind.STOPPED -> {
                            message = "已手动停止"
                            stoppedByUser = true
                            return finish(message, records, lastDebug, stopped = true)
                        }

                        ReturnKind.LEFT_APP -> {
                            message = "检测到已切换到本助手，自动停止"
                            return finish(message, records, lastDebug)
                        }

                        else -> {
                            message = "无法返回任务列表（${ret.label}），已停止"
                            return finish(message, records, lastDebug)
                        }
                    }
                }
            }
        }

        return finish(message.ifBlank { summaryMessage(records) }, records, lastDebug, stoppedByUser)
    }

    // ---------------------------------------------------------------- one attempt

    private suspend fun executeAttempt(card: TaskCard): AttemptOutcome {
        noteAction("tap task '${card.action}' @(${card.button.bounds.centerX},${card.button.bounds.centerY})")
        val clicked = session.tap(card.button.bounds.centerX, card.button.bounds.centerY)
        if (!clicked) {
            return AttemptOutcome(AttemptKind.INCOMPLETE, "点击任务按钮失败")
        }
        delay(1_200)

        val watch = watchTask(card)
        if (stopped() || watch.kind == WatchKind.STOPPED) {
            return AttemptOutcome(AttemptKind.STOPPED, "已停止")
        }
        if (watch.kind == WatchKind.AUTH) {
            return AttemptOutcome(AttemptKind.INCOMPLETE, watch.detail, fatal = true)
        }
        if (watch.kind == WatchKind.PAY) {
            setStatus("检测到支付/开通弹窗，取消并退出")
            val ret = returnToList(forceExit = false)
            return AttemptOutcome(
                kind = AttemptKind.INCOMPLETE,
                detail = "检测到支付/开通弹窗，已取消且不会确认支付",
                fatal = ret == ReturnKind.AUTH || ret == ReturnKind.LEFT_APP
            )
        }

        setStatus("任务页结束，返回任务列表")
        val ret = returnToList(forceExit = true)
        if (stopped()) return AttemptOutcome(AttemptKind.STOPPED, "已停止")
        when (ret) {
            ReturnKind.LIST -> Unit
            ReturnKind.TASK_CENTER_DONE -> return when (watch.kind) {
                WatchKind.COMPLETED -> AttemptOutcome(
                    AttemptKind.DONE, "观看完成，任务中心今日入口已消失"
                )
                WatchKind.LIVE_ROOM_EXITED -> AttemptOutcome(
                    AttemptKind.DONE, "退出直播间后任务中心今日入口已消失"
                )
                else -> AttemptOutcome(
                    AttemptKind.UNVERIFIED,
                    watch.detail.ifBlank { "任务中心今日入口已消失" }
                )
            }
            ReturnKind.AUTH -> return AttemptOutcome(
                AttemptKind.INCOMPLETE, "检测到登录/验证页面，已停止，需要手动处理", fatal = true
            )

            ReturnKind.LEFT_APP -> return AttemptOutcome(
                AttemptKind.INCOMPLETE, "检测到已切换到本助手，自动停止", fatal = true
            )

            ReturnKind.STOPPED -> return AttemptOutcome(AttemptKind.STOPPED, "已停止")
            else -> return AttemptOutcome(
                AttemptKind.INCOMPLETE, "无法返回任务列表（${ret.label}）", fatal = true
            )
        }

        setStatus("校验任务状态")
        val presence = verifyTaskPresence(card)
        if (stopped()) return AttemptOutcome(AttemptKind.STOPPED, "已停止")

        return when (watch.kind) {
            WatchKind.COMPLETED -> when (presence) {
                Presence.PRESENT -> AttemptOutcome(AttemptKind.INCOMPLETE, "返回后任务仍未完成")
                Presence.ABSENT -> AttemptOutcome(AttemptKind.DONE, watch.detail.ifBlank { "观看完成" })
                Presence.UNKNOWN -> AttemptOutcome(AttemptKind.UNVERIFIED, "观看结束，但无法重新识别任务列表")
            }

            WatchKind.LIVE_ROOM_EXITED -> when (presence) {
                Presence.PRESENT -> AttemptOutcome(AttemptKind.LIVE_RETRY, "自动跳转直播间，已退出")
                Presence.ABSENT -> AttemptOutcome(AttemptKind.DONE, "退出直播间后未再发现该任务卡")
                Presence.UNKNOWN -> AttemptOutcome(AttemptKind.UNVERIFIED, "已退出直播间，但无法校验任务状态")
            }

            WatchKind.RETURNED_TO_LIST -> when (presence) {
                Presence.PRESENT -> AttemptOutcome(AttemptKind.INCOMPLETE, "点击后未进入任务页或任务未完成")
                Presence.ABSENT, Presence.UNKNOWN -> AttemptOutcome(AttemptKind.UNVERIFIED, "未进入任务页，任务卡已变化")
            }

            WatchKind.TIMEOUT -> when (presence) {
                Presence.PRESENT -> AttemptOutcome(AttemptKind.INCOMPLETE, watch.detail)
                Presence.ABSENT -> AttemptOutcome(AttemptKind.UNVERIFIED, "${watch.detail}，但任务卡已消失")
                Presence.UNKNOWN -> AttemptOutcome(AttemptKind.UNVERIFIED, "${watch.detail}，未能校验任务状态")
            }

            WatchKind.EXTERNAL_BLOCKED -> when (presence) {
                Presence.PRESENT -> AttemptOutcome(AttemptKind.INCOMPLETE, watch.detail)
                Presence.ABSENT -> AttemptOutcome(AttemptKind.UNVERIFIED, "${watch.detail}，但任务卡已消失")
                Presence.UNKNOWN -> AttemptOutcome(AttemptKind.UNVERIFIED, "${watch.detail}，未能校验任务状态")
            }

            else -> AttemptOutcome(AttemptKind.INCOMPLETE, watch.detail)
        }
    }

    // ---------------------------------------------------------------- watching

    private suspend fun watchTask(card: TaskCard): WatchOutcome {
        val mode = card.mode ?: return WatchOutcome(WatchKind.TIMEOUT, "任务类型未知")
        if (mode == TaskMode.SIGN_IN) return watchSignInTask()
        val started = now()
        val tracker = CountdownTracker()
        var everCountdown = false
        var lastCountdownSeenAt: Long? = null
        var noCountdownSince = started
        var swipeCount = 0
        var startWatchClicks = 0
        var optionConfirmTaps = 0
        val targetCount = card.targetCount ?: 1
        val currentCount = card.progressCurrent ?: 0
        // “观看热门内容（1/5）”这类任务虽然按视频归类，实际也可能进入激励广告页。
        val adsNeededThisWatch = if (targetCount > 1) {
            (targetCount - currentCount).coerceAtLeast(1)
        } else {
            1
        }
        var adsCompletedThisWatch = 0
        var adRewardPending = false
        var adRewardBackAttempts = 0
        var rewardedAdLike = mode == TaskMode.AD
        var lastCountdownValue: Int? = null
        var externalBacks = 0
        var rewardClicks = 0
        var lastRewardClickAt: Long? = null
        var backAfterCountdownAt: Long? = null
        var backAfterCountdownCount = 0
        var emptyScans = 0

        while (!stopped()) {
            val loopAt = now()
            if (loopAt - started >= config.maxTaskMs) {
                return WatchOutcome(
                    WatchKind.TIMEOUT,
                    "单个任务超过 ${config.maxTaskMs / 1000} 秒"
                )
            }

            setStatus(if (mode == TaskMode.VIDEO) "观看视频中" else "观看广告中")
            val snap = scan()
            val sampledAt = now()
            val fg = snap.fg

            if (fg == ownPackage) {
                return WatchOutcome(WatchKind.EXTERNAL_BLOCKED, "已切换到本助手")
            }
            if (fg != null && fg != AppConfig.TARGET_PACKAGE) {
                if (externalBacks >= 2) {
                    return WatchOutcome(WatchKind.EXTERNAL_BLOCKED, "跳转到其他应用：$fg")
                }
                externalBacks++
                session.pressBack()
                delay(800)
                continue
            }

            val els = snap.elements
            if (els.isEmpty()) {
                emptyScans++
                if (emptyScans >= 4) {
                    return WatchOutcome(WatchKind.TIMEOUT, "无法读取屏幕内容")
                }
                delay(config.pollMs)
                continue
            }
            emptyScans = 0

            if (Controls.looksLikeRewardedAdPage(els, snap.height)) {
                rewardedAdLike = true
            }
            val countdown = CountdownParser.extract(els)
            val lastValueForGuard = lastCountdownValue
            val lastSeenForGuard = lastCountdownSeenAt
            val countdownLooksActive = rewardedAdLike && (
                (countdown != null && countdown > 0) ||
                    (everCountdown && lastValueForGuard != null && lastValueForGuard > 0 &&
                        lastSeenForGuard != null &&
                        sampledAt - lastSeenForGuard < lastValueForGuard * 1000L + 1_500L)
                )

            // 激励广告结束后顶部出现“已成功领取奖励 ×”即视为本次观看完成。
            if (Controls.hasRewardSuccessBanner(els, snap.height)) {
                // 计数广告/热门内容任务还差多次时：按返回回到方式选择弹窗，
                // 继续点底部“去看广告/去完成”看下一个，而不是把弹窗关掉重新进任务页。
                if (rewardedAdLike &&
                    adsCompletedThisWatch + 1 < adsNeededThisWatch &&
                    adRewardBackAttempts < 2
                ) {
                    adRewardBackAttempts++
                    adRewardPending = true
                    optionConfirmTaps = 0
                    noteAction("back(ad reward -> next ad)")
                    session.pressBack()
                    delay(1_000)
                    continue
                }
                return WatchOutcome(WatchKind.COMPLETED, "广告奖励已领取")
            }

            when (PageDetector.detect(els)) {
                PageKind.AUTH_DIALOG -> return WatchOutcome(
                    WatchKind.AUTH, "检测到登录/验证页面，已停止"
                )

                PageKind.PAY_DIALOG -> return WatchOutcome(
                    WatchKind.PAY, "检测到支付/开通弹窗"
                )

                PageKind.OPTION_SHEET -> {
                    // 看完一个广告按返回后重新回到这个方式弹窗：计一次完成，
                    // 然后直接再点底部“去看广告/去完成”继续下一个。
                    if (rewardedAdLike && adRewardPending) {
                        adsCompletedThisWatch++
                        adRewardPending = false
                        adRewardBackAttempts = 0
                        setStatus("已看完 ${currentCount + adsCompletedThisWatch} 个广告，继续下一个")
                    }
                    // 和手动操作保持一致：弹窗默认已经选中免费选项，直接点底部确认。
                    // 不点免费选项卡片（避免把它反选），也绝不点“跳过今日任务/支付快速通”。
                    if (optionConfirmTaps >= 2) {
                        return WatchOutcome(WatchKind.TIMEOUT, "方式选择页未能继续进入观看")
                    }
                    val (w, h) = screenSize(snap)
                    val confirm = Controls.findOptionConfirm(els, h)
                    setStatus("点击弹窗底部确认按钮")
                    if (confirm != null) {
                        tap(confirm)
                    } else if (w > 0 && h > 0) {
                        // OCR 完全读不出底部按钮文字时，按弹窗底部胶囊按钮的相对位置兜底点击。
                        // 实测 1216x2688 屏幕上按钮中心在 89.7% 高度；之前按 73.5% 会点到
                        // 上方的付费选项/“查看快速通详细规则”。
                        noteAction("tap option-confirm fallback @(${(w * 0.5f).toInt()},${(h * 0.90f).toInt()})")
                        session.tap((w * 0.5f).toInt(), (h * 0.90f).toInt())
                    } else {
                        return WatchOutcome(WatchKind.TIMEOUT, "方式选择页无法定位确认按钮")
                    }
                    optionConfirmTaps++
                    delay(900)
                    continue
                }

                PageKind.TASK_CENTER -> {
                    if (countdownLooksActive) {
                        // 广告页被误判成任务中心时，倒计时没结束不能提前返回。
                    } else {
                        return if (everCountdown || lastRewardClickAt != null) {
                            WatchOutcome(WatchKind.COMPLETED, "已回到任务中心")
                        } else {
                            WatchOutcome(WatchKind.RETURNED_TO_LIST, "点击后已回到任务中心")
                        }
                    }
                }

                PageKind.TASK_LIST -> {
                    if (countdownLooksActive) {
                        // 广告页被误判成任务列表时，倒计时没结束不能提前返回。
                    } else {
                        return if (everCountdown || lastRewardClickAt != null) {
                            WatchOutcome(WatchKind.COMPLETED, "已结束观看并返回任务页")
                        } else {
                            WatchOutcome(WatchKind.RETURNED_TO_LIST, "点击后仍在任务页或已提前返回")
                        }
                    }
                }

                PageKind.LIVE_EXIT_DIALOG -> {
                    val control = Controls.find(els, Controls.EXIT_LIVE)
                    if (control != null) {
                        tap(control)
                        delay(800)
                    } else {
                        session.pressBack()
                        delay(800)
                    }
                    continue
                }

                PageKind.ABANDON_DIALOG -> {
                    // 视频任务弹出“放弃奖励”时选择继续观看，不确认放弃。
                    val cont = Controls.find(els, Controls.ABANDON_CONTINUE)
                    if (cont != null) {
                        tap(cont)
                        delay(800)
                    } else {
                        session.pressBack()
                        delay(800)
                    }
                    lastCountdownSeenAt = sampledAt
                    backAfterCountdownAt = null
                    tracker.markAction(sampledAt)
                    continue
                }

                PageKind.LIVE_ROOM -> {
                    setStatus("进入直播间，直接退出并准备重试")
                    val res = exitLiveRoom()
                    return when (res) {
                        ReturnKind.AUTH -> WatchOutcome(
                            WatchKind.AUTH, "退出直播间时遇到登录/验证页面"
                        )

                        ReturnKind.STOPPED -> WatchOutcome(WatchKind.STOPPED, "已停止")
                        else -> WatchOutcome(
                            WatchKind.LIVE_ROOM_EXITED, "自动跳转直播间，已退出"
                        )
                    }
                }

                PageKind.UNKNOWN -> Unit
            }

            val adLike = mode == TaskMode.AD || rewardedAdLike

            // 倒计时仍大于 0 时只观察，不领取、不返回。
            if (countdown != null && countdown > 0) {
                everCountdown = true
                lastCountdownValue = countdown
                lastCountdownSeenAt = sampledAt
                noCountdownSince = sampledAt
                rewardClicks = 0
                lastRewardClickAt = null
                backAfterCountdownAt = null
                backAfterCountdownCount = 0

                val stalledFor = tracker.observe(countdown, sampledAt)
                if (stalledFor >= config.stallMs) {
                    if (adLike) {
                        // 广告页不适用上滑规则，停滞超时后退出并按未完成处理。
                        if (stalledFor >= config.adStallTimeoutMs) {
                            return WatchOutcome(WatchKind.TIMEOUT, "广告倒计时停滞")
                        }
                    } else if (mode == TaskMode.VIDEO) {
                        if (swipeCount >= config.maxSwipesPerAttempt) {
                            return WatchOutcome(
                                WatchKind.TIMEOUT,
                                "倒计时停滞，已上滑 $swipeCount 次仍未恢复"
                            )
                        }
                        if (!swipeNextVideo(snap)) {
                            return WatchOutcome(WatchKind.TIMEOUT, "上滑下一个视频失败")
                        }
                        swipeCount++
                        tracker.markAction(now())
                        setStatus("倒计时停滞，已上滑下一个视频")
                        delay(900)
                        continue
                    }
                }

                delay(config.pollMs)
                continue
            }

            if (countdown != null && countdown == 0) {
                // countdown == 0：记录倒计时结束，再允许进入后续领取/等待分支。
                everCountdown = true
                lastCountdownValue = 0
                lastCountdownSeenAt = sampledAt
                noCountdownSince = sampledAt
                tracker.observe(0, sampledAt)
            }

            // 倒计时仍在进行但 OCR 暂时漏读时，不能用页面上的“领取/立即领取”等泛化按钮乱点。
            val lastSeenValue = lastCountdownValue
            val lastSeenAt = lastCountdownSeenAt
            val countdownTimeElapsed = lastSeenValue != null && lastSeenAt != null &&
                sampledAt - lastSeenAt >= lastSeenValue * 1000L + 1_000L
            val rewardAllowed = !rewardedAdLike &&
                (countdown == 0 || lastSeenValue == 0 || (everCountdown && countdownTimeElapsed))
            val reward = if (rewardAllowed) Controls.find(els, Controls.REWARD) else null
            if (reward != null) {
                val lastClick = lastRewardClickAt
                if (lastClick != null && sampledAt - lastClick < 2_500L) {
                    delay(300)
                    continue
                }
                if (rewardClicks >= 2) {
                    return WatchOutcome(WatchKind.TIMEOUT, "点击奖励按钮后页面没有变化")
                }
                setStatus("点击领取奖励/完成")
                tap(reward)
                rewardClicks++
                lastRewardClickAt = now()
                delay(900)
                continue
            }

            // 没有可领取的奖励时，页面上的“继续观看”是安全按钮，出现时点它恢复播放/等待。
            // 激励广告页上的“继续观看”可能是广告素材按钮，不点。
            if (!rewardedAdLike) {
                val continueControl = Controls.find(els, Controls.CONTINUE_WATCHING)
                if (continueControl != null && lastRewardClickAt == null) {
                    tap(continueControl)
                    delay(800)
                    lastCountdownSeenAt = sampledAt
                    noCountdownSince = sampledAt
                    tracker.markAction(sampledAt)
                    continue
                }
            }

            // 已点过领奖/完成，页面没有返回任务列表，稍等后按完成交给返回阶段。
            val rewardClickAt = lastRewardClickAt
            if (rewardClickAt != null) {
                if (sampledAt - rewardClickAt >= 2_500L) {
                    return WatchOutcome(WatchKind.COMPLETED, "已点击奖励按钮")
                }
                delay(300)
                continue
            }

            if (everCountdown) {
                val lastSeen = lastCountdownSeenAt ?: sampledAt
                val missingFor = sampledAt - lastSeen

                if (mode == TaskMode.VIDEO && !rewardedAdLike) {
                    // 视频任务在快手首页信息流里，倒计时悬浮标 OCR 偶尔会读不到；
                    // 这里绝不能因此按返回（按返回会退出信息流甚至退出快手）。
                    // 按用户经验，上滑下一个视频通常能让倒计时重新出现，只做有限次上滑。
                    if (missingFor >= 2_500L) {
                        if (swipeCount < config.maxSwipesPerAttempt) {
                            if (swipeNextVideo(snap)) {
                                swipeCount++
                                lastCountdownSeenAt = sampledAt
                                tracker.markAction(sampledAt)
                                setStatus("倒计时未识别，上滑下一个视频")
                                delay(900)
                                continue
                            }
                        } else if (missingFor >= 20_000L) {
                            return WatchOutcome(
                                WatchKind.TIMEOUT,
                                "视频倒计时消失且上滑 ${config.maxSwipesPerAttempt} 次仍未恢复"
                            )
                        }
                    }
                    delay(config.pollMs)
                    continue
                }

                // 广告/激励广告页：倒计时暂时消失时，先按最后看到的剩余秒数等待，
                // 没到预计结束时间前绝不按返回，避免倒计时没结束就提前退出。
                if (missingFor >= config.countdownMissingMs) {
                    val lastValue = lastCountdownValue ?: 0
                    val waitAfterLastSeen = lastValue * 1000L + 1_500L
                    if (missingFor < waitAfterLastSeen) {
                        delay(config.pollMs)
                        continue
                    }
                    if (backAfterCountdownCount >= 2) {
                        return WatchOutcome(WatchKind.TIMEOUT, "倒计时结束后未能退出当前页面")
                    }
                    if (backAfterCountdownAt == null ||
                        sampledAt - backAfterCountdownAt >= 2_500L
                    ) {
                        backAfterCountdownAt = sampledAt
                        backAfterCountdownCount++
                        session.pressBack()
                        delay(800)
                        continue
                    }
                }
                delay(config.pollMs)
                continue
            }

            // 还没见过倒计时：如果还停在“去观看/立即观看”引导页，或出现“看视频免费领 /
            // 支付 0.x 元立得”的二选一弹窗，只点明确免费/观看的那一项。
            // 已经识别成广告/落地页时禁止任何通用点击。
            if (!rewardedAdLike && startWatchClicks < 2 && sampledAt - noCountdownSince >= 1_200L) {
                val startControl = Controls.find(els, Controls.START_WATCHING)
                    ?: if (Controls.hasFreeChoiceDialog(els)) {
                        Controls.findFreeWatchOption(els)
                    } else {
                        null
                    }
                if (startControl != null) {
                    tap(startControl)
                    startWatchClicks++
                    delay(900)
                    noCountdownSince = now()
                    tracker.markAction(now())
                    continue
                }
            }

            // 还没见过倒计时：视频页如果提示“上滑继续观看”，直接上滑一次。
            val texts = els.map { Rules.normalize(it.text) }
            val wantsSwipe = mode == TaskMode.VIDEO && !rewardedAdLike && texts.any { text ->
                (text.contains("上滑") || text.contains("滑动")) &&
                    (text.contains("继续") || text.contains("下一个") || text.contains("观看"))
            }
            if (wantsSwipe) {
                if (swipeCount >= config.maxSwipesPerAttempt) {
                    return WatchOutcome(WatchKind.TIMEOUT, "多次上滑后仍未识别到倒计时")
                }
                if (swipeNextVideo(snap)) {
                    swipeCount++
                    noCountdownSince = now()
                    tracker.markAction(now())
                    delay(900)
                    continue
                }
            }

            if (sampledAt - noCountdownSince >= config.noCountdownTimeoutMs) {
                return WatchOutcome(
                    WatchKind.TIMEOUT,
                    if (mode == TaskMode.VIDEO && !rewardedAdLike) {
                        "未识别到视频任务倒计时"
                    } else {
                        "未识别到广告倒计时"
                    }
                )
            }
            delay(config.pollMs)
        }

        return WatchOutcome(WatchKind.STOPPED, "已停止")
    }

    /** 每日签到任务：点“去签到”后，在签到页点“立即签到/签到”，成功或返回任务页即结束。 */
    private suspend fun watchSignInTask(): WatchOutcome {
        val started = now()
        var signClickedAt: Long? = null
        var externalBacks = 0
        var emptyScans = 0

        while (!stopped()) {
            if (now() - started >= config.maxTaskMs) {
                return WatchOutcome(
                    WatchKind.TIMEOUT,
                    "签到任务超过 ${config.maxTaskMs / 1000} 秒"
                )
            }
            setStatus("执行每日签到")
            val snap = scan()
            val sampledAt = now()
            val fg = snap.fg

            if (fg == ownPackage) {
                return WatchOutcome(WatchKind.EXTERNAL_BLOCKED, "已切换到本助手")
            }
            if (fg != null && fg != AppConfig.TARGET_PACKAGE) {
                if (externalBacks >= 2) {
                    return WatchOutcome(WatchKind.EXTERNAL_BLOCKED, "跳转到其他应用：$fg")
                }
                externalBacks++
                session.pressBack()
                delay(800)
                continue
            }

            val els = snap.elements
            if (els.isEmpty()) {
                emptyScans++
                if (emptyScans >= 4) {
                    return WatchOutcome(WatchKind.TIMEOUT, "无法读取屏幕内容")
                }
                delay(config.pollMs)
                continue
            }
            emptyScans = 0

            when (PageDetector.detect(els)) {
                PageKind.AUTH_DIALOG -> return WatchOutcome(
                    WatchKind.AUTH, "检测到登录/验证页面，已停止"
                )

                PageKind.PAY_DIALOG -> return WatchOutcome(
                    WatchKind.PAY, "检测到支付/开通弹窗"
                )

                PageKind.TASK_LIST -> return WatchOutcome(WatchKind.COMPLETED, "已返回任务页")

                PageKind.TASK_CENTER -> return WatchOutcome(WatchKind.COMPLETED, "已回到任务中心")

                PageKind.OPTION_SHEET -> Unit

                PageKind.LIVE_ROOM -> {
                    setStatus("进入直播间，直接退出")
                    exitLiveRoom()
                    return WatchOutcome(WatchKind.LIVE_ROOM_EXITED, "签到任务跳转直播间，已退出")
                }

                PageKind.LIVE_EXIT_DIALOG -> {
                    val control = Controls.find(els, Controls.EXIT_LIVE)
                    if (control != null) {
                        tap(control)
                        delay(800)
                    } else {
                        session.pressBack()
                        delay(700)
                    }
                    continue
                }

                PageKind.ABANDON_DIALOG -> {
                    val cont = Controls.find(els, Controls.ABANDON_CONTINUE)
                    if (cont != null) {
                        tap(cont)
                        delay(800)
                    } else {
                        session.pressBack()
                        delay(800)
                    }
                    continue
                }

                PageKind.UNKNOWN -> Unit
            }

            val texts = els.map { Rules.normalize(it.text) }

            val successCue = texts.firstOrNull { text ->
                Controls.SIGN_IN_SUCCESS_CUES.any { text.contains(it) }
            }
            if (successCue != null) {
                return WatchOutcome(WatchKind.COMPLETED, "已签到")
            }

            val clickedAt = signClickedAt
            if (clickedAt != null) {
                if (sampledAt - clickedAt >= 2_500L) {
                    return WatchOutcome(WatchKind.COMPLETED, "已点击签到按钮")
                }
                delay(300)
                continue
            }

            val control = Controls.find(els, Controls.SIGN_IN)
            if (control != null) {
                tap(control)
                signClickedAt = now()
                delay(900)
                continue
            }

            if (sampledAt - started >= 12_000L) {
                return WatchOutcome(WatchKind.TIMEOUT, "未找到签到按钮")
            }
            delay(config.pollMs)
        }

        return WatchOutcome(WatchKind.STOPPED, "已停止")
    }

    // ---------------------------------------------------------------- navigation

    /** 直播间只退出，不点赞、不关注、不上滑。 */
    private suspend fun exitLiveRoom(): ReturnKind {
        repeat(5) {
            if (stopped()) return ReturnKind.STOPPED
            val snap = scan()
            val fg = snap.fg
            if (fg == ownPackage) return ReturnKind.LEFT_APP
            if (fg == null || fg == AppConfig.TARGET_PACKAGE) {
                val kind = PageDetector.detect(snap.elements)
                when (kind) {
                    PageKind.TASK_LIST -> return ReturnKind.LIST
                    PageKind.AUTH_DIALOG -> return ReturnKind.AUTH
                    PageKind.TASK_CENTER -> {
                        val enter = Controls.find(snap.elements, Controls.ENTER_ACTIVITY)
                        if (enter != null) {
                            tap(enter)
                            delay(1_000)
                            return@repeat
                        }
                        return ReturnKind.LOST
                    }
                    PageKind.LIVE_EXIT_DIALOG -> {
                        val control = Controls.find(snap.elements, Controls.EXIT_LIVE)
                        if (control != null) {
                            tap(control)
                            delay(800)
                        } else {
                            session.pressBack()
                            delay(700)
                        }
                        return@repeat
                    }

                    else -> Unit
                }
            }
            session.pressBack()
            delay(800)
        }
        return ReturnKind.LOST
    }

    /**
     * 连续返回直到重新识别到任务列表。
     *
     * forceExit=true 时允许确认“放弃奖励/离开直播间”（只用于超时放弃或直播间重试）；
     * 正常观看过程中不会走到这里点“放弃”。
     */
    private suspend fun returnToList(forceExit: Boolean): ReturnKind {
        var externalBacks = 0
        var payHits = 0
        var unknownBackTries = 0
        repeat(7) {
            if (stopped()) return ReturnKind.STOPPED
            val snap = scan()
            val fg = snap.fg
            if (fg == ownPackage) return ReturnKind.LEFT_APP
            if (fg != null && fg != AppConfig.TARGET_PACKAGE) {
                if (externalBacks >= 2) return ReturnKind.LOST
                externalBacks++
                session.pressBack()
                delay(800)
                return@repeat
            }

            val els = snap.elements
            when (PageDetector.detect(els, expectingList = true)) {
                PageKind.TASK_LIST -> return ReturnKind.LIST
                PageKind.AUTH_DIALOG -> return ReturnKind.AUTH

                PageKind.TASK_CENTER -> {
                    val enter = Controls.find(els, Controls.ENTER_ACTIVITY)
                    if (enter != null) {
                        tap(enter)
                        delay(1_000)
                    } else {
                        // 今日连续打卡完成后任务中心入口会消失；此时再按返回会直接退出任务中心。
                        return ReturnKind.TASK_CENTER_DONE
                    }
                }

                PageKind.LIVE_EXIT_DIALOG -> {
                    val control = Controls.find(els, Controls.EXIT_LIVE)
                    if (control != null) {
                        tap(control)
                        delay(800)
                    } else {
                        session.pressBack()
                        delay(700)
                    }
                }

                PageKind.ABANDON_DIALOG -> {
                    val labels = if (forceExit) Controls.ABANDON_CONFIRM else Controls.ABANDON_CONTINUE
                    val control = Controls.find(els, labels)
                    if (control != null) {
                        tap(control)
                        delay(800)
                    } else {
                        session.pressBack()
                        delay(700)
                    }
                }

                PageKind.PAY_DIALOG -> {
                    payHits++
                    val cancel = Controls.find(els, Controls.PAY_CANCEL)
                    if (cancel != null) {
                        tap(cancel)
                    } else {
                        session.pressBack()
                    }
                    delay(800)
                    if (payHits >= 2) return ReturnKind.PAY_STUCK
                }

                PageKind.LIVE_ROOM, PageKind.OPTION_SHEET -> {
                    session.pressBack()
                    delay(800)
                }

                PageKind.UNKNOWN -> {
                    // 广告结束页优先按返回键（实测按返回可直接回到任务页/任务中心）；
                    // 连续两次返回都没离开，再尝试点“已成功领取奖励 ×”的关闭符。
                    if (unknownBackTries < 2) {
                        unknownBackTries++
                        noteAction("back(unknown page)")
                        session.pressBack()
                    } else {
                        val close = Controls.findClosePoint(els, snap.width, snap.height)
                        if (close != null) {
                            noteAction("tap ad close @(${close.first},${close.second})")
                            session.tap(close.first, close.second)
                        } else {
                            session.pressBack()
                        }
                    }
                    delay(800)
                }
            }
        }
        return ReturnKind.LOST
    }

    private suspend fun verifyTaskPresence(card: TaskCard): Presence {
        var absentSeen = 0
        repeat(config.verifyAttempts) { index ->
            if (stopped()) return Presence.UNKNOWN
            val snap = scan()
            val fg = snap.fg
            if (fg == null || fg == AppConfig.TARGET_PACKAGE) {
                if (PageDetector.detect(snap.elements, expectingList = true) == PageKind.TASK_LIST) {
                    val cards = extractCards(snap)
                    if (cards.any { it.key == card.key }) return Presence.PRESENT
                    absentSeen++
                }
            }
            if (index < config.verifyAttempts - 1) delay(800)
        }
        return if (absentSeen > 0) Presence.ABSENT else Presence.UNKNOWN
    }

    private suspend fun recoverExternal(): Boolean {
        repeat(2) {
            if (stopped()) return false
            session.pressBack()
            delay(800)
            val fg = foreground()
            if (fg == null || fg == AppConfig.TARGET_PACKAGE) return true
        }
        val fg = foreground()
        return fg == null || fg == AppConfig.TARGET_PACKAGE
    }

    // ---------------------------------------------------------------- helpers

    private suspend fun scan(): Snapshot {
        val fg = foreground()
        val scan = scanner.scan(useOcr = true)
        val snapshot = Snapshot(fg, scan)
        latestDebugLines = debugLines(snapshot)
        return snapshot
    }

    private suspend fun foreground(): String? =
        runCatching { session.foregroundPackage() }.getOrNull()

    private fun extractCards(snap: Snapshot): List<TaskCard> {
        val width = if (snap.width > 0) snap.width else fallbackWidth
        val height = if (snap.height > 0) snap.height else fallbackHeight
        return TaskExtractor.extract(snap.elements, width, height, density)
    }

    private suspend fun tap(element: ScreenElement) {
        noteAction("tap '${Rules.normalize(element.text)}' @(${element.bounds.centerX},${element.bounds.centerY})")
        session.tap(element.bounds.centerX, element.bounds.centerY)
    }

    /** 如果任务列表处于折叠状态，点击“展开更多任务”；连续失败 3 次后不再尝试。 */
    private suspend fun expandTasksIfNeeded(snap: Snapshot): Boolean {
        val control = Controls.findExpandTasks(snap.elements)
        if (control == null) {
            expandAttempts = 0
            return false
        }
        if (expandAttempts >= 3) return false
        expandAttempts++
        noteAction("tap '${Rules.normalize(control.text)}' @(${control.bounds.centerX},${control.bounds.centerY})")
        setStatus("展开更多任务")
        session.tap(control.bounds.centerX, control.bounds.centerY)
        return true
    }

    private fun noteAction(text: String) {
        if (actionLog.size < 60) actionLog.add("ACT $text")
    }

    private fun screenSize(snap: Snapshot): Pair<Int, Int> {
        val w = if (snap.width > 0) snap.width else fallbackWidth
        val h = if (snap.height > 0) snap.height else fallbackHeight
        return w to h
    }

    /** 视频任务倒计时停滞时，在画面左侧中间区域上滑，避开右侧点赞/关注按钮。 */
    private suspend fun swipeNextVideo(snap: Snapshot): Boolean {
        val (w, h) = screenSize(snap)
        if (w <= 0 || h <= 0) return false
        val x = (w * 0.35f).toInt()
        noteAction("swipe next video @($x,${(h * 0.72f).toInt()}->${(h * 0.28f).toInt()})")
        return session.swipe(
            x, (h * 0.72f).toInt(),
            x, (h * 0.28f).toInt(),
            320
        )
    }

    private suspend fun scrollList(snap: Snapshot): Boolean {
        val (w, h) = screenSize(snap)
        if (w <= 0 || h <= 0) return false
        val x = (w * 0.5f).toInt()
        noteAction("swipe task list @($x,${(h * 0.74f).toInt()}->${(h * 0.38f).toInt()})")
        return session.swipe(
            x, (h * 0.74f).toInt(),
            x, (h * 0.38f).toInt(),
            450
        )
    }

    private fun listSignature(elements: List<ScreenElement>): String =
        elements.map { Rules.compact(it.text) }
            .filter { it.isNotEmpty() }
            .sorted()
            .joinToString("|")

    private fun recordIneligible(
        cards: List<TaskCard>,
        records: LinkedHashMap<String, RunTaskRecord>,
        terminal: MutableSet<String>
    ) {
        for (card in cards) {
            if (card.eligible) continue
            if (card.key in terminal) continue
            records[card.key] = RunTaskRecord(
                key = card.key,
                title = card.title,
                mode = card.mode,
                status = RecordStatus.SKIPPED,
                attempts = 0,
                detail = card.classification.reason
            )
            terminal.add(card.key)
        }
    }

    private fun resolveAllPendingDone(
        records: LinkedHashMap<String, RunTaskRecord>,
        terminal: MutableSet<String>
    ) {
        val pending = records.values.filter {
            it.status == RecordStatus.PENDING && it.key !in terminal
        }
        for (record in pending) {
            records[record.key] = record.copy(
                status = RecordStatus.DONE,
                detail = "任务页显示今日打卡已全部完成"
            )
            terminal.add(record.key)
        }
    }

    private fun resolveMissingPending(
        cards: List<TaskCard>,
        records: LinkedHashMap<String, RunTaskRecord>,
        terminal: MutableSet<String>
    ) {
        val keys = cards.map { it.key }.toSet()
        val pending = records.values.filter {
            it.status == RecordStatus.PENDING && it.key !in terminal && it.key !in keys
        }
        for (record in pending) {
            val afterLive = record.detail.contains("直播间")
            records[record.key] = record.copy(
                status = if (afterLive) RecordStatus.DONE else RecordStatus.UNVERIFIED,
                detail = if (afterLive) {
                    "退出直播间后未再发现该任务卡，按完成处理"
                } else {
                    "返回后未再发现该任务卡，按完成处理"
                }
            )
            terminal.add(record.key)
        }
    }

    /**
     * 单任务尝试次数不写死：文字标注了“0/10”“观看10个广告”等次数时，
     * 要求完成次数按文字取（10 就是 10），额外只保留 maxAttempts 次失败重试；
     * 没有标注次数的任务按 maxAttempts 次尝试。
     */
    private fun attemptLimit(card: TaskCard): Int {
        val target = card.targetCount ?: 1
        return if (target > 1) target + config.maxAttempts else config.maxAttempts
    }

    /**
     * 任务列表处理完时的总结。规则：已完成任务数（页面已完成按钮/本次已完成）
     * 加上跳过任务数（未执行的下载类、非白名单、重试用完的任务）等于总数，即视为全部完成。
     */
    private fun listFinishedMessage(
        records: Map<String, RunTaskRecord>,
        snap: Snapshot,
        cards: List<TaskCard>
    ): String {
        val doneOnPage = snap.elements.count { Rules.isDoneLabel(it.text) }
        val progress = CompletionDetector.parseProgress(snap.elements)
        val recordedDone = records.values.count {
            it.status == RecordStatus.DONE || it.status == RecordStatus.UNVERIFIED
        }
        val recordedSkipped = records.values.count { it.status == RecordStatus.SKIPPED }
        val completed = maxOf(doneOnPage, recordedDone, progress?.first ?: 0)
        val total = listOfNotNull(
            progress?.second,
            (doneOnPage + cards.size).takeIf { it > 0 },
            (completed + recordedSkipped).takeIf { it > 0 }
        ).maxOrNull() ?: 0
        val skipped = if (total > completed) {
            maxOf(recordedSkipped, total - completed)
        } else {
            recordedSkipped
        }
        return if (total > 0 && completed + skipped >= total) {
            "全部任务已完成：已完成 $completed，跳过 $skipped，共 $total 个"
        } else {
            summaryMessage(records)
        }
    }

    private fun summaryMessage(records: Map<String, RunTaskRecord>): String {
        val done = records.values.count {
            it.status == RecordStatus.DONE || it.status == RecordStatus.UNVERIFIED
        }
        val skipped = records.values.count { it.status == RecordStatus.SKIPPED }
        val pending = records.values.count {
            it.status == RecordStatus.PENDING || it.status == RecordStatus.FAILED
        }
        val parts = mutableListOf("处理完成：完成 $done", "跳过 $skipped")
        if (pending > 0) parts.add("未完成 $pending")
        return parts.joinToString("，")
    }

    private fun finish(
        message: String,
        records: Map<String, RunTaskRecord>,
        debugLines: List<String>,
        stopped: Boolean = false
    ): RunnerResult {
        val finalRecords = records.values.map { record ->
            if (record.status == RecordStatus.PENDING) {
                record.copy(
                    status = RecordStatus.FAILED,
                    detail = record.detail.ifBlank { "未完成" }
                )
            } else {
                record
            }
        }
        val effectiveDebug = latestDebugLines.ifEmpty { debugLines }
        return RunnerResult(
            message = message,
            records = finalRecords,
            debugLines = (actionLog + effectiveDebug).distinct().take(100),
            stopped = stopped
        )
    }

    private fun debugLines(snap: Snapshot): List<String> {
        return snap.elements.take(100).map { element ->
            val source = when {
                element.fromAccessibility -> "A"
                element.fromOcr -> "O"
                else -> "U"
            }
            "[${element.bounds.centerX},${element.bounds.centerY}]$source ${Rules.normalize(element.text)}"
        }
    }

    private fun setStatus(text: String) {
        if (text != lastStatus) {
            lastStatus = text
            onStatus(text)
        }
    }

    private fun stopped(): Boolean = isStopRequested()

    private fun now(): Long = SystemClock.elapsedRealtime()
}

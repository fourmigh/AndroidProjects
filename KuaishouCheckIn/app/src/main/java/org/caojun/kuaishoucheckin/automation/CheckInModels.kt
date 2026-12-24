package org.caojun.kuaishoucheckin.automation

import org.caojun.kuaishoucheckin.logic.RecordStatus
import org.caojun.kuaishoucheckin.logic.TaskMode

object AppConfig {
    const val TARGET_PACKAGE = "com.kuaishou.nebula"
    const val TARGET_APP_NAME = "快手极速版"

    const val EXTRA_DRY_RUN = "dry_run"

    const val PREFS_RUN = "checkin_run"
    const val PREF_DRY_RUN = "dry_run"
}

data class CheckInConfig(
    val dryRun: Boolean,
    // 视频任务倒计时可能长达 35 分钟，单任务和总时长上限必须覆盖完整倒计时。
    val maxTotalMs: Long = 120 * 60_000L,
    val waitTaskListMs: Long = 180_000L,
    val maxTaskMs: Long = 45 * 60_000L,
    // 没有次数标注的任务最多尝试次数；有“0/10”等标注的任务按文字次数 + 这里的失败重试次数。
    val maxAttempts: Int = 3,
    val maxTotalAttempts: Int = 40,
    val maxSwipesPerAttempt: Int = 6,
    val maxScrolls: Int = 8,
    val pollMs: Long = 700L,
    val waitPollMs: Long = 1_500L,
    val stallMs: Long = 6_000L,
    val adStallTimeoutMs: Long = 12_000L,
    val countdownMissingMs: Long = 4_500L,
    val noCountdownTimeoutMs: Long = 25_000L,
    val verifyAttempts: Int = 3
)

data class RunTaskRecord(
    val key: String,
    val title: String,
    val mode: TaskMode?,
    val status: RecordStatus,
    val attempts: Int,
    val detail: String
)

data class RunnerResult(
    val message: String,
    val records: List<RunTaskRecord>,
    val debugLines: List<String>,
    val stopped: Boolean
)

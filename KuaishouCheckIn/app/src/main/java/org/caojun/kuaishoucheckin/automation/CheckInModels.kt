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
    val maxTotalMs: Long = 20 * 60_000L,
    val waitTaskListMs: Long = 180_000L,
    val maxTaskMs: Long = 150_000L,
    val maxAttempts: Int = 3,
    val maxTotalAttempts: Int = 20,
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

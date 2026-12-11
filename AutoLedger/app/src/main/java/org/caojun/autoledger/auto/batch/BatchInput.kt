package org.caojun.autoledger.auto.batch

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.caojun.autoledger.a11y.BillAccessibilityService
import org.caojun.autoledger.Diagnostics
import org.caojun.shizuku.automation.ShizukuUiAutomationSession

/**
 * 批量导入需要的输入能力。
 * 优先用无障碍服务（手势注入在本进程内完成，不会卡在 Shizuku binder）；
 * 无障碍不可用时才回退 Shizuku 的 shell input。
 */
interface BatchInput {

    val name: String

    suspend fun dump(): String?

    suspend fun tap(x: Int, y: Int): Boolean

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean

    suspend fun back(): Boolean

    /** 列表向下滚一屏，false 表示系统不支持，调用方回退手势。 */
    suspend fun scrollForward(): Boolean

    /** 列表向上滚一屏，false 表示系统不支持，调用方回退手势。 */
    suspend fun scrollBackward(): Boolean

    suspend fun foregroundPackage(): String?
}

/** 无障碍实现：读取、点击、滑动、返回都在本进程完成。 */
class A11yBatchInput(
    private val service: BillAccessibilityService
) : BatchInput {

    override val name: String = "a11y"

    override suspend fun dump(): String? = withContext(Dispatchers.Default) {
        val xml = withTimeoutOrNull(3_000) { service.dumpCurrentWindow() }
        if (xml.isNullOrBlank()) {
            Diagnostics.warn("a11y_dump_failed")
            return@withContext null
        }
        xml
    }

    override suspend fun tap(x: Int, y: Int): Boolean =
        withContext(Dispatchers.IO) { service.tapAt(x, y) }

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean =
        withContext(Dispatchers.IO) { service.swipeAt(x1, y1, x2, y2, durationMs) }

    override suspend fun back(): Boolean =
        withContext(Dispatchers.IO) { service.back() }

    override suspend fun scrollForward(): Boolean =
        withContext(Dispatchers.IO) { service.scrollForward() }

    override suspend fun scrollBackward(): Boolean =
        withContext(Dispatchers.IO) { service.scrollBackward() }

    override suspend fun foregroundPackage(): String? =
        withContext(Dispatchers.Default) {
            withTimeoutOrNull(3_000) { service.currentPackage() }
        }
}

/** Shizuku 实现，仅在无障碍服务未启用时使用。 */
class ShizukuBatchInput(
    private val session: ShizukuUiAutomationSession
) : BatchInput {

    override val name: String = "shizuku"

    override suspend fun dump(): String? =
        withTimeoutOrNull(10_000) { session.dumpUi() }

    override suspend fun tap(x: Int, y: Int): Boolean =
        withTimeoutOrNull(10_000) { session.tap(x, y) } ?: false

    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean =
        withTimeoutOrNull(10_000) { session.swipe(x1, y1, x2, y2, durationMs) } ?: false

    override suspend fun back(): Boolean =
        withTimeoutOrNull(10_000) { session.pressBack() } ?: false

    override suspend fun scrollForward(): Boolean = false

    override suspend fun scrollBackward(): Boolean = false

    override suspend fun foregroundPackage(): String? =
        withTimeoutOrNull(5_000) { session.foregroundPackage() }
}

package org.caojun.kuaishoucheckin.logic

/** 屏幕像素坐标系中的矩形。 */
data class Bounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

/** 屏幕上的一个文字元素，来自 UI 树或截图 OCR。 */
data class ScreenElement(
    val text: String,
    val bounds: Bounds,
    val clickable: Boolean = false,
    val fromOcr: Boolean = false,
    /** 来自 AccessibilityService 节点树；优先级高于 OCR / uiautomator dump。 */
    val fromAccessibility: Boolean = false
)

enum class TaskMode(val label: String) {
    VIDEO("看视频"),
    AD("看广告"),
    SIGN_IN("签到")
}

enum class TaskDecision {
    ELIGIBLE,
    SKIP_PAID,
    SKIP_UNSAFE,
    SKIP_NOT_TARGET,
    SKIP_UNKNOWN
}

data class TaskClassification(
    val mode: TaskMode?,
    val decision: TaskDecision,
    val reason: String
)

/** 从任务页解析出的一张任务卡（只包含仍有“去完成”等操作按钮的卡）。 */
data class TaskCard(
    val key: String,
    val title: String,
    val primaryTitle: String,
    val context: List<String>,
    val action: String,
    val button: ScreenElement,
    val classification: TaskClassification,
    /** 任务文字里标注的需完成次数，例如“观看广告（0/10）”→ 10；没有标注则为 null。 */
    val targetCount: Int? = null,
    /** 任务文字里当前已完成的次数，例如“观看广告（3/10）”→ 3；没有标注则为 null。 */
    val progressCurrent: Int? = null
) {
    val mode: TaskMode? get() = classification.mode
    val decision: TaskDecision get() = classification.decision
    val eligible: Boolean get() = decision == TaskDecision.ELIGIBLE && mode != null
}

enum class PageKind {
    TASK_LIST,
    TASK_CENTER,
    OPTION_SHEET,
    LIVE_ROOM,
    LIVE_EXIT_DIALOG,
    ABANDON_DIALOG,
    PAY_DIALOG,
    AUTH_DIALOG,
    UNKNOWN
}

enum class RecordStatus(val label: String) {
    PENDING("待执行"),
    DONE("已完成"),
    UNVERIFIED("已执行，未校验到任务卡"),
    SKIPPED("已跳过"),
    FAILED("未完成"),
    DRY_ELIGIBLE("演练：会执行"),
    DRY_SKIPPED("演练：会跳过")
}

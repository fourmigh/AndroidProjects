package org.caojun.shizuku.autoreturn

/** [ShizukuReturnHost.launchShizuku] 的结果。 */
enum class ShizukuLaunchResult {
    /** 已经打开 Shizuku，正在等待 binder 恢复后自动返回。 */
    LAUNCHED,

    /** 缺少悬浮窗权限，宿主应先引导用户授权，再重新调用。 */
    NEEDS_OVERLAY_PERMISSION,

    /** 打开 Shizuku 失败，已退到下载页或应用详情页。 */
    FAILED,
}

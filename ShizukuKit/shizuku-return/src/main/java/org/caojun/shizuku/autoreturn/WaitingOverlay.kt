package org.caojun.shizuku.autoreturn

/**
 * 等待悬浮窗抽象。
 *
 * Android 15+ 从后台启动 Activity 需要「有可见悬浮窗」豁免，
 * 宿主把自己的悬浮窗实现传进来即可；传 null 时退化为通知兜底。
 */
interface WaitingOverlay {
    /** 是否已具备显示悬浮窗的权限。没有权限时宿主应先引导授权，再启动 Shizuku。 */
    fun isReady(): Boolean

    /** 显示悬浮窗，返回是否成功。 */
    fun show(): Boolean

    fun hide()
}

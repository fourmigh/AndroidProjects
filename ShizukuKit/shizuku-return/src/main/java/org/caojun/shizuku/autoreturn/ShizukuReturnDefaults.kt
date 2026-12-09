package org.caojun.shizuku.autoreturn

import android.content.Context

/** 自动返回的默认通知配置；宿主可以覆盖任意文案。 */
object ShizukuReturnDefaults {

    @Suppress("UNUSED_PARAMETER")
    fun notification(
        context: Context,
        channelId: String = "shizuku_return_channel",
        channelName: String = "Shizuku 返回",
        channelDescription: String = "激活 Shizuku 后回到应用",
        title: String = "Shizuku 已就绪",
        text: String = "点击回到应用",
        smallIconRes: Int = android.R.drawable.ic_menu_camera,
    ): ReturnNotificationConfig = ReturnNotificationConfig(
        channelId = channelId,
        channelName = channelName,
        channelDescription = channelDescription,
        title = title,
        text = text,
        smallIconRes = smallIconRes,
    )
}

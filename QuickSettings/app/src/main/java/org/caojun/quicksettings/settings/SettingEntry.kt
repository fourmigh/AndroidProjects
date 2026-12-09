package org.caojun.quicksettings.settings

import android.content.Intent

/**
 * 一个可直达的系统设置项。
 * [intent] 每次调用都构造新的 Intent，避免复用被修改过的对象。
 */
data class SettingEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val group: String,
    val keywords: String = "",
    val intent: () -> Intent?,
)

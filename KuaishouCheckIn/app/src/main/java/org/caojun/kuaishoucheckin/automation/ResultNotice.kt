package org.caojun.kuaishoucheckin.automation

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 运行结束后要在主界面显示的提示。
 *
 * 同时写入 SharedPreferences：即使 Activity 被重建或服务先结束，提示也不会丢，
 * 直到用户在对话框里点击“确定”才清除。
 */
object ResultNotice {
    private const val PREFS = "checkin_notice"
    private const val KEY_MESSAGE = "message"

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun load(context: Context) {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MESSAGE, null)
        _message.value = saved
    }

    fun publish(context: Context, message: String) {
        if (message.isBlank()) return
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MESSAGE, message)
            .apply()
        _message.value = message
    }

    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_MESSAGE)
            .apply()
        _message.value = null
    }
}

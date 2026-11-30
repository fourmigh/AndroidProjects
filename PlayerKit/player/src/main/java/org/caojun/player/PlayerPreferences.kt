package org.caojun.player

import android.content.Context

/** 默认播放器设置，网页里点线路时使用。 */
class PlayerPreferences(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var defaultPlayer: PlayerType
        get() = PlayerType.fromStored(prefs.getString(KEY_DEFAULT, null))
        set(value) {
            prefs.edit().putString(KEY_DEFAULT, value.storedName).apply()
        }

    /** 播放器强调色：进度条、缓冲圈和控制按钮。 */
    var accentColor: Int
        get() = prefs.getInt(KEY_ACCENT, DEFAULT_ACCENT)
        set(value) {
            prefs.edit().putInt(KEY_ACCENT, value).apply()
        }

    companion object {
        const val PREFS_NAME = "player_settings"
        const val KEY_DEFAULT = "default_player"
        const val KEY_ACCENT = "accent_color"

        /** 默认橙色 #FF7A45。 */
        val DEFAULT_ACCENT = 0xFFFF7A45.toInt()
    }
}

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

    /** WiFi 下自动下载历史里所有剧的当前集和下一集。 */
    var autoDownloadOnWifi: Boolean
        get() = prefs.getBoolean(KEY_AUTO_DOWNLOAD, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_DOWNLOAD, value).apply()
        }

    /** 是否允许在移动网络下下载，默认关闭。 */
    var downloadOnMobileData: Boolean
        get() = prefs.getBoolean(KEY_DOWNLOAD_MOBILE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DOWNLOAD_MOBILE, value).apply()
        }

    /** Media3 控制栏：播放/暂停按钮。 */
    var showPlayPause: Boolean
        get() = prefs.getBoolean(KEY_SHOW_PLAY_PAUSE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_PLAY_PAUSE, value).apply()
        }

    /** Media3 控制栏：快退按钮。 */
    var showRewind: Boolean
        get() = prefs.getBoolean(KEY_SHOW_REWIND, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_REWIND, value).apply()
        }

    /** Media3 控制栏：快进按钮。 */
    var showFastForward: Boolean
        get() = prefs.getBoolean(KEY_SHOW_FAST_FORWARD, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_FAST_FORWARD, value).apply()
        }

    /** Media3 控制栏：上一集按钮。 */
    var showPrevious: Boolean
        get() = prefs.getBoolean(KEY_SHOW_PREVIOUS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_PREVIOUS, value).apply()
        }

    /** Media3 控制栏：下一集按钮。 */
    var showNext: Boolean
        get() = prefs.getBoolean(KEY_SHOW_NEXT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_NEXT, value).apply()
        }

    /** Media3 控制栏：时间文字。 */
    var showTime: Boolean
        get() = prefs.getBoolean(KEY_SHOW_TIME, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_TIME, value).apply()
        }

    /** Media3 控制栏：进度条。 */
    var showProgress: Boolean
        get() = prefs.getBoolean(KEY_SHOW_PROGRESS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_PROGRESS, value).apply()
        }

    /** Media3 控制栏：字幕按钮。 */
    var showSubtitle: Boolean
        get() = prefs.getBoolean(KEY_SHOW_SUBTITLE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_SUBTITLE, value).apply()
        }

    /** Media3 控制栏：循环按钮。 */
    var showRepeat: Boolean
        get() = prefs.getBoolean(KEY_SHOW_REPEAT, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_REPEAT, value).apply()
        }

    /** Media3 控制栏：随机播放按钮。 */
    var showShuffle: Boolean
        get() = prefs.getBoolean(KEY_SHOW_SHUFFLE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_SHUFFLE, value).apply()
        }

    /** Media3 控制栏：设置菜单按钮（倍速、音轨）。 */
    var showSettings: Boolean
        get() = prefs.getBoolean(KEY_SHOW_SETTINGS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_SETTINGS, value).apply()
        }

    /** Media3 控制栏：全屏按钮。 */
    var showFullscreen: Boolean
        get() = prefs.getBoolean(KEY_SHOW_FULLSCREEN, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_FULLSCREEN, value).apply()
        }

    /** Media3 控制栏：小窗口全屏按钮。 */
    var showMinimalFullscreen: Boolean
        get() = prefs.getBoolean(KEY_SHOW_MINIMAL_FULLSCREEN, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_MINIMAL_FULLSCREEN, value).apply()
        }

    /** Media3 控制栏：VR 按钮。 */
    var showVr: Boolean
        get() = prefs.getBoolean(KEY_SHOW_VR, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_VR, value).apply()
        }

    /** Media3 缓冲圈。 */
    var showBuffering: Boolean
        get() = prefs.getBoolean(KEY_SHOW_BUFFERING, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SHOW_BUFFERING, value).apply()
        }

    /** 手势：左侧上下滑调亮度。 */
    var gestureBrightness: Boolean
        get() = prefs.getBoolean(KEY_GESTURE_BRIGHTNESS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GESTURE_BRIGHTNESS, value).apply()
        }

    /** 手势：右侧上下滑调系统音量。 */
    var gestureVolume: Boolean
        get() = prefs.getBoolean(KEY_GESTURE_VOLUME, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GESTURE_VOLUME, value).apply()
        }

    /** 手势：左右滑快进/快退。 */
    var gestureSeek: Boolean
        get() = prefs.getBoolean(KEY_GESTURE_SEEK, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GESTURE_SEEK, value).apply()
        }

    /** 手势：长按临时倍速。 */
    var gestureLongPressSpeed: Boolean
        get() = prefs.getBoolean(KEY_GESTURE_LONG_PRESS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GESTURE_LONG_PRESS, value).apply()
        }

    /** 手势进行时显示提示。 */
    var gestureHint: Boolean
        get() = prefs.getBoolean(KEY_GESTURE_HINT, true)
        set(value) {
            prefs.edit().putBoolean(KEY_GESTURE_HINT, value).apply()
        }

    /** 左右滑时全屏宽度对应的时长，单位秒。 */
    var seekRangeSeconds: Int
        get() = prefs.getInt(KEY_GESTURE_SEEK_RANGE, 120)
        set(value) {
            prefs.edit().putInt(KEY_GESTURE_SEEK_RANGE, value).apply()
        }

    /** 长按临时倍速值。 */
    var longPressSpeed: Float
        get() = prefs.getFloat(KEY_GESTURE_LONG_PRESS_SPEED, 2f)
        set(value) {
            prefs.edit().putFloat(KEY_GESTURE_LONG_PRESS_SPEED, value).apply()
        }

    companion object {
        const val PREFS_NAME = "player_settings"
        const val KEY_DEFAULT = "default_player"
        const val KEY_ACCENT = "accent_color"
        const val KEY_AUTO_DOWNLOAD = "auto_download_wifi"
        const val KEY_DOWNLOAD_MOBILE = "download_mobile_data"
        const val KEY_SHOW_PLAY_PAUSE = "show_play_pause"
        const val KEY_SHOW_REWIND = "show_rewind"
        const val KEY_SHOW_FAST_FORWARD = "show_fast_forward"
        const val KEY_SHOW_PREVIOUS = "show_previous"
        const val KEY_SHOW_NEXT = "show_next"
        const val KEY_SHOW_TIME = "show_time"
        const val KEY_SHOW_PROGRESS = "show_progress"
        const val KEY_SHOW_SUBTITLE = "show_subtitle"
        const val KEY_SHOW_REPEAT = "show_repeat"
        const val KEY_SHOW_SHUFFLE = "show_shuffle"
        const val KEY_SHOW_SETTINGS = "show_settings"
        const val KEY_SHOW_FULLSCREEN = "show_fullscreen"
        const val KEY_SHOW_MINIMAL_FULLSCREEN = "show_minimal_fullscreen"
        const val KEY_SHOW_VR = "show_vr"
        const val KEY_SHOW_BUFFERING = "show_buffering"
        const val KEY_GESTURE_BRIGHTNESS = "gesture_brightness"
        const val KEY_GESTURE_VOLUME = "gesture_volume"
        const val KEY_GESTURE_SEEK = "gesture_seek"
        const val KEY_GESTURE_LONG_PRESS = "gesture_long_press"
        const val KEY_GESTURE_HINT = "gesture_hint"
        const val KEY_GESTURE_SEEK_RANGE = "gesture_seek_range"
        const val KEY_GESTURE_LONG_PRESS_SPEED = "gesture_long_press_speed"

        /** 默认橙色 #FF7A45。 */
        val DEFAULT_ACCENT = 0xFFFF7A45.toInt()
    }
}

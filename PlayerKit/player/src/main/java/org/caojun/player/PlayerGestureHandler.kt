@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package org.caojun.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.media.AudioManager
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import org.caojun.player.history.formatDuration
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 播放器空白区域的手势：
 * 左侧上下滑亮度、右侧上下滑系统音量、横向滑快进/快退、长按临时倍速。
 * 单击/双击仍用来控制控制栏。
 */
class PlayerGestureHandler(
    private val context: Context,
    private val view: PlayerView,
    private val player: Player,
    private val preferences: PlayerPreferences,
    private val onHint: (String?) -> Unit,
) : View.OnTouchListener {

    private val activity = context.findActivity()
    private val window = activity?.window
    private val originalBrightness = window?.attributes?.screenBrightness ?: -1f
    private val audioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val maxVolume =
        audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0
    private val edgeSlop = 24f * context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var downX = 0f
    private var downY = 0f
    private var mode = Mode.NONE
    private var startBrightness = 0f
    private var startVolume = 0
    private var startPosition = 0L
    private var previewPosition = 0L
    private var seekDeltaMs = 0L
    private var longPressSpeedActive = false
    private var originalSpeed = 1f
    private var ignore = false

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onLongPress(e: MotionEvent) {
                if (!preferences.gestureLongPressSpeed || longPressSpeedActive) return
                if (mode != Mode.NONE) return
                originalSpeed = player.playbackParameters.speed
                longPressSpeedActive = true
                player.setPlaybackSpeed(preferences.longPressSpeed)
                showHint("${preferences.longPressSpeed}x 倍速中")
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (ignore) return true
                if (isLandscape()) {
                    if (view.isControllerFullyVisible) {
                        view.hideController()
                    } else {
                        view.showController()
                    }
                } else if (!view.isControllerFullyVisible) {
                    view.showController()
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (ignore || isLandscape()) return true
                val controller = view.findViewById<View>(
                    androidx.media3.ui.R.id.exo_controller
                )
                val timeBar = view.findViewById<View>(
                    androidx.media3.ui.R.id.exo_progress
                )
                val res = view.resources
                val firstOffset =
                    res.getDimension(androidx.media3.ui.R.dimen.exo_styled_bottom_bar_height) -
                        res.getDimension(androidx.media3.ui.R.dimen.exo_styled_progress_bar_height)
                val stoppedAtProgress =
                    controller?.visibility == View.VISIBLE &&
                        !view.isControllerFullyVisible &&
                        timeBar != null &&
                        timeBar.translationY >= firstOffset - 0.5f
                if (stoppedAtProgress) {
                    view.hideController()
                }
                return true
            }
        }
    )

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            ignore = event.x < edgeSlop || event.x > v.width - edgeSlop
            downX = event.x
            downY = event.y
            mode = Mode.NONE
            seekDeltaMs = 0L
        }
        if (ignore) return false

        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> handleMove(event.x - downX, event.y - downY)
            MotionEvent.ACTION_UP -> finishGesture(commitSeek = true)
            MotionEvent.ACTION_CANCEL -> finishGesture(commitSeek = false)
        }
        return true
    }

    private fun handleMove(totalDx: Float, totalDy: Float) {
        if (mode == Mode.NONE) {
            if (abs(totalDx) < touchSlop && abs(totalDy) < touchSlop) return
            if (longPressSpeedActive) {
                finishLongPress()
            }
            mode = when {
                abs(totalDx) > abs(totalDy) -> {
                    if (!preferences.gestureSeek || player.duration <= 0L) {
                        Mode.IGNORE
                    } else {
                        startPosition = player.currentPosition
                        Mode.SEEK
                    }
                }
                downX < view.width / 2f -> {
                    if (!preferences.gestureBrightness) {
                        Mode.IGNORE
                    } else {
                        startBrightness = currentBrightness()
                        Mode.BRIGHTNESS
                    }
                }
                else -> {
                    if (!preferences.gestureVolume || maxVolume <= 0) {
                        Mode.IGNORE
                    } else {
                        startVolume = audioManager
                            ?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                        Mode.VOLUME
                    }
                }
            }
        }

        when (mode) {
            Mode.BRIGHTNESS -> {
                val value = (startBrightness - totalDy / view.height.coerceAtLeast(1))
                    .coerceIn(0.01f, 1f)
                setBrightness(value)
                showHint("亮度 ${(value * 100).roundToInt()}%")
            }
            Mode.VOLUME -> {
                val value = (startVolume - totalDy / view.height.coerceAtLeast(1) * maxVolume)
                    .roundToInt()
                    .coerceIn(0, maxVolume)
                setVolume(value)
                showHint("音量 ${value * 100 / maxVolume}%")
            }
            Mode.SEEK -> {
                val duration = player.duration
                val rangeMs = preferences.seekRangeSeconds * 1000L
                val delta = (totalDx / view.width.coerceAtLeast(1) * rangeMs).toLong()
                previewPosition = (startPosition + delta).coerceIn(0L, duration)
                seekDeltaMs = previewPosition - startPosition
                showHint(
                    if (seekDeltaMs >= 0) {
                        "快进 ${formatDuration(seekDeltaMs)}"
                    } else {
                        "快退 ${formatDuration(-seekDeltaMs)}"
                    }
                )
            }
            Mode.IGNORE, Mode.NONE -> Unit
        }
    }

    fun release() {
        finishGesture(commitSeek = false)
        view.setOnTouchListener(null)
        restoreBrightness()
        onHint(null)
    }

    private fun finishGesture(commitSeek: Boolean) {
        if (longPressSpeedActive) {
            finishLongPress()
        }
        if (mode == Mode.SEEK && commitSeek) {
            player.seekTo(previewPosition)
        }
        mode = Mode.NONE
        seekDeltaMs = 0L
        onHint(null)
    }

    private fun finishLongPress() {
        if (!longPressSpeedActive) return
        longPressSpeedActive = false
        player.setPlaybackSpeed(originalSpeed)
        onHint(null)
    }

    private fun showHint(text: String) {
        if (preferences.gestureHint) {
            onHint(text)
        }
    }

    private fun setBrightness(value: Float) {
        val w = window ?: return
        val attrs = w.attributes
        attrs.screenBrightness = value
        w.attributes = attrs
    }

    private fun currentBrightness(): Float {
        val windowValue = window?.attributes?.screenBrightness ?: -1f
        if (windowValue >= 0f) return windowValue
        val system = Settings.System.getInt(
            context.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS,
            128,
        )
        return (system / 255f).coerceIn(0.01f, 1f)
    }

    private fun restoreBrightness() {
        val w = window ?: return
        val attrs = w.attributes
        attrs.screenBrightness = originalBrightness
        w.attributes = attrs
    }

    private fun setVolume(value: Int) {
        audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
    }

    private fun isLandscape(): Boolean =
        view.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private enum class Mode {
        NONE,
        BRIGHTNESS,
        VOLUME,
        SEEK,
        IGNORE,
    }
}

private fun Context.findActivity(): Activity? {
    var ctx: Context = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

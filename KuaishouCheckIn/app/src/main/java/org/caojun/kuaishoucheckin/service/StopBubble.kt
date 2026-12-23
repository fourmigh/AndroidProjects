package org.caojun.kuaishoucheckin.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import kotlin.math.abs

/**
 * 运行期间贴在屏幕左侧的小“停”按钮，可拖动，点一下立即停止。
 *
 * 只保留一个字的悬浮球，尽量少遮挡快手页面的 OCR 文字；
 * 窗口带 FLAG_KEEP_SCREEN_ON，运行期间保持亮屏。
 */
class StopBubble(
    private val context: Context,
    private val onStop: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density
    private var view: TextView? = null
    private var params: WindowManager.LayoutParams? = null

    fun show(): Boolean {
        if (view != null) return true
        val size = dp(46)
        val bubble = TextView(context).apply {
            text = "停"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xD9222222.toInt())
                setStroke(dp(1), 0x88FFFFFF.toInt())
            }
            elevation = dp(4).toFloat()
        }
        val metrics = context.resources.displayMetrics
        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(2)
            y = (metrics.heightPixels * 0.55f).toInt()
        }

        attachDrag(bubble, lp, size)
        return runCatching {
            windowManager.addView(bubble, lp)
            view = bubble
            params = lp
            true
        }.getOrDefault(false)
    }

    fun hide() {
        val current = view ?: return
        view = null
        params = null
        runCatching { windowManager.removeView(current) }
    }

    private fun attachDrag(bubble: TextView, lp: WindowManager.LayoutParams, size: Int) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        bubble.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val metrics = context.resources.displayMetrics
                        lp.x = (startX + dx.toInt()).coerceIn(0, (metrics.widthPixels - size).coerceAtLeast(0))
                        lp.y = (startY + dy.toInt()).coerceIn(0, (metrics.heightPixels - size).coerceAtLeast(0))
                        runCatching { windowManager.updateViewLayout(bubble, lp) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging) {
                        onStop()
                    }
                    dragging = false
                    true
                }

                else -> false
            }
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt().coerceAtLeast(1)
}

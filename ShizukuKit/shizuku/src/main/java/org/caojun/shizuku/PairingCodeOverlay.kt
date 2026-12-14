package org.caojun.shizuku

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * 配对码输入悬浮窗。
 *
 * 系统“使用配对码配对设备”页面一旦离开前台，配对端口就会关闭，所以不能把输入框
 * 放在 App 自己的 Activity 里。这里用 `TYPE_APPLICATION_OVERLAY` 浮在系统页面之上，
 * 系统配对页面保持 resumed，配对端口不会中断。
 *
 * 所有方法都必须在主线程调用。
 */
internal class PairingCodeOverlay(
    private val context: Context,
    private val onSubmit: (String) -> Unit,
    private val onCancel: () -> Unit,
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val density = context.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()

    private val codeInput: EditText
    private val statusView: TextView
    private val submitButton: Button
    private val root: LinearLayout

    private var added = false

    init {
        val background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(Color.WHITE)
        }

        root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(16))
            this.background = background
            elevation = dp(12).toFloat()
        }

        root.addView(
            TextView(context).apply {
                text = "输入无线调试配对码"
                textSize = 18f
                setTextColor(Color.BLACK)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        )

        root.addView(
            TextView(context).apply {
                text = "在系统“使用配对码配对设备”弹窗里查看 6 位配对码，填在下面。"
                textSize = 13f
                setTextColor(Color.DKGRAY)
                setPadding(0, dp(8), 0, 0)
            }
        )

        codeInput = EditText(context).apply {
            hint = "6 位配对码"
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            textSize = 18f
            setTextColor(Color.BLACK)
            setHintTextColor(Color.GRAY)
            setPadding(0, dp(14), 0, dp(10))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, actionId, event ->
                val done = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                    (event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER &&
                        event.action == android.view.KeyEvent.ACTION_DOWN)
                if (done) {
                    submitButton.performClick()
                    true
                } else {
                    false
                }
            }
        }
        root.addView(
            codeInput,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        statusView = TextView(context).apply {
            textSize = 13f
            setTextColor(Color.DKGRAY)
        }
        root.addView(statusView)

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12), 0, 0)
        }

        actions.addView(
            Button(context).apply {
                text = "取消"
                setOnClickListener { onCancel() }
            }
        )

        submitButton = Button(context).apply {
            text = "配对"
            setOnClickListener {
                val code = codeInput.text?.toString()?.trim().orEmpty()
                if (code.isEmpty()) {
                    setStatus("请先输入配对码。")
                    return@setOnClickListener
                }
                isEnabled = false
                setStatus("正在配对…")
                hideKeyboard()
                onSubmit(code)
            }
        }
        actions.addView(
            submitButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        )

        root.addView(actions)
    }

    /** @return 是否成功显示（悬浮窗权限被撤销时会失败）。 */
    fun show(): Boolean {
        if (added) return true
        val width = (context.resources.displayMetrics.widthPixels * 0.9f).roundToInt()
        val params = WindowManager.LayoutParams(
            width,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(140)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        return runCatching {
            windowManager.addView(root, params)
            added = true
            codeInput.requestFocus()
            codeInput.post { showKeyboard() }
        }.isSuccess
    }

    fun setStatus(text: String) {
        statusView.text = text
    }

    fun dismiss() {
        if (!added) return
        added = false
        hideKeyboard()
        runCatching { windowManager.removeView(root) }
    }

    private fun showKeyboard() {
        val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        manager?.showSoftInput(codeInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        manager?.hideSoftInputFromWindow(codeInput.windowToken, 0)
    }
}

/**
 * 把悬浮窗包装成 [ShellBridgeStarter] 需要的“配对码来源”。
 *
 * [requestCode] 在后台线程调用，会阻塞到用户提交/取消/超时。
 */
internal class OverlayPairingCodeProvider(
    private val context: Context,
) : ShellBridgeStarter.PairingCodeProvider {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var overlay: PairingCodeOverlay? = null

    @Volatile
    private var showFailed = false

    override fun requestCode(): String? {
        val latch = CountDownLatch(1)
        var code: String? = null

        mainHandler.post {
            val view = PairingCodeOverlay(
                context = context,
                onSubmit = {
                    code = it
                    latch.countDown()
                },
                onCancel = { latch.countDown() },
            )
            overlay = view
            if (!view.show()) {
                showFailed = true
                overlay = null
                latch.countDown()
            }
        }

        val submitted = latch.await(CODE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        if (showFailed || !submitted) {
            dismiss()
            return null
        }
        return code
    }

    /** 配对阶段的状态更新（悬浮窗还开着时显示）。 */
    fun updateStatus(text: String) {
        mainHandler.post { overlay?.setStatus(text) }
    }

    fun dismiss() {
        mainHandler.post {
            overlay?.dismiss()
            overlay = null
        }
    }

    private companion object {
        const val CODE_TIMEOUT_SECONDS = 180L
    }
}

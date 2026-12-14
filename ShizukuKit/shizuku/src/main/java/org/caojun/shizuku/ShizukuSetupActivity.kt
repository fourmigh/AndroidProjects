package org.caojun.shizuku

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * “启动 Shizuku”界面。
 *
 * 宿主原本打开的是 Shizuku App，自研实现里改成这个 Activity：
 * 先用无线调试连接设备并启动 shell 桥；如果还没配对，就在系统配对页面之上弹一个
 * 悬浮窗输入配对码（系统页面一旦离开前台，配对端口就会关闭）。
 *
 * 全用系统 View 实现，避免给宿主增加 Compose/AppCompat 依赖。
 */
class ShizukuSetupActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)

    private lateinit var statusView: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var pairingPanel: LinearLayout
    private lateinit var codeInput: EditText
    private lateinit var pairButton: Button
    private lateinit var openSettingsButton: Button
    private lateinit var retryButton: Button

    private var destroyed = false

    @Volatile
    private var overlayProvider: OverlayPairingCodeProvider? = null

    private val canUseOverlay: Boolean
        get() = Settings.canDrawOverlays(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(buildContent())
        setTitle("启动 Shizuku")

        when {
            ShellBridgeStarter.isReady() -> {
                showStatus("shell 桥已就绪。")
                setWorking(false)
                mainHandler.postDelayed({ finishIfAlive() }, 600L)
            }

            canUseOverlay -> beginOverlayPairing()

            else -> startAttempt(null)
        }
    }

    override fun onDestroy() {
        destroyed = true
        overlayProvider?.dismiss()
        overlayProvider = null
        executor.shutdownNow()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun buildContent(): View {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(16))
        }

        root.addView(
            TextView(this).apply {
                text = "启动 Shizuku"
                textSize = 20f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        )

        statusView = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(16), 0, dp(8))
            setTextIsSelectable(true)
        }
        root.addView(statusView)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        root.addView(
            progressBar,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4))
        )

        pairingPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(16), 0, 0)
        }
        pairingPanel.addView(
            TextView(this).apply {
                text = "在手机的“无线调试”页面点“使用配对码配对设备”，把显示的 6 位配对码填在下面。"
                textSize = 13f
            }
        )
        openSettingsButton = Button(this).apply {
            text = "打开无线调试设置"
            setOnClickListener {
                runCatching {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                }
            }
        }
        pairingPanel.addView(
            openSettingsButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        codeInput = EditText(this).apply {
            hint = "6 位配对码"
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            setPadding(0, dp(12), 0, dp(8))
        }
        pairingPanel.addView(
            codeInput,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        pairButton = Button(this).apply {
            text = "配对并启动"
            setOnClickListener { pair() }
        }
        pairingPanel.addView(
            pairButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.END }
        )
        root.addView(pairingPanel)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(24), 0, 0)
        }
        retryButton = Button(this).apply {
            text = "重试"
            visibility = View.GONE
            setOnClickListener {
                if (canUseOverlay) beginOverlayPairing() else startAttempt(null)
            }
        }
        actions.addView(retryButton)
        actions.addView(
            Button(this).apply {
                text = "取消"
                setOnClickListener { finishIfAlive() }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        )
        root.addView(actions)

        return ScrollView(this).apply { addView(root) }
    }

    private fun pair() {
        val code = codeInput.text?.toString()?.trim().orEmpty()
        if (code.isEmpty()) {
            showStatus("请先输入手机上显示的配对码。")
            return
        }
        startAttempt(code)
    }

    /**
     * 悬浮窗配对：系统配对页面保持在前台，配对端口不会因为切换 App 而关闭。
     */
    private fun beginOverlayPairing() {
        if (!running.compareAndSet(false, true)) return
        ShellBridgeDebugLog.reset(applicationContext)
        ShellBridgeDebugLog.log("beginOverlayPairing")
        setWorking(true)
        pairingPanel.visibility = View.GONE
        retryButton.visibility = View.GONE
        showStatus("正在查找无线调试…")

        val provider = OverlayPairingCodeProvider(applicationContext)
        overlayProvider = provider
        executor.execute {
            val result = runCatching {
                ShellBridgeStarter.startWithPairing(applicationContext, provider) { message ->
                    provider.updateStatus(message)
                    mainHandler.post { if (!destroyed) showStatus(message) }
                }
            }.getOrElse { error ->
                ShellBridgeStarter.Result.Failed(
                    "启动失败：${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                )
            }
            mainHandler.post {
                provider.dismiss()
                if (overlayProvider === provider) overlayProvider = null
                running.set(false)
                if (!destroyed) handleResult(result)
            }
        }
    }

    private fun startAttempt(pairCode: String?) {
        if (!running.compareAndSet(false, true)) return
        setWorking(true)
        pairingPanel.visibility = View.GONE
        retryButton.visibility = View.GONE
        showStatus(if (pairCode == null) "正在连接无线调试…" else "正在配对…")

        executor.execute {
            val result = runCatching {
                ShellBridgeStarter.start(applicationContext, pairCode) { message ->
                    mainHandler.post { if (!destroyed) showStatus(message) }
                }
            }.getOrElse { error ->
                ShellBridgeStarter.Result.Failed(
                    "启动失败：${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                )
            }
            mainHandler.post {
                running.set(false)
                if (!destroyed) handleResult(result)
            }
        }
    }

    private fun handleResult(result: ShellBridgeStarter.Result) {
        ShellBridgeDebugLog.log("result: $result")
        when (result) {
            is ShellBridgeStarter.Result.Started -> {
                setWorking(false)
                pairingPanel.visibility = View.GONE
                showStatus("shell 桥已启动，正在返回…")
                mainHandler.postDelayed({ finishIfAlive() }, 800L)
            }

            is ShellBridgeStarter.Result.NeedsPairing -> {
                setWorking(false)
                showStatus(result.message)
                pairingPanel.visibility = View.VISIBLE
                if (canUseOverlay) {
                    // 有悬浮窗权限时，配对码改用悬浮窗输入，避免系统页面被切到后台。
                    pairingPanel.visibility = View.GONE
                    beginOverlayPairing()
                } else {
                    codeInput.requestFocus()
                }
            }

            is ShellBridgeStarter.Result.Failed -> {
                setWorking(false)
                showStatus(result.message)
                retryButton.visibility = View.VISIBLE
            }
        }
    }

    private fun setWorking(working: Boolean) {
        progressBar.visibility = if (working) View.VISIBLE else View.GONE
        pairButton.isEnabled = !working
        openSettingsButton.isEnabled = !working
        retryButton.isEnabled = !working
    }

    private fun showStatus(message: String) {
        statusView.text = message
    }

    private fun finishIfAlive() {
        if (!isFinishing) finish()
    }
}

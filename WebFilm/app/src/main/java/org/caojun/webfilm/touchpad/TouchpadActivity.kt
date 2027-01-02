package org.caojun.webfilm.touchpad

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.caojun.lanlink.LanLink
import org.caojun.touchpad.TouchpadController
import org.caojun.touchpad.transport.LanLinkTouchpadTransport
import org.caojun.touchpad.transport.TouchpadTarget
import org.caojun.touchpad.ui.WirelessTouchpadScreen
import org.caojun.webfilm.sync.HistorySyncManager

/**
 * 无线触摸板页面：复用 WebFilm 的 LanLink 身份/配对信息，通过持久加密会话控制 Mac 版播放器。
 * 入口在「我的 → 设置 → 无线触摸板」，选择已配对的 Mac 后进入。
 */
class TouchpadActivity : ComponentActivity() {
    companion object {
        const val EXTRA_DEVICE_ID = "device_id"
        const val EXTRA_DEVICE_NAME = "device_name"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
    }

    private var controller: TouchpadController? = null
    private var transport: LanLinkTouchpadTransport? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        hideSystemBars()

        val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID).orEmpty()
        val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME).orEmpty()
        val host = intent.getStringExtra(EXTRA_HOST).orEmpty()
        val port = intent.getIntExtra(EXTRA_PORT, 0)

        val lan = LanLink(
            context = applicationContext,
            serviceType = HistorySyncManager.SERVICE_TYPE,
            defaultDeviceName = HistorySyncManager.defaultDeviceName(),
            prefsName = HistorySyncManager.LANLINK_PREFS,
        )
        val touchpadTransport = LanLinkTouchpadTransport(lan.client)
        val touchpadController = TouchpadController(touchpadTransport).apply {
            connect(
                TouchpadTarget(
                    deviceId = deviceId,
                    deviceName = deviceName,
                    host = host,
                    port = port,
                ),
            )
        }
        transport = touchpadTransport
        controller = touchpadController

        setContent {
            WirelessTouchpadScreen(
                controller = touchpadController,
                onClose = { finish() },
            )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        controller?.disconnect()
        transport?.shutdown()
        controller = null
        transport = null
        super.onDestroy()
    }

    private fun hideSystemBars() {
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController.hide(
            WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars(),
        )
    }
}

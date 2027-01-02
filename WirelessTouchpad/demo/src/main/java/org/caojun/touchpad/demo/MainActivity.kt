package org.caojun.touchpad.demo

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.caojun.touchpad.TouchpadController
import org.caojun.touchpad.core.TouchpadAction
import org.caojun.touchpad.transport.FakeTouchpadTransport
import org.caojun.touchpad.transport.TouchpadTarget
import org.caojun.touchpad.transport.TouchpadTransport
import org.caojun.touchpad.ui.WirelessTouchpadScreen

/**
 * 第一阶段真机预览入口：使用假传输，只验证触摸板界面和手势识别，
 * 不发送网络请求，也没有接入 WebFilm。
 */
class MainActivity : ComponentActivity() {
    private lateinit var controller: TouchpadController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        hideSystemBars()

        val transport = FakeTouchpadTransport()
        controller = TouchpadController(
            transport = LoggingTransport(transport),
        ).apply {
            connect(
                TouchpadTarget(
                    deviceId = "demo",
                    deviceName = getString(R.string.demo_device_name),
                    host = "127.0.0.1",
                    port = 51888,
                ),
            )
        }

        setContent {
            WirelessTouchpadScreen(
                controller = controller,
                onClose = { finish() },
            )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController.hide(
            WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars(),
        )
    }

    private class LoggingTransport(
        private val delegate: TouchpadTransport,
    ) : TouchpadTransport by delegate {
        override fun send(action: TouchpadAction) {
            Log.d("TouchpadDemo", "send $action")
            delegate.send(action)
        }
    }
}

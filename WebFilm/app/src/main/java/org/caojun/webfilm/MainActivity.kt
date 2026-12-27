package org.caojun.webfilm

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.caojun.player.PlayerPreferences
import org.caojun.webfilm.ui.MainScreen
import org.caojun.webfilm.ui.theme.WebFilmTheme
import org.caojun.webfilm.web.BrowserController

class MainActivity : ComponentActivity() {

    private lateinit var controller: BrowserController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        hideStatusBar()
        controller = BrowserController(this)
        setContent {
            val context = LocalContext.current
            var accent by remember {
                mutableStateOf(PlayerPreferences(context).accentColor)
            }
            DisposableEffect(context) {
                val prefs = context.getSharedPreferences(
                    PlayerPreferences.PREFS_NAME,
                    Context.MODE_PRIVATE,
                )
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                    if (key == PlayerPreferences.KEY_ACCENT) {
                        accent = prefs.getInt(key, PlayerPreferences.DEFAULT_ACCENT)
                    }
                }
                prefs.registerOnSharedPreferenceChangeListener(listener)
                onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
            }
            WebFilmTheme(accent = Color(accent)) {
                MainScreen(
                    controller = controller,
                    onExit = { finish() },
                )
            }
        }
    }

    private fun hideStatusBar() {
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController.hide(WindowInsetsCompat.Type.statusBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideStatusBar()
    }

    override fun onResume() {
        super.onResume()
        hideStatusBar()
        if (::controller.isInitialized) {
            controller.onResume()
            controller.refreshHistory()
            controller.autoDownloadOnWifi()
            controller.historySync.onForeground()
        }
    }

    override fun onPause() {
        if (::controller.isInitialized) {
            controller.historySync.onBackground()
            controller.onPause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (::controller.isInitialized) controller.onDestroy()
        super.onDestroy()
    }
}

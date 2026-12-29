package org.caojun.nudgelane

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.caojun.nudgelane.ui.AppRoot
import org.caojun.nudgelane.ui.theme.NudgelaneTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 仅 debug 构建：便于 adb 自动化注入测试密钥，不影响 release
        val debugImportKey = if (BuildConfig.DEBUG && savedInstanceState == null) {
            intent?.getStringExtra(EXTRA_DEBUG_SS_KEY)
        } else {
            null
        }
        setContent {
            NudgelaneTheme {
                AppRoot(debugImportKey = debugImportKey)
            }
        }
    }

    private companion object {
        const val EXTRA_DEBUG_SS_KEY = "org.caojun.nudgelane.debug.SS_KEY"
    }
}

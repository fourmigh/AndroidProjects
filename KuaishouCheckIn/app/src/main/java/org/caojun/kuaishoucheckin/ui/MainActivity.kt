package org.caojun.kuaishoucheckin.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.caojun.kuaishoucheckin.shizuku.ShizukuReturn
import org.caojun.kuaishoucheckin.ui.theme.KuaishouCheckInTheme
import org.caojun.shizuku.RikkaShizukuGateway

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShizukuReturn.init(this)
        enableEdgeToEdge()
        setContent {
            KuaishouCheckInTheme {
                MainScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ShizukuReturn.onAppResumed()
        if (ShizukuReturn.consumeAutoRequestPermission()) {
            val gateway = RikkaShizukuGateway(this)
            if (gateway.isRunning() && !gateway.isPermissionGranted()) {
                gateway.requestPermission(ShizukuReturn.PERMISSION_REQUEST_CODE)
            }
        }
    }
}

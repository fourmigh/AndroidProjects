package org.caojun.mixedtransit

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.amap.api.maps.MapsInitializer
import com.amap.api.services.core.ServiceSettings
import org.caojun.mixedtransit.ui.SetupScreen
import org.caojun.mixedtransit.ui.theme.MixedTheme

/**
 * 首版只做「Key 配置自检」：确认高德 Key 申请无误后，后续的算路 / 地图 / 导航都在此基础上扩展。
 *
 * 高德 SDK 要求在构造 MapView / PoiSearch 之前完成隐私合规调用，否则地图白屏、搜索抛异常。
 * 参考：https://lbs.amap.com/api/android-sdk/guide/create-project/dev-attention
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val agreed = getSharedPreferences("amap_privacy", Context.MODE_PRIVATE)
            .getBoolean("agreed", false)
        if (agreed) applyAmapPrivacy()

        setContent {
            MixedTheme {
                var privacyApplied by remember { mutableStateOf(agreed) }
                val context = LocalContext.current

                SetupScreen(
                    webKeyConfigured = BuildConfig.AMAP_WEB_KEY.isNotEmpty(),
                    androidKeyConfigured = amapAndroidKey(context).isNotEmpty(),
                    privacyApplied = privacyApplied,
                    onAgreePrivacy = {
                        context.getSharedPreferences("amap_privacy", Context.MODE_PRIVATE)
                            .edit().putBoolean("agreed", true).apply()
                        applyAmapPrivacy()
                        privacyApplied = true
                    },
                    onDisposePrivacy = {
                        context.getSharedPreferences("amap_privacy", Context.MODE_PRIVATE)
                            .edit().clear().apply()
                        privacyApplied = false
                    },
                    webKey = BuildConfig.AMAP_WEB_KEY,
                    showMap = privacyApplied && amapAndroidKey(context).isNotEmpty(),
                )
            }
        }
    }

    private fun applyAmapPrivacy() {
        // 地图
        MapsInitializer.updatePrivacyShow(this, true, true)
        MapsInitializer.updatePrivacyAgree(this, true)
        // 搜索（POI / 输入提示 / 逆地理）
        ServiceSettings.updatePrivacyShow(this, true, true)
        ServiceSettings.updatePrivacyAgree(this, true)
    }

    private fun amapAndroidKey(context: Context): String = runCatching {
        context.packageManager.getApplicationInfo(
            context.packageName, PackageManager.GET_META_DATA
        ).metaData?.getString("com.amap.api.v2.apikey") ?: ""
    }.getOrDefault("")
}

package org.caojun.yitang

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.amap.api.location.AMapLocationClient
import com.amap.api.maps.MapsInitializer
import com.amap.api.services.core.ServiceSettings
import org.caojun.yitang.data.AmapApi
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.PlanCacheEntry
import org.caojun.yitang.ui.CacheScreen
import org.caojun.yitang.ui.HomeScreen
import org.caojun.yitang.ui.PlanController
import org.caojun.yitang.ui.PlanUiState
import org.caojun.yitang.ui.PrivacyDialog
import org.caojun.yitang.ui.RoutesScreen
import org.caojun.yitang.ui.SetupScreen
import org.caojun.yitang.ui.theme.MixedTheme

private sealed interface Screen {
    data object Home : Screen
    data object Routes : Screen
    data object Cache : Screen
    data object Setup : Screen
}

/**
 * 应用入口。
 *
 * 高德 SDK 要求在构造 MapView / PoiSearch / 定位之前完成隐私合规调用，
 * 否则地图白屏、搜索抛异常。参考 README 第五节。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val prefs = getSharedPreferences("amap_privacy", Context.MODE_PRIVATE)
        val agreedInitially = prefs.getBoolean("agreed", false)
        if (agreedInitially) applyAmapPrivacy()

        setContent {
            MixedTheme {
                var privacyApplied by remember { mutableStateOf(agreedInitially) }
                var screen by remember { mutableStateOf<Screen>(Screen.Home) }
                var origin by remember { mutableStateOf<Place?>(null) }
                var dest by remember { mutableStateOf<Place?>(null) }
                var cachedView by remember { mutableStateOf<PlanCacheEntry?>(null) }
                var cachedDeleted by remember { mutableStateOf(false) }

                val controller = remember {
                    PlanController(
                        api = AmapApi(BuildConfig.AMAP_WEB_KEY),
                        settingsStore = org.caojun.yitang.data.RideSettingsStore(this@MainActivity),
                        context = this@MainActivity,
                    )
                }
                DisposableEffect(Unit) {
                    onDispose { controller.dispose() }
                }

                val androidKeyConfigured = amapAndroidKey(this).isNotEmpty()

                BackHandler(enabled = screen != Screen.Home) {
                    when (screen) {
                        Screen.Routes -> {
                            if (cachedView != null) {
                                cachedView = null
                                cachedDeleted = false
                                screen = Screen.Cache
                            } else {
                                controller.resetPlan()
                                screen = Screen.Home
                            }
                        }
                        Screen.Cache, Screen.Setup -> screen = Screen.Home
                        Screen.Home -> Unit
                    }
                }

                Box(Modifier.fillMaxSize()) {
                    when (screen) {
                        Screen.Home -> HomeScreen(
                            controller = controller,
                            origin = origin,
                            dest = dest,
                            planning = controller.planState is PlanUiState.Loading,
                            rideSettings = controller.rideSettings,
                            onRideSettingsChange = { controller.updateRideSettings(it) },
                            onOrigin = { origin = it },
                            onDest = { dest = it },
                            onSubmit = {
                                val o = origin
                                val d = dest
                                if (o != null && d != null) {
                                    controller.plan(o, d)
                                    screen = Screen.Routes
                                }
                            },
                            onOpenSetup = { screen = Screen.Setup },
                            onOpenCache = { screen = Screen.Cache },
                        )

                        Screen.Routes -> {
                            val cached = cachedView
                            if (cached != null) {
                                RoutesScreen(
                                    state = PlanUiState.Success(cached.result, fromCache = !cachedDeleted),
                                    originLabel = cached.origin.name.ifEmpty { getString(R.string.home_origin) },
                                    destLabel = cached.destination.name.ifEmpty { getString(R.string.home_dest) },
                                    onBack = {
                                        cachedView = null
                                        cachedDeleted = false
                                        screen = Screen.Cache
                                    },
                                    onRetry = {},
                                    onRefresh = {
                                        cachedView = null
                                        cachedDeleted = false
                                        controller.plan(
                                            cached.origin,
                                            cached.destination,
                                            forceRefresh = true,
                                        )
                                    },
                                    canDeleteCache = !cachedDeleted,
                                    onDeleteCache = {
                                        controller.deleteCacheEntry(cached.id)
                                        cachedDeleted = true
                                    },
                                )
                            } else {
                                RoutesScreen(
                                    state = controller.planState,
                                    originLabel = origin?.name?.ifEmpty { null }
                                        ?: getString(R.string.home_origin),
                                    destLabel = dest?.name?.ifEmpty { null }
                                        ?: getString(R.string.home_dest),
                                    onBack = {
                                        controller.resetPlan()
                                        screen = Screen.Home
                                    },
                                    onRetry = {
                                        val o = origin
                                        val d = dest
                                        if (o != null && d != null) {
                                            controller.plan(o, d, forceRefresh = true)
                                        }
                                    },
                                    onRefresh = {
                                        val o = origin
                                        val d = dest
                                        if (o != null && d != null) {
                                            controller.plan(o, d, forceRefresh = true)
                                        }
                                    },
                                    canDeleteCache = controller.currentCacheEntryId != null,
                                    onDeleteCache = { controller.deleteCurrentCache() },
                                )
                            }
                        }

                        Screen.Cache -> CacheScreen(
                            controller = controller,
                            onBack = {
                                cachedView = null
                                screen = Screen.Home
                            },
                            onOpenEntry = {
                                cachedView = it
                                cachedDeleted = false
                                screen = Screen.Routes
                            },
                        )

                        Screen.Setup -> SetupScreen(
                            webKeyConfigured = BuildConfig.AMAP_WEB_KEY.isNotEmpty(),
                            androidKeyConfigured = androidKeyConfigured,
                            privacyApplied = privacyApplied,
                            onDisposePrivacy = {
                                prefs.edit().clear().apply()
                                privacyApplied = false
                            },
                            webKey = BuildConfig.AMAP_WEB_KEY,
                            showMap = privacyApplied && androidKeyConfigured,
                            onBack = { screen = Screen.Home },
                        )
                    }

                    if (!privacyApplied) {
                        PrivacyDialog(
                            onAgree = {
                                prefs.edit().putBoolean("agreed", true).apply()
                                applyAmapPrivacy()
                                privacyApplied = true
                            },
                            onExit = { finish() },
                        )
                    }
                }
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
        // 定位（当前位置作为起点）
        AMapLocationClient.updatePrivacyShow(this, true, true)
        AMapLocationClient.updatePrivacyAgree(this, true)
    }

    private fun amapAndroidKey(context: Context): String = runCatching {
        context.packageManager.getApplicationInfo(
            context.packageName, PackageManager.GET_META_DATA
        ).metaData?.getString("com.amap.api.v2.apikey") ?: ""
    }.getOrDefault("")
}

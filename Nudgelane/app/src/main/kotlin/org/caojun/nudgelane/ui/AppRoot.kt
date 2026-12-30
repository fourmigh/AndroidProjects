package org.caojun.nudgelane.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.caojun.mihomokit.MihomoVpn
import org.caojun.mihomokit.VpnState
import org.caojun.nudgelane.AppViewModel
import org.caojun.nudgelane.ImportOutcome
import org.caojun.nudgelane.R
import org.caojun.nudgelane.ui.apps.AppsScreen
import org.caojun.nudgelane.ui.home.HomeScreen
import org.caojun.nudgelane.ui.importprofile.ImportScreen
import org.caojun.nudgelane.ui.settings.SettingsScreen

private data class TabItem(
    val labelRes: Int,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

@Composable
fun AppRoot(
    debugImportKey: String? = null,
    viewModel: AppViewModel = viewModel(),
) {
    val context = LocalContext.current
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val whitelist by viewModel.whitelist.collectAsStateWithLifecycle()
    val vpnState by viewModel.vpnState.collectAsStateWithLifecycle()
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val appsLoading by viewModel.appsLoading.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it) }
    }

    LaunchedEffect(debugImportKey) {
        if (!debugImportKey.isNullOrBlank()) {
            when (val outcome = viewModel.importKey(debugImportKey)) {
                is ImportOutcome.Saved -> viewModel.emit(context.getString(R.string.import_success))
                is ImportOutcome.Rejected -> viewModel.emit(outcome.error.wire)
            }
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.connect()
        } else {
            viewModel.onVpnPermissionDenied()
        }
    }

    fun prepareAndConnect() {
        val intent = MihomoVpn.createPrepareIntent(context)
        if (intent == null) {
            viewModel.connect()
        } else {
            vpnPermissionLauncher.launch(intent)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) viewModel.onNotificationPermissionDenied()
        prepareAndConnect()
    }

    fun onConnectClick() {
        val needsNotificationPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            prepareAndConnect()
        }
    }

    val tabs = listOf(
        TabItem(R.string.tab_home, Icons.Filled.Home),
        TabItem(R.string.tab_apps, Icons.Filled.Apps),
        TabItem(R.string.tab_settings, Icons.Filled.Settings),
    )

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (!showImport) {
                NavigationBar {
                    tabs.forEachIndexed { index, tab ->
                        NavigationBarItem(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(stringResource(tab.labelRes)) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        val contentModifier = Modifier.padding(innerPadding)
        if (showImport) {
            ImportScreen(
                modifier = contentModifier,
                onBack = { showImport = false },
                onSaved = { outcome ->
                    showImport = false
                    val base = if (outcome.vpnWasStopped) {
                        context.getString(R.string.import_success_disconnected)
                    } else {
                        context.getString(R.string.import_success)
                    }
                    val warnings = outcome.key.warnings.map { warning ->
                        when (warning.wire) {
                            "prefix_ignored" -> context.getString(R.string.import_warning_prefix)
                            else -> context.getString(R.string.import_warning_plugin)
                        }
                    }
                    viewModel.emit((listOf(base) + warnings).joinToString("\n"))
                },
                onImport = { raw -> viewModel.importKey(raw) },
            )
        } else {
            when (selectedTab) {
                0 -> HomeScreen(
                    modifier = contentModifier,
                    profile = profile,
                    whitelistCount = whitelist.size,
                    vpnState = vpnState,
                    onImportClick = { showImport = true },
                    onConnectClick = { onConnectClick() },
                    onDisconnectClick = { viewModel.disconnect() },
                )

                1 -> AppsScreen(
                    modifier = contentModifier,
                    apps = apps,
                    loading = appsLoading,
                    whitelist = whitelist,
                    fixedPackages = viewModel.fixedPackages,
                    onToggle = { pkg, enabled -> viewModel.setWhitelisted(pkg, enabled) },
                )

                else -> SettingsScreen(modifier = contentModifier)
            }
        }
    }
}

package org.caojun.shotocr

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.caojun.expandablecard.ExpandableCard
import org.caojun.floatingbutton.FloatingButtonController
import org.caojun.floatingbutton.FloatingButtonMode
import org.caojun.floatingbutton.FloatingButtonSettingsActivity
import org.caojun.shotocr.capture.CaptureMode
import org.caojun.shotocr.capture.CaptureModeManager
import org.caojun.shotocr.capture.CaptureModeStore
import org.caojun.shotocr.capture.CapturePreference
import org.caojun.shotocr.batch.BatchCaptureCard
import org.caojun.shotocr.shizuku.ShizukuReturn
import org.caojun.widgets.segmented.material3.SegmentedControl
import org.caojun.shizuku.RikkaShizukuGateway
import org.caojun.shizuku.ShizukuLauncher
import org.caojun.shizuku.autoreturn.ShizukuLaunchResult
import org.caojun.shotocr.capture.applyCaptureMode

@Composable
fun CaptureModeCard(
    modifier: Modifier = Modifier,
    onModeChanged: (CaptureMode) -> Unit = {}
) {
    val context = LocalContext.current
    val modeManager = remember { CaptureModeStore.create(context) }
    val gateway = remember { RikkaShizukuGateway(context) }
    val shizukuLabel = stringResource(R.string.capture_mode_shizuku)
    val fallbackLabel = stringResource(R.string.capture_mode_fallback)

    var preference by remember { mutableStateOf(modeManager.preference()) }
    var mode by remember { mutableStateOf(modeManager.resolve()) }
    var shizukuInstalled by remember { mutableStateOf(gateway.isInstalled()) }
    var shizukuRunning by remember { mutableStateOf(gateway.isRunning()) }
    var shizukuGranted by remember { mutableStateOf(gateway.isPermissionGranted()) }
    var floatingMode by remember { mutableStateOf(FloatingButtonController.mode(context)) }
    var floatingPermission by remember {
        mutableStateOf(FloatingButtonController.isPermissionGranted(context))
    }
    var pendingFloatingMode by remember { mutableStateOf<FloatingButtonMode?>(null) }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val granted = FloatingButtonController.isPermissionGranted(context)
        floatingPermission = granted
        val pending = pendingFloatingMode
        pendingFloatingMode = null
        if (granted) {
            val target = pending ?: FloatingButtonController.mode(context)
            floatingMode = target
            FloatingButtonController.setMode(context, target)
        } else {
            floatingMode = FloatingButtonMode.OFF
            FloatingButtonController.setMode(context, FloatingButtonMode.OFF)
        }
        applyCaptureMode(context)
    }

    // 仅为「启动 Shizuku 后自动返回」申请悬浮窗权限，不改变浮动按钮模式。
    val shizukuOverlayLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        floatingPermission = FloatingButtonController.isPermissionGranted(context)
        if (floatingPermission) {
            ShizukuReturn.launchShizuku()
        }
    }

    fun refresh() {
        val resolved = modeManager.resolve()
        mode = resolved
        onModeChanged(resolved)
        shizukuInstalled = gateway.isInstalled()
        shizukuRunning = gateway.isRunning()
        shizukuGranted = gateway.isPermissionGranted()

        floatingPermission = FloatingButtonController.isPermissionGranted(context)
        floatingMode = FloatingButtonController.mode(context)
        val pending = pendingFloatingMode
        if (pending != null && floatingPermission) {
            FloatingButtonController.setMode(context, pending)
            floatingMode = pending
            pendingFloatingMode = null
        }
        if (floatingMode != FloatingButtonMode.OFF && !floatingPermission) {
            FloatingButtonController.setMode(context, FloatingButtonMode.OFF)
            floatingMode = FloatingButtonMode.OFF
        }

        applyCaptureMode(context)
    }

    LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose { }
    }

    fun select(pref: CapturePreference) {
        modeManager.setPreference(pref)
        preference = pref
        refresh()
    }

    fun selectFloatingMode(target: FloatingButtonMode) {
        if (target == FloatingButtonMode.OFF) {
            pendingFloatingMode = null
            floatingMode = FloatingButtonMode.OFF
            FloatingButtonController.setMode(context, FloatingButtonMode.OFF)
            applyCaptureMode(context)
            return
        }
        if (FloatingButtonController.isPermissionGranted(context)) {
            floatingMode = target
            FloatingButtonController.setMode(context, target)
            applyCaptureMode(context)
        } else {
            pendingFloatingMode = target
            overlayPermissionLauncher.launch(FloatingButtonController.permissionIntent(context))
        }
    }

    DisposableEffect(Unit) {
        val removePermission = gateway.addPermissionResultListener { _, granted ->
            modeManager.onPermissionResult(granted)
            refresh()
        }
        val removeDead = gateway.addBinderDeadListener { refresh() }
        val removeReceived = gateway.addBinderReceivedListenerSticky {
            refresh()
        }
        onDispose {
            removePermission()
            removeDead()
            removeReceived()
        }
    }

    val statusText = when (mode) {
        CaptureMode.SHIZUKU ->
            stringResource(R.string.capture_mode_status_shizuku, shizukuLabel)
        CaptureMode.FALLBACK ->
            stringResource(R.string.capture_mode_status_fallback, fallbackLabel)
        CaptureMode.UNAVAILABLE ->
            stringResource(R.string.capture_mode_status_unavailable)
    }
    val statusColor = if (mode == CaptureMode.UNAVAILABLE) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ExpandableCard(
            title = stringResource(R.string.capture_mode_title),
            subtitle = statusText,
            subtitleColor = statusColor,
            initiallyExpanded = true,
            modifier = modifier
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SegmentedControl(
                options = CapturePreference.entries,
                selected = preference,
                onSelected = { select(it) },
                modifier = Modifier.fillMaxWidth(),
                label = { mode ->
                    Text(if (mode == CapturePreference.SHIZUKU) shizukuLabel else fallbackLabel)
                }
            )

            if (mode == CaptureMode.SHIZUKU) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.floating_button_title),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = stringResource(
                            if (floatingPermission) R.string.floating_button_hint
                            else R.string.floating_button_hint_permission
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    SegmentedControl(
                        options = FloatingButtonMode.entries,
                        selected = floatingMode,
                        onSelected = { selectFloatingMode(it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { mode ->
                            Text(stringResource(floatingModeLabelRes(mode)))
                        }
                    )

                    if (floatingPermission) {
                        Text(
                            text = stringResource(R.string.floating_button_modes_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            context.startActivity(
                                Intent(context, FloatingButtonSettingsActivity::class.java)
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            stringResource(
                                org.caojun.floatingbutton.R.string.floating_button_settings_title
                            )
                        )
                    }
                }
            }

            if (preference == CapturePreference.FALLBACK) {
                Text(
                    text = stringResource(R.string.capture_mode_hint_fallback, fallbackLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }

            if (preference == CapturePreference.SHIZUKU && mode == CaptureMode.UNAVAILABLE) {
                val needsInstall = !shizukuInstalled && !shizukuRunning
                val needsStart = shizukuInstalled && !shizukuRunning
                Text(
                    text = stringResource(
                        when {
                            needsInstall -> R.string.capture_mode_hint_install
                            needsStart -> R.string.capture_mode_hint_start
                            !shizukuGranted -> R.string.capture_mode_hint_grant
                            else -> R.string.capture_mode_hint_retry
                        }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
                Button(onClick = {
                    when {
                        needsInstall -> openShizukuDownload(context)
                        needsStart -> when (ShizukuReturn.launchShizuku()) {
                            ShizukuLaunchResult.NEEDS_OVERLAY_PERMISSION ->
                                shizukuOverlayLauncher.launch(
                                    FloatingButtonController.permissionIntent(context)
                                )

                            ShizukuLaunchResult.LAUNCHED,
                            ShizukuLaunchResult.FAILED -> Unit
                        }

                        !shizukuGranted -> gateway.requestPermission(CaptureModeManager.PERMISSION_REQUEST_CODE)
                        else -> refresh()
                    }
                }) {
                    Text(
                        stringResource(
                            when {
                                needsInstall -> R.string.capture_mode_install
                                needsStart -> R.string.capture_mode_start
                                !shizukuGranted -> R.string.capture_mode_grant
                                else -> R.string.capture_mode_retry
                            }
                        )
                    )
                }
            }

            if (preference == CapturePreference.SHIZUKU && !floatingPermission) {
                Text(
                    text = "授予「显示在其他应用上层」后，激活 Shizuku 才能自动返回",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
                OutlinedButton(
                    onClick = {
                        overlayPermissionLauncher.launch(
                            FloatingButtonController.permissionIntent(context)
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("去授权悬浮窗")
                }
            }
            }
        }

        if (mode == CaptureMode.SHIZUKU) {
            BatchCaptureCard(
                shizukuReady = shizukuRunning && shizukuGranted,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun floatingModeLabelRes(mode: FloatingButtonMode): Int = when (mode) {
    FloatingButtonMode.OFF -> R.string.floating_button_off
    FloatingButtonMode.EDGE_HIDE -> R.string.floating_button_edge_hide
    FloatingButtonMode.ALWAYS_SHOW -> R.string.floating_button_always_show
}

private fun openShizukuDownload(context: Context) {
    ShizukuLauncher.openDownloadPage(context)
}

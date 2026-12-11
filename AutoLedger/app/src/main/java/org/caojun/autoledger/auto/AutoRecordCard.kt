package org.caojun.autoledger.auto

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.YearMonth
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.caojun.apppicker.SelectedAppsStore
import org.caojun.autoledger.R
import org.caojun.autoledger.auto.batch.AlipayBatchService
import org.caojun.autoledger.auto.batch.BatchImportStore
import org.caojun.autoledger.a11y.BillAccessibilityService
import org.caojun.shizuku.automation.ShizukuUiAutomation
import org.caojun.widgets.segmented.material3.SegmentedControl

/** 纯 Shizuku 的即时自动记账入口：付款后轮询页面并弹出确认。 */
@Composable
fun AutoRecordCard(
    shizukuReady: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(AutoRecordService.isRunning(context)) }
    var wechatEnabled by remember { mutableStateOf(isBillAccessibilityEnabled(context)) }
    var batchRunning by remember { mutableStateOf(AlipayBatchService.isRunning(context)) }
    var showMonthPicker by remember { mutableStateOf(false) }
    var supportedApps by remember {
        mutableStateOf(
            SelectedAppsStore(context, AutoRecordService.PREFS_NAME)
                .load(AutoRecordService.DEFAULT_TARGETS)
                .toList()
        )
    }
    var selectedPkg by remember {
        mutableStateOf(
            BatchImportStore.load(context)
                ?.takeIf { it in supportedApps && isBatchSupported(it) }
                ?: supportedApps.firstOrNull { isBatchSupported(it) }
                ?: supportedApps.firstOrNull().orEmpty()
        )
    }
    var appMenuExpanded by remember { mutableStateOf(false) }
    val months = remember {
        val now = YearMonth.now()
        (0 until 36).map { now.minusMonths(it.toLong()) }
    }

    LifecycleResumeEffect(Unit) {
        running = AutoRecordService.isRunning(context)
        wechatEnabled = isBillAccessibilityEnabled(context)
        batchRunning = AlipayBatchService.isRunning(context)
        supportedApps = SelectedAppsStore(context, AutoRecordService.PREFS_NAME)
            .load(AutoRecordService.DEFAULT_TARGETS)
            .toList()
        if (selectedPkg !in supportedApps || !isBatchSupported(selectedPkg)) {
            selectedPkg = supportedApps.firstOrNull { isBatchSupported(it) }
                ?: supportedApps.firstOrNull().orEmpty()
        }
        onPauseOrDispose { }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.auto_record_title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = stringResource(
                        if (running) R.string.auto_record_running
                        else R.string.auto_record_stopped
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (running) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outline
                    }
                )
            }
            Text(
                text = stringResource(R.string.auto_record_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
            if (!shizukuReady && !running) {
                Text(
                    text = stringResource(R.string.auto_record_need_shizuku),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            SegmentedControl(
                options = listOf(false, true),
                selected = running,
                onSelected = { enable ->
                    if (enable) {
                        if (shizukuReady) {
                            AutoRecordService.start(context)
                            running = true
                        }
                    } else {
                        AutoRecordService.stop(context)
                        running = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                label = { enable ->
                    Text(
                        stringResource(
                            if (enable) R.string.auto_record_on
                            else R.string.auto_record_off
                        )
                    )
                }
            )
            Text(
                text = stringResource(R.string.bill_accessibility_title),
                style = MaterialTheme.typography.bodyMedium
            )
            SegmentedControl(
                options = listOf(false, true),
                selected = wechatEnabled,
                onSelected = { enable ->
                    if (!shizukuReady) {
                        openAccessibilitySettings(context)
                    } else {
                        scope.launch {
                            val component = "${context.packageName}/" +
                                BillAccessibilityService::class.java.name
                            val ok = runCatching {
                                ShizukuUiAutomation(context).withSession { session ->
                                    session.setAccessibilityServiceEnabled(component, enable)
                                }
                            }.getOrNull() ?: false
                            if (ok) {
                                delay(1000)
                                wechatEnabled = isBillAccessibilityEnabled(context)
                                if (wechatEnabled != enable) {
                                    openAccessibilitySettings(context)
                                }
                            } else {
                                openAccessibilitySettings(context)
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                label = { enable ->
                    Text(
                        stringResource(
                            if (enable) R.string.auto_record_on
                            else R.string.auto_record_off
                        )
                    )
                }
            )
            if (!wechatEnabled) {
                Text(
                    text = stringResource(R.string.bill_accessibility_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (batchRunning) {
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        AlipayBatchService.stop(context)
                        batchRunning = false
                    }
                ) {
                    Text(stringResource(R.string.alipay_batch_stop))
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.batch_import_app),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    Box {
                        OutlinedButton(onClick = { appMenuExpanded = true }) {
                            Text(appLabel(context, selectedPkg))
                        }
                        DropdownMenu(
                            expanded = appMenuExpanded,
                            onDismissRequest = { appMenuExpanded = false }
                        ) {
                            supportedApps.forEach { pkg ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            appLabel(context, pkg) +
                                                if (isBatchSupported(pkg)) "" else "（暂不支持批量）"
                                        )
                                    },
                                    onClick = {
                                        selectedPkg = pkg
                                        BatchImportStore.save(context, pkg)
                                        appMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
                if (supportedApps.isEmpty()) {
                    Text(
                        text = stringResource(R.string.batch_import_no_apps),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (!ensureOverlay(context)) {
                                // 先引导开启悬浮窗，避免批量被系统冻结。
                            } else if (!shizukuReady) {
                                Toast.makeText(
                                    context,
                                    R.string.alipay_batch_need_shizuku,
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else if (!isBatchSupported(selectedPkg)) {
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        R.string.batch_import_unsupported,
                                        appLabel(context, selectedPkg)
                                    ),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                AlipayBatchService.start(context, selectedPkg)
                                batchRunning = true
                                Toast.makeText(
                                    context,
                                    R.string.alipay_batch_hint,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    ) {
                        Text(stringResource(R.string.alipay_batch_import_current))
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (!ensureOverlay(context)) {
                                // 先引导开启悬浮窗，避免批量被系统冻结。
                            } else if (!shizukuReady) {
                                Toast.makeText(
                                    context,
                                    R.string.alipay_batch_need_shizuku,
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else if (!isBatchSupported(selectedPkg)) {
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        R.string.batch_import_unsupported,
                                        appLabel(context, selectedPkg)
                                    ),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                AlipayBatchService.startAll(context, selectedPkg)
                                batchRunning = true
                                Toast.makeText(
                                    context,
                                    R.string.alipay_batch_all_started,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    ) {
                        Text(stringResource(R.string.alipay_batch_all))
                    }
                }
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { showMonthPicker = true }
                ) {
                    Text(stringResource(R.string.alipay_batch_pick_specific))
                }
                Text(
                    text = stringResource(R.string.alipay_batch_entry_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }
    }

    if (showMonthPicker) {
        AlertDialog(
            onDismissRequest = { showMonthPicker = false },
            title = { Text(stringResource(R.string.alipay_batch_pick_month)) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    months.forEach { yearMonth ->
                        TextButton(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                if (!ensureOverlay(context)) {
                                    // 先引导开启悬浮窗，避免批量被系统冻结。
                                } else if (!isBatchSupported(selectedPkg)) {
                                    Toast.makeText(
                                        context,
                                        context.getString(
                                            R.string.batch_import_unsupported,
                                            appLabel(context, selectedPkg)
                                        ),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    AlipayBatchService.start(
                                        context,
                                        selectedPkg,
                                        yearMonth.year,
                                        yearMonth.monthValue
                                    )
                                    batchRunning = true
                                    showMonthPicker = false
                                    Toast.makeText(
                                        context,
                                        R.string.alipay_batch_hint,
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        ) {
                            Text("%04d-%02d".format(yearMonth.year, yearMonth.monthValue))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showMonthPicker = false }) {
                    Text(stringResource(R.string.alipay_batch_cancel))
                }
            }
        )
    }
}

private fun ensureOverlay(context: Context): Boolean {
    if (Settings.canDrawOverlays(context)) return true
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
    Toast.makeText(context, R.string.alipay_batch_need_overlay, Toast.LENGTH_LONG).show()
    return false
}

private fun openAccessibilitySettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

private fun isBillAccessibilityEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ).orEmpty()
    val component = "${context.packageName}/${BillAccessibilityService::class.java.name}"
    return enabled.split(':').any { it.equals(component, ignoreCase = true) }
}

private fun appLabel(context: Context, pkg: String): String = runCatching {
    if (pkg.isEmpty()) return@runCatching ""
    val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getApplicationInfo(
            pkg,
            PackageManager.ApplicationInfoFlags.of(0)
        )
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getApplicationInfo(pkg, 0)
    }
    context.packageManager.getApplicationLabel(info).toString()
}.getOrDefault(pkg)

private fun isBatchSupported(pkg: String): Boolean =
    pkg == AlipayBatchService.ALIPAY_PACKAGE

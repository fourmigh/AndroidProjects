package org.caojun.autoledger

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.caojun.apppicker.AppPickerActivity
import org.caojun.apppicker.SelectedAppsStore
import org.caojun.shizuku.RikkaShizukuGateway
import org.caojun.shizuku.ShizukuLauncher
import org.caojun.shizuku.ShizukuState
import org.caojun.shizuku.autoreturn.ShizukuLaunchResult
import org.caojun.shizuku.waitingoverlay.ShizukuWaitingOverlay
import org.caojun.shotocr.accounting.AccountingManager
import org.caojun.shotocr.accounting.ui.BillListActivity
import org.caojun.shotocr.classification.repository.CategoryRepository
import org.caojun.autoledger.auto.AutoRecordCard
import org.caojun.autoledger.auto.AutoRecordService
import org.caojun.autoledger.auto.PaymentAppHeuristics
import org.caojun.autoledger.auto.batch.AlipayBatchService
import org.caojun.autoledger.launch.ShizukuReturn

private const val SHIZUKU_PERMISSION_REQUEST_CODE = 1001

class MainActivity : ComponentActivity() {

    private val batchResult = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShizukuReturn.init(this)
        enableEdgeToEdge()
        Diagnostics.init(this)
        AccountingManager.init(this)
        CategoryRepository.init(this)
        if (savedInstanceState == null) {
            batchResult.value = intent?.getStringExtra(AlipayBatchService.EXTRA_BATCH_RESULT)
        }
        setContent {
            MaterialTheme {
                MainScreen(
                    batchResult = batchResult.value,
                    onDismissResult = { batchResult.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(AlipayBatchService.EXTRA_BATCH_RESULT)?.let {
            batchResult.value = it
        }
    }

    override fun onResume() {
        super.onResume()
        ShizukuReturn.onAppResumed()
        if (ShizukuReturn.consumePermissionRequest()) {
            val gateway = RikkaShizukuGateway(this)
            if (gateway.isRunning() && !gateway.isPermissionGranted()) {
                gateway.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            }
        }
    }
}

@Composable
fun MainScreen(
    batchResult: String? = null,
    onDismissResult: () -> Unit = {}
) {
    val context = LocalContext.current
    var shizukuState by remember { mutableStateOf(ShizukuLauncher.state(context)) }
    val shizukuReady = shizukuState == ShizukuState.READY

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    // 悬浮窗权限是启动 Shizuku 后自动返回的前置条件：没有就先授权，授权后继续启动。
    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (ShizukuWaitingOverlay.isPermissionGranted(context)) {
            ShizukuReturn.launchShizuku()
        }
    }

    val appPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val selected = result.data
                ?.getStringArrayExtra(AppPickerActivity.EXTRA_SELECTED)
                ?.toSet()
            if (selected != null) {
                SelectedAppsStore(context, AutoRecordService.PREFS_NAME).save(selected)
            }
        }
    }

    LifecycleResumeEffect(Unit) {
        shizukuState = ShizukuLauncher.state(context)
        onPauseOrDispose { }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.app_name),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (shizukuReady) {
                    stringResource(R.string.shizuku_ready)
                } else {
                    stringResource(R.string.shizuku_not_ready)
                },
                color = if (shizukuReady) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                style = MaterialTheme.typography.bodyMedium
            )

            if (!shizukuReady) {
                Button(
                    onClick = {
                        when (shizukuState) {
                            ShizukuState.NOT_INSTALLED ->
                                ShizukuLauncher.openDownloadPage(context)

                            ShizukuState.NOT_RUNNING ->
                                when (ShizukuReturn.launchShizuku()) {
                                    ShizukuLaunchResult.NEEDS_OVERLAY_PERMISSION ->
                                        overlayLauncher.launch(
                                            ShizukuWaitingOverlay.permissionIntent(context)
                                        )

                                    ShizukuLaunchResult.LAUNCHED,
                                    ShizukuLaunchResult.FAILED -> Unit
                                }

                            ShizukuState.PERMISSION_DENIED ->
                                ShizukuLauncher.requestPermission(
                                    context,
                                    SHIZUKU_PERMISSION_REQUEST_CODE
                                )

                            ShizukuState.READY -> Unit
                        }
                    }
                ) {
                    Text(
                        stringResource(
                            when (shizukuState) {
                                ShizukuState.NOT_INSTALLED -> R.string.shizuku_install
                                ShizukuState.NOT_RUNNING -> R.string.shizuku_start
                                ShizukuState.PERMISSION_DENIED -> R.string.shizuku_grant
                                ShizukuState.READY -> R.string.shizuku_grant
                            }
                        )
                    )
                }
            }

            AutoRecordCard(shizukuReady = shizukuReady)

            Spacer(modifier = Modifier.height(4.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        context.startActivity(Intent(context, BillListActivity::class.java))
                    }
                ) {
                    Text(stringResource(R.string.view_records))
                }
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = {
                        context.startActivity(
                            Intent(context, ClassificationManagementActivity::class.java)
                        )
                    }
                ) {
                    Text(stringResource(R.string.category_entry))
                }
            }

            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val selected = SelectedAppsStore(
                        context,
                        AutoRecordService.PREFS_NAME
                    ).load(AutoRecordService.DEFAULT_TARGETS)
                    appPickerLauncher.launch(
                        AppPickerActivity.newIntent(
                            context = context,
                            selected = selected,
                            recommendedPrefixes = PaymentAppHeuristics.RECOMMENDED_PREFIXES,
                            recommendedTitle = context.getString(R.string.supported_apps_recommended),
                            othersTitle = context.getString(R.string.supported_apps_others)
                        )
                    )
                }
            ) {
                Text(stringResource(R.string.supported_apps))
            }
        }
    }

    if (batchResult != null) {
        AlertDialog(
            onDismissRequest = onDismissResult,
            title = { Text(stringResource(R.string.alipay_batch_result_title)) },
            text = { Text(batchResult) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissResult()
                        context.startActivity(Intent(context, BillListActivity::class.java))
                    }
                ) {
                    Text(stringResource(R.string.view_records))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissResult) {
                    Text(stringResource(R.string.alipay_batch_ok))
                }
            }
        )
    }
}

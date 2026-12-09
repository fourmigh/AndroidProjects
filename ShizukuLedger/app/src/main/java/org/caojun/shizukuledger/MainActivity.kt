package org.caojun.shizukuledger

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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import org.caojun.shotocr.accounting.AccountingManager
import org.caojun.shotocr.accounting.ui.BillListActivity
import org.caojun.shotocr.classification.repository.CategoryRepository
import org.caojun.shizukuledger.auto.AutoRecordCard
import org.caojun.shizukuledger.auto.AutoRecordService

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Diagnostics.init(this)
        AccountingManager.init(this)
        CategoryRepository.init(this)
        setContent {
            MaterialTheme {
                MainScreen()
            }
        }
    }
}

@Composable
fun MainScreen() {
    val context = LocalContext.current
    val gateway = remember { RikkaShizukuGateway(context) }
    var shizukuRunning by remember { mutableStateOf(gateway.isRunning()) }
    var shizukuGranted by remember { mutableStateOf(gateway.isPermissionGranted()) }
    var shizukuInstalled by remember { mutableStateOf(gateway.isInstalled()) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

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
        shizukuInstalled = gateway.isInstalled()
        shizukuRunning = gateway.isRunning()
        shizukuGranted = gateway.isPermissionGranted()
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

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.app_title),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (shizukuRunning && shizukuGranted) {
                    stringResource(R.string.shizuku_ready)
                } else {
                    stringResource(R.string.shizuku_not_ready)
                },
                color = if (shizukuRunning && shizukuGranted) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                style = MaterialTheme.typography.bodyMedium
            )

            if (!shizukuGranted) {
                Button(
                    onClick = {
                        if (!shizukuInstalled) {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://shizuku.rikka.app/download/")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } else if (!shizukuRunning) {
                            val intent = context.packageManager
                                .getLaunchIntentForPackage("moe.shizuku.privileged.api")
                            if (intent != null) {
                                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        } else {
                            gateway.requestPermission(1001)
                        }
                    }
                ) {
                    Text(
                        stringResource(
                            when {
                                !shizukuInstalled -> R.string.shizuku_install
                                !shizukuRunning -> R.string.shizuku_start
                                else -> R.string.shizuku_grant
                            }
                        )
                    )
                }
            }

            AutoRecordCard(shizukuReady = shizukuRunning && shizukuGranted)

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
                        AppPickerActivity.newIntent(context, selected)
                    )
                }
            ) {
                Text(stringResource(R.string.supported_apps))
            }
        }
    }
}

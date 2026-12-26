package org.caojun.kuaishoucheckin.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import org.caojun.ai.ocr.api.OcrProviderInfo
import org.caojun.floatingbutton.FloatingButtonController
import org.caojun.kuaishoucheckin.accessibility.KuaishouAccessibilityService
import org.caojun.kuaishoucheckin.automation.AppConfig
import org.caojun.kuaishoucheckin.automation.ResultNotice
import org.caojun.kuaishoucheckin.automation.RunLog
import org.caojun.kuaishoucheckin.automation.RunLogEntry
import org.caojun.kuaishoucheckin.automation.RunLogStore
import org.caojun.kuaishoucheckin.service.CheckInStarter
import org.caojun.kuaishoucheckin.shizuku.ShizukuReturn
import org.caojun.shizuku.RikkaShizukuGateway
import org.caojun.shizuku.ShizukuGateway
import org.caojun.shizuku.autoreturn.ShizukuLaunchResult

private enum class ShizukuUiState {
    NOT_RUNNING,
    NOT_GRANTED,
    READY
}

private fun resolveShizukuState(gateway: ShizukuGateway): ShizukuUiState = when {
    !gateway.isRunning() -> ShizukuUiState.NOT_RUNNING
    !gateway.isPermissionGranted() -> ShizukuUiState.NOT_GRANTED
    else -> ShizukuUiState.READY
}

@Composable
private fun rememberShizukuUiState(gateway: ShizukuGateway): ShizukuUiState {
    var state by remember { mutableStateOf(resolveShizukuState(gateway)) }

    LifecycleResumeEffect(gateway) {
        state = resolveShizukuState(gateway)
        onPauseOrDispose { }
    }

    DisposableEffect(gateway) {
        val permission = gateway.addPermissionResultListener { _, _ ->
            state = resolveShizukuState(gateway)
        }
        val dead = gateway.addBinderDeadListener {
            state = resolveShizukuState(gateway)
        }
        val received = gateway.addBinderReceivedListenerSticky {
            state = resolveShizukuState(gateway)
        }
        onDispose {
            permission()
            dead()
            received()
        }
    }

    LaunchedEffect(gateway) {
        state = resolveShizukuState(gateway)
    }

    return state
}

@Composable
fun MainScreen() {
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("checkin_ui", Context.MODE_PRIVATE)
    }
    val gateway = remember { RikkaShizukuGateway(context) }
    val shizukuState = rememberShizukuUiState(gateway)

    var dryRun by remember { mutableStateOf(prefs.getBoolean("dry_run", true)) }
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var notificationGranted by remember {
        mutableStateOf(hasNotificationPermission(context))
    }
    var targetInstalled by remember {
        mutableStateOf(isPackageInstalled(context, AppConfig.TARGET_PACKAGE))
    }
    var ocrInstalled by remember { mutableStateOf(OcrProviderInfo.isInstalled(context)) }
    var accessibilityConnected by remember {
        mutableStateOf(KuaishouAccessibilityService.isConnected())
    }
    var active by remember { mutableStateOf(CheckInStarter.isActive(context)) }

    LaunchedEffect(Unit) {
        while (true) {
            accessibilityConnected = KuaishouAccessibilityService.isConnected()
            delay(500)
        }
    }
    var log by remember { mutableStateOf(RunLogStore.load(context)) }
    var launchShizukuAfterOverlay by remember { mutableStateOf(false) }
    val notice by ResultNotice.message.collectAsState()

    LaunchedEffect(Unit) {
        ResultNotice.load(context)
    }

    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val granted = Settings.canDrawOverlays(context)
        overlayGranted = granted
        if (launchShizukuAfterOverlay) {
            launchShizukuAfterOverlay = false
            if (granted) {
                // 此时悬浮窗权限已授予，ShizukuReturn 内部会显示等待窗并打开启动页。
                ShizukuReturn.launchShizuku()
            }
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationGranted = granted
    }

    LifecycleResumeEffect(Unit) {
        overlayGranted = Settings.canDrawOverlays(context)
        notificationGranted = hasNotificationPermission(context)
        targetInstalled = isPackageInstalled(context, AppConfig.TARGET_PACKAGE)
        ocrInstalled = OcrProviderInfo.isInstalled(context)
        active = CheckInStarter.isActive(context)
        log = RunLogStore.load(context)
        ResultNotice.load(context)
        onPauseOrDispose { }
    }

    val missing = buildList {
        if (shizukuState != ShizukuUiState.READY) add("Shizuku")
        if (!overlayGranted) add("悬浮窗权限")
        if (!ocrInstalled) add("OnDeviceOcr")
        if (!targetInstalled) add("${AppConfig.TARGET_APP_NAME}（${AppConfig.TARGET_PACKAGE}）")
    }
    val canStart = !active && missing.isEmpty()

    Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, end = 22.dp, top = 14.dp, bottom = 6.dp)
            ) {
                Text(
                    text = "快手打卡助手",
                    fontSize = 27.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "连续打卡白拿好礼 · 自动完成免费打卡任务",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                StatusCard(
                    shizukuState = shizukuState,
                    overlayGranted = overlayGranted,
                    notificationGranted = notificationGranted,
                    ocrInstalled = ocrInstalled,
                    targetInstalled = targetInstalled,
                    accessibilityConnected = accessibilityConnected,
                    onStartShizuku = {
                        when (ShizukuReturn.launchShizuku()) {
                            ShizukuLaunchResult.NEEDS_OVERLAY_PERMISSION -> {
                                launchShizukuAfterOverlay = true
                                overlayLauncher.launch(
                                    FloatingButtonController.permissionIntent(context)
                                )
                            }

                            else -> Unit
                        }
                    },
                    onRequestShizukuPermission = {
                        gateway.requestPermission(ShizukuReturn.PERMISSION_REQUEST_CODE)
                    },
                    onGrantOverlay = {
                        launchShizukuAfterOverlay = false
                        overlayLauncher.launch(
                            FloatingButtonController.permissionIntent(context)
                        )
                    },
                    onGrantNotification = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onOpenOcr = { OcrProviderInfo.openSettings(context) },
                    onOpenAccessibility = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    }
                )

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "运行设置",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("演练模式", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = "只扫描并列出识别结果，不点击任何任务。首次使用建议先开启。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = dryRun,
                                onCheckedChange = { checked ->
                                    if (!active) {
                                        dryRun = checked
                                        prefs.edit().putBoolean("dry_run", checked).apply()
                                    }
                                },
                                enabled = !active
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "仅执行明确免费的看视频、看广告、观看热门内容、每日签到任务；含支付、开通、会员、下载、登录、补签等字样的一律跳过。需完成次数按任务文字标注执行（如 0/10 就做 10 次，失败最多重试 3 次）；单任务最长 45 分钟，总时长上限 120 分钟。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (active) {
                            Spacer(Modifier.height(10.dp))
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "任务运行中：请停留在快手活动页；点屏幕左侧“停”可随时停止。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }

                LastRunCard(log)

                GuideCard()
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Button(
                    onClick = {
                        prefs.edit().putBoolean("dry_run", dryRun).apply()
                        if (CheckInStarter.start(context, dryRun)) {
                            active = true
                            Toast.makeText(
                                context,
                                "已启动，请打开快手极速版并进入“连续打卡白拿好礼”页面",
                                Toast.LENGTH_LONG
                            ).show()
                            (context as? Activity)?.moveTaskToBack(true)
                        } else {
                            Toast.makeText(context, "启动失败，请重试", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = canStart,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        when {
                            active -> "运行中…"
                            dryRun -> "开始演练扫描"
                            else -> "开始自动打卡"
                        },
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                Text(
                    text = when {
                        active -> "运行结束后会自动回到本页面查看结果。"
                        missing.isNotEmpty() -> "还缺少：${missing.joinToString("、")}"
                        else -> "启动后请手动进入活动页；应用会自动等待页面出现再开始。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (missing.isNotEmpty() && !active) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.outline
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 7.dp)
                )
            }
        }
    }

    val currentNotice = notice
    if (currentNotice != null) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("运行结果") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = currentNotice,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { ResultNotice.clear(context) }) {
                    Text("确定")
                }
            }
        )
    }
}

@Composable
private fun StatusCard(
    shizukuState: ShizukuUiState,
    overlayGranted: Boolean,
    notificationGranted: Boolean,
    ocrInstalled: Boolean,
    targetInstalled: Boolean,
    accessibilityConnected: Boolean,
    onStartShizuku: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onGrantOverlay: () -> Unit,
    onGrantNotification: () -> Unit,
    onOpenOcr: () -> Unit,
    onOpenAccessibility: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "运行环境",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))

            when (shizukuState) {
                ShizukuUiState.READY -> StatusRow(
                    title = "Shizuku",
                    description = "已运行并授权，可用于点击、滑动、返回和截图。",
                    ok = true,
                    status = "已就绪"
                )

                ShizukuUiState.NOT_RUNNING -> StatusRow(
                    title = "Shizuku",
                    description = "点击启动，按提示开启无线调试并输入配对码；启动后会自动返回本应用。",
                    ok = false,
                    status = "未启动",
                    action = "启动 Shizuku",
                    onAction = onStartShizuku
                )

                ShizukuUiState.NOT_GRANTED -> StatusRow(
                    title = "Shizuku",
                    description = "Shizuku 已在运行，请授予本应用权限。",
                    ok = false,
                    status = "未授权",
                    action = "授予权限",
                    onAction = onRequestShizukuPermission
                )
            }

            RowDivider()
            StatusRow(
                title = "悬浮窗权限",
                description = "运行期间在屏幕左侧显示“停”字悬浮球，并用于 Shizuku 启动后自动返回。",
                ok = overlayGranted,
                status = if (overlayGranted) "已授权" else "未授权",
                action = if (overlayGranted) null else "授权",
                onAction = onGrantOverlay
            )

            RowDivider()
            StatusRow(
                title = "通知权限",
                description = "显示当前进度和通知栏“停止”按钮；不授权也可用悬浮球停止。",
                ok = notificationGranted,
                status = if (notificationGranted) "已授权" else "未授权（可选）",
                action = if (notificationGranted) null else "授权",
                onAction = onGrantNotification
            )

            RowDivider()
            StatusRow(
                title = "无障碍界面读取（可选）",
                description = if (accessibilityConnected) {
                    "已开启：任务页的标题、进度、按钮优先从无障碍节点读取，更准确；广告与倒计时仍用 OCR 兜底。"
                } else {
                    "未开启：继续使用 OCR。开启后任务页文字和“5/5”这类进度直接读节点，更准更快；不开启不影响使用。"
                },
                ok = accessibilityConnected,
                status = if (accessibilityConnected) "已开启" else "未开启（使用 OCR）",
                action = if (accessibilityConnected) null else "去开启",
                onAction = onOpenAccessibility
            )

            RowDivider()
            StatusRow(
                title = "OnDeviceOcr",
                description = if (ocrInstalled) {
                    "已安装，运行时会自动连接并预热 OCR 模型。"
                } else {
                    "未安装。请先安装并打开一次 OnDeviceOcr，用于识别任务标题和倒计时。"
                },
                ok = ocrInstalled,
                status = if (ocrInstalled) "已安装" else "未安装",
                action = if (ocrInstalled) "打开" else null,
                onAction = onOpenOcr
            )

            RowDivider()
            StatusRow(
                title = "快手极速版",
                description = "目标应用：${AppConfig.TARGET_APP_NAME}（${AppConfig.TARGET_PACKAGE}）",
                ok = targetInstalled,
                status = if (targetInstalled) "已安装" else "未检测到"
            )
        }
    }
}

@Composable
private fun StatusRow(
    title: String,
    description: String,
    ok: Boolean,
    status: String,
    action: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(modifier = Modifier.padding(vertical = 9.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
        if (action != null && onAction != null) {
            OutlinedButton(
                onClick = onAction,
                modifier = Modifier.padding(top = 6.dp)
            ) {
                Text(action)
            }
        }
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    )
}

@Composable
private fun LastRunCard(log: RunLog?) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "最近一次运行",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            if (log == null) {
                Text(
                    text = "还没有运行记录。建议先开启演练模式，进入活动页后扫描一次。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
                return@Column
            }

            val time = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                .format(Date(log.timestamp))
            val seconds = (log.durationMs / 1000.0)
            Text(
                text = log.message,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 6.dp)
            )
            Text(
                text = "${if (log.dryRun) "演练" else "自动执行"} · 用时 ${"%.1f".format(seconds)} 秒 · $time",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
            )

            log.entries.forEach { entry ->
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = entry.status,
                            style = MaterialTheme.typography.bodySmall,
                            color = entry.statusColor(),
                            fontWeight = FontWeight.Medium
                        )
                    }
                    val extra = buildList {
                        if (entry.mode.isNotBlank()) add(entry.mode)
                        if (entry.attempts > 0) add("尝试 ${entry.attempts} 次")
                        if (entry.detail.isNotBlank()) add(entry.detail)
                    }.joinToString(" · ")
                    if (extra.isNotBlank()) {
                        Text(
                            text = extra,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }

            if (log.debugLines.isNotEmpty()) {
                var showDebug by remember(log.timestamp) { mutableStateOf(false) }
                TextButton(
                    onClick = { showDebug = !showDebug },
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Text(
                        if (showDebug) "隐藏本次屏幕文字" else "查看本次屏幕文字（${log.debugLines.size} 行）"
                    )
                }
                if (showDebug) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.surface,
                                RoundedCornerShape(8.dp)
                            )
                            .padding(10.dp)
                    ) {
                        Column {
                            log.debugLines.forEach { line ->
                                Text(
                                    text = line,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RunLogEntry.statusColor(): Color {
    return when {
        status.startsWith("已完成") || status.startsWith("演练：会执行") ->
            MaterialTheme.colorScheme.primary

        status.startsWith("已执行") -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.error
    }
}

@Composable
private fun GuideCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "使用说明",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "1. 启动 Shizuku，授予悬浮窗权限，并确认已安装 OnDeviceOcr；可选在系统无障碍设置里开启“快手打卡助手界面读取”，任务页文字会更准确。\n" +
                    "2. 先开启演练模式，手动进入活动页后点“开始演练扫描”，看最近记录里的任务识别是否正确。\n" +
                    "3. 关闭演练后开始自动打卡：应用会等待活动页出现，再逐个完成免费视频、广告、热门内容和每日签到任务。\n" +
                    "4. 视频倒计时停住会自动上滑下一个视频；广告跳直播间会退出后重试；点悬浮“停”可随时停止。\n" +
                    "5. 付费、开通、会员、下载、登录、验证码等一律不碰；识别不清的任务会跳过并记录原因。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
                lineHeight = 20.sp
            )
        }
    }
}

private fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
    ) == PackageManager.PERMISSION_GRANTED
}

private fun isPackageInstalled(context: Context, packageName: String): Boolean = runCatching {
    @Suppress("DEPRECATION")
    context.packageManager.getPackageInfo(packageName, 0)
}.isSuccess

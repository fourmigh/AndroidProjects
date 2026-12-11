package org.caojun.mixedtransit.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.caojun.mixedtransit.BuildConfig
import org.caojun.mixedtransit.R
import java.net.HttpURLConnection
import java.net.URL

/** 工作区统一签名证书的 SHA1，申请 Android Key 时填这一串 */
const val EXPECTED_SHA1 = "BC:13:42:65:36:A5:B9:15:0D:FB:5F:E4:D8:31:4D:75:B9:A7:72:6C"

@Composable
fun SetupScreen(
    webKeyConfigured: Boolean,
    androidKeyConfigured: Boolean,
    privacyApplied: Boolean,
    onAgreePrivacy: () -> Unit,
    onDisposePrivacy: () -> Unit,
    webKey: String,
    showMap: Boolean,
) {
    val context = LocalContext.current
    var result by remember { mutableStateOf(context.getString(R.string.setup_result_idle)) }
    var running by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(!privacyApplied) }
    val scope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* 权限结果在地图/导航阶段再处理 */ }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = context.getString(R.string.setup_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = context.getString(R.string.setup_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
        )

        StatusRow(
            label = context.getString(R.string.setup_web_key),
            ok = webKeyConfigured,
            detail = if (webKeyConfigured) BuildConfig.AMAP_WEB_KEY.take(8) + "…" else null,
        )
        StatusRow(
            label = context.getString(R.string.setup_android_key),
            ok = androidKeyConfigured,
            detail = if (androidKeyConfigured) "已注入 manifest meta-data" else null,
        )
        StatusRow(
            label = context.getString(R.string.setup_package),
            ok = true,
            detail = context.packageName,
        )
        StatusRow(
            label = context.getString(R.string.setup_sha1),
            ok = true,
            detail = EXPECTED_SHA1,
        )

        Button(
            onClick = {
                if (running) return@Button
                running = true
                result = context.getString(R.string.setup_result_running)
                scope.launch {
                    result = withContext(Dispatchers.IO) { checkWebKey(webKey) }
                    running = false
                }
            },
            enabled = webKeyConfigured && !running,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(context.getString(R.string.setup_action_check))
        }

        OutlinedButton(
            onClick = {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ) + if (Build.VERSION.SDK_INT >= 33) {
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS)
                    } else emptyArray()
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("申请定位与通知权限")
        }

        Text(
            text = result,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )

        if (!androidKeyConfigured) {
            Text(
                text = context.getString(R.string.setup_map_missing_key),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        if (showMap) {
            MapSection()
        }

        if (privacyApplied) {
            OutlinedButton(onClick = onDisposePrivacy, modifier = Modifier.fillMaxWidth()) {
                Text("重置隐私同意状态（用于重新走一遍弹窗）")
            }
        }
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { /* 必须表态，不允许点外部关闭 */ },
            title = { Text(context.getString(R.string.privacy_title)) },
            text = { Text(context.getString(R.string.privacy_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showPrivacyDialog = false
                    onAgreePrivacy()
                }) { Text(context.getString(R.string.privacy_agree)) }
            },
            dismissButton = {
                TextButton(onClick = { (context as? android.app.Activity)?.finish() }) {
                    Text(context.getString(R.string.privacy_exit))
                }
            },
        )
    }
}

@Composable
private fun StatusRow(label: String, ok: Boolean, detail: String?) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(10.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .background(
                        color = if (ok) Color(0xFF2DA44E) else Color(0xFFCF222E),
                        shape = CircleShape,
                    ),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                if (detail != null) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (ok) "OK" else "MISSING",
                style = MaterialTheme.typography.labelSmall,
                color = if (ok) Color(0xFF2DA44E) else Color(0xFFCF222E),
            )
        }
    }
}

/**
 * 用 Web 服务 Key 请求一次逆地理编码，验证 Key 有效且服务已开通。
 * 上海人民广场坐标，返回结果直接展示原始 info 字段，便于排查错误码。
 */
private fun checkWebKey(key: String): String {
    if (key.isEmpty()) return "Web Key 为空"
    val url = "https://restapi.amap.com/v3/geocode/regeo" +
        "?location=121.4737,31.2304&key=$key&extensions=base"
    return try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 8_000
        conn.requestMethod = "GET"
        val code = conn.responseCode
        val body = conn.inputStream.bufferedReader().readText()
        conn.disconnect()
        // 只取 status / info / formatted_address，避免把整包 JSON 打到屏幕上
        val status = Regex("\"status\"\\s*:\\s*\"([^\"]*)\"").find(body)?.groupValues?.get(1)
        val info = Regex("\"info\"\\s*:\\s*\"([^\"]*)\"").find(body)?.groupValues?.get(1)
        val addr = Regex("\"formatted_address\"\\s*:\\s*\"([^\"]*)\"").find(body)?.groupValues?.get(1)
        when (status) {
            "1" -> "HTTP $code · status=1 · $addr"
            else -> "HTTP $code · status=$status · info=$info"
        }
    } catch (e: Exception) {
        "HTTP 异常 · ${e.javaClass.simpleName}: ${e.message}"
    }
}

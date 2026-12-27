package org.caojun.webfilm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.caojun.webfilm.sync.HistorySyncManager

/** 「我的 → 设置 → 观看历史同步」卡片：查找 Mac、数字比对配对、立即同步、已配对设备。 */
@Composable
fun HistorySyncCard(sync: HistorySyncManager) {
    var manualInput by remember { mutableStateOf("") }
    val pairingSas = sync.pairingSas

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("观看历史同步", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "同一 Wi-Fi 下与 Mac 版 WebFilm 同步：两端历史合并成同一份清单。首次配对请在两端比对同一组 6 位数字。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = sync.autoSync,
                    onCheckedChange = { sync.updateAutoSync(it) },
                )
            }
            Text(
                "自动同步（仅 Wi-Fi）：打开 App、切换前后台和播放中每 60 秒检查一次",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (sync.pairedDevices.isNotEmpty()) {
                sync.pairedDevices.forEach { device ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("已配对：${device.deviceName}", style = MaterialTheme.typography.bodyMedium)
                        }
                        TextButton(onClick = { sync.unpair(device) }) { Text("移除") }
                    }
                }
                Button(
                    onClick = { sync.syncNow() },
                    enabled = !sync.syncing,
                ) {
                    Text(if (sync.syncing) "正在同步…" else "立即同步")
                }
            }

            if (sync.lastSyncText.isNotBlank()) {
                Text(
                    sync.lastSyncText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (sync.statusText.isNotBlank()) {
                Text(
                    sync.statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { if (sync.discovering) sync.stopDiscovery() else sync.startDiscovery() },
                ) {
                    Text(if (sync.discovering) "停止查找" else "查找附近的 Mac")
                }
                Text(
                    "同一 Wi-Fi 下会自动发现",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (sync.discovering && sync.discovered.isEmpty()) {
                Text(
                    "正在查找同一 Wi-Fi 下的 Mac…请确认 Mac 上的同步服务已开启",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            sync.discovered.forEach { peer ->
                val paired = sync.pairedDevices.any { device ->
                    peer.deviceId.isNotBlank() && device.deviceId == peer.deviceId
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(peer.deviceName, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${peer.host}:${peer.port}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { sync.pair(peer) },
                        enabled = !paired,
                    ) {
                        Text(if (paired) "已配对" else "配对")
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = manualInput,
                    onValueChange = { manualInput = it },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    label = { Text("自动发现不到时手填地址") },
                    placeholder = { Text("192.168.1.23:51888") },
                )
                OutlinedButton(onClick = { sync.pairManual(manualInput) }) {
                    Text("配对")
                }
            }
        }
    }

    if (pairingSas != null) {
        AlertDialog(
            onDismissRequest = { sync.cancelPairing() },
            title = { Text("和 Mac 上的数字比对") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("确认 ${sync.pairingPeerName.orEmpty()} 屏幕上显示的也是这组数字：")
                    Text(
                        text = formatSas(pairingSas),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 4.sp,
                    )
                    Text(
                        "数字一致才点「允许」；不一致说明连接可能被他人截获，请点「取消」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { sync.approvePairing() }) {
                    Text("数字一致，允许")
                }
            },
            dismissButton = {
                TextButton(onClick = { sync.cancelPairing() }) {
                    Text("取消")
                }
            },
        )
    }
}

private fun formatSas(sas: String): String =
    if (sas.length == 6) "${sas.substring(0, 3)} ${sas.substring(3)}" else sas

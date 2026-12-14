package org.caojun.quicksettings.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.caojun.quicksettings.UiState
import org.caojun.widgets.theme.LocalWidgetColors

@Composable
fun WirelessDebugCard(
    state: UiState,
    onToggle: (Boolean) -> Unit,
    onOpenSystemPage: () -> Unit,
) {
    val colors = LocalWidgetColors.current
    val context = LocalContext.current
    val enabled = state.enabled

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.container),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "无线调试",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = when {
                            state.busy -> "处理中…"
                            enabled -> "已开启"
                            else -> "已关闭"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (enabled) colors.accent else colors.onContainer,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggle,
                    enabled = !state.busy,
                )
            }

            if (!state.developmentSettingsEnabled) {
                Text(
                    text = "开发者选项总开关是关闭的，无线调试不会生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (enabled) {
                val connectCommand = state.connectCommand
                if (connectCommand != null) {
                    Text(
                        text = connectCommand,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = colors.onContainer,
                    )
                    TextButton(onClick = { copy(context, "adb connect", connectCommand) }) {
                        Text("复制 adb connect")
                    }
                } else {
                    Text(
                        text = "正在发现端口…",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onContainer,
                    )
                }

                val pairCommand = state.pairCommand
                if (pairCommand != null) {
                    Text(
                        text = "首次配对：",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onContainer,
                    )
                    Text(
                        text = pairCommand,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = colors.onContainer,
                    )
                    TextButton(onClick = { copy(context, "adb pair", pairCommand) }) {
                        Text("复制 adb pair")
                    }
                } else {
                    Text(
                        text = "首次连接需要配对：打开系统页，选“使用配对码配对设备”。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onContainer,
                    )
                }
            } else {
                Text(
                    text = "打开后这里会显示 adb connect 命令。",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onContainer,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onOpenSystemPage) {
                    Text("打开系统无线调试页")
                }
                val disconnectCommand = state.disconnectCommand
                if (enabled && disconnectCommand != null) {
                    TextButton(onClick = { copy(context, "adb disconnect", disconnectCommand) }) {
                        Text("复制断开命令")
                    }
                }
            }
        }
    }
}

private fun copy(context: Context, label: String, text: String) {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    manager.setPrimaryClip(ClipData.newPlainText(label, text))
}

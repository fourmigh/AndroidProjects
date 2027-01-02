package org.caojun.webfilm.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import kotlinx.coroutines.launch
import org.caojun.webfilm.R
import org.caojun.webfilm.sync.HistorySyncManager
import org.caojun.webfilm.touchpad.TouchpadActivity

/** 「我的 → 设置 → 无线触摸板」卡片：复用已配对 Mac 与地址，打开手机触摸板页面。 */
@Composable
fun TouchpadCard(sync: HistorySyncManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busyDeviceId by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.touchpad_entry_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.touchpad_entry_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (sync.pairedDevices.isEmpty()) {
                Text(
                    stringResource(R.string.touchpad_entry_no_paired),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                sync.pairedDevices.forEach { device ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = device.deviceName,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(
                            enabled = busyDeviceId == null,
                            onClick = {
                                if (!sync.onLocalNetwork()) {
                                    status = context.getString(R.string.touchpad_entry_wifi_required)
                                    return@Button
                                }
                                busyDeviceId = device.deviceId
                                status = context.getString(
                                    R.string.touchpad_entry_connecting,
                                    device.deviceName,
                                )
                                scope.launch {
                                    val address = sync.resolveAddressForTouchpad(device)
                                    busyDeviceId = null
                                    if (address == null) {
                                        status = context.getString(
                                            R.string.touchpad_entry_not_found,
                                            device.deviceName,
                                        )
                                    } else {
                                        status = null
                                        context.startActivity(
                                            Intent(context, TouchpadActivity::class.java).apply {
                                                putExtra(
                                                    TouchpadActivity.EXTRA_DEVICE_ID,
                                                    device.deviceId,
                                                )
                                                putExtra(
                                                    TouchpadActivity.EXTRA_DEVICE_NAME,
                                                    device.deviceName,
                                                )
                                                putExtra(TouchpadActivity.EXTRA_HOST, address.first)
                                                putExtra(TouchpadActivity.EXTRA_PORT, address.second)
                                            },
                                        )
                                    }
                                }
                            },
                        ) {
                            Text(stringResource(R.string.touchpad_entry_open))
                        }
                    }
                }
            }

            status?.let { text ->
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

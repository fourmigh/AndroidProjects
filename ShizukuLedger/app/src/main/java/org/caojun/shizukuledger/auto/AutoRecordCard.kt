package org.caojun.shizukuledger.auto

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.caojun.shizukuledger.R

/** 纯 Shizuku 的即时自动记账入口：付款后轮询页面并弹出确认。 */
@Composable
fun AutoRecordCard(
    shizukuReady: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var running by remember { mutableStateOf(AutoRecordService.isRunning(context)) }

    LifecycleResumeEffect(Unit) {
        running = AutoRecordService.isRunning(context)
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
            Text(
                text = stringResource(R.string.auto_record_title),
                style = MaterialTheme.typography.titleSmall
            )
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
            Button(
                onClick = {
                    if (running) {
                        AutoRecordService.stop(context)
                        running = false
                    } else {
                        AutoRecordService.start(context)
                        running = true
                    }
                },
                enabled = shizukuReady || running
            ) {
                Text(
                    stringResource(
                        if (running) R.string.auto_record_stop
                        else R.string.auto_record_start
                    )
                )
            }
        }
    }
}

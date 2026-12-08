package org.caojun.player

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.caojun.widgets.segmented.SegmentedOption
import org.caojun.widgets.segmented.SegmentedSelector

/** 设置页里的「默认播放器」卡片。 */
@Composable
fun DefaultPlayerSetting(
    modifier: Modifier = Modifier,
    onOpenMedia3Settings: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val preferences = remember { PlayerPreferences(context) }
    var selected by remember { mutableStateOf(preferences.defaultPlayer) }

    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.player_default_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.player_default_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SegmentedSelector(
                options = listOf(
                    SegmentedOption(
                        PlayerType.WEB,
                        stringResource(R.string.player_web_short),
                    ),
                    SegmentedOption(
                        PlayerType.MEDIA3,
                        stringResource(R.string.player_media3_short),
                    ),
                    SegmentedOption(
                        PlayerType.EXTERNAL,
                        stringResource(R.string.player_external_short),
                    ),
                ),
                selected = selected,
                onSelected = {
                    selected = it
                    preferences.defaultPlayer = it
                },
                onLongSelected = { option ->
                    if (option == PlayerType.MEDIA3) {
                        onOpenMedia3Settings?.invoke()
                    }
                },
            )
            if (selected == PlayerType.MEDIA3 && onOpenMedia3Settings != null) {
                Text(
                    "长按 Media3 可打开控制栏设置",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected != PlayerType.WEB) {
                AutoDownloadSetting(preferences)
                MobileDownloadSetting(preferences, context)
            }
        }
    }
}

@Composable
private fun AutoDownloadSetting(preferences: PlayerPreferences) {
    var autoDownload by remember {
        mutableStateOf(preferences.autoDownloadOnWifi)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.player_auto_download_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                stringResource(R.string.player_auto_download_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = autoDownload,
            onCheckedChange = {
                autoDownload = it
                preferences.autoDownloadOnWifi = it
            },
        )
    }
}

@Composable
private fun MobileDownloadSetting(
    preferences: PlayerPreferences,
    context: android.content.Context,
) {
    var allowMobile by remember {
        mutableStateOf(preferences.downloadOnMobileData)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.player_mobile_download_title),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                stringResource(R.string.player_mobile_download_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = allowMobile,
            onCheckedChange = {
                allowMobile = it
                preferences.downloadOnMobileData = it
                PlayerDownloads.applyRequirements(context)
            },
        )
    }
}

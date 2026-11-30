package org.caojun.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** 可选强调色。第一个是默认橙色。 */
private val PRESET_COLORS = listOf(
    0xFFFF7A45.toInt(),
    0xFFFF5C8A.toInt(),
    0xFFE53935.toInt(),
    0xFFAB47BC.toInt(),
    0xFF5C6BC0.toInt(),
    0xFF29B6F6.toInt(),
    0xFF26A69A.toInt(),
    0xFF9CCC65.toInt(),
    0xFFFFB300.toInt(),
)

/** 设置页里的「播放器强调色」卡片。 */
@Composable
fun PlayerAccentSetting(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val preferences = remember { PlayerPreferences(context) }
    var selected by remember { mutableStateOf(preferences.accentColor) }
    var showCustom by remember { mutableStateOf(false) }
    var hexInput by remember { mutableStateOf("") }

    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.player_accent_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.player_accent_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PRESET_COLORS.forEach { color ->
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(color))
                            .border(
                                width = if (color == selected) 2.dp else 1.dp,
                                color = if (color == selected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                                shape = CircleShape,
                            )
                            .clickable {
                                selected = color
                                preferences.accentColor = color
                            },
                    )
                }
            }
            TextButton(onClick = { showCustom = !showCustom }) {
                Text(stringResource(R.string.player_accent_custom))
            }
            if (showCustom) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = hexInput,
                        onValueChange = { hexInput = it },
                        singleLine = true,
                        label = { Text("#RRGGBB") },
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            parseColor(hexInput)?.let { color ->
                                selected = color
                                preferences.accentColor = color
                                hexInput = ""
                                showCustom = false
                            }
                        },
                    ) {
                        Text(stringResource(R.string.player_accent_apply))
                    }
                }
            }
        }
    }
}

private fun parseColor(text: String): Int? {
    val raw = text.trim().removePrefix("#")
    if (raw.length != 6) return null
    val value = raw.toLongOrNull(16) ?: return null
    return (0xFF000000L or value).toInt()
}

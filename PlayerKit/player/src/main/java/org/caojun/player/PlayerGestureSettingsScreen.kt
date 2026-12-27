package org.caojun.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.caojun.widgets.segmented.widgettheme.SegmentedControl

/** 播放器手势设置。 */
@Composable
fun PlayerGestureSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val preferences = remember { PlayerPreferences(context) }

    var brightness by remember { mutableStateOf(preferences.gestureBrightness) }
    var volume by remember { mutableStateOf(preferences.gestureVolume) }
    var seek by remember { mutableStateOf(preferences.gestureSeek) }
    var longPress by remember { mutableStateOf(preferences.gestureLongPressSpeed) }
    var hint by remember { mutableStateOf(preferences.gestureHint) }
    var seekRange by remember { mutableStateOf(preferences.seekRangeSeconds) }
    var longPressSpeed by remember { mutableStateOf(preferences.longPressSpeed) }

    BackHandler(onBack = onBack)

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) {
                Text("返回")
            }
            Text(
                text = "手势与播放",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
        }
        val gridItems: LazyGridScope.(Boolean) -> Unit = { wide ->
            item(span = { GridItemSpan(if (wide) maxLineSpan else 1) }) { SectionTitle("播放手势") }
            item {
                SettingSwitch(
                    title = "左侧亮度",
                    desc = "在画面左半边上下滑调亮度",
                    checked = brightness,
                ) {
                    brightness = it
                    preferences.gestureBrightness = it
                }
            }
            item {
                SettingSwitch(
                    title = "右侧音量",
                    desc = "在画面右半边上下滑调系统媒体音量",
                    checked = volume,
                ) {
                    volume = it
                    preferences.gestureVolume = it
                }
            }
            item {
                SettingSwitch(
                    title = "左右滑快进",
                    desc = "横向滑动快进/快退，松手后跳转",
                    checked = seek,
                ) {
                    seek = it
                    preferences.gestureSeek = it
                }
            }
            item {
                SettingSwitch(
                    title = "长按倍速",
                    desc = "按住画面临时加速，松手恢复原速",
                    checked = longPress,
                ) {
                    longPress = it
                    preferences.gestureLongPressSpeed = it
                }
            }
            item {
                SettingSwitch(
                    title = "手势提示",
                    desc = "手势进行时在屏幕中央显示提示",
                    checked = hint,
                ) {
                    hint = it
                    preferences.gestureHint = it
                }
            }

            item(span = { GridItemSpan(if (wide) maxLineSpan else 1) }) { SectionTitle("滑动范围") }
            item {
                Text(
                    "左右滑满一屏对应的时间",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                SegmentedControl(
                    options = listOf(60, 120, 180),
                    selected = seekRange,
                    onSelected = {
                        seekRange = it
                        preferences.seekRangeSeconds = it
                    },
                    label = { Text("$it 秒") },
                )
            }

            item(span = { GridItemSpan(if (wide) maxLineSpan else 1) }) { SectionTitle("长按倍速值") }
            item {
                SegmentedControl(
                    options = listOf(2f, 3f),
                    selected = longPressSpeed,
                    onSelected = {
                        longPressSpeed = it
                        preferences.longPressSpeed = it
                    },
                    label = { Text(if (it == 2f) "2x" else "3x") },
                )
            }
        }
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 600.dp
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (wide) 2 else 1),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                gridItems(wide)
            }
        }
    }
}

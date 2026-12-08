package org.caojun.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import org.caojun.widgets.segmented.SegmentedOption
import org.caojun.widgets.segmented.SegmentedSelector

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
                .padding(horizontal = 8.dp, vertical = 8.dp),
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

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { SectionTitle("播放手势") }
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

            item { SectionTitle("滑动范围") }
            item {
                Text(
                    "左右滑满一屏对应的时间",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                SegmentedSelector(
                    options = listOf(
                        SegmentedOption(60, "60 秒"),
                        SegmentedOption(120, "120 秒"),
                        SegmentedOption(180, "180 秒"),
                    ),
                    selected = seekRange,
                    onSelected = {
                        seekRange = it
                        preferences.seekRangeSeconds = it
                    },
                )
            }

            item { SectionTitle("长按倍速值") }
            item {
                SegmentedSelector(
                    options = listOf(
                        SegmentedOption(2f, "2x"),
                        SegmentedOption(3f, "3x"),
                    ),
                    selected = longPressSpeed,
                    onSelected = {
                        longPressSpeed = it
                        preferences.longPressSpeed = it
                    },
                )
            }
        }
    }
}

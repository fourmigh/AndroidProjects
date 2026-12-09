package org.caojun.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Media3 控制栏按钮的显示设置。 */
@Composable
fun Media3SettingsScreen(
    onBack: () -> Unit,
    onlinePreviewUrls: List<String> = emptyList(),
    referer: String = "",
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val preferences = remember { PlayerPreferences(context) }

    var showGestureSettings by remember { mutableStateOf(false) }
    var showPlayPause by remember { mutableStateOf(preferences.showPlayPause) }
    var showRewind by remember { mutableStateOf(preferences.showRewind) }
    var showFastForward by remember { mutableStateOf(preferences.showFastForward) }
    var showPrevious by remember { mutableStateOf(preferences.showPrevious) }
    var showNext by remember { mutableStateOf(preferences.showNext) }
    var showTime by remember { mutableStateOf(preferences.showTime) }
    var showProgress by remember { mutableStateOf(preferences.showProgress) }
    var showSubtitle by remember { mutableStateOf(preferences.showSubtitle) }
    var showRepeat by remember { mutableStateOf(preferences.showRepeat) }
    var showShuffle by remember { mutableStateOf(preferences.showShuffle) }
    var showSettings by remember { mutableStateOf(preferences.showSettings) }
    var showFullscreen by remember { mutableStateOf(preferences.showFullscreen) }
    var showMinimalFullscreen by remember {
        mutableStateOf(preferences.showMinimalFullscreen)
    }
    var showVr by remember { mutableStateOf(preferences.showVr) }
    var showBuffering by remember { mutableStateOf(preferences.showBuffering) }

    if (showGestureSettings) {
        PlayerGestureSettingsScreen(onBack = { showGestureSettings = false })
        return
    }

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
                text = "Media3 设置",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
        }

        Media3SettingsPreview(
            preferences = preferences,
            onlinePreviewUrls = onlinePreviewUrls,
            referer = referer,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .aspectRatio(16f / 9f),
        )

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { SectionTitle("中央控制") }
            item {
                SettingSwitch(
                    title = "播放/暂停",
                    desc = "控制栏中央的播放/暂停按钮",
                    checked = showPlayPause,
                ) {
                    showPlayPause = it
                    preferences.showPlayPause = it
                }
            }
            item {
                SettingSwitch(
                    title = "快退",
                    desc = "快退 5 秒按钮",
                    checked = showRewind,
                ) {
                    showRewind = it
                    preferences.showRewind = it
                }
            }
            item {
                SettingSwitch(
                    title = "快进",
                    desc = "快进 15 秒按钮",
                    checked = showFastForward,
                ) {
                    showFastForward = it
                    preferences.showFastForward = it
                }
            }
            item {
                SettingSwitch(
                    title = "上一集",
                    desc = "播放列表的上一集按钮",
                    checked = showPrevious,
                ) {
                    showPrevious = it
                    preferences.showPrevious = it
                }
            }
            item {
                SettingSwitch(
                    title = "下一集",
                    desc = "播放列表的下一集按钮",
                    checked = showNext,
                ) {
                    showNext = it
                    preferences.showNext = it
                }
            }

            item { SectionTitle("底部信息") }
            item {
                SettingSwitch(
                    title = "时间文字",
                    desc = "当前位置和总时长",
                    checked = showTime,
                ) {
                    showTime = it
                    preferences.showTime = it
                }
            }
            item {
                SettingSwitch(
                    title = "进度条",
                    desc = "关闭后无法拖动进度，也不能拖动 seek",
                    checked = showProgress,
                ) {
                    showProgress = it
                    preferences.showProgress = it
                }
            }

            item { SectionTitle("更多按钮") }
            item {
                SettingSwitch(
                    title = "字幕",
                    desc = "字幕轨道选择按钮",
                    checked = showSubtitle,
                ) {
                    showSubtitle = it
                    preferences.showSubtitle = it
                }
            }
            item {
                SettingSwitch(
                    title = "循环",
                    desc = "单集循环、列表循环按钮",
                    checked = showRepeat,
                ) {
                    showRepeat = it
                    preferences.showRepeat = it
                }
            }
            item {
                SettingSwitch(
                    title = "随机播放",
                    desc = "随机播放按钮",
                    checked = showShuffle,
                ) {
                    showShuffle = it
                    preferences.showShuffle = it
                }
            }
            item {
                SettingSwitch(
                    title = "设置菜单",
                    desc = "倍速和音轨选择",
                    checked = showSettings,
                ) {
                    showSettings = it
                    preferences.showSettings = it
                }
            }
            item {
                SettingSwitch(
                    title = "全屏",
                    desc = "全屏切换按钮",
                    checked = showFullscreen,
                ) {
                    showFullscreen = it
                    preferences.showFullscreen = it
                }
            }
            item {
                SettingSwitch(
                    title = "最小全屏",
                    desc = "小窗口模式的全屏按钮",
                    checked = showMinimalFullscreen,
                ) {
                    showMinimalFullscreen = it
                    preferences.showMinimalFullscreen = it
                }
            }
            item {
                SettingSwitch(
                    title = "VR",
                    desc = "VR 模式按钮",
                    checked = showVr,
                ) {
                    showVr = it
                    preferences.showVr = it
                }
            }
            item {
                SettingSwitch(
                    title = "缓冲圈",
                    desc = "加载和缓冲时显示转圈",
                    checked = showBuffering,
                ) {
                    showBuffering = it
                    preferences.showBuffering = it
                }
            }

            item { SectionTitle("手势") }
            item {
                SettingEntry(
                    title = "手势与播放",
                    desc = "亮度、音量、滑动快进、长按倍速",
                    onClick = { showGestureSettings = true },
                )
            }
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

@Composable
internal fun SettingEntry(
    title: String,
    desc: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "›",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun SettingSwitch(
    title: String,
    desc: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

package org.caojun.webfilm.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.caojun.webfilm.R
import org.caojun.webfilm.data.SettingsStore
import org.caojun.webfilm.web.BrowserController
import org.caojun.player.DefaultPlayerSetting
import org.caojun.player.Media3SettingsScreen
import org.caojun.player.PlayerAccentSetting
import org.caojun.player.PlayerDownloadSetting
import org.caojun.player.PlayerDownloads
import org.caojun.player.PlayerVideoCache
import org.caojun.player.history.HistoryEntry
import org.caojun.player.history.HistoryPanel
import org.caojun.traffic.TrafficPanel
import org.caojun.widgets.segmented.widgettheme.SegmentedControl
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun MineScreen(
    controller: BrowserController,
    maxNavTabs: Int,
    onOpenHistory: (HistoryEntry) -> Unit,
    onLongPressHistory: (HistoryEntry) -> Unit,
    onOpenEpisode: (HistoryEntry, String) -> Unit,
    onOpenPath: (String) -> Unit,
    onOpenWeb: () -> Unit,
    topPadding: Dp = 0.dp,
) {
    var section by remember { mutableStateOf(0) }
    var showMedia3Settings by remember { mutableStateOf(false) }

    if (showMedia3Settings) {
        val previewOnlineUrls = controller.history.flatMap { entry ->
            buildList {
                if (entry.videoUrl.isNotBlank()) {
                    add(entry.videoUrl)
                }
                entry.episodes.values.forEach { episode ->
                    if (episode.videoUrl.isNotBlank()) {
                        add(episode.videoUrl)
                    }
                }
            }
        }.distinct()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topPadding),
        ) {
            Media3SettingsScreen(
                onBack = { showMedia3Settings = false },
                onlinePreviewUrls = previewOnlineUrls,
                referer = controller.settings.baseUrl,
            )
        }
        return
    }

    val content: @Composable () -> Unit = {
        when (section) {
            0 -> HistoryPanel(
                entries = controller.history,
                onOpen = onOpenHistory,
                onLongPress = onLongPressHistory,
                onDownload = { entry ->
                    if (entry.videoUrl.isNotBlank()) {
                        val context = controller.webView.context
                        PlayerDownloads.setReferer(context, controller.settings.baseUrl)
                        PlayerDownloads.enqueue(
                            context,
                            url = entry.videoUrl,
                            title = entry.title,
                            episode = entry.episodeName,
                        )
                        controller.toast("已加入下载")
                    }
                },
                onOpenEpisode = onOpenEpisode,
                onDownloadEpisode = { entry, episode ->
                    if (episode.videoUrl.isNotBlank()) {
                        val context = controller.webView.context
                        PlayerDownloads.setReferer(context, controller.settings.baseUrl)
                        PlayerDownloads.enqueue(
                            context,
                            url = episode.videoUrl,
                            title = entry.title,
                            episode = episode.episodeName,
                        )
                        controller.toast("已加入下载")
                    } else {
                        controller.toast("这一集还没有视频地址，先播放一次")
                    }
                },
                onPauseDownload = { _, episode ->
                    if (episode.videoUrl.isNotBlank()) {
                        val context = controller.webView.context
                        PlayerDownloads.pause(
                            context,
                            PlayerDownloads.idFor(episode.videoUrl),
                        )
                    }
                },
                onResumeDownload = { _, episode ->
                    if (episode.videoUrl.isNotBlank()) {
                        val context = controller.webView.context
                        PlayerDownloads.resume(
                            context,
                            PlayerDownloads.idFor(episode.videoUrl),
                        )
                    }
                },
                onRemoveDownload = { _, episode ->
                    if (episode.videoUrl.isNotBlank()) {
                        val context = controller.webView.context
                        PlayerDownloads.remove(
                            context,
                            PlayerDownloads.idFor(episode.videoUrl),
                        )
                    }
                },
                onRemove = { entry, removeDownload ->
                    controller.removeHistory(entry.key)
                    if (removeDownload) {
                        val context = controller.webView.context
                        (entry.episodes.values.map { it.videoUrl } + entry.videoUrl)
                            .filter { it.isNotBlank() }
                            .map { PlayerDownloads.idFor(it) }
                            .distinct()
                            .forEach { PlayerDownloads.remove(context, it) }
                    }
                },
                onClear = { clearDownloads ->
                    controller.clearHistory()
                    if (clearDownloads) {
                        val context = controller.webView.context
                        PlayerDownloads.clearAll(context)
                        PlayerVideoCache.clear()
                    }
                },
            )
            1 -> NavPanel(
                controller = controller,
                maxNavTabs = maxNavTabs,
                onOpenPath = onOpenPath,
            )
            2 -> TrafficPanel()
            else -> SettingsPanel(
                controller = controller,
                onOpenWeb = onOpenWeb,
                onOpenMedia3Settings = { showMedia3Settings = true },
            )
        }
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topPadding),
    ) {
        if (maxWidth >= 600.dp) {
            Row(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .width(104.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        0 to "观看历史",
                        1 to "栏目",
                        2 to "流量",
                        3 to "设置",
                    ).forEach { (index, label) ->
                        val selected = section == index
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                    } else {
                                        Color.Transparent
                                    }
                                )
                                .clickable { section = index }
                                .padding(horizontal = 10.dp, vertical = 14.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }
                VerticalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    content()
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                SegmentedControl(
                    options = listOf(0, 1, 2, 3),
                    selected = section,
                    onSelected = { section = it },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    label = {
                        Text(
                            when (it) {
                                0 -> "观看历史"
                                1 -> "栏目"
                                2 -> "流量"
                                else -> "设置"
                            }
                        )
                    },
                )
                content()
            }
        }
    }
}

@Composable
private fun NavPanel(
    controller: BrowserController,
    maxNavTabs: Int,
    onOpenPath: (String) -> Unit,
) {
    val selectedCount = controller.navSelected.size
    val alpha = controller.overlayAlpha
    val lazyListState = rememberLazyListState()
    var ordered by remember(controller.navItems, controller.navOrder) {
        mutableStateOf(controller.orderedNavItems())
    }
    val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
        ordered = ordered.toMutableList().apply {
            add(to.index, removeAt(from.index))
        }
    }

    val header: @Composable (Modifier) -> Unit = { headerModifier ->
        Column(
            modifier = headerModifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("浮层透明度", style = MaterialTheme.typography.titleSmall)
                Text(
                    "${(alpha * 100).roundToInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Slider(
                value = alpha,
                onValueChange = { controller.updateOverlayAlpha(it) },
                onValueChangeFinished = { controller.persistOverlayAlpha() },
                valueRange = 0f..1f,
            )
            Text(
                "控制底部导航栏、播放器标题栏等浮层的背景透明度；0% 完全透明，100% 不透明。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                if (selectedCount > maxNavTabs) {
                    "当前屏幕最多显示 $maxNavTabs 个，已选 $selectedCount 个，超出的不会显示。"
                } else {
                    "按屏幕宽度最多显示 $maxNavTabs 个，已选 $selectedCount 个。勾选控制显示，拖动右侧手柄调整顺序。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val list: @Composable (Modifier) -> Unit = { listModifier ->
        LazyColumn(
            state = lazyListState,
            modifier = listModifier,
        ) {
            items(ordered, key = { it.path }) { item ->
                val checked = controller.navSelected.contains(item.path)
                val canCheck = checked || selectedCount < maxNavTabs

                ReorderableItem(reorderableState, key = item.path) { isDragging ->
                    ListItem(
                        leadingContent = {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    controller.toggleNav(item.path, it, maxNavTabs)
                                },
                                enabled = canCheck,
                            )
                        },
                        headlineContent = { Text(item.label) },
                        supportingContent = {
                            Text(
                                text = item.path,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .longPressDraggableHandle(
                                        onDragStopped = {
                                            controller.applyNavOrder(ordered.map { it.path })
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_drag_handle),
                                    contentDescription = "拖动排序",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        modifier = Modifier
                            .background(
                                if (isDragging) {
                                    MaterialTheme.colorScheme.surfaceVariant
                                } else {
                                    Color.Transparent
                                }
                            )
                            .clickable { onOpenPath(item.path) },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (maxWidth >= 480.dp) {
            Row(modifier = Modifier.fillMaxSize()) {
                header(
                    Modifier
                        .width(220.dp)
                        .fillMaxHeight()
                )
                VerticalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                list(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                header(Modifier.fillMaxWidth())
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                list(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun SettingsPanel(
    controller: BrowserController,
    onOpenWeb: () -> Unit,
    onOpenMedia3Settings: () -> Unit,
) {
    var input by remember { mutableStateOf(controller.settings.baseUrl) }
    var adBlock by remember { mutableStateOf(controller.settings.adBlockEnabled) }
    var cacheSize by remember { mutableStateOf<Long?>(null) }
    var cacheRefresh by remember { mutableIntStateOf(0) }
    var videoCacheSize by remember { mutableLongStateOf(0L) }
    var confirmClearWeb by remember { mutableStateOf(false) }
    var confirmClearVideo by remember { mutableStateOf(false) }
    val context = LocalContext.current

    LaunchedEffect(cacheRefresh) {
        if (cacheRefresh > 0) delay(300)
        cacheSize = withContext(Dispatchers.IO) { controller.webCacheSize() }
        videoCacheSize = PlayerVideoCache.size()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val wide = maxWidth >= 480.dp
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (wide) 2 else 1),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(if (wide) 12.dp else 16.dp),
            horizontalArrangement = Arrangement.spacedBy(if (wide) 10.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(if (wide) 10.dp else 16.dp),
        ) {
        item(span = { GridItemSpan(if (wide) maxLineSpan else 1) }) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("网站域名", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "站点换域名时在这里修改。分类路径沿用原站规则，换到不同模板的站点可能失效。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("https://…") },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val normalized = SettingsStore.normalize(input)
                                if (normalized == null) {
                                    controller.toast("域名格式不正确")
                                } else {
                                    input = normalized
                                    controller.changeBaseUrl(normalized)
                                    controller.toast("已切换域名")
                                    onOpenWeb()
                                }
                            },
                        ) { Text("保存") }
                        OutlinedButton(
                            onClick = {
                                input = SettingsStore.DEFAULT_BASE_URL
                                controller.changeBaseUrl(SettingsStore.DEFAULT_BASE_URL)
                                controller.toast("已恢复默认域名")
                                onOpenWeb()
                            },
                        ) { Text("恢复默认") }
                    }
                }
            }
        }

        item {
            DefaultPlayerSetting(onOpenMedia3Settings = onOpenMedia3Settings)
        }

        item {
            PlayerDownloadSetting()
        }

        item(span = { GridItemSpan(if (wide) maxLineSpan else 1) }) {
            HistorySyncCard(controller.historySync)
        }

        item {
            PlayerAccentSetting()
        }

        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("广告拦截", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "隐藏广告位与广告样式，不影响播放器",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = adBlock,
                        onCheckedChange = { enabled ->
                            adBlock = enabled
                            controller.settings.adBlockEnabled = enabled
                            controller.reload()
                            controller.toast(if (enabled) "已开启广告拦截" else "已关闭广告拦截")
                        },
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("网页缓存", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "页面和图片缓存在本地，点右上角刷新才会重新下载。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = cacheSize?.let { "已用 ${formatCacheSize(it)}" } ?: "正在计算…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { confirmClearWeb = true },
                    ) {
                        Text("清除")
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("视频缓存", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "播放和下载共用的视频缓存，不会自动清理，需要时手动清除。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            "已用 ${formatCacheSize(videoCacheSize)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { confirmClearVideo = true },
                    ) {
                        Text("清除")
                    }
                }
            }
        }

        item(span = { GridItemSpan(if (wide) maxLineSpan else 1) }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("关于", style = MaterialTheme.typography.titleMedium)
                Text(
                    "影视浏览器 1.0",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "只做网页封装，不修改影片资源。播放和下载产生的视频缓存仅保存在本机，可在上方手动清除；视频内容由站点提供，版权归其合法持有人所有。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        }
    }

    if (confirmClearWeb) {
        AlertDialog(
            onDismissRequest = { confirmClearWeb = false },
            title = { Text("清除网页缓存") },
            text = { Text("删除页面和图片缓存？删除后需要重新下载。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        controller.clearWebCache()
                        cacheRefresh++
                        confirmClearWeb = false
                    },
                ) {
                    Text("清除")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearWeb = false }) {
                    Text("取消")
                }
            },
        )
    }

    if (confirmClearVideo) {
        AlertDialog(
            onDismissRequest = { confirmClearVideo = false },
            title = { Text("清除视频缓存") },
            text = { Text("删除所有视频缓存和下载任务？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        PlayerDownloads.clearAll(context)
                        PlayerVideoCache.clear()
                        cacheRefresh++
                        confirmClearVideo = false
                    },
                ) {
                    Text("清除")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearVideo = false }) {
                    Text("取消")
                }
            },
        )
    }
}

private fun formatCacheSize(bytes: Long): String {
    if (bytes <= 0L) return "暂无缓存"
    val kb = bytes / 1024.0
    return if (kb >= 1024) {
        String.format(Locale.getDefault(), "%.1f MB", kb / 1024)
    } else {
        String.format(Locale.getDefault(), "%.0f KB", kb)
    }
}

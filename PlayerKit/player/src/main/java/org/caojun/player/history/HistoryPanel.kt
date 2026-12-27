package org.caojun.player.history

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.offline.Download
import org.caojun.player.PlayerDownloads
import org.caojun.player.R
import org.caojun.widgets.progress.MultiProgressBar
import org.caojun.widgets.progress.ProgressLayer
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 观看历史列表：剧名、集数、进度条、下载状态、长按切换播放器。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryPanel(
    entries: List<HistoryEntry>,
    onOpen: (HistoryEntry) -> Unit,
    onLongPress: (HistoryEntry) -> Unit,
    onDownload: (HistoryEntry) -> Unit,
    onOpenEpisode: (HistoryEntry, String) -> Unit,
    onDownloadEpisode: (HistoryEntry, EpisodeProgress) -> Unit,
    onPauseDownload: (HistoryEntry, EpisodeProgress) -> Unit,
    onResumeDownload: (HistoryEntry, EpisodeProgress) -> Unit,
    onRemoveDownload: (HistoryEntry, EpisodeProgress) -> Unit,
    onRemove: (HistoryEntry, Boolean) -> Unit,
    onClear: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmClear by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<HistoryEntry?>(null) }
    var pendingDeleteDownload by remember {
        mutableStateOf<Pair<HistoryEntry, EpisodeProgress>?>(null)
    }
    val context = LocalContext.current
    var downloads by remember { mutableStateOf<Map<String, Download>>(emptyMap()) }

    LaunchedEffect(Unit) {
        while (true) {
            downloads = runCatching { PlayerDownloads.list(context) }
                .getOrDefault(emptyList())
                .associateBy { it.request.id }
            delay(1000)
        }
    }

    if (entries.isEmpty()) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painter = painterResource(R.drawable.ic_history),
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.history_empty_title),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.history_empty_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    var selectedKey by remember { mutableStateOf(entries.firstOrNull()?.key) }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(entries) {
        if (selectedKey == null || entries.none { it.key == selectedKey }) {
            selectedKey = entries.firstOrNull()?.key
        }
    }
    val selectedEntry = entries.firstOrNull { it.key == selectedKey } ?: entries.firstOrNull()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val wide = maxWidth >= 480.dp
        if (wide) {
            val leftWidth = (maxWidth * 0.38f).coerceIn(240.dp, 340.dp)
            Row(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .width(leftWidth)
                        .fillMaxHeight(),
                ) {
                    HistoryHeader(
                        count = entries.size,
                        onClear = { confirmClear = true },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(entries, key = { it.key }) { entry ->
                            val download = if (entry.videoUrl.isBlank()) {
                                null
                            } else {
                                downloads[PlayerDownloads.idFor(entry.videoUrl)]
                            }
                            HistoryRow(
                                entry = entry,
                                download = download,
                                selected = entry.key == selectedKey,
                                compact = true,
                                onClick = {
                                    if (entry.key == selectedKey) {
                                        onOpen(entry)
                                    } else {
                                        selectedKey = entry.key
                                    }
                                },
                                onLongClick = { onLongPress(entry) },
                                onDownload = { onDownload(entry) },
                                onDelete = { pendingRemove = entry },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        }
                    }
                }
                VerticalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    val episodeColumns = if (maxWidth >= 420.dp) 2 else 1
                    val entry = selectedEntry
                    if (entry == null) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "选择左侧记录查看剧集",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        val sorted = episodesOf(entry)
                        val episodeListState = rememberLazyListState()
                        LaunchedEffect(entry.key, episodeColumns) {
                            val index = sorted.indexOfFirst { (key, episode) ->
                                key == entry.episodeKey ||
                                    (entry.episodeKey == "0" &&
                                        episode.episodeName == entry.episodeName)
                            }
                            episodeListState.scrollToItem(
                                if (index >= 0) index / episodeColumns else 0
                            )
                        }
                        if (sorted.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "还没有可播放的集数",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            LazyColumn(
                                state = episodeListState,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                items(
                                    items = sorted.chunked(episodeColumns),
                                    key = { row ->
                                        "episodeRow:${entry.key}:${row.first().key}"
                                    },
                                ) { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(
                                            if (episodeColumns > 1) 4.dp else 0.dp
                                        ),
                                    ) {
                                        row.forEach { (episodeKey, episode) ->
                                            val episodeDownload =
                                                if (episode.videoUrl.isBlank()) {
                                                    null
                                                } else {
                                                    downloads[PlayerDownloads.idFor(
                                                        episode.videoUrl
                                                    )]
                                                }
                                            Box(modifier = Modifier.weight(1f)) {
                                                EpisodeRow(
                                                    episodeKey = episodeKey,
                                                    episode = episode,
                                                    current = episodeKey == entry.episodeKey ||
                                                        (entry.episodeKey == "0" &&
                                                            episode.episodeName == entry.episodeName),
                                                    invalid = episode.sourceInvalid,
                                                    download = episodeDownload,
                                                    compact = episodeColumns > 1,
                                                    onClick = { onOpenEpisode(entry, episodeKey) },
                                                    onDownload = { onDownloadEpisode(entry, episode) },
                                                    onPause = { onPauseDownload(entry, episode) },
                                                    onResume = { onResumeDownload(entry, episode) },
                                                    onDelete = { pendingDeleteDownload = entry to episode },
                                                )
                                            }
                                        }
                                        repeat(episodeColumns - row.size) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                HistoryHeader(
                    count = entries.size,
                    onClear = { confirmClear = true },
                )
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    entries.forEach { entry ->
                        val download = if (entry.videoUrl.isBlank()) {
                            null
                        } else {
                            downloads[PlayerDownloads.idFor(entry.videoUrl)]
                        }
                        val expanded = entry.key == expandedKey
                        item(key = "header:${entry.key}") {
                            HistoryRow(
                                entry = entry,
                                download = download,
                                selected = expanded,
                                expanded = expanded,
                                onClick = {
                                    if (expanded) {
                                        onOpen(entry)
                                    } else {
                                        expandedKey = entry.key
                                        selectedKey = entry.key
                                    }
                                },
                                onLongClick = { onLongPress(entry) },
                                onDownload = { onDownload(entry) },
                                onToggleExpand = {
                                    if (expanded) {
                                        expandedKey = null
                                    } else {
                                        expandedKey = entry.key
                                        selectedKey = entry.key
                                    }
                                },
                                onDelete = { pendingRemove = entry },
                            )
                        }
                        if (expanded) {
                            val sorted = episodesOf(entry)
                            items(
                                items = sorted,
                                key = { "episode:${entry.key}:${it.key}" },
                            ) { (episodeKey, episode) ->
                                val episodeDownload = if (episode.videoUrl.isBlank()) {
                                    null
                                } else {
                                    downloads[PlayerDownloads.idFor(episode.videoUrl)]
                                }
                                EpisodeRow(
                                    episodeKey = episodeKey,
                                    episode = episode,
                                    current = episodeKey == entry.episodeKey ||
                                        (entry.episodeKey == "0" &&
                                            episode.episodeName == entry.episodeName),
                                    invalid = episode.sourceInvalid,
                                    download = episodeDownload,
                                    compact = false,
                                    onClick = { onOpenEpisode(entry, episodeKey) },
                                    onDownload = { onDownloadEpisode(entry, episode) },
                                    onPause = { onPauseDownload(entry, episode) },
                                    onResume = { onResumeDownload(entry, episode) },
                                    onDelete = { pendingDeleteDownload = entry to episode },
                                )
                            }
                        }
                        item(key = "divider:${entry.key}") {
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                        }
                    }
                }
            }
        }
    }

    pendingRemove?.let { entry ->
        val hasDownloads = entry.videoUrl.isNotBlank() ||
            entry.episodes.values.any { it.videoUrl.isNotBlank() }
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text(stringResource(R.string.history_remove_title)) },
            text = {
                Text(
                    if (hasDownloads) {
                        stringResource(R.string.history_remove_downloads_hint)
                    } else {
                        stringResource(R.string.history_remove_message)
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemove(entry, hasDownloads)
                        pendingRemove = null
                    },
                ) {
                    Text(
                        if (hasDownloads) {
                            stringResource(R.string.history_remove_with_downloads)
                        } else {
                            stringResource(R.string.history_remove_confirm)
                        }
                    )
                }
            },
            dismissButton = {
                Row {
                    if (hasDownloads) {
                        TextButton(
                            onClick = {
                                onRemove(entry, false)
                                pendingRemove = null
                            },
                        ) {
                            Text(stringResource(R.string.history_remove_only))
                        }
                    }
                    TextButton(onClick = { pendingRemove = null }) {
                        Text(stringResource(R.string.history_cancel))
                    }
                }
            },
        )
    }

    pendingDeleteDownload?.let { (entry, episode) ->
        AlertDialog(
            onDismissRequest = { pendingDeleteDownload = null },
            title = { Text(stringResource(R.string.download_delete_title)) },
            text = { Text(stringResource(R.string.download_delete_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemoveDownload(entry, episode)
                        pendingDeleteDownload = null
                    },
                ) {
                    Text(stringResource(R.string.download_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDownload = null }) {
                    Text(stringResource(R.string.history_cancel))
                }
            },
        )
    }

    if (confirmClear) {
        val hasDownloads = downloads.isNotEmpty()
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.history_clear_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.history_clear_message))
                    if (hasDownloads) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.history_clear_downloads_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                if (hasDownloads) {
                    TextButton(
                        onClick = {
                            onClear(true)
                            confirmClear = false
                        },
                    ) {
                        Text(stringResource(R.string.history_clear_with_downloads))
                    }
                } else {
                    TextButton(
                        onClick = {
                            onClear(false)
                            confirmClear = false
                        },
                    ) {
                        Text(stringResource(R.string.history_clear_confirm))
                    }
                }
            },
            dismissButton = {
                Row {
                    if (hasDownloads) {
                        TextButton(
                            onClick = {
                                onClear(false)
                                confirmClear = false
                            },
                        ) {
                            Text(stringResource(R.string.history_clear_only))
                        }
                    }
                    TextButton(onClick = { confirmClear = false }) {
                        Text(stringResource(R.string.history_cancel))
                    }
                }
            },
        )
    }
}

@Composable
private fun HistoryHeader(
    count: Int,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.history_recent_count, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onClear) {
            Text(stringResource(R.string.history_clear))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    download: Download?,
    selected: Boolean,
    expanded: Boolean = false,
    compact: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: () -> Unit,
    onToggleExpand: (() -> Unit)? = null,
    onDelete: () -> Unit,
) {
    val formatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                } else {
                    Color.Transparent
                }
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(
                start = if (compact) 10.dp else 16.dp,
                top = if (compact) 8.dp else 12.dp,
                bottom = if (compact) 8.dp else 12.dp,
                end = if (compact) 0.dp else 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val avatarSize = if (compact) 34.dp else 42.dp
        Box(
            modifier = Modifier
                .size(avatarSize)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_history),
                contentDescription = null,
                modifier = Modifier.size(if (compact) 18.dp else 22.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title.ifBlank { stringResource(R.string.history_unknown) },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            val detail = buildString {
                if (entry.episodeName.isNotBlank()) append(entry.episodeName)
                if (entry.durationMs > 0L) {
                    if (isNotEmpty()) append(" · ")
                    append(formatDuration(entry.positionMs))
                    append(" / ")
                    append(formatDuration(entry.durationMs))
                }
            }
            if (detail.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val watchFraction = if (entry.durationMs > 0L) {
                (entry.positionMs.toFloat() / entry.durationMs).coerceIn(0f, 1f)
            } else {
                0f
            }
            val downloadFraction = download
                ?.percentDownloaded
                ?.takeIf { it >= 0f }
                ?.let { (it / 100f).coerceIn(0f, 1f) }

            if (entry.durationMs > 0L || downloadFraction != null) {
                Spacer(Modifier.height(4.dp))
                val downloadColor = lerp(
                    MaterialTheme.colorScheme.primary,
                    MaterialTheme.colorScheme.surfaceVariant,
                    0.55f,
                )
                MultiProgressBar(
                    layers = buildList {
                        downloadFraction?.let { add(ProgressLayer(it, downloadColor)) }
                        add(ProgressLayer(watchFraction, MaterialTheme.colorScheme.primary))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    height = 3.dp,
                )
            }

            Spacer(Modifier.height(2.dp))
            Text(
                text = formatter.format(Date(entry.updatedAt)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (entry.videoUrl.isNotBlank()) {
            when {
                download?.state == Download.STATE_COMPLETED -> {
                    Icon(
                        painter = painterResource(R.drawable.ic_download_done),
                        contentDescription = "已下载",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .size(22.dp),
                    )
                }
                download != null && (
                    download.state == Download.STATE_DOWNLOADING ||
                        download.state == Download.STATE_QUEUED
                    ) -> {
                    Text(
                        text = if (download.percentDownloaded >= 0f) {
                            "${download.percentDownloaded.toInt()}%"
                        } else {
                            "等待"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
                else -> {
                    IconButton(onClick = onDownload) {
                        Icon(
                            painter = painterResource(R.drawable.ic_download),
                            contentDescription = "下载",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (onToggleExpand != null) {
            IconButton(onClick = onToggleExpand) {
                Icon(
                    painter = painterResource(
                        if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more
                    ),
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onDelete) {
            Icon(
                painter = painterResource(R.drawable.ic_delete),
                contentDescription = stringResource(R.string.history_delete),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EpisodeRow(
    episodeKey: String,
    episode: EpisodeProgress,
    current: Boolean,
    invalid: Boolean,
    download: Download?,
    compact: Boolean = false,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(
                start = if (compact) 8.dp else 44.dp,
                end = if (compact) 2.dp else 4.dp,
                top = 8.dp,
                bottom = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (current) {
                Icon(
                    painter = painterResource(R.drawable.ic_history),
                    contentDescription = "当前集",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = episode.episodeName.ifBlank { "第 $episodeKey 集" },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (invalid) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "源失效",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (episode.durationMs > 0L) {
                Text(
                    text = "${formatDuration(episode.positionMs)} / ${formatDuration(episode.durationMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        when {
            download == null -> {
                IconButton(onClick = onDownload) {
                    Icon(
                        painter = painterResource(R.drawable.ic_download),
                        contentDescription = "下载",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            download.state == Download.STATE_COMPLETED -> {
                IconButton(onClick = onDelete) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete),
                        contentDescription = "删除下载",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            download.state == Download.STATE_DOWNLOADING ||
                download.state == Download.STATE_QUEUED -> {
                IconButton(onClick = onPause) {
                    Icon(
                        painter = painterResource(R.drawable.ic_pause),
                        contentDescription = "暂停",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            download.state == Download.STATE_STOPPED -> {
                val paused = PlayerDownloads.isPaused(download)
                IconButton(onClick = onResume) {
                    Icon(
                        painter = painterResource(
                            if (paused) R.drawable.ic_play else R.drawable.ic_retry
                        ),
                        contentDescription = if (paused) "继续" else "重试",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            download.state == Download.STATE_FAILED -> {
                IconButton(onClick = onResume) {
                    Icon(
                        painter = painterResource(R.drawable.ic_retry),
                        contentDescription = "重试",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            else -> {
                IconButton(onClick = onPause) {
                    Icon(
                        painter = painterResource(R.drawable.ic_pause),
                        contentDescription = "暂停",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** 按集名里的数字排序；没有数字时回退到集 ID。系列电影保持写在历史里的顺序。 */
private fun episodesOf(entry: HistoryEntry): List<Map.Entry<String, EpisodeProgress>> =
    if (entry.seriesId > 0) {
        entry.episodes.entries.sortedBy { it.value.order }
    } else {
        entry.episodes.entries.sortedBy { episodeOrderKey(it.key, it.value) }
    }

private fun episodeOrderKey(episodeKey: String, episode: EpisodeProgress): Long {
    val nameNumber = Regex("\\d+")
        .find(episode.episodeName)
        ?.value
        ?.toLongOrNull()
    return nameNumber ?: episodeKey.toLongOrNull() ?: Long.MAX_VALUE
}

/** 供宿主显示日志/进度文本使用。 */
fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }
}

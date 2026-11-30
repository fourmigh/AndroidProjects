package org.caojun.player.history

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
@Composable
fun HistoryPanel(
    entries: List<HistoryEntry>,
    onOpen: (HistoryEntry) -> Unit,
    onLongPress: (HistoryEntry) -> Unit,
    onDownload: (HistoryEntry) -> Unit,
    onOpenEpisode: (HistoryEntry, String) -> Unit,
    onDownloadEpisode: (HistoryEntry, EpisodeProgress) -> Unit,
    onRemove: (HistoryEntry, Boolean) -> Unit,
    onClear: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmClear by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<HistoryEntry?>(null) }
    var expandedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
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

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.history_recent_count, entries.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { confirmClear = true }) {
                Text(stringResource(R.string.history_clear))
            }
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(entries, key = { it.key }) { entry ->
                val download = if (entry.videoUrl.isBlank()) {
                    null
                } else {
                    downloads[PlayerDownloads.idFor(entry.videoUrl)]
                }
                Column {
                    HistoryRow(
                        entry = entry,
                        download = download,
                        expanded = entry.key in expandedKeys,
                        onClick = { onOpen(entry) },
                        onLongClick = { onLongPress(entry) },
                        onDownload = { onDownload(entry) },
                        onToggleExpand = {
                            expandedKeys = if (entry.key in expandedKeys) {
                                expandedKeys - entry.key
                            } else {
                                expandedKeys + entry.key
                            }
                        },
                        onDelete = {
                            if (download != null) {
                                pendingRemove = entry
                            } else {
                                onRemove(entry, false)
                            }
                        },
                    )
                    if (entry.key in expandedKeys) {
                        entry.episodes.entries
                            .sortedByDescending { it.value.updatedAt }
                            .forEach { (episodeKey, episode) ->
                                EpisodeRow(
                                    episodeKey = episodeKey,
                                    episode = episode,
                                    current = episodeKey == entry.episodeKey ||
                                        (entry.episodeKey == "0" &&
                                            episode.episodeName == entry.episodeName),
                                    download = if (episode.videoUrl.isBlank()) {
                                        null
                                    } else {
                                        downloads[PlayerDownloads.idFor(episode.videoUrl)]
                                    },
                                    onClick = { onOpenEpisode(entry, episodeKey) },
                                    onDownload = { onDownloadEpisode(entry, episode) },
                                )
                            }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
    }

    pendingRemove?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text(stringResource(R.string.history_remove_title)) },
            text = { Text(stringResource(R.string.history_remove_downloads_hint)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemove(entry, true)
                        pendingRemove = null
                    },
                ) {
                    Text(stringResource(R.string.history_remove_with_downloads))
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            onRemove(entry, false)
                            pendingRemove = null
                        },
                    ) {
                        Text(stringResource(R.string.history_remove_only))
                    }
                    TextButton(onClick = { pendingRemove = null }) {
                        Text(stringResource(R.string.history_cancel))
                    }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    download: Download?,
    expanded: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: () -> Unit,
    onToggleExpand: () -> Unit,
    onDelete: () -> Unit,
) {
    val formatter = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_history),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.width(12.dp))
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
        IconButton(onClick = onToggleExpand) {
            Icon(
                painter = painterResource(
                    if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more
                ),
                contentDescription = if (expanded) "收起" else "展开",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
    download: Download?,
    onClick: () -> Unit,
    onDownload: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 44.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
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
            Text(
                text = episode.episodeName.ifBlank { "第 $episodeKey 集" },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (episode.durationMs > 0L) {
                Text(
                    text = "${formatDuration(episode.positionMs)} / ${formatDuration(episode.durationMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        when {
            download?.state == Download.STATE_COMPLETED -> {
                Icon(
                    painter = painterResource(R.drawable.ic_download_done),
                    contentDescription = "已下载",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .size(20.dp),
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

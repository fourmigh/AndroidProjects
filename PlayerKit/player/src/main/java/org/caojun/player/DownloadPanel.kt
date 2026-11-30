package org.caojun.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.exoplayer.offline.Download
import kotlinx.coroutines.delay
import java.util.Locale

/** 视频下载列表：进度、状态、删除。 */
@Composable
fun DownloadPanel(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var downloads by remember { mutableStateOf(emptyList<Download>()) }
    var cacheSize by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        while (true) {
            downloads = runCatching { PlayerDownloads.list(context) }.getOrDefault(emptyList())
            cacheSize = PlayerVideoCache.size()
            delay(1000)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "已缓存 ${formatSize(cacheSize)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (downloads.isNotEmpty()) {
                TextButton(onClick = { PlayerDownloads.clearAll(context) }) {
                    Text("全部删除")
                }
            }
        }

        if (downloads.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "还没有下载任务",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(downloads, key = { it.request.id }) { download ->
                    DownloadRow(
                        download = download,
                        onRemove = { PlayerDownloads.remove(context, download.request.id) },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(download: Download, onRemove: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = PlayerDownloads.titleOf(download),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusText(download),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onRemove) {
                Icon(
                    painter = painterResource(R.drawable.ic_delete),
                    contentDescription = "删除",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (download.state == Download.STATE_DOWNLOADING ||
            download.state == Download.STATE_QUEUED
        ) {
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { (download.percentDownloaded / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
    }
}

private fun statusText(download: Download): String = when (download.state) {
    Download.STATE_QUEUED -> "等待下载"
    Download.STATE_DOWNLOADING -> {
        val percent = download.percentDownloaded
        if (percent >= 0f) "下载中 ${percent.toInt()}%" else "下载中"
    }
    Download.STATE_COMPLETED -> "已完成 ${formatSize(download.contentLength)}"
    Download.STATE_FAILED -> "下载失败"
    Download.STATE_STOPPED -> "已暂停"
    Download.STATE_REMOVING -> "正在删除"
    else -> "未知状态"
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    return when {
        kb >= 1024 * 1024 -> String.format(Locale.getDefault(), "%.1f GB", kb / 1024 / 1024)
        kb >= 1024 -> String.format(Locale.getDefault(), "%.1f MB", kb / 1024)
        else -> String.format(Locale.getDefault(), "%.0f KB", kb)
    }
}

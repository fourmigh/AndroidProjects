package org.caojun.webfilm.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.caojun.player.history.formatDuration
import org.caojun.webfilm.R
import org.caojun.webfilm.model.VideoLine
import org.caojun.webfilm.web.BrowserController
import org.caojun.webfilm.web.SiteDetail
import org.caojun.webfilm.web.SiteVideoCard
import java.net.HttpURLConnection
import java.net.URL

private val posterCache = object : LruCache<String, Bitmap>(80) {}

private fun loadPoster(url: String, referer: String): Bitmap? {
    fun request(): Bitmap? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 18_000
        conn.readTimeout = 18_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
        )
        conn.setRequestProperty(
            "Accept",
            "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
        )
        if (referer.isNotBlank()) conn.setRequestProperty("Referer", referer)
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.use { BitmapFactory.decodeStream(it) }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
    return request() ?: request()
}

@Composable
fun RemotePoster(
    url: String?,
    referer: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    var bitmap by remember(url) {
        mutableStateOf(if (url.isNullOrBlank()) null else posterCache.get(url))
    }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url) {
        if (url.isNullOrBlank()) {
            bitmap = null
            failed = false
            return@LaunchedEffect
        }
        posterCache.get(url)?.let {
            bitmap = it
            failed = false
            return@LaunchedEffect
        }
        bitmap = null
        failed = false
        val loaded = withContext(Dispatchers.IO) { loadPoster(url, referer) }
        if (loaded != null) {
            posterCache.put(url, loaded)
            bitmap = loaded
        } else {
            failed = true
        }
    }
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = 0.10f),
                    Color.White.copy(alpha = 0.03f),
                )
            )
        ),
        contentAlignment = Alignment.Center,
    ) {
        val current = bitmap
        if (current != null) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = null,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (failed) {
            Icon(
                painter = painterResource(R.drawable.ic_movie),
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.28f),
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

private val PageBackground = Color(0xFF0E0E12)
private val CardBackground = Color(0xFF141418)

// ---------------------------------------------------------------- 栏目/搜索卡片

@Composable
fun SiteCardsView(
    controller: BrowserController,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(PageBackground),
    ) {
        when {
            controller.cardsError != null -> SiteErrorView(
                message = controller.cardsError.orEmpty(),
                onRetry = { controller.reload() },
            )
            controller.cards.isEmpty() -> {
                if (!controller.isPageLoading) {
                    SiteEmptyView()
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 118.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                itemsIndexed(controller.cards, key = { _, card -> card.id }) { index, card ->
                    LaunchedEffect(card.id, controller.cards.size) {
                        if (index >= controller.cards.size - 6) {
                            controller.prefetchNextPage()
                        }
                    }
                    SiteCardView(
                        card = card,
                        onClick = { controller.openDetail(card) },
                    )
                }
                if (controller.cardsLoadingMore) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "正在加载更多…",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.6f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SiteCardView(
    card: SiteVideoCard,
    onClick: () -> Unit,
) {
    val referer = card.baseUrl.trimEnd('/') + "/"
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(10.dp)),
        ) {
            RemotePoster(
                url = card.posterUrl,
                referer = referer,
                modifier = Modifier.fillMaxSize(),
            )
            if (card.quality.isNotBlank()) {
                Text(
                    text = card.quality,
                    color = Color.White,
                    fontSize = 10.sp,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.66f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = card.title,
            style = MaterialTheme.typography.bodySmall,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------------------------------------------------------------- 详情页

@Composable
fun SiteDetailView(
    controller: BrowserController,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(PageBackground),
    ) {
        val columns = when {
            maxWidth >= 820.dp -> 5
            maxWidth >= 620.dp -> 4
            maxWidth >= 430.dp -> 3
            else -> 2
        }
        val detail = controller.detail
        when {
            detail == null && controller.detailError != null -> SiteErrorView(
                message = controller.detailError.orEmpty(),
                onRetry = { controller.reload() },
            )
            detail == null -> Unit
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "hero") {
                    DetailHero(controller, detail)
                }
                item(key = "summary") {
                    DetailSummary(detail)
                }
                item(key = "episodesHeader") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "选集 / 线路",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                        Spacer(Modifier.weight(1f))
                        if (detail.lines.isNotEmpty()) {
                            Text(
                                text = "${detail.lines.size} 集",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.5f),
                            )
                        }
                    }
                }
                if (detail.lines.isEmpty()) {
                    item(key = "noLines") {
                        Text(
                            text = "暂未解析到可播放线路，请稍后重试",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                } else {
                    val rows = detail.lines.chunked(columns)
                    items(rows.size, key = { "episodeRow:$it" }) { rowIndex ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            rows[rowIndex].forEach { line ->
                                Box(modifier = Modifier.weight(1f)) {
                                    EpisodeLineCard(controller, line)
                                }
                            }
                            repeat(columns - rows[rowIndex].size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                item(key = "bottomSpace") {
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun DetailHero(controller: BrowserController, detail: SiteDetail) {
    val referer = detail.pageUrl.substringBefore("/p/") + "/"
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CardBackground,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box {
            RemotePoster(
                url = detail.posterUrl,
                referer = referer,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                CardBackground.copy(alpha = 0.78f),
                                CardBackground,
                            )
                        )
                    ),
            )
            Row(
                modifier = Modifier.padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                RemotePoster(
                    url = detail.posterUrl,
                    referer = referer,
                    modifier = Modifier
                        .width(106.dp)
                        .height(152.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(
                            1.dp,
                            Color.White.copy(alpha = 0.14f),
                            RoundedCornerShape(10.dp),
                        ),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        text = detail.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val chips = listOfNotNull(
                        detail.score.takeIf { it.isNotBlank() }?.let { "评分 $it" },
                        detail.type.takeIf { it.isNotBlank() }?.let { "类型 $it" },
                        detail.region.takeIf { it.isNotBlank() }?.let { "地区 $it" },
                        detail.year.takeIf { it.isNotBlank() }?.let { "年份 $it" },
                    )
                    if (chips.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            chips.forEach { text ->
                                Text(
                                    text = text,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.86f),
                                    maxLines = 1,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Color.White.copy(alpha = 0.10f))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                    val metaLine = buildList {
                        if (detail.updated.isNotBlank()) add("更新 ${detail.updated}")
                        if (detail.popularity.isNotBlank()) add("人气 ${detail.popularity}")
                    }
                    if (metaLine.isNotEmpty()) {
                        Text(
                            text = metaLine.joinToString("   "),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.55f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (detail.actors.isNotBlank()) {
                        Text(
                            text = "主演 ${detail.actors}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (detail.director.isNotBlank()) {
                        Text(
                            text = "导演 ${detail.director}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val resumeLine = controller.detailResumeLine(detail.lines)
                    if (resumeLine != null) {
                        val resume = controller.detailHasProgress(resumeLine)
                        Button(
                            onClick = { controller.playLine(resumeLine) },
                            modifier = Modifier.padding(top = 2.dp),
                        ) {
                            Text(
                                text = (if (resume) "继续播放 " else "立即播放 ") + resumeLine.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailSummary(detail: SiteDetail) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CardBackground,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "剧情简介",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
            Text(
                text = detail.summary.ifBlank { "暂无剧情简介" },
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.78f),
                lineHeight = 21.sp,
            )
        }
    }
}

@Composable
private fun EpisodeLineCard(controller: BrowserController, line: VideoLine) {
    val progress = controller.detailProgress(line)
    val hasProgress = progress != null && (progress.positionMs > 0 || progress.durationMs > 0)
    val isLast = controller.detailIsLastWatched(line)
    val completed = hasProgress && progress != null && progress.durationMs > 0 &&
        progress.positionMs >= progress.durationMs - 30_000
    val fraction = if (progress != null && progress.durationMs > 0) {
        (progress.positionMs.toFloat() / progress.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val accent = MaterialTheme.colorScheme.primary
    val background = if (isLast) accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.04f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .border(
                1.dp,
                if (isLast) accent.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.08f),
                RoundedCornerShape(8.dp),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable { controller.playLine(line) }
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = line.name,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isLast) {
                Text(
                    text = if (completed) "上次看到 · 已看完" else "上次看到",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    maxLines = 1,
                )
            }
            if (progress != null && hasProgress) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = when {
                        completed -> if (isLast) Color.White else Color(0xFF4CAF50)
                        isLast -> accent
                        else -> accent.copy(alpha = 0.8f)
                    },
                    trackColor = Color.White.copy(alpha = if (isLast) 0.28f else 0.12f),
                )
                Text(
                    text = progressText(progress),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = if (isLast) 0.90f else 0.62f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(
            onClick = { controller.downloadLine(line) },
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_down),
                contentDescription = "下载",
                tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun progressText(progress: org.caojun.player.history.EpisodeProgress): String {
    val position = formatDuration(progress.positionMs)
    if (progress.durationMs > 0) {
        if (progress.positionMs >= progress.durationMs - 30_000) {
            return "已看完 · $position"
        }
        return "看到 $position / ${formatDuration(progress.durationMs)}"
    }
    return "看到 $position"
}

@Composable
private fun SiteErrorView(message: String, onRetry: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.65f),
            )
            Button(onClick = onRetry) {
                Text("重试")
            }
        }
    }
}

@Composable
private fun SiteEmptyView() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_movie),
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.35f),
                modifier = Modifier.size(38.dp),
            )
            Text(
                text = "没有找到内容，请稍后重试",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.65f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

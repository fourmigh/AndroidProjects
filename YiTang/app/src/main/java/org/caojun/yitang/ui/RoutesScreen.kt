package org.caojun.yitang.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Scorer
import org.caojun.yitang.domain.ScoredRoute

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutesScreen(
    state: PlanUiState,
    originLabel: String,
    destLabel: String,
    onBack: () -> Unit,
    onRetry: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("路线方案") },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text("返回") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (state) {
                PlanUiState.Idle -> CenterHint("还没有方案，返回上一页发起查询")
                PlanUiState.Loading -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("正在规划…", style = MaterialTheme.typography.bodyMedium)
                }
                is PlanUiState.Error -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                ) {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "错误码：${state.info}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onRetry) { Text("重试") }
                }
                is PlanUiState.Success -> {
                    if (state.result.routes.isEmpty()) {
                        CenterHint("没有找到可行方案")
                    } else {
                        SuccessContent(
                            routes = state.result.routes,
                            originLabel = originLabel,
                            destLabel = destLabel,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SuccessContent(
    routes: List<ScoredRoute>,
    originLabel: String,
    destLabel: String,
) {
    val directRoutes = routes.filter { PlanTag.DIRECT in it.tags }
    val hasDirect = directRoutes.isNotEmpty()

    // 默认全部展示、按时长排序，由用户自己挑；直达只是可选筛选
    var directOnly by remember(routes) { mutableStateOf(false) }
    val visible = if (directOnly && hasDirect) directRoutes else routes

    var selectedKey by remember(routes) { mutableStateOf<String?>(null) }
    val resolvedKey = selectedKey ?: visible.firstOrNull()?.let { Scorer.dedupeKey(it.route) }
    val selectedRoute = visible.firstOrNull { Scorer.dedupeKey(it.route) == resolvedKey }?.route
        ?: visible.firstOrNull()?.route

    Column(Modifier.fillMaxSize()) {
        Text(
            text = "$originLabel → $destLabel",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        RouteMapView(
            route = selectedRoute,
            modifier = Modifier.fillMaxWidth().height(240.dp),
        )

        if (hasDirect && routes.size > directRoutes.size) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = !directOnly,
                    onClick = { directOnly = false },
                    label = { Text("全部 ${routes.size}") },
                )
                FilterChip(
                    selected = directOnly,
                    onClick = { directOnly = true },
                    label = { Text("只看直达 ${directRoutes.size}") },
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(visible, key = { Scorer.dedupeKey(it.route) }) { scored ->
                RouteCard(
                    scored = scored,
                    selected = Scorer.dedupeKey(scored.route) == resolvedKey,
                    onClick = { selectedKey = Scorer.dedupeKey(scored.route) },
                )
            }
        }
    }
}

@Composable
fun RouteCard(
    scored: ScoredRoute,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val route = scored.route
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        border = if (selected) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatDuration(route.durationS),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = transfersLabel(route.transfers),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "¥${formatFare(route.fareYuan)}",
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            if (scored.tags.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // 推荐 > 含打车 > 直达 > 其余，保证风险提示不会被挤到后面
                    val order = listOf(
                        PlanTag.RECOMMENDED, PlanTag.HAS_TAXI, PlanTag.DIRECT,
                        PlanTag.FASTEST, PlanTag.LEAST_WALK,
                        PlanTag.FEWEST_TRANSFER, PlanTag.CHEAPEST,
                    )
                    scored.tags.sortedBy { order.indexOf(it) }.forEach { tag ->
                        TagChip(
                            text = planTagLabel(tag),
                            highlight = tag == PlanTag.RECOMMENDED,
                            warn = tag == PlanTag.HAS_TAXI,
                        )
                    }
                }
            }

            SegmentBar(route)

            Row {
                MetaText("步行 ${formatDistance(route.walkDistanceM)}")
                if (route.rideDistanceM > 0) MetaText(" · 骑行 ${formatDistance(route.rideDistanceM)}")
                MetaText(" · ${route.legs.count { it.onBoard }} 段乘车")
            }
        }
    }
}

/** 分数段条：按各段时长占比着色，一眼能看出「骑行多少、地铁多少」。 */
@Composable
fun SegmentBar(route: Route, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(3.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
    ) {
        route.legs.forEach { leg ->
            val weight = leg.durationS.coerceAtLeast(30).toFloat()
            Box(
                Modifier
                    .weight(weight)
                    .fillMaxHeight()
                    .background(legColor(leg))
            )
        }
    }
}

@Composable
private fun TagChip(text: String, highlight: Boolean, warn: Boolean = false) {
    val bg = when {
        highlight -> MaterialTheme.colorScheme.primary
        warn -> MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    }
    val fg = when {
        highlight -> Color.White
        warn -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = fg)
    }
}

@Composable
private fun MetaText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
    )
}

@Composable
private fun CenterHint(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun formatFare(fare: Double): String =
    if (fare <= 0.0) "0" else {
        val rounded = Math.round(fare * 10) / 10.0
        if (rounded == rounded.toInt().toDouble()) rounded.toInt().toString()
        else String.format("%.1f", rounded)
    }

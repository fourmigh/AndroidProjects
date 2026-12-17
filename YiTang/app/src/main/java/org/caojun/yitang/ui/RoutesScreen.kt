package org.caojun.yitang.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.caojun.yitang.R
import org.caojun.yitang.domain.PlanTag
import org.caojun.yitang.domain.Route
import org.caojun.yitang.domain.Scorer
import org.caojun.yitang.domain.ScoredRoute
import org.caojun.yitang.ui.theme.LegColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutesScreen(
    state: PlanUiState,
    originLabel: String,
    destLabel: String,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    canDeleteCache: Boolean = false,
    onDeleteCache: () -> Unit = {},
) {
    var currentRoute by remember { mutableStateOf<Route?>(null) }
    var fullscreenRoute by remember { mutableStateOf(false) }
    var confirmRefresh by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val fullscreenDesc = stringResource(R.string.map_fullscreen)

    // 长按路线卡片：离屏渲染完整卡片后调起系统分享
    val context = LocalContext.current
    val rootView = LocalView.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val shareScope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf(false) }
    val shareRoute: (ScoredRoute) -> Unit = { scored ->
        if (!sharing) {
            val fallbackWidth = with(density) { 240.dp.roundToPx() }
            val widthPx = if (rootView.width > 0) {
                (rootView.width - with(density) { 24.dp.roundToPx() }).coerceAtLeast(fallbackWidth)
            } else {
                fallbackWidth
            }
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            sharing = true
            shareScope.launch {
                shareRouteCardImage(
                    context = context,
                    widthPx = widthPx,
                    scored = scored,
                    originLabel = originLabel,
                    destLabel = destLabel,
                )
                sharing = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.routes_title)) },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
                },
                actions = {
                    val route = currentRoute
                    if (state is PlanUiState.Success && route != null) {
                        // 删除按钮：移除当前路线的缓存记录，先二次确认
                        if (canDeleteCache) {
                            IconButton(onClick = { confirmDelete = true }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_delete),
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        // 刷新按钮：跳过缓存重新请求高德（成功后替换旧缓存），先二次确认
                        IconButton(onClick = { confirmRefresh = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = stringResource(R.string.action_refresh),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        // 标题栏右侧小地图：与标题栏等高，点透明热区进入全屏
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .width(96.dp)
                                .padding(horizontal = 4.dp)
                                .clip(RoundedCornerShape(8.dp)),
                        ) {
                            RouteMapView(
                                route = route,
                                modifier = Modifier.matchParentSize(),
                                fitPaddingDp = 6,
                                interactive = false,
                            )
                            // MapView 会自己拦截触摸，必须在最上层盖一层透明点击层
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { fullscreenRoute = true }
                                    .semantics { contentDescription = fullscreenDesc },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (state) {
                PlanUiState.Idle -> CenterHint(stringResource(R.string.routes_idle))
                PlanUiState.Loading -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(R.string.routes_loading),
                        style = MaterialTheme.typography.bodyMedium,
                    )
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
                    if (state.info.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.routes_error_code, state.info),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
                    }
                }
                is PlanUiState.Success -> {
                    if (state.result.routes.isEmpty()) {
                        CenterHint(stringResource(R.string.routes_empty))
                    } else {
                        SuccessContent(
                            routes = state.result.routes,
                            originLabel = originLabel,
                            destLabel = destLabel,
                            fromCache = state.fromCache,
                            onSelectedRouteChange = { currentRoute = it },
                            onShare = shareRoute,
                        )
                    }
                }
            }
            if (sharing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.share_loading),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }

    if (fullscreenRoute) {
        val route = currentRoute
        if (route != null) {
            MapFullscreenDialog(
                title = stringResource(R.string.routes_origin_to_dest, originLabel, destLabel),
                onDismiss = { fullscreenRoute = false },
            ) {
                RouteMapView(route = route, modifier = Modifier.fillMaxSize())
            }
        }
    }

    if (confirmRefresh) {
        AlertDialog(
            onDismissRequest = { confirmRefresh = false },
            title = { Text(stringResource(R.string.action_refresh)) },
            text = { Text(stringResource(R.string.refresh_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRefresh = false
                    onRefresh()
                }) {
                    Text(stringResource(R.string.action_refresh))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRefresh = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.action_delete)) },
            text = { Text(stringResource(R.string.delete_cache_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDeleteCache()
                }) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SuccessContent(
    routes: List<ScoredRoute>,
    originLabel: String,
    destLabel: String,
    fromCache: Boolean,
    onSelectedRouteChange: (Route?) -> Unit,
    onShare: (ScoredRoute) -> Unit,
) {
    val directRoutes = routes.filter { PlanTag.DIRECT in it.tags }
    val hasDirect = directRoutes.isNotEmpty()

    // 默认全部展示、按时长排序，由用户自己挑；直达只是可选筛选
    var directOnly by remember(routes) { mutableStateOf(false) }
    val visible = if (directOnly && hasDirect) directRoutes else routes

    var selectedKey by remember(routes) { mutableStateOf<String?>(null) }
    // 展开详情：同时只展开一条
    var expandedKey by remember(routes) { mutableStateOf<String?>(null) }
    var fullscreenPoint by remember { mutableStateOf<MapPoint?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val resolvedKey = selectedKey ?: visible.firstOrNull()?.let { Scorer.dedupeKey(it.route) }
    val selectedRoute = visible.firstOrNull { Scorer.dedupeKey(it.route) == resolvedKey }?.route
        ?: visible.firstOrNull()?.route
    // 把当前选中方案交给上层：标题栏右侧小地图与全屏地图使用
    LaunchedEffect(selectedRoute) { onSelectedRouteChange(selectedRoute) }

    Column(Modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.routes_origin_to_dest, originLabel, destLabel),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        if (fromCache) {
            Text(
                text = stringResource(R.string.cache_hit_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 4.dp),
            )
        }

        if (hasDirect && routes.size > directRoutes.size) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = !directOnly,
                    onClick = { directOnly = false },
                    label = { Text(stringResource(R.string.routes_filter_all, routes.size)) },
                )
                FilterChip(
                    selected = directOnly,
                    onClick = { directOnly = true },
                    label = { Text(stringResource(R.string.routes_filter_direct, directRoutes.size)) },
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(visible, key = { Scorer.dedupeKey(it.route) }) { scored ->
                val key = Scorer.dedupeKey(scored.route)
                RouteCard(
                    scored = scored,
                    selected = key == resolvedKey,
                    expanded = key == expandedKey,
                    originLabel = originLabel,
                    destLabel = destLabel,
                    onClick = {
                        selectedKey = key
                        // 再点一次收起，点别的自动切换到那条
                        val nextExpanded = if (expandedKey == key) null else key
                        expandedKey = nextExpanded
                        if (nextExpanded != null) {
                            val index = visible.indexOfFirst { Scorer.dedupeKey(it.route) == key }
                            if (index >= 0) {
                                scope.launch { listState.animateScrollToItem(index) }
                            }
                        }
                    },
                    onShowMap = { fullscreenPoint = it },
                    onLongClick = {
                        selectedKey = key
                        onShare(scored)
                    },
                )
            }
        }
    }

    fullscreenPoint?.let { point ->
        MapFullscreenDialog(
            title = point.name.ifBlank { stringResource(R.string.map_view) },
            onDismiss = { fullscreenPoint = null },
        ) {
            PointMapView(
                route = selectedRoute,
                point = point.location,
                title = point.name,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RouteCard(
    scored: ScoredRoute,
    selected: Boolean,
    expanded: Boolean,
    originLabel: String,
    destLabel: String,
    onClick: () -> Unit,
    onShowMap: (MapPoint) -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    /** 导出分享图模式：禁用交互、去掉动画、展开全部详情并隐藏「收起/展开」行 */
    exportMode: Boolean = false,
) {
    val route = scored.route
    val context = LocalContext.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (exportMode) Modifier
                else Modifier.combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
            ),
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
            modifier = Modifier
                .padding(14.dp)
                .then(if (exportMode) Modifier else Modifier.animateContentSize()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = durationText(context, route.durationS),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = transfersText(context, route.transfers),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
                Spacer(Modifier.weight(1f))
                TransportBadge(transportKind(route))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = context.getString(R.string.routes_fare, formatFare(route.fareYuan)),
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
                            text = tagText(context, tag),
                            highlight = tag == PlanTag.RECOMMENDED,
                            warn = tag == PlanTag.HAS_TAXI,
                        )
                    }
                }
            }

            SegmentBar(route)

            Row {
                MetaText(
                    context.getString(
                        R.string.routes_card_walk,
                        distanceText(context, route.walkDistanceM),
                    )
                )
                if (route.rideDistanceM > 0) {
                    MetaText(
                        context.getString(
                            R.string.routes_card_ride,
                            distanceText(context, route.rideDistanceM),
                        )
                    )
                }
                MetaText(
                    context.getString(
                        R.string.routes_card_legs,
                        route.legs.count { it.onBoard },
                    )
                )
            }

            if (expanded) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                )
                RouteLegDetails(
                    route = route,
                    originLabel = originLabel,
                    destLabel = destLabel,
                    onShowMap = onShowMap,
                    exportMode = exportMode,
                )
            }

            if (!exportMode) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        text = stringResource(
                            if (expanded) R.string.routes_card_collapse else R.string.routes_card_expand
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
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
private fun MapFullscreenDialog(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            content()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.map_close))
                }
            }
        }
    }
}

@Composable
private fun TransportBadge(kind: TransportKind) {
    val color = when (kind) {
        TransportKind.METRO -> LegColors.Subway
        TransportKind.BUS -> LegColors.Bus
        TransportKind.METRO_BUS -> LegColors.Transfer
        TransportKind.TRAIN -> LegColors.Transfer
        TransportKind.WALK -> LegColors.Walk
    }
    val label = stringResource(
        when (kind) {
            TransportKind.METRO -> R.string.transport_metro
            TransportKind.BUS -> R.string.transport_bus
            TransportKind.METRO_BUS -> R.string.transport_metro_bus
            TransportKind.TRAIN -> R.string.transport_train
            TransportKind.WALK -> R.string.transport_walk
        }
    )
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        when (kind) {
            TransportKind.METRO, TransportKind.TRAIN ->
                TransportGlyph(R.drawable.ic_transport_metro, color)
            TransportKind.BUS -> TransportGlyph(R.drawable.ic_transport_bus, color)
            TransportKind.METRO_BUS -> {
                TransportGlyph(R.drawable.ic_transport_metro, color)
                TransportGlyph(R.drawable.ic_transport_bus, color)
            }
            TransportKind.WALK -> TransportGlyph(R.drawable.ic_transport_walk, color)
        }
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun TransportGlyph(resId: Int, color: Color) {
    Icon(
        painter = painterResource(resId),
        contentDescription = null,
        tint = color,
        modifier = Modifier.size(12.dp),
    )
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

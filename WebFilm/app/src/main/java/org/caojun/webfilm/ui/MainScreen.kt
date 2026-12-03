package org.caojun.webfilm.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import org.caojun.webfilm.R
import org.caojun.webfilm.model.NavItem
import org.caojun.webfilm.model.VideoLine
import org.caojun.webfilm.web.BrowserController
import org.caojun.player.PlaybackMethodDialog
import org.caojun.player.PlayerDownloads
import org.caojun.player.PlayerType
import org.caojun.player.history.HistoryEntry
import org.caojun.player.history.formatDuration
import org.caojun.widgets.bottomnav.BottomNavBar
import org.caojun.widgets.bottomnav.BottomNavDefaults
import org.caojun.widgets.bottomnav.BottomNavItem

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(controller: BrowserController, onExit: () -> Unit) {
    val configuration = LocalConfiguration.current
    // 每个栏目至少 50dp，再留给「我的」
    val maxNavTabs = ((configuration.screenWidthDp / 50).coerceIn(3, 10) - 1).coerceAtLeast(1)
    val bottomItems = remember(
        controller.navItems,
        controller.navOrder,
        controller.navSelected,
        maxNavTabs,
    ) {
        controller.bottomNavItems(maxNavTabs)
    }

    fun homeItem(): NavItem? = bottomItems.firstOrNull()

    var selectedPath by remember { mutableStateOf(homeItem()?.path ?: "/index.html") }
    var showMine by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showLines by remember { mutableStateOf(false) }
    var historyEntry by remember { mutableStateOf<HistoryEntry?>(null) }
    var searchResult by remember { mutableStateOf(false) }

    // 一个栏目都没勾选：主界面显示常驻搜索页，WebView 不请求站点
    val navEmpty = controller.navReady && bottomItems.isEmpty()
    val showSearchHome = navEmpty && !searchResult

    LaunchedEffect(navEmpty) {
        if (!navEmpty) searchResult = false
    }

    val navigationBarInset = WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
    val contentBottomInset = BottomNavDefaults.ContentHeight + navigationBarInset

    LaunchedEffect(maxNavTabs, controller.navItems) {
        controller.limitNavSelection(maxNavTabs)
    }

    LaunchedEffect(controller.navReady, contentBottomInset) {
        controller.setContentBottomInset(
            if (controller.navReady) contentBottomInset.value else 0f
        )
    }

    // 重新勾选栏目后加载第一个，或在栏目变化时回退到第一个勾选栏目
    LaunchedEffect(bottomItems) {
        if (bottomItems.isEmpty()) return@LaunchedEffect
        if (bottomItems.none { it.path == selectedPath }) {
            val first = bottomItems.first()
            selectedPath = first.path
            controller.loadTab(first.path)
        }
    }

    val currentLabel = bottomItems.firstOrNull { it.path == selectedPath }?.label
        ?: bottomItems.firstOrNull()?.label
        ?: "首页"

    fun select(item: NavItem) {
        val target = controller.tabUrl(item.path)
        val currentUrl = controller.webView.url.orEmpty()
        showMine = false
        selectedPath = item.path
        if (!currentUrl.startsWith(target)) {
            controller.loadTab(item.path)
        } else {
            controller.webView.scrollTo(0, 0)
        }
    }

    fun resetToHome() {
        homeItem()?.let { selectedPath = it.path }
    }

    BackHandler {
        val home = homeItem()
        when {
            controller.isFullscreen -> controller.exitFullscreen()
            showSearch -> showSearch = false
            historyEntry != null -> historyEntry = null
            showLines -> showLines = false
            showMine -> showMine = false
            navEmpty && searchResult -> {
                // 搜索结果页回到搜索首页，其他网页先回退
                val url = controller.webView.url.orEmpty()
                if (url.contains("/search/") || !controller.goBack()) {
                    searchResult = false
                }
            }
            controller.goBack() -> Unit
            home != null && selectedPath != home.path -> select(home)
            else -> onExit()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BrowserTopBar(
                controller = controller,
                showMine = showMine,
                searchHome = showSearchHome,
                currentLabel = currentLabel,
                onBack = {
                    val url = controller.webView.url.orEmpty()
                    when {
                        // 搜索模式下第一页就是搜索结果页，直接回搜索首页，避免退到 about:blank
                        navEmpty && searchResult && url.contains("/search/") ->
                            searchResult = false
                        !controller.goBack() && navEmpty && searchResult ->
                            searchResult = false
                    }
                },
                onSearch = { showSearch = true },
                onLines = {
                    if (controller.lines.isEmpty()) {
                        controller.toast("还没解析到视频地址，请稍后再点")
                    } else {
                        showLines = true
                    }
                },
            )
        },
        bottomBar = {
            AnimatedVisibility(
                visible = controller.navReady,
                enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
                exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom),
            ) {
                BottomNavBar(
                    items = if (navEmpty) {
                        listOf(
                            BottomNavItem(
                                value = SEARCH_VALUE,
                                label = "搜索",
                                icon = painterResource(R.drawable.ic_search),
                            ),
                            BottomNavItem(
                                value = MINE_VALUE,
                                label = "我的",
                                icon = painterResource(R.drawable.ic_person),
                            ),
                        )
                    } else {
                        bottomItems.map { item ->
                            BottomNavItem(
                                value = item.path,
                                label = item.label,
                                icon = painterResource(navIconRes(item.iconKey)),
                            )
                        } + BottomNavItem(
                            value = MINE_VALUE,
                            label = "我的",
                            icon = painterResource(R.drawable.ic_person),
                        )
                    },
                    selected = when {
                        showMine -> MINE_VALUE
                        navEmpty -> SEARCH_VALUE
                        else -> selectedPath
                    },
                    onSelected = { value ->
                        when (value) {
                            MINE_VALUE -> showMine = true
                            // 保留上一次的搜索结果页；只有没搜索过时才显示搜索首页
                            SEARCH_VALUE -> showMine = false
                            else -> controller.navItems
                                .firstOrNull { it.path == value }
                                ?.let { select(it) }
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = controller.overlayAlpha),
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding()),
        ) {
            AndroidView(
                factory = { controller.webView },
                modifier = Modifier.fillMaxSize(),
                update = { view ->
                    view.visibility =
                        if (showMine || showSearchHome) View.INVISIBLE else View.VISIBLE
                },
            )
            if (showSearchHome) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    SearchHome(
                        modifier = Modifier.padding(
                            bottom = if (controller.navReady) contentBottomInset else 0.dp,
                        ),
                        onSearch = { keyword ->
                            searchResult = true
                            controller.search(keyword)
                        },
                    )
                }
            }
            if (showMine) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                bottom = if (controller.navReady) contentBottomInset else 0.dp,
                            ),
                    ) {
                        MineScreen(
                            controller = controller,
                            maxNavTabs = maxNavTabs,
                            onOpenHistory = { entry ->
                                // Media3 / 外部播放器是独立 Activity：保留「我的」页面，
                                // 返回时只是关闭播放器；网页播放才需要切到 WebView
                                val nativePlayer =
                                    entry.lastPlayer == "media3" || entry.lastPlayer == "external"
                                if (!nativePlayer || entry.videoUrl.isBlank()) {
                                    showMine = false
                                }
                                controller.openHistory(entry)
                            },
                            onLongPressHistory = { entry -> historyEntry = entry },
                            onOpenEpisode = { entry, episodeKey ->
                                val hasVideo = entry.episodes[episodeKey]
                                    ?.videoUrl
                                    ?.isNotBlank() == true
                                if (!hasVideo) showMine = false
                                controller.openEpisode(entry, episodeKey)
                            },
                            onOpenPath = { path ->
                                controller.navItems.firstOrNull { it.path == path }?.let { select(it) }
                            },
                            onOpenWeb = {
                                showMine = false
                                resetToHome()
                            },
                        )
                    }
                }
            }
        }
    }

    if (showSearch) {
        SearchDialog(
            onDismiss = { showSearch = false },
            onSearch = { keyword ->
                showSearch = false
                showMine = false
                resetToHome()
                controller.search(keyword)
            },
        )
    }

    if (showLines) {
        LinesSheet(
            controller = controller,
            onLineSelected = { line ->
                when (controller.playerPreferences.defaultPlayer) {
                    PlayerType.MEDIA3 -> controller.openWithMedia3(line)
                    PlayerType.EXTERNAL -> {
                        controller.setCurrentPlayer("external")
                        controller.openExternally(line)
                    }
                    PlayerType.WEB -> controller.setCurrentPlayer("web")
                }
                showLines = false
            },
            onDismiss = { showLines = false },
        )
    }

    historyEntry?.let { entry ->
        PlaybackMethodDialog(
            title = "继续观看",
            subtitle = "${entry.title} · ${entry.episodeName}",
            progressText = if (entry.durationMs > 0L) {
                "上次看到 ${formatDuration(entry.positionMs)} / ${formatDuration(entry.durationMs)}"
            } else {
                null
            },
            hasVideo = entry.videoUrl.isNotBlank(),
            onDismiss = { historyEntry = null },
            onWeb = {
                historyEntry = null
                showMine = false
                controller.openHistoryInWeb(entry)
            },
            onMedia3 = {
                historyEntry = null
                controller.openHistoryWithMedia3(entry)
            },
            onExternal = {
                historyEntry = null
                controller.openHistoryExternally(entry)
            },
            onCopy = {
                historyEntry = null
                controller.copyHistoryUrl(entry)
            },
        )
    }
}

private const val MINE_VALUE = "__mine__"
private const val SEARCH_VALUE = "__search__"



@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserTopBar(
    controller: BrowserController,
    showMine: Boolean,
    searchHome: Boolean,
    currentLabel: String,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onLines: () -> Unit,
) {
    Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                actionIconContentColor = MaterialTheme.colorScheme.onSurface,
            ),
            navigationIcon = {
                if (!showMine && !searchHome) {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron_left),
                            contentDescription = "返回",
                        )
                    }
                }
            },
            title = {
                Text(
                    text = when {
                        showMine -> "我的"
                        searchHome -> stringResource(R.string.app_name)
                        else -> controller.pageTitle.ifBlank { currentLabel }
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            actions = {
                if (!showMine && !searchHome) {
                    IconButton(onClick = onSearch) {
                        Icon(painterResource(R.drawable.ic_search), contentDescription = "搜索")
                    }
                    IconButton(onClick = { controller.reload() }) {
                        Icon(painterResource(R.drawable.ic_refresh), contentDescription = "刷新")
                    }
                    if (controller.isPlayingPage) {
                        IconButton(onClick = onLines) {
                            Icon(painterResource(R.drawable.ic_playlist), contentDescription = "视频线路")
                        }
                    }
                }
            },
        )
        if (!showMine && !searchHome && controller.progress in 1..99) {
            LinearProgressIndicator(
                progress = { controller.progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
        }
    }
}

@Composable
private fun SearchHome(
    onSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var keyword by remember { mutableStateOf("") }
    val rootFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    // 常驻搜索页：让根布局先拿到焦点，避免输入框自动聚焦、弹出键盘
    LaunchedEffect(Unit) {
        rootFocus.requestFocus()
    }

    fun submit() {
        val query = keyword.trim()
        if (query.isEmpty()) return
        keyboard?.hide()
        onSearch(query)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(rootFocus)
            .focusable()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        focusManager.clearFocus()
                        keyboard?.hide()
                    },
                )
            }
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "输入片名或演员，搜索影视资源",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = keyword,
            onValueChange = { keyword = it },
            singleLine = true,
            placeholder = { Text("输入片名或演员") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = { submit() },
            ),
            trailingIcon = {
                IconButton(onClick = { submit() }) {
                    Icon(painterResource(R.drawable.ic_search), contentDescription = "搜索")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SearchDialog(
    onDismiss: () -> Unit,
    onSearch: (String) -> Unit,
) {
    var keyword by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("搜索影片") },
        text = {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                singleLine = true,
                placeholder = { Text("输入片名或演员") },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        },
        confirmButton = {
            TextButton(
                enabled = keyword.isNotBlank(),
                onClick = { onSearch(keyword.trim()) },
            ) {
                Text("搜索")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LinesSheet(
    controller: BrowserController,
    onLineSelected: (VideoLine) -> Unit,
    onDismiss: () -> Unit,
) {
    val lines = controller.lines
    val context = controller.webView.context
    var pendingLine by remember { mutableStateOf<VideoLine?>(null) }

    fun enqueueDownload(line: VideoLine) {
        PlayerDownloads.setReferer(context, controller.settings.baseUrl)
        PlayerDownloads.enqueue(
            context,
            url = line.url,
            title = controller.pageTitle,
            episode = line.name,
        )
        controller.toast("已加入下载")
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        pendingLine?.let { line -> enqueueDownload(line) }
        pendingLine = null
    }

    fun startDownload(line: VideoLine) {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingLine = line
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            enqueueDownload(line)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Text("视频线路", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                "选择一集，再选择用哪种方式播放。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 480.dp),
        ) {
            items(lines, key = { it.url }) { line ->
                ListItem(
                    headlineContent = {
                        Text(line.name + if (line.current) "  · 当前" else "")
                    },
                    supportingContent = {
                        Text(
                            line.url.substringAfter("://").substringBefore("/"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingContent = {
                        IconButton(
                            onClick = {
                                val context = controller.webView.context
                                PlayerDownloads.setReferer(context, controller.settings.baseUrl)
                                PlayerDownloads.enqueue(
                                    context,
                                    url = line.url,
                                    title = controller.pageTitle,
                                    episode = line.name,
                                )
                                controller.toast("已加入下载")
                            },
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_arrow_down),
                                contentDescription = "下载",
                            )
                        }
                    },
                    modifier = Modifier.clickable { onLineSelected(line) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}



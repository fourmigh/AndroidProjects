package org.caojun.webfilm.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.caojun.player.PlaybackMethodDialog
import org.caojun.player.PlayerDownloads
import org.caojun.player.history.HistoryEntry
import org.caojun.player.history.formatDuration
import org.caojun.webfilm.R
import org.caojun.webfilm.model.NavItem
import org.caojun.webfilm.model.VideoLine
import org.caojun.webfilm.web.BrowserController
import org.caojun.webfilm.web.SiteRoute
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

    var selectedPath by remember { mutableStateOf(bottomItems.firstOrNull()?.path ?: "/index.html") }
    var showMine by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showLines by remember { mutableStateOf(false) }
    var historyEntry by remember { mutableStateOf<HistoryEntry?>(null) }

    val navEmpty = controller.navReady && bottomItems.isEmpty()
    val showSearchHome = !showMine && controller.route is SiteRoute.Home

    val navigationBarInset = WindowInsets.navigationBars
        .asPaddingValues()
        .calculateBottomPadding()
    val contentBottomInset = BottomNavDefaults.ContentHeight + navigationBarInset

    // 栏目变化时回退到第一个勾选栏目
    LaunchedEffect(bottomItems, showMine, controller.route) {
        if (bottomItems.isEmpty() || showMine) return@LaunchedEffect
        val current = controller.route
        if (current is SiteRoute.Category && bottomItems.any { it.path == current.path }) {
            selectedPath = current.path
            return@LaunchedEffect
        }
        if (bottomItems.none { it.path == selectedPath }) {
            val first = bottomItems.first()
            selectedPath = first.path
            controller.selectTab(first.path)
        }
    }

    val currentLabel = bottomItems.firstOrNull { it.path == selectedPath }?.label
        ?: bottomItems.firstOrNull()?.label
        ?: "首页"

    fun select(item: NavItem) {
        showMine = false
        selectedPath = item.path
        val current = controller.route
        if (current !is SiteRoute.Category || current.path != item.path) {
            controller.selectTab(item.path)
        }
    }

    BackHandler {
        val home = bottomItems.firstOrNull()
        when {
            showSearch -> showSearch = false
            historyEntry != null -> historyEntry = null
            showLines -> showLines = false
            showMine -> showMine = false
            controller.handleBack() -> Unit
            home != null && selectedPath != home.path -> select(home)
            else -> onExit()
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
            ),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BrowserTopBar(
                controller = controller,
                showMine = showMine,
                searchHome = showSearchHome,
                currentLabel = currentLabel,
                onBack = { controller.handleBack() },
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
                            SEARCH_VALUE -> {
                                showMine = false
                                controller.showSearchHome()
                            }
                            else -> controller.navItems
                                .firstOrNull { it.path == value }
                                ?.let { select(it) }
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = controller.overlayAlpha),
                )
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            val top = innerPadding.calculateTopPadding()
            val bottom = innerPadding.calculateBottomPadding()
            val pagePadding = PaddingValues(
                start = 14.dp,
                top = top + 4.dp,
                end = 14.dp,
                bottom = bottom + 8.dp,
            )
            when {
                showMine -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = if (controller.navReady) contentBottomInset else 0.dp),
                    ) {
                        MineScreen(
                            controller = controller,
                            maxNavTabs = maxNavTabs,
                            topPadding = top,
                            onOpenHistory = { entry ->
                                val hasVideo = entry.videoUrl.isNotBlank() ||
                                    entry.episodes[entry.episodeKey]?.videoUrl?.isNotBlank() == true
                                if (!hasVideo) {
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
                                controller.showSearchHome()
                            },
                        )
                    }
                }
                showSearchHome -> {
                    SearchHome(
                        controller = controller,
                        modifier = Modifier.fillMaxSize(),
                        topPadding = top,
                        bottomPadding = if (controller.navReady) contentBottomInset else 0.dp,
                        onSearch = { keyword -> controller.search(keyword) },
                    )
                }
                controller.route is SiteRoute.Detail -> {
                    SiteDetailView(
                        controller = controller,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = pagePadding,
                    )
                }
                else -> {
                    SiteCardsView(
                        controller = controller,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = pagePadding,
                    )
                }
            }

            if (!showMine && controller.isPageLoading) {
                LoadingOverlay(controller.loadingGlassOpacity)
            }
        }
    }

    if (showSearch) {
        SearchDialog(
            onDismiss = { showSearch = false },
            onSearch = { keyword ->
                showSearch = false
                showMine = false
                controller.search(keyword)
            },
        )
    }

    if (showLines) {
        LinesSheet(
            controller = controller,
            onLineSelected = { line ->
                controller.playLine(line)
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
            hasVideo = entry.videoUrl.isNotBlank() ||
                entry.episodes[entry.episodeKey]?.videoUrl?.isNotBlank() == true,
            onDismiss = { historyEntry = null },
            onMedia3 = {
                historyEntry = null
                controller.openHistoryWithMedia3(entry)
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

@Composable
private fun LoadingOverlay(opacity: Float) {
    val alpha = (0.06f + 0.80f * opacity.coerceIn(0f, 1f))
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = alpha))
            .pointerInput(Unit) {
                detectTapGestures { }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(color = Color.White)
            Text(
                text = "正在加载…",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.95f),
            )
        }
    }
}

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
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val titleText = when {
        showMine -> "我的"
        searchHome -> stringResource(R.string.app_name)
        else -> controller.pageTitle.ifBlank { currentLabel }
    }
    val showNavActions = !showMine && !searchHome
    Column(
        modifier = Modifier.background(
            if (landscape) {
                MaterialTheme.colorScheme.surface.copy(alpha = controller.overlayAlpha)
            } else {
                Color.Transparent
            }
        ),
    ) {
        if (landscape) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (controller.canGoBack && !showMine) {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron_left),
                            contentDescription = "返回",
                        )
                    }
                }
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp),
                )
                if (showNavActions) {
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
            }
        } else {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(
                        alpha = controller.overlayAlpha
                    ),
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                navigationIcon = {
                    if (controller.canGoBack && !showMine) {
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
                        text = titleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (showNavActions) {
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
        }
    }
}

@Composable
private fun SearchHome(
    controller: BrowserController,
    onSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp,
) {
    var keyword by remember { mutableStateOf("") }
    var fieldFocused by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val scrollState = rememberScrollState()
    val snapshot = controller.lastFrameSnapshot
    val frameBitmap = controller.lastFrameBitmap
    val hasFrame = snapshot != null && frameBitmap != null
    val frameImage = remember(frameBitmap) { frameBitmap?.asImageBitmap() }
    val hintText = snapshot?.let { snap ->
        val title = snap.title.ifBlank { "上次观看" }
        if (snap.episodeName.isBlank()) {
            "点击空白处继续播放：$title · ${formatDuration(snap.positionMs)}"
        } else {
            "点击空白处继续播放：$title · ${snap.episodeName} · ${formatDuration(snap.positionMs)}"
        }
    }
    val hintPill: @Composable (Modifier) -> Unit = { pillModifier ->
        if (hintText != null) {
            Box(
                modifier = pillModifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(50),
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = hintText,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    // 常驻搜索页：让根布局先拿到焦点，避免输入框自动聚焦、弹出键盘
    LaunchedEffect(Unit) {
        rootFocus.requestFocus()
    }

    fun hideKeyboard() {
        focusManager.clearFocus()
        keyboard?.hide()
    }

    fun submit() {
        val query = keyword.trim()
        if (query.isEmpty()) return
        hideKeyboard()
        onSearch(query)
    }

    fun handleBlankTap() {
        if (fieldFocused) {
            // 键盘还在时第一次点空白只收起键盘，不触发续播
            hideKeyboard()
        } else if (hasFrame) {
            hideKeyboard()
            controller.resumeLastPlayback()
        } else {
            hideKeyboard()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(rootFocus)
            .focusable()
            .pointerInput(hasFrame, fieldFocused) {
                detectTapGestures(onTap = { handleBlankTap() })
            },
    ) {
        if (frameImage != null && snapshot != null) {
            LastFrameBackdrop(
                image = frameImage,
                averageLuminance = snapshot.averageLuminance,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.background),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topPadding)
                .padding(bottom = if (fieldFocused) 0.dp else bottomPadding)
                .imePadding()
                .then(if (landscape && fieldFocused) Modifier.verticalScroll(scrollState) else Modifier)
                .padding(
                    horizontal = 24.dp,
                    vertical = if (landscape) 8.dp else 0.dp,
                ),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black.copy(alpha = if (hasFrame) 0.36f else 0.24f))
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(18.dp),
                    )
                    .pointerInput(fieldFocused) {
                        detectTapGestures(
                            onTap = {
                                if (fieldFocused) hideKeyboard()
                            },
                        )
                    }
                    .padding(
                        horizontal = 20.dp,
                        vertical = if (landscape) 12.dp else 20.dp,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = if (landscape) {
                        MaterialTheme.typography.titleLarge
                    } else {
                        MaterialTheme.typography.headlineMedium
                    },
                    color = Color.White,
                )
                Spacer(Modifier.height(if (landscape) 2.dp else 6.dp))
                Text(
                    text = "输入片名或演员，搜索影视资源",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.86f),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(if (landscape) 10.dp else 16.dp))
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = TextStyle(color = Color.White),
                    placeholder = {
                        Text("输入片名或演员", color = Color.White.copy(alpha = 0.55f))
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = MaterialTheme.colorScheme.primary,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.28f),
                        focusedContainerColor = Color.Black.copy(alpha = 0.36f),
                        unfocusedContainerColor = Color.Black.copy(alpha = 0.36f),
                        focusedPlaceholderColor = Color.White.copy(alpha = 0.55f),
                        unfocusedPlaceholderColor = Color.White.copy(alpha = 0.55f),
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = { submit() },
                    ),
                    trailingIcon = {
                        IconButton(onClick = { submit() }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = "搜索",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { fieldFocused = it.isFocused },
                )
            }
            if (landscape && snapshot != null && hasFrame && !fieldFocused) {
                Spacer(Modifier.height(8.dp))
                hintPill(Modifier)
            }
        }

        if (!landscape && snapshot != null && hasFrame) {
            hintPill(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 24.dp)
                    .padding(bottom = bottomPadding + 16.dp)
            )
        }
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
    val context = LocalContext.current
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
                "选择一集，使用内置播放器播放。",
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
                        IconButton(onClick = { startDownload(line) }) {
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

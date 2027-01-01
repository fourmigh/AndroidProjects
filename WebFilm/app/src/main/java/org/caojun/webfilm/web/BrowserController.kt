package org.caojun.webfilm.web

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.caojun.webfilm.BuildConfig
import org.caojun.webfilm.data.SettingsStore
import org.caojun.webfilm.model.NavItem
import org.caojun.webfilm.model.VideoLine
import org.caojun.webfilm.sync.HistorySyncManager
import org.caojun.player.LastPlaybackSnapshot
import org.caojun.player.PlayerDownloads
import org.caojun.player.PlayerEpisode
import org.caojun.player.PlayerLastFrameStore
import org.caojun.player.PlayerLauncher
import org.caojun.player.PlayerOverlaySettings
import org.caojun.player.PlayerVideoCache
import org.caojun.player.PlayerPreferences
import org.caojun.player.PlayerProgressBus
import org.caojun.player.PlayerProgressListener
import org.caojun.player.PlayerRepairBus
import org.caojun.player.PlayerRepairRequest
import org.caojun.player.history.EpisodeProgress
import org.caojun.player.history.EpisodeSeed
import org.caojun.player.history.HistoryEntry
import org.caojun.player.history.HistorySnapshot
import org.caojun.player.history.HistoryStore
import org.caojun.player.history.SeriesMemberSeed
import org.caojun.series.SeriesResolver
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 应用核心：原生站点浏览、栏目、历史、播放器/下载联动等全部业务状态。
 * 浏览站点只通过 [SiteClient] 请求并解析 HTML，不再使用 WebView。
 */
class BrowserController(private val activity: ComponentActivity) {

    val settings = SettingsStore(activity)
    val playerPreferences = PlayerPreferences(activity)
    private val historyStore = HistoryStore(activity)

    var history by mutableStateOf(historyStore.visibleEntries())
        private set
    val historySync: HistorySyncManager = HistorySyncManager(activity, this)
    private val lastFrameStore = PlayerLastFrameStore(activity.applicationContext)
    private val lastFrameScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lastFrameJob: Job? = null
    var lastFrameSnapshot by mutableStateOf<LastPlaybackSnapshot?>(null)
        private set
    var lastFrameBitmap by mutableStateOf<Bitmap?>(null)
        private set

    private val initialNav = loadNav()
    private val hadNavCache = settings.navCacheBase == settings.baseUrl &&
        settings.navCacheJson.isNotBlank() &&
        parseNav(settings.navCacheJson).size >= 3
    var navItems by mutableStateOf(initialNav)
        private set
    var navReady by mutableStateOf(hadNavCache)
        private set
    var overlayAlpha by mutableStateOf(settings.overlayAlpha)
        private set
    var loadingGlassOpacity by mutableStateOf(settings.loadingGlassOpacity)
        private set
    var navOrder by mutableStateOf(loadNavOrder())
        private set
    var navSelected by mutableStateOf(loadNavSelected())
        private set
    var navSelectionTouched by mutableStateOf(settings.navSelectionTouched)
        private set
    var pageTitle by mutableStateOf("")
        private set

    // ---------------------------------------------------------------- 原生浏览状态
    var route by mutableStateOf<SiteRoute>(SiteRoute.Home)
        private set
    var cards by mutableStateOf<List<SiteVideoCard>>(emptyList())
        private set
    var cardsLoading by mutableStateOf(false)
        private set
    var cardsError by mutableStateOf<String?>(null)
        private set
    var nextPagePath by mutableStateOf<String?>(null)
        private set
    var cardsLoadingMore by mutableStateOf(false)
        private set
    var detail by mutableStateOf<SiteDetail?>(null)
        private set
    var detailLoading by mutableStateOf(false)
        private set
    var detailError by mutableStateOf<String?>(null)
        private set
    var lines by mutableStateOf<List<VideoLine>>(emptyList())
        private set
    var canGoBack by mutableStateOf(false)
        private set
    /** 当前详情页对应的完整历史记录（包括已隐藏条目），用于在选集上显示观看进度。 */
    var detailWatch by mutableStateOf<HistoryEntry?>(null)
        private set
    /** 保留当前页面并在上方显示加载层，等新数据准备好后再切换。 */
    var isPageLoading by mutableStateOf(false)
        private set

    val isPlayingPage: Boolean
        get() = route is SiteRoute.Detail

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null
    private val loadToken = AtomicLong(0)
    private val backStack = mutableListOf<SiteRoute>()
    private var lastAutoDownloadAt = 0L
    private val identifiedSeries = mutableSetOf<String>()
    private val seriesResolver by lazy {
        SeriesResolver(activity.applicationContext, BuildConfig.TMDB_API_KEY)
    }

    init {
        PlayerOverlaySettings.update(settings.overlayAlpha)
        PlayerRepairBus.repair = { request, callback ->
            repairEpisode(request, callback)
        }
        PlayerProgressBus.listener = object : PlayerProgressListener {
            override fun onProgress(
                key: String,
                episodeKey: String,
                episodeName: String,
                positionMs: Long,
                durationMs: Long,
            ) {
                historyStore.unhide(key)
                historyStore.updateProgress(
                    key = key,
                    episodeKey = episodeKey,
                    episodeName = episodeName,
                    positionMs = positionMs,
                    durationMs = durationMs,
                )
                refreshHistory()
            }

            override fun onVideoUrl(key: String, videoUrl: String, episodeKey: String) {
                historyStore.setVideoUrl(key, videoUrl, episodeKey)
                refreshHistory()
            }

            override fun onEpisodeChanged(
                key: String,
                episodeKey: String,
                episodeName: String,
            ) {
                historyStore.setCurrentEpisode(key, episodeKey, episodeName)
                refreshHistory()
                autoDownloadOnWifi(force = true)
            }
        }
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { PlayerDownloads.reconcile(activity.applicationContext) }
        }
        PlayerLastFrameStore.onChanged = {
            activity.runOnUiThread { refreshLastFrame() }
        }
        refreshLastFrame()
        if (hadNavCache) normalizeNavConfig()
        if (!navReady) {
            scope.launch {
                delay(NAV_TIMEOUT_MS)
                if (!navReady) {
                    if (navItems.isEmpty()) navItems = fallbackNav()
                    navReady = true
                }
            }
        }
        val start = orderedNavItems().firstOrNull { navSelected.contains(it.path) }
        if (start != null) {
            loadCategory(start.path, start.label, push = false)
        } else {
            route = SiteRoute.Home
        }
        scope.launch { refreshNavFromSite() }
    }

    // ---------------------------------------------------------------- 原生路由与加载

    private suspend fun refreshNavFromSite() {
        val items = SiteClient.navItems(settings.baseUrl)
        if (items.isEmpty()) return
        navReady = true
        val serialized = navToJson(items)
        if (serialized != settings.navCacheJson || settings.navCacheBase != settings.baseUrl) {
            settings.saveNav(settings.baseUrl, serialized)
        }
        if (items != navItems) {
            navItems = items
        }
        normalizeNavConfig()
        if (route is SiteRoute.Home) {
            val start = orderedNavItems().firstOrNull { navSelected.contains(it.path) }
            if (start != null) {
                loadCategory(start.path, start.label, push = false)
            }
        }
    }

    fun tabUrl(path: String): String = settings.baseUrl.trimEnd('/') + path

    fun showSearchHome() {
        loadJob?.cancel()
        loadJob = null
        loadToken.incrementAndGet()
        backStack.clear()
        isPageLoading = false
        cards = emptyList()
        cardsError = null
        cardsLoading = false
        nextPagePath = null
        cardsLoadingMore = false
        detail = null
        detailWatch = null
        detailError = null
        detailLoading = false
        lines = emptyList()
        pageTitle = ""
        route = SiteRoute.Home
        updateBackState()
    }

    fun loadCategory(path: String, title: String, push: Boolean = true) {
        loadCards(
            target = SiteRoute.Category(path, title),
            title = title,
            push = push,
            fetch = { SiteClient.categoryPage(settings.baseUrl, path) },
        )
    }

    private fun loadCards(
        target: SiteRoute,
        title: String,
        push: Boolean,
        fetch: suspend () -> Pair<List<SiteVideoCard>, String?>,
    ) {
        loadJob?.cancel()
        val token = loadToken.incrementAndGet()
        isPageLoading = true
        cardsLoading = true
        cardsLoadingMore = false
        loadJob = scope.launch {
            val result = runCatching { fetch() }.getOrNull()
            if (loadToken.get() != token) return@launch
            if (push && route != target) {
                backStack.add(route)
            }
            route = target
            pageTitle = title
            detailWatch = null
            detail = null
            detailError = null
            detailLoading = false
            lines = emptyList()
            nextPagePath = result?.second
            if (result == null || result.first.isEmpty()) {
                cards = emptyList()
                cardsError = "没有找到内容，请稍后重试"
            } else {
                cards = result.first
                cardsError = null
            }
            cardsLoading = false
            isPageLoading = false
            updateBackState()
            if (result?.second != null) {
                prefetchNextPage()
            }
        }
    }

    /** 自动预加载下一页（提前取数据并追加，不显示“加载更多”按钮）。 */
    fun prefetchNextPage() {
        val path = nextPagePath ?: return
        if (cardsLoadingMore || cardsLoading) return
        cardsLoadingMore = true
        val token = loadToken.get()
        scope.launch {
            val page = runCatching { SiteClient.categoryPage(settings.baseUrl, path) }.getOrNull()
            if (loadToken.get() != token) return@launch
            cardsLoadingMore = false
            if (page == null) return@launch
            nextPagePath = page.second
            val seen = cards.map { it.id }.toMutableSet()
            val appended = page.first.filter { seen.add(it.id) }
            if (appended.isNotEmpty()) cards = cards + appended
        }
    }

    fun search(keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
        loadCards(
            target = SiteRoute.Search(trimmed),
            title = "搜索：$trimmed",
            push = true,
            fetch = {
                SiteClient.search(settings.baseUrl, trimmed) to null
            },
        )
    }

    fun reload() {
        when (val current = route) {
            is SiteRoute.Category -> loadCategory(current.path, current.title, push = false)
            is SiteRoute.Search -> {
                loadCards(
                    target = current,
                    title = "搜索：${current.keyword}",
                    push = false,
                    fetch = { SiteClient.search(settings.baseUrl, current.keyword) to null },
                )
            }
            is SiteRoute.Detail -> loadDetail(current.card, push = false)
            is SiteRoute.Home -> scope.launch { refreshNavFromSite() }
        }
    }

    fun goBack(): Boolean {
        val previous = backStack.removeLastOrNull() ?: return false
        when (previous) {
            is SiteRoute.Home -> showSearchHome()
            is SiteRoute.Category -> loadCategory(previous.path, previous.title, push = false)
            is SiteRoute.Search -> {
                loadCards(
                    target = previous,
                    title = "搜索：${previous.keyword}",
                    push = false,
                    fetch = { SiteClient.search(settings.baseUrl, previous.keyword) to null },
                )
            }
            is SiteRoute.Detail -> loadDetail(previous.card, push = false)
        }
        return true
    }

    fun handleBack(): Boolean {
        if (isPageLoading) {
            loadJob?.cancel()
            loadJob = null
            isPageLoading = false
            cardsLoading = false
            cardsLoadingMore = false
            return true
        }
        return goBack()
    }

    private fun updateBackState() {
        canGoBack = backStack.isNotEmpty()
    }

    fun openDetail(card: SiteVideoCard) {
        loadDetail(card, push = true)
    }

    fun openDetailFromURL(url: String, title: String = "") {
        val videoId = Regex("/p/(\\d+)").find(url)?.groupValues?.getOrNull(1) ?: return
        val sid = Regex("/p/\\d+/(\\d+)").find(url)?.groupValues?.getOrNull(1) ?: "0"
        val card = SiteVideoCard(
            videoId = videoId,
            sid = sid,
            title = title.ifEmpty { pageTitle },
            posterUrl = null,
            quality = "",
            baseUrl = settings.baseUrl,
        )
        openDetail(card)
    }

    private fun loadDetail(card: SiteVideoCard, push: Boolean) {
        loadJob?.cancel()
        val token = loadToken.incrementAndGet()
        isPageLoading = true
        detailLoading = true
        detailError = null
        loadJob = scope.launch {
            val parsed = SiteClient.detail(card, settings.baseUrl)
            if (loadToken.get() != token) return@launch
            val target = SiteRoute.Detail(card)
            if (push && route != target) {
                backStack.add(route)
            }
            route = target
            pageTitle = card.title
            detailLoading = false
            isPageLoading = false
            if (parsed == null) {
                detail = null
                detailWatch = null
                detailError = "详情加载失败，请稍后重试"
                lines = emptyList()
                updateBackState()
                return@launch
            }
            detail = parsed
            pageTitle = parsed.title
            lines = parsed.lines
            detailError = null
            refreshDetailWatch()
            updateBackState()
        }
    }

    /** 修改网站域名并回到首页。 */
    fun changeBaseUrl(baseUrl: String) {
        settings.baseUrl = baseUrl
        settings.clearNav()
        navItems = fallbackNav()
        navOrder = emptyList()
        navSelected = emptySet()
        navSelectionTouched = false
        settings.navSelectionTouched = false
        navReady = false
        showSearchHome()
        scope.launch { refreshNavFromSite() }
    }

    fun selectTab(path: String) {
        val item = orderedNavItems().firstOrNull { it.path == path } ?: return
        backStack.clear()
        loadCategory(path, item.label, push = false)
    }

    fun returnToWebHome() {
        if (route is SiteRoute.Home) {
            val first = orderedNavItems().firstOrNull { navSelected.contains(it.path) }
            if (first != null) selectTab(first.path)
        }
    }

    fun toast(message: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        activity.runOnUiThread {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
    }

    fun copyToClipboard(text: String) {
        val manager = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("视频地址", text))
    }

    // ---------------------------------------------------------------- 历史记录

    private fun effectiveVideoUrl(entry: HistoryEntry): String {
        if (entry.videoUrl.isNotBlank()) return entry.videoUrl
        return entry.episodes[entry.episodeKey]?.videoUrl.orEmpty()
    }

    private fun isLocallyCompleted(url: String): Boolean {
        if (url.isBlank()) return false
        val status = runCatching { PlayerDownloads.status(activity, url) }.getOrNull()
        return status is PlayerDownloads.DownloadStatus.Completed
    }

    fun refreshHistory() {
        history = historyStore.visibleEntries()
        refreshDetailWatch()
    }

    private fun refreshDetailWatch() {
        val current = route as? SiteRoute.Detail ?: run {
            detailWatch = null
            return
        }
        val key = historyTarget(current.card.pageUrl).first
        detailWatch = historyStore.load().firstOrNull { it.key == key }
    }

    fun detailProgress(line: VideoLine): EpisodeProgress? {
        val entry = detailWatch ?: return null
        if (line.id.isNotEmpty()) {
            entry.episodes[line.id]?.let { return it }
        }
        if (line.name.isNotEmpty()) {
            return entry.episodes.values.firstOrNull { it.episodeName == line.name }
        }
        return null
    }

    fun detailIsLastWatched(line: VideoLine): Boolean {
        val entry = detailWatch ?: return false
        if (line.id.isNotEmpty() && entry.episodeKey == line.id) return true
        val progress = detailProgress(line) ?: return false
        return progress.updatedAt > 0 &&
            progress.episodeName == line.name &&
            entry.episodes[entry.episodeKey]?.episodeName == line.name
    }

    fun detailResumeLine(lines: List<VideoLine>): VideoLine? {
        if (lines.isEmpty()) return null
        val entry = detailWatch
        if (entry != null && entry.episodeKey.isNotEmpty()) {
            lines.firstOrNull { it.id == entry.episodeKey }?.let { return it }
            val name = entry.episodes[entry.episodeKey]?.episodeName
            if (!name.isNullOrBlank()) {
                lines.firstOrNull { it.name == name }?.let { return it }
            }
        }
        return lines.firstOrNull { it.current } ?: lines.first()
    }

    fun detailHasProgress(line: VideoLine): Boolean {
        val progress = detailProgress(line) ?: return false
        return progress.positionMs > 0 || progress.durationMs > 0
    }

    fun removeHistory(key: String) {
        historyStore.load().firstOrNull { it.key == key }?.let { deleteLocalVideos(it) }
        historyStore.hide(key)
        if (lastFrameSnapshot?.historyKey == key) clearLastFrame()
        refreshHistory()
    }

    private fun deleteLocalVideos(entry: HistoryEntry) {
        val urls = buildSet {
            if (entry.videoUrl.isNotBlank()) add(entry.videoUrl)
            entry.episodes.values.forEach { episode ->
                if (episode.videoUrl.isNotBlank()) add(episode.videoUrl)
                episode.sources.forEach { source ->
                    if (source.videoUrl.isNotBlank()) add(source.videoUrl)
                }
            }
        }
        urls.forEach { url ->
            runCatching { PlayerDownloads.remove(activity, PlayerDownloads.idFor(url)) }
        }
    }

    fun clearHistory() {
        runCatching { PlayerDownloads.clearAll(activity) }
        PlayerVideoCache.clear()
        historyStore.hideAll()
        clearLastFrame()
        refreshHistory()
    }

    // ---------------------------------------------------------------- 播放

    fun openHistory(entry: HistoryEntry) {
        val latest = historyStore.load().firstOrNull { it.key == entry.key } ?: entry
        autoDownloadOnWifi(force = true)
        if (effectiveVideoUrl(latest).isBlank()) {
            if (latest.url.isNotBlank()) {
                openDetailFromURL(latest.url, latest.title)
            }
            return
        }
        openHistoryWithMedia3(latest)
    }

    /** 从历史里直接打开某一集：优先 Media3，没有地址时回播放页。 */
    fun openEpisode(entry: HistoryEntry, episodeKey: String) {
        val latest = historyStore.load().firstOrNull { it.key == entry.key } ?: entry
        val episode = latest.episodes[episodeKey] ?: return
        if (needsSourceRepair(latest, episodeKey, episode) &&
            !isLocallyCompleted(episode.videoUrl)
        ) {
            repairEpisode(
                PlayerRepairRequest(
                    historyKey = latest.key,
                    episodeKey = episodeKey,
                    title = latest.title,
                    episodeName = episode.episodeName,
                ),
            ) { success ->
                if (!success) toast("没有可用线路")
            }
            return
        }
        historyStore.updatePage(
            latest.key,
            episode.url,
            episodeKey,
            episode.episodeName,
        )
        refreshHistory()
        autoDownloadOnWifi(force = true)
        if (episode.videoUrl.isNotBlank()) {
            val startMs = if (episode.durationMs > 0L &&
                episode.positionMs > episode.durationMs - 30_000L
            ) {
                0L
            } else {
                episode.positionMs
            }
            historyStore.setLastPlayer(latest.key, "media3")
            refreshHistory()
            ensureDownload(
                url = episode.videoUrl,
                title = latest.title,
                episode = episode.episodeName,
            )
            PlayerLauncher.launchMedia3(
                context = activity,
                url = episode.videoUrl,
                title = latest.title,
                episodeName = episode.episodeName.ifBlank { latest.title },
                historyKey = latest.key,
                episodeKey = episodeKey,
                referer = settings.baseUrl,
                startMs = startMs,
                episodes = episodeList(latest),
                titleAlpha = settings.overlayAlpha,
            )
        } else if (episode.url.isNotBlank()) {
            openDetailFromURL(episode.url, latest.title)
        }
    }

    fun openHistoryWithMedia3(entry: HistoryEntry) {
        val videoUrl = effectiveVideoUrl(entry)
        if (videoUrl.isBlank()) {
            toast("这条记录还没有视频地址，请先播放一次")
            return
        }
        val episode = entry.episodes[entry.episodeKey]
        if (episode != null && needsSourceRepair(entry, entry.episodeKey, episode) &&
            !isLocallyCompleted(videoUrl)
        ) {
            repairEpisode(
                PlayerRepairRequest(
                    historyKey = entry.key,
                    episodeKey = entry.episodeKey,
                    title = entry.title,
                    episodeName = episode.episodeName,
                ),
            ) { success ->
                if (!success) toast("没有可用线路")
            }
            return
        }
        historyStore.setLastPlayer(entry.key, "media3")
        historyStore.setVideoUrl(entry.key, videoUrl, entry.episodeKey)
        refreshHistory()
        ensureDownload(
            url = videoUrl,
            title = entry.title,
            episode = entry.episodeName,
        )
        autoDownloadOnWifi(force = true)
        val startMs = if (entry.durationMs > 0L &&
            entry.positionMs > entry.durationMs - 30_000L
        ) {
            0L
        } else {
            entry.positionMs
        }
        PlayerLauncher.launchMedia3(
            context = activity,
            url = videoUrl,
            title = entry.title,
            episodeName = entry.episodeName.ifBlank { entry.title },
            historyKey = entry.key,
            episodeKey = entry.episodeKey,
            referer = settings.baseUrl,
            startMs = startMs,
            episodes = episodeList(entry),
            titleAlpha = settings.overlayAlpha,
        )
    }

    fun downloadLine(line: VideoLine) {
        if (line.url.isBlank()) return
        runCatching {
            PlayerDownloads.setReferer(activity, settings.baseUrl)
            PlayerDownloads.enqueue(
                activity,
                url = line.url,
                title = pageTitle.ifBlank { line.name },
                episode = line.name,
            )
        }
        toast("已加入下载")
    }

    fun copyHistoryUrl(entry: HistoryEntry) {
        val videoUrl = effectiveVideoUrl(entry)
        if (videoUrl.isBlank()) {
            toast("这条记录还没有视频地址")
            return
        }
        copyToClipboard(videoUrl)
        toast("视频链接已复制")
    }

    private fun episodePageUrl(videoId: String, sid: String, line: VideoLine): String {
        val root = settings.baseUrl.trimEnd('/')
        val episodeId = line.id.ifEmpty { "0" }
        return "$root/p/$videoId/$sid/$episodeId"
    }

    fun playLine(line: VideoLine) {
        val currentDetail = detail
        if (currentDetail == null) {
            toast("请先打开影片详情")
            return
        }
        val pageUrl = episodePageUrl(currentDetail.videoId, currentDetail.sid, line)
        openWithMedia3At(line, pageUrl)
    }

    /** 用 Media3 / ExoPlayer 播放当前线路，进度写入同一份观看历史。 */
    fun openWithMedia3(line: VideoLine) = playLine(line)

    /** 按指定播放页地址打开 Media3。 */
    private fun openWithMedia3At(line: VideoLine, pageUrl: String) {
        val (key, epKey) = historyTarget(pageUrl)
        val isSeries = key.startsWith(SERIES_PREFIX)
        val storedName = historyStore.load().firstOrNull { it.key == key }
            ?.episodes
            ?.get(epKey)
            ?.episodeName
        // 系列电影用电影名，不用页面线路名「HD中字」。
        val displayName = if (isSeries) {
            storedName?.ifBlank { line.name } ?: line.name
        } else {
            line.name
        }
        rememberPlayChoice(
            key = key,
            videoUrl = line.url,
            pageUrl = pageUrl,
            episodeId = epKey,
            episodeName = displayName,
        )
        // 只有真正开始播放时才预填整部剧的选集，单纯浏览详情不写历史。
        val currentDetail = detail
        if (currentDetail != null && historyTarget(currentDetail.pageUrl).first == key) {
            seedEpisodes(key, currentDetail.pageUrl, currentDetail.lines)
            refreshHistory()
            if (!isSeries) {
                identifySeries(key, currentDetail.title)
            }
        }
        val latest = historyStore.load().firstOrNull { it.key == key }
        val saved = latest?.episodes?.get(epKey)
        val startMs = if (saved != null && saved.durationMs > 0L &&
            saved.positionMs > saved.durationMs - 30_000L
        ) {
            0L
        } else {
            saved?.positionMs ?: 0L
        }
        val entryTitle = latest?.title
            ?: pageTitle.ifBlank { displayName }
        ensureDownload(
            url = line.url,
            title = entryTitle,
            episode = displayName,
        )
        PlayerLauncher.launchMedia3(
            context = activity,
            url = line.url,
            title = if (isSeries) {
                entryTitle
            } else {
                pageTitle.ifBlank { displayName }
            },
            episodeName = displayName,
            historyKey = key,
            episodeKey = epKey,
            referer = settings.baseUrl,
            startMs = startMs,
            episodes = playlistForHistoryKey(key),
            titleAlpha = settings.overlayAlpha,
        )
        autoDownloadOnWifi(force = true)
    }

    /** 记住某部剧的播放器选择和视频地址；条目不存在时补一条。 */
    private fun rememberPlayChoice(
        key: String,
        videoUrl: String,
        pageUrl: String,
        episodeId: String = "",
        episodeName: String,
    ) {
        val epKey = episodeId.ifBlank { episodeKey(pageUrl) }
        historyStore.unhide(key)
        val entry = historyStore.load().firstOrNull { it.key == key }
        val displayName = if (key.startsWith(SERIES_PREFIX)) {
            entry?.episodes?.get(epKey)?.episodeName?.ifBlank { episodeName } ?: episodeName
        } else {
            episodeName
        }
        if (entry != null) {
            historyStore.updatePage(
                key = key,
                url = pageUrl,
                episodeKey = epKey,
                episodeName = displayName,
            )
            historyStore.setLastPlayer(key, "media3")
            historyStore.setVideoUrl(key, videoUrl, epKey)
        } else {
            historyStore.record(
                HistoryEntry(
                    key = key,
                    title = pageTitle.ifBlank { displayName },
                    url = pageUrl,
                    updatedAt = System.currentTimeMillis(),
                    episodeName = displayName,
                    episodeKey = epKey,
                    videoUrl = videoUrl,
                    lastPlayer = "media3",
                )
            )
        }
        refreshHistory()
    }

    fun removeEpisode(key: String, episodeKey: String) {
        historyStore.removeEpisode(key, episodeKey)
        refreshHistory()
    }

    /**
     * 当前播放集必须先有下载任务，并设为最高优先级。
     * 没任务时创建；暂停/失败的任务保留状态，交给播放器等待页处理。
     */
    private fun ensureDownload(url: String, title: String, episode: String) {
        if (url.isBlank()) return
        runCatching { PlayerDownloads.setReferer(activity, settings.baseUrl) }
        val existingId = runCatching {
            PlayerDownloads.findId(activity, url, title, episode)
        }.getOrNull()
        val id = existingId ?: run {
            PlayerDownloads.enqueue(activity, url, title, episode)
            PlayerDownloads.idFor(url)
        }
        runCatching { PlayerDownloads.focus(activity, id) }
        // DownloadService 是异步的，稍后再提升一次，保证新任务能插队。
        CoroutineScope(Dispatchers.IO).launch {
            delay(500)
            runCatching { PlayerDownloads.focus(activity, id) }
        }
    }

    /** 是否需要重新搜索站点源：系列电影的源已失效，或下载任务失败。 */
    private fun needsSourceRepair(
        entry: HistoryEntry,
        episodeKey: String,
        episode: EpisodeProgress,
    ): Boolean {
        if (entry.seriesId <= 0 || !entry.key.startsWith(SERIES_PREFIX)) return false
        if (isLocallyCompleted(episode.videoUrl)) return false
        if (episode.sourceInvalid) return true
        if (episode.videoUrl.isBlank()) return false
        val status = runCatching {
            PlayerDownloads.status(activity, episode.videoUrl)
        }.getOrNull()
        return status is PlayerDownloads.DownloadStatus.Failed
    }

    /** 重新搜索同一部电影的候选源，验证后替换历史并重新播放。 */
    private fun repairEpisode(
        request: PlayerRepairRequest,
        callback: (Boolean) -> Unit,
    ) {
        CoroutineScope(Dispatchers.IO).launch {
            val success = runCatching {
                val entry = historyStore.load()
                    .firstOrNull { it.key == request.historyKey }
                    ?: return@runCatching false
                if (entry.seriesId <= 0 || !entry.key.startsWith(SERIES_PREFIX)) {
                    return@runCatching false
                }
                val episode = entry.episodes[request.episodeKey]
                    ?: return@runCatching false
                val query = episode.episodeName.ifBlank { request.episodeName }
                if (query.isBlank()) return@runCatching false
                val pick = SiteMovieSearcher.pick(settings.baseUrl, query, query)
                    ?: return@runCatching false
                val candidate = pick.candidate
                val videoUrl = pick.videoUrl
                if (!pick.playable || videoUrl == null) {
                    historyStore.setEpisodeInvalid(
                        key = entry.key,
                        episodeKey = request.episodeKey,
                        invalid = true,
                    )
                    activity.runOnUiThread { refreshHistory() }
                    return@runCatching false
                }
                val oldUrl = episode.videoUrl
                val sameSource = videoUrl == oldUrl &&
                    candidate.videoId == request.episodeKey
                if (!sameSource) {
                    historyStore.replaceEpisodeSource(
                        key = entry.key,
                        oldEpisodeKey = request.episodeKey,
                        newEpisodeKey = candidate.videoId,
                        pageUrl = candidate.pageUrl,
                        videoUrl = videoUrl,
                        episodeName = episode.episodeName.ifBlank { candidate.title },
                        order = episode.order,
                        qualityRank = candidate.qualityRank,
                        invalid = false,
                    )
                } else {
                    historyStore.setEpisodeInvalid(
                        key = entry.key,
                        episodeKey = request.episodeKey,
                        invalid = false,
                    )
                }
                if (oldUrl.isNotBlank()) {
                    runCatching {
                        PlayerDownloads.remove(
                            activity,
                            PlayerDownloads.idFor(oldUrl),
                        )
                    }
                    delay(500)
                }
                runCatching {
                    PlayerDownloads.setReferer(activity, settings.baseUrl)
                    PlayerDownloads.enqueue(
                        activity,
                        videoUrl,
                        entry.title,
                        episode.episodeName.ifBlank { candidate.title },
                    )
                    PlayerDownloads.focus(
                        activity,
                        PlayerDownloads.idFor(videoUrl),
                    )
                }
                activity.runOnUiThread {
                    refreshHistory()
                    val latest = historyStore.load()
                        .firstOrNull { it.key == entry.key }
                        ?: return@runOnUiThread
                    val newEpisode = latest.episodes[candidate.videoId]
                        ?: return@runOnUiThread
                    PlayerLauncher.launchMedia3(
                        context = activity,
                        url = videoUrl,
                        title = latest.title,
                        episodeName = newEpisode.episodeName,
                        historyKey = latest.key,
                        episodeKey = candidate.videoId,
                        referer = settings.baseUrl,
                        startMs = newEpisode.positionMs,
                        episodes = episodeList(latest),
                        titleAlpha = settings.overlayAlpha,
                    )
                }
                true
            }.getOrDefault(false)
            activity.runOnUiThread { callback(success) }
        }
    }

    /** WiFi 下自动下载所有剧的当前集和下一集。 */
    fun autoDownloadOnWifi(force: Boolean = false) {
        if (!playerPreferences.autoDownloadOnWifi) return
        if (!isWifiConnected()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastAutoDownloadAt < 5_000L) return
        lastAutoDownloadAt = now
        val entries = historyStore.visibleEntries()
        if (entries.isEmpty()) return
        PlayerDownloads.setReferer(activity, settings.baseUrl)
        CoroutineScope(Dispatchers.IO).launch {
            val existing = runCatching { PlayerDownloads.ids(activity) }
                .getOrDefault(emptySet())
            for (entry in entries) {
                // 系列电影按写入顺序（上映顺序）；普通剧集按集名数字。
                val episodes = if (entry.seriesId > 0) {
                    entry.episodes.entries.sortedBy { it.value.order }
                } else {
                    entry.episodes.entries.sortedBy {
                        episodeOrder(it.key, it.value)
                    }
                }
                val currentIndex = episodes.indexOfFirst {
                    it.key == entry.episodeKey
                }
                if (currentIndex < 0) continue
                val targets = buildList {
                    add(episodes[currentIndex])
                    episodes.getOrNull(currentIndex + 1)?.let { add(it) }
                }
                for ((_, episode) in targets) {
                    if (episode.videoUrl.isBlank()) continue
                    val id = PlayerDownloads.idFor(episode.videoUrl)
                    if (id in existing) continue
                    PlayerDownloads.enqueue(
                        activity,
                        url = episode.videoUrl,
                        title = entry.title,
                        episode = episode.episodeName,
                    )
                }
            }
        }
    }

    private fun isWifiConnected(): Boolean {
        val manager = activity.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun episodeOrder(
        episodeKey: String,
        episode: EpisodeProgress,
    ): Long {
        val nameNumber = Regex("\\d+")
            .find(episode.episodeName)
            ?.value
            ?.toLongOrNull()
        return nameNumber ?: episodeKey.toLongOrNull() ?: Long.MAX_VALUE
    }

    private fun episodeList(entry: HistoryEntry): List<PlayerEpisode> {
        // 系列电影按写入顺序（上映顺序）；普通剧集按集名数字。
        val items = if (entry.seriesId > 0 && entry.key.startsWith(SERIES_PREFIX)) {
            entry.episodes.entries.sortedBy { it.value.order }
        } else {
            entry.episodes.entries.sortedBy { episodeOrder(it.key, it.value) }
        }
        return items.mapNotNull { (key, episode) ->
            if (episode.videoUrl.isBlank()) {
                null
            } else {
                PlayerEpisode(
                    key = key,
                    name = episode.episodeName,
                    url = episode.videoUrl,
                    historyKey = entry.key,
                )
            }
        }
    }

    /** 播放某条历史时，尽量把同系列的其它电影也放进播放列表。 */
    private fun playlistForHistoryKey(key: String): List<PlayerEpisode> =
        historyStore.load().firstOrNull { it.key == key }
            ?.let { episodeList(it) }
            ?: emptyList()

    /** 异步识别电影所属系列，查出系列里每部电影在站点上的地址，合并进历史。 */
    fun identifySeries(key: String, title: String) {
        if (title.isBlank()) return
        val existing = historyStore.load().firstOrNull { it.key == key } ?: return
        if (existing.seriesId > 0) return
        if (!identifiedSeries.add(key)) return
        CoroutineScope(Dispatchers.IO).launch {
            val series = runCatching { seriesResolver.resolve(title) }.getOrNull()
            if (series == null) return@launch
            val base = settings.baseUrl.trimEnd('/')
            val members = mutableListOf<SeriesMemberSeed>()
            var watchedTargetVideoId = ""
            val watchedTitle = normalizeSeriesTitle(title)
            series.movies.forEachIndexed { index, movie ->
                val pick = SiteMovieSearcher.pick(
                    base,
                    movie.title,
                    movie.originalTitle,
                ) ?: return@forEachIndexed
                val candidate = pick.candidate
                members.add(
                    SeriesMemberSeed(
                        videoId = candidate.videoId,
                        sid = candidate.sid,
                        title = movie.title.ifBlank { candidate.title },
                        order = index,
                        pageUrl = candidate.pageUrl,
                        qualityRank = candidate.qualityRank,
                        invalid = !pick.playable,
                        videoUrl = pick.videoUrl.orEmpty(),
                    )
                )
                if (watchedTitle.isNotBlank() &&
                    (normalizeSeriesTitle(movie.title) == watchedTitle ||
                        normalizeSeriesTitle(movie.originalTitle) == watchedTitle)
                ) {
                    watchedTargetVideoId = candidate.videoId
                }
            }
            if (members.isEmpty()) {
                historyStore.setSeries(key, series.tmdbId, series.name)
                activity.runOnUiThread { refreshHistory() }
                return@launch
            }
            val seriesKey = historyStore.upsertSeriesEntry(
                seriesId = series.tmdbId,
                seriesName = series.name,
                members = members,
                watchedKey = key,
                watchedTargetVideoId = watchedTargetVideoId,
            )
            activity.runOnUiThread { refreshHistory() }

            // 个别候选解析不到直链时再补一次；已失效的源不预填。
            members.filter { !it.invalid && it.videoUrl.isBlank() }.forEach { member ->
                val videoUrl = PlayPageResolver.resolve(
                    baseUrl = base,
                    videoId = member.videoId,
                    sid = member.sid,
                ) ?: return@forEach
                historyStore.fillVideoUrl(seriesKey, videoUrl, member.videoId)
                activity.runOnUiThread { refreshHistory() }
            }
            // m3u8 补齐后再检查一次：第一次识别系列时也能自动下载下一部。
            autoDownloadOnWifi(force = true)
        }
    }

    private fun normalizeSeriesTitle(text: String): String =
        text.lowercase()
            .replace(Regex("""[\s:：·\-—_\[\]【】()（）]"""), "")
            .trim()

    // ---------------------------------------------------------------- 最后画面与搜索页续播

    /** 重新读取退出播放器时保存的最后画面快照和截图。 */
    fun refreshLastFrame() {
        lastFrameJob?.cancel()
        lastFrameJob = lastFrameScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val snapshot = lastFrameStore.loadSnapshot() ?: return@withContext null
                val bitmap = lastFrameStore.loadBitmap() ?: return@withContext null
                snapshot to bitmap
            }
            if (loaded == null) {
                lastFrameSnapshot = null
                lastFrameBitmap = null
                return@launch
            }
            val (snapshot, bitmap) = loaded
            val exists = historyStore.load().any { it.key == snapshot.historyKey }
            if (!exists) {
                withContext(Dispatchers.IO) { lastFrameStore.clear() }
                lastFrameSnapshot = null
                lastFrameBitmap = null
            } else {
                lastFrameSnapshot = snapshot
                lastFrameBitmap = bitmap
            }
        }
    }

    /** 从搜索页背景点击续播：按最后退出时的快照打开对应历史条目的那一集。 */
    fun resumeLastPlayback() {
        val snapshot = lastFrameSnapshot ?: return
        val latest = historyStore.load().firstOrNull { it.key == snapshot.historyKey }
        if (latest == null) {
            clearLastFrame()
            return
        }
        val epKey = snapshot.episodeKey
        if (epKey.isNotBlank() && latest.episodes.containsKey(epKey)) {
            openEpisode(latest, epKey)
        } else {
            openHistory(latest)
        }
    }

    private fun clearLastFrame() {
        lastFrameSnapshot = null
        lastFrameBitmap = null
        lastFrameScope.launch {
            withContext(Dispatchers.IO) { lastFrameStore.clear() }
        }
    }

    // ---------------------------------------------------------------- 局域网历史同步

    fun historyForSync(): HistorySnapshot = historyStore.snapshot()

    fun encodeHistorySnapshot(snapshot: HistorySnapshot): String =
        historyStore.encodeSnapshot(snapshot)

    fun decodeHistorySnapshot(raw: String): HistorySnapshot? =
        historyStore.decodeSnapshot(raw)

    /** 本地历史版本号，每次保存/删除/清空/合并都会自增。 */
    fun historyVersion(): Long = historyStore.changeVersion

    /** 合并另一端的历史快照并刷新界面列表。 */
    fun mergeHistoryFromSync(remote: HistorySnapshot): HistorySnapshot {
        val merged = historyStore.mergeRemote(remote)
        refreshHistory()
        val snap = lastFrameSnapshot
        if (snap != null && historyStore.load().none { it.key == snap.historyKey }) {
            clearLastFrame()
        }
        return merged
    }

    // ---------------------------------------------------------------- 栏目配置

    /** 读取失败时的兜底：只保留「首页」和「我的」，不展示可能过期的写死栏目。 */
    private fun fallbackNav(): List<NavItem> = listOf(
        NavItem("首页", "/index.html", "home"),
    )

    private fun loadNav(): List<NavItem> {
        val cached = settings.navCacheJson
        if (settings.navCacheBase == settings.baseUrl && cached.isNotBlank()) {
            val items = parseNav(cached)
            if (items.size >= 3) return items
        }
        return fallbackNav()
    }

    fun orderedNavItems(): List<NavItem> {
        val byPath = navItems.associateBy { it.path }
        val ordered = navOrder.mapNotNull { byPath[it] }
        val remaining = navItems.filter { it.path !in navOrder }
        return ordered + remaining
    }

    fun bottomNavItems(maxTabs: Int): List<NavItem> =
        orderedNavItems()
            .filter { navSelected.contains(it.path) }
            .take(maxTabs)

    fun updateOverlayAlpha(value: Float) {
        overlayAlpha = value.coerceIn(0f, 1f)
        PlayerOverlaySettings.update(overlayAlpha)
    }

    fun persistOverlayAlpha() {
        settings.overlayAlpha = overlayAlpha
    }

    fun updateLoadingGlassOpacity(value: Float) {
        loadingGlassOpacity = value.coerceIn(0f, 1f)
    }

    fun persistLoadingGlassOpacity() {
        settings.loadingGlassOpacity = loadingGlassOpacity
    }

    fun toggleNav(path: String, checked: Boolean, maxTabs: Int) {
        if (checked) {
            if (navSelected.size >= maxTabs) {
                toast("当前屏幕最多显示 $maxTabs 个栏目")
                return
            }
            navSelected = navSelected + path
        } else {
            navSelected = navSelected - path
        }
        navSelectionTouched = true
        settings.navSelectionTouched = true
        settings.saveNavConfig(navOrder, navSelected)
    }

    fun applyNavOrder(paths: List<String>) {
        if (paths == navOrder) return
        navOrder = paths
        navSelectionTouched = true
        settings.navSelectionTouched = true
        settings.saveNavConfig(navOrder, navSelected)
    }

    private fun loadNavOrder(): List<String> =
        settings.navOrder.split('\n').filter { it.isNotBlank() }

    private fun loadNavSelected(): Set<String> =
        settings.navSelected.split('\n').filter { it.isNotBlank() }.toSet()

    /** 网页栏目更新后，保留用户的顺序和勾选；首次读取时不自动勾选。 */
    private fun normalizeNavConfig() {
        val paths = navItems.map { it.path }
        val pathSet = paths.toSet()

        val order = (navOrder.filter { it in pathSet } + paths.filter { it !in navOrder })
            .distinct()
        val selected = navSelected.filter { it in pathSet }.toSet()

        if (order != navOrder) navOrder = order
        if (selected != navSelected) navSelected = selected
        settings.saveNavConfig(order, selected)
    }

    private fun parseNav(json: String): List<NavItem> {
        return runCatching {
            val array = JSONArray(json)
            val seen = mutableSetOf<String>()
            val result = mutableListOf<NavItem>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val label = item.optString("name").trim().take(12)
                var path = item.optString("path").trim().take(300)
                if (label.isEmpty() || path.isEmpty()) continue
                if (!path.startsWith("/")) path = "/$path"
                if (!seen.add(path)) continue
                result.add(NavItem(label, path, iconKeyFor(label)))
                if (result.size >= 12) break
            }
            result
        }.getOrDefault(emptyList())
    }

    private fun navToJson(items: List<NavItem>): String {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("name", item.label)
                    put("path", item.path)
                }
            )
        }
        return array.toString()
    }

    private fun iconKeyFor(label: String): String = when {
        label.contains("首页") || label.contains("主页") -> "home"
        label.contains("电影") -> "movie"
        label.contains("电视剧") || label.contains("剧集") || label.contains("连续剧") -> "tv"
        label.contains("综艺") -> "variety"
        label.contains("动漫") || label.contains("动画") -> "anime"
        label.contains("短剧") -> "short"
        label.contains("资讯") || label.contains("新闻") -> "news"
        label.contains("专题") -> "star"
        else -> "default"
    }

    private fun seedEpisodes(key: String, pageUrl: String, lines: List<VideoLine>) {
        val sid = Regex("/p/\\d+/(\\d+)")
            .find(pageUrl)
            ?.groupValues
            ?.getOrNull(1)
            .orEmpty()
        val seeds = lines.mapNotNull { line ->
            if (line.id.isBlank() || line.url.isBlank()) return@mapNotNull null
            EpisodeSeed(id = line.id, name = line.name, videoUrl = line.url)
        }
        if (seeds.isEmpty()) return
        historyStore.seedEpisodes(
            key = key,
            title = pageTitle,
            pageUrl = pageUrl,
            sid = sid,
            seeds = seeds,
        )
    }

    private fun recordHistory(url: String, rawTitle: String, episode: String = "") {
        if (!url.contains("/p/")) return
        val title = cleanTitle(rawTitle.ifBlank { pageTitle })
        if (title.isBlank()) return

        val (key, epKey) = historyTarget(url)
        val isSeries = key.startsWith(SERIES_PREFIX)
        val existing = historyStore.load().firstOrNull { it.key == key }

        if (existing != null) {
            val saved = existing.episodes[epKey]
            val nextEpisode = if (isSeries) {
                // 系列电影用电影名作集名，不能用页面上的「HD中字」等线路名。
                saved?.episodeName?.ifBlank { existing.episodeName }.orEmpty()
            } else {
                episode.ifBlank {
                    if (existing.episodeKey == epKey) {
                        existing.episodeName
                    } else {
                        saved?.episodeName.orEmpty()
                    }
                }
            }
            val episodes = existing.episodes.toMutableMap()
            if (saved != null) {
                episodes[epKey] = saved.copy(
                    episodeName = if (isSeries) {
                        saved.episodeName
                    } else {
                        nextEpisode.ifBlank { saved.episodeName }
                    },
                    url = url.ifBlank { saved.url },
                )
            }
            val next = existing.copy(
                title = if (isSeries) existing.title else title,
                url = url,
                episodeName = nextEpisode,
                episodeKey = epKey,
                positionMs = saved?.positionMs ?: 0L,
                durationMs = saved?.durationMs ?: 0L,
                updatedAt = System.currentTimeMillis(),
                videoUrl = currentVideoUrl().ifBlank {
                    saved?.videoUrl ?: if (existing.episodeKey == epKey) {
                        existing.videoUrl
                    } else {
                        ""
                    }
                },
                episodes = episodes,
            )
            if (next != existing) {
                historyStore.record(next)
                refreshHistory()
            }
            // 电影（默认选集）后台识别是否属于某个系列
            if (!isSeries && epKey == "0") identifySeries(key, title)
            return
        }

        historyStore.record(
            HistoryEntry(
                key = key,
                title = title,
                url = url,
                updatedAt = System.currentTimeMillis(),
                episodeName = episode,
                episodeKey = epKey,
                videoUrl = currentVideoUrl(),
            )
        )
        refreshHistory()
        if (epKey == "0") identifySeries(key, title)
    }

    private fun currentVideoUrl(): String =
        lines.firstOrNull { it.current }?.url ?: lines.firstOrNull()?.url ?: ""

    /**
     * 播放页地址 -> (历史 key, 集 key)。
     * 电影系列是一条历史，episodes 的 key 是每部电影的 videoId；
     * 普通剧集的历史 key 是 `p:{videoId}`，集 key 是 URL 里的集索引。
     */
    private fun historyTarget(url: String): Pair<String, String> {
        val videoId = Regex("/p/(\\d+)").find(url)?.groupValues?.getOrNull(1)
            ?: return url to "0"
        val path = Uri.parse(url).path.orEmpty()
        val parts = path.trim('/').split('/')
        val urlEpisodeKey = parts.getOrNull(3)?.takeIf { it.isNotBlank() } ?: "0"
        val seriesKey = historyStore.load().firstOrNull {
            it.key.startsWith(SERIES_PREFIX) &&
                it.seriesId > 0 &&
                it.episodes.containsKey(videoId)
        }?.key
        return if (seriesKey != null) {
            seriesKey to videoId
        } else {
            "p:$videoId" to urlEpisodeKey
        }
    }

    private fun historyKey(url: String): String = historyTarget(url).first

    private fun episodeKey(url: String): String = historyTarget(url).second

    private fun cleanTitle(raw: String?): String {
        var title = raw?.trim().orEmpty()
        if (title.isEmpty()) return ""

        // 播放页标题形如「正在播放《九门2026》-免费高清在线观看/...」
        Regex("正在播放《(.+?)》").find(title)?.let { match ->
            return match.groupValues[1].trim().take(80)
        }

        title = title.substringBefore(" - 茶杯狐")
            .substringBefore("-茶杯狐")
            .substringBefore("_茶杯狐")
            .substringBefore("-免费高清")
            .substringBefore("免费高清在线")
            .trim()
        return title.take(80)
    }

    // ---------------------------------------------------------------- 生命周期

    fun onResume() {
        refreshLastFrame()
        refreshHistory()
    }

    fun onPause() {
    }

    fun onDestroy() {
        historySync.onDestroy()
        PlayerProgressBus.listener = null
        PlayerLastFrameStore.onChanged = null
        scope.cancel()
        lastFrameScope.cancel()
    }

    private companion object {
        const val NAV_TIMEOUT_MS = 3000L
        const val SERIES_PREFIX = "series:"
    }
}

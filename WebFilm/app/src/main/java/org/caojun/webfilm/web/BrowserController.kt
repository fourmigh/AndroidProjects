package org.caojun.webfilm.web

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Message
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebChromeClient.CustomViewCallback
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.caojun.webfilm.BuildConfig
import org.caojun.webfilm.data.SettingsStore
import org.caojun.webfilm.model.NavItem
import org.caojun.webfilm.model.VideoLine
import org.caojun.player.LastPlaybackSnapshot
import org.caojun.player.PlayerLauncher
import org.caojun.player.PlayerDownloads
import org.caojun.player.PlayerLastFrameStore
import org.caojun.player.PlayerEpisode
import org.caojun.player.PlayerOverlaySettings
import org.caojun.player.PlayerPreferences
import org.caojun.player.PlayerProgressBus
import org.caojun.player.PlayerProgressListener
import org.caojun.player.PlayerRepairBus
import org.caojun.player.PlayerRepairRequest
import org.caojun.player.PlayerType
import org.caojun.player.history.EpisodeProgress
import org.caojun.player.history.EpisodeSeed
import org.caojun.player.history.HistoryEntry
import org.caojun.player.history.HistorySnapshot
import org.caojun.player.history.HistoryStore
import org.caojun.player.history.SeriesMemberSeed
import org.caojun.series.SeriesResolver
import org.caojun.webfilm.sync.HistorySyncManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 单 WebView 浏览器控制器。
 *
 * 只加载用户指定的网站；站内链接放行，站外跳转、弹窗、下载全部拦截。
 * 页面里的广告/公告/推广由 [PageInjector] 隐藏。
 */
class BrowserController(private val activity: ComponentActivity) {

    val settings = SettingsStore(activity)
    val playerPreferences = PlayerPreferences(activity)
    private val historyStore = HistoryStore(activity)

    var history by mutableStateOf(historyStore.load())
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
    /** 导航是否已就绪；无缓存时先隐藏底部栏，读到或超时后再显示。 */
    var navReady by mutableStateOf(hadNavCache)
        private set
    var overlayAlpha by mutableStateOf(settings.overlayAlpha)
        private set
    var navOrder by mutableStateOf(loadNavOrder())
        private set
    var navSelected by mutableStateOf(loadNavSelected())
        private set
    var navSelectionTouched by mutableStateOf(settings.navSelectionTouched)
        private set
    var pageTitle by mutableStateOf("")
        private set
    var progress by mutableStateOf(0)
        private set
    var isPlayingPage by mutableStateOf(false)
        private set
    var lines by mutableStateOf<List<VideoLine>>(emptyList())
        private set
    var isFullscreen by mutableStateOf(false)
        private set

    private val allowedRoots = mutableSetOf("1cbh.cc")
    private var pendingHistoryClear = false
    private var contentBottomInsetDp = 0f
    /** 网页点击线路后需要加载目标页、再自动用默认播放器接管的地址。 */
    private var autoPlayUrl: String? = null
    /** 因为打开了 App 播放器而暂停网页，返回时不要自动恢复网页播放。 */
    private var suspendWebMedia = false
    private var lastAutoDownloadAt = 0L
    private val seriesResolver by lazy {
        SeriesResolver(activity.applicationContext, BuildConfig.TMDB_API_KEY)
    }

    private val navTimeoutTask = Runnable {
        if (!navReady) {
            if (navItems.isEmpty()) navItems = fallbackNav()
            navReady = true
        }
    }

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    lateinit var webView: WebView
        private set

    init {
        allowedRoots.add(SettingsStore.rootDomain(settings.baseUrl))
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
                historyStore.updateProgress(
                    key = key,
                    episodeKey = episodeKey,
                    episodeName = episodeName,
                    positionMs = positionMs,
                    durationMs = durationMs,
                )
                history = historyStore.load()
            }

            override fun onLastPlayerChanged(key: String, player: org.caojun.player.PlayerType) {
                historyStore.setLastPlayer(key, player.storedName)
                history = historyStore.load()
            }

            override fun onVideoUrl(key: String, videoUrl: String, episodeKey: String) {
                historyStore.setVideoUrl(key, videoUrl, episodeKey)
                history = historyStore.load()
            }

            override fun onEpisodeChanged(
                key: String,
                episodeKey: String,
                episodeName: String,
            ) {
                historyStore.setCurrentEpisode(key, episodeKey, episodeName)
                history = historyStore.load()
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
        webView = createWebView()
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        if (hadNavCache) normalizeNavConfig()
        if (!navReady) {
            webView.postDelayed(navTimeoutTask, NAV_TIMEOUT_MS)
        }
        val startPath = orderedNavItems().firstOrNull { navSelected.contains(it.path) }?.path
        when {
            startPath != null -> loadTab(startPath)
            // 没有导航缓存时仍需加载一次首页来读取栏目
            navItems.size < 3 -> loadTab("/index.html")
            // 一个栏目都没勾选：不请求站点，主界面显示搜索页
            else -> webView.loadUrl("about:blank")
        }
    }

    // ---------------------------------------------------------------- 公开操作

    /** 某个栏目对应的完整地址。 */
    fun tabUrl(path: String): String = settings.baseUrl.trimEnd('/') + path

    /** 切换栏目：加载分类页，并把该页作为新的返回栈起点。 */
    fun loadTab(path: String) {
        pendingHistoryClear = true
        webView.loadUrl(tabUrl(path))
    }

    fun load(url: String) {
        allowedRoots.add(SettingsStore.rootDomain(url))
        webView.loadUrl(url)
    }

    fun openHistory(entry: HistoryEntry) {
        val latest = historyStore.load().firstOrNull { it.key == entry.key } ?: entry
        autoDownloadOnWifi(force = true)
        when (latest.lastPlayer) {
            "media3" -> if (latest.videoUrl.isNotBlank()) {
                openHistoryWithMedia3(latest)
            } else {
                openHistoryInWeb(latest, rememberPlayer = false)
            }
            "external" -> if (latest.videoUrl.isNotBlank()) {
                openHistoryExternally(latest)
            } else {
                openHistoryInWeb(latest, rememberPlayer = false)
            }
            else -> openHistoryInWeb(latest)
        }
    }

    /** 从历史里直接打开某一集：优先 Media3，没有地址时回网页。 */
    fun openEpisode(entry: HistoryEntry, episodeKey: String) {
        val latest = historyStore.load().firstOrNull { it.key == entry.key } ?: entry
        val episode = latest.episodes[episodeKey] ?: return
        if (needsSourceRepair(latest, episodeKey, episode)) {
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
        history = historyStore.load()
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
            history = historyStore.load()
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
            historyStore.setLastPlayer(latest.key, "web")
            history = historyStore.load()
            load(episode.url)
        }
    }

    fun openHistoryInWeb(entry: HistoryEntry, rememberPlayer: Boolean = true) {
        autoDownloadOnWifi(force = true)
        if (rememberPlayer) {
            historyStore.setLastPlayer(entry.key, "web")
            history = historyStore.load()
        }
        load(entry.url)
    }

    /** 更新当前播放页所属剧集的上次播放器。 */
    fun setCurrentPlayer(player: String) {
        val url = webView.url ?: return
        if (!url.contains("/p/")) return
        historyStore.setLastPlayer(historyTarget(url).first, player)
        history = historyStore.load()
    }

    fun openHistoryWithMedia3(entry: HistoryEntry) {
        if (entry.videoUrl.isBlank()) {
            toast("这条记录还没有视频地址，请先用 App 内播放一次")
            return
        }
        val episode = entry.episodes[entry.episodeKey]
        if (episode != null && needsSourceRepair(entry, entry.episodeKey, episode)) {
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
        historyStore.setVideoUrl(entry.key, entry.videoUrl, entry.episodeKey)
        history = historyStore.load()
        ensureDownload(
            url = entry.videoUrl,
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
            url = entry.videoUrl,
            title = entry.title,
            episodeName = entry.episodeName.ifBlank { entry.title },
            historyKey = entry.key,
            episodeKey = entry.episodeKey,
            referer = settings.baseUrl,
            startMs = startMs,
            episodes = episodeList(entry),
            titleAlpha = settings.overlayAlpha,
        )
        suspendWebMedia = true
        pauseWebVideos()
    }

    fun openHistoryExternally(entry: HistoryEntry) {
        if (entry.videoUrl.isBlank()) {
            toast("这条记录还没有视频地址，请先用 App 内播放一次")
            return
        }
        historyStore.setLastPlayer(entry.key, "external")
        history = historyStore.load()
        autoDownloadOnWifi(force = true)
        openExternally(VideoLine(name = entry.episodeName, url = entry.videoUrl))
    }

    fun copyHistoryUrl(entry: HistoryEntry) {
        if (entry.videoUrl.isBlank()) {
            toast("这条记录还没有视频地址")
            return
        }
        copyToClipboard(entry.videoUrl)
        toast("视频链接已复制")
    }

    /** 手动刷新：绕过缓存重新请求当前页面。 */
    fun reload() {
        val url = webView.url ?: return
        webView.loadUrl(
            url,
            mapOf(
                "Cache-Control" to "no-cache",
                "Pragma" to "no-cache",
            ),
        )
    }

    /** 清除 WebView 的页面和图片缓存。 */
    fun clearWebCache() {
        webView.clearCache(true)
        toast("网页缓存已清除")
    }

    /** 估算 WebView 的 HTTP 缓存占用（字节）。 */
    fun webCacheSize(): Long {
        val dataDir = activity.dataDir
        val dirs = listOf(
            File(activity.cacheDir, "WebView/Default/HTTP Cache"),
            File(dataDir, "app_webview/Default/HTTP Cache"),
            File(dataDir, "app_webview/Default/Code Cache"),
        )
        return dirs.filter { it.exists() }.sumOf { dir ->
            dir.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
        }
    }

    fun goBack(): Boolean {
        if (!webView.canGoBack()) return false
        webView.goBack()
        return true
    }

    fun search(keyword: String) {
        val request = tabUrl("/search/index.html?keyword=" + Uri.encode(keyword))
        webView.loadUrl(request)
    }

    /** 修改网站域名并回到首页。 */
    fun changeBaseUrl(baseUrl: String) {
        settings.baseUrl = baseUrl
        allowedRoots.add(SettingsStore.rootDomain(baseUrl))
        settings.clearNav()
        webView.removeCallbacks(navTimeoutTask)
        navItems = fallbackNav()
        navOrder = emptyList()
        navSelected = emptySet()
        navSelectionTouched = false
        settings.navSelectionTouched = false
        navReady = false
        webView.postDelayed(navTimeoutTask, NAV_TIMEOUT_MS)
        loadTab("/index.html")
    }

    /** 用 Media3 / ExoPlayer 播放当前线路，进度写入同一份观看历史。 */
    fun openWithMedia3(line: VideoLine) {
        val url = webView.url ?: return
        if (!url.contains("/p/")) {
            toast("请在播放页使用")
            return
        }
        openWithMedia3At(line, url)
    }

    /** 按指定播放页地址打开 Media3，供网页点击集数时使用。 */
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
            player = "media3",
            pageUrl = pageUrl,
            episodeId = epKey,
            episodeName = displayName,
        )
        val saved = historyStore.load().firstOrNull { it.key == key }
            ?.episodes
            ?.get(epKey)
        val startMs = saved?.let { progress ->
            if (progress.durationMs > 0L &&
                progress.positionMs > progress.durationMs - 30_000L
            ) {
                0L
            } else {
                progress.positionMs
            }
        } ?: 0L

        ensureDownload(
            url = line.url,
            title = historyStore.load().firstOrNull { it.key == key }?.title
                ?: pageTitle.ifBlank { displayName },
            episode = displayName,
        )
        PlayerLauncher.launchMedia3(
            context = activity,
            url = line.url,
            title = if (isSeries) {
                historyStore.load().firstOrNull { it.key == key }?.title
                    ?: pageTitle.ifBlank { displayName }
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
        suspendWebMedia = true
        pauseWebVideos()
        autoDownloadOnWifi(force = true)
    }

    /** 记住某部剧的播放器选择和视频地址；条目不存在时补一条。 */
    private fun rememberPlayChoice(
        key: String,
        videoUrl: String,
        player: String,
        pageUrl: String,
        episodeId: String = "",
        episodeName: String,
    ) {
        val epKey = episodeId.ifBlank { episodeKey(pageUrl) }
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
            historyStore.setLastPlayer(key, player)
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
                    lastPlayer = player,
                )
            )
        }
        history = historyStore.load()
    }

    /** 调用系统里的外部播放器（MX Player / VLC 等），也用于投屏。 */
    fun openExternally(line: VideoLine) {
        if (PlayerLauncher.launchExternal(activity, line.url)) {
            suspendWebMedia = true
            pauseWebVideos()
            return
        }
        copyToClipboard(line.url)
        toast("没有找到能播放 m3u8 的应用，链接已复制")
    }

    fun copyLine(line: VideoLine) {
        copyToClipboard(line.url)
        toast("视频链接已复制")
    }

    fun removeEpisode(key: String, episodeKey: String) {
        historyStore.removeEpisode(key, episodeKey)
        history = historyStore.load()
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
            kotlinx.coroutines.delay(500)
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
                    activity.runOnUiThread { history = historyStore.load() }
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
                    kotlinx.coroutines.delay(500)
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
                    history = historyStore.load()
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
        if (playerPreferences.defaultPlayer == PlayerType.WEB) return
        if (!isWifiConnected()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastAutoDownloadAt < 5_000L) return
        lastAutoDownloadAt = now
        val entries = historyStore.load()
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

    fun removeHistory(key: String) {
        historyStore.remove(key)
        history = historyStore.load()
        if (lastFrameSnapshot?.historyKey == key) clearLastFrame()
    }

    private val identifiedSeries = mutableSetOf<String>()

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
                activity.runOnUiThread { history = historyStore.load() }
                return@launch
            }
            val seriesKey = historyStore.upsertSeriesEntry(
                seriesId = series.tmdbId,
                seriesName = series.name,
                members = members,
                watchedKey = key,
                watchedTargetVideoId = watchedTargetVideoId,
            )
            activity.runOnUiThread { history = historyStore.load() }

            // 个别候选解析不到直链时再补一次；已失效的源不预填。
            members.filter { !it.invalid && it.videoUrl.isBlank() }.forEach { member ->
                val videoUrl = PlayPageResolver.resolve(
                    baseUrl = base,
                    videoId = member.videoId,
                    sid = member.sid,
                ) ?: return@forEach
                historyStore.fillVideoUrl(seriesKey, videoUrl, member.videoId)
                activity.runOnUiThread { history = historyStore.load() }
            }
            // m3u8 补齐后再检查一次：第一次识别系列时也能自动下载下一部。
            autoDownloadOnWifi(force = true)
        }
    }

    private fun normalizeSeriesTitle(text: String): String =
        text.lowercase()
            .replace(Regex("""[\s:：·\-—_\[\]【】()（）]"""), "")
            .trim()

    fun refreshHistory() {
        history = historyStore.load()
    }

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

    /** 当前历史的完整同步快照。 */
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
        history = historyStore.load()
        val snap = lastFrameSnapshot
        if (snap != null && merged.entries.none { it.key == snap.historyKey }) {
            clearLastFrame()
        }
        return merged
    }

    fun clearHistory() {
        historyStore.clear()
        history = historyStore.load()
        clearLastFrame()
    }

    fun exitFullscreen() {
        val view = customView ?: return
        (view.parent as? ViewGroup)?.removeView(view)
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        isFullscreen = false
        runCatching {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    /** 底部导航栏高度（dp）。页面整体延伸到导航栏后面，用 body 的 padding 让内容能滚上来。 */
    fun setContentBottomInset(dp: Float) {
        if (contentBottomInsetDp == dp) return
        contentBottomInsetDp = dp
        applyContentBottomInset()
    }

    private fun applyContentBottomInset(view: WebView = webView) {
        val value = contentBottomInsetDp
        val script = if (value > 0f) {
            "(function(){if(document.body){document.body.style.setProperty('padding-bottom','${value}px','important');}})();"
        } else {
            "(function(){if(document.body){document.body.style.removeProperty('padding-bottom');}})();"
        }
        view.evaluateJavascript(script, null)
    }

    fun toast(message: String) {
        if (activity.isFinishing || activity.isDestroyed) return
        activity.runOnUiThread {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
        }
    }

    // ------------------------------------------------------------ WebView 装配

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val wv = WebView(activity)
        wv.setBackgroundColor(Color.parseColor("#0E0E12"))

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            defaultTextEncodingName = "UTF-8"
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_CACHE_ELSE_NETWORK
        }

        wv.setDownloadListener { url, _, _, mimetype, _ ->
            Log.w(TAG, "blocked download: $url ($mimetype)")
            toast("已阻止下载文件")
        }

        wv.webViewClient = Client()
        wv.webChromeClient = Chrome()
        wv.addJavascriptInterface(Bridge(), "AndroidBridge")

        // 注入到所有 frame（含跨域播放器 iframe）：页面转后台时暂停视频
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(
                wv,
                PageInjector.PAUSE_WHEN_HIDDEN_JS,
                setOf("*"),
            )
        }

        if ((activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        return wv
    }

    private fun isAllowedHost(host: String): Boolean {
        val h = host.lowercase()
        return allowedRoots.any { root ->
            root.isNotBlank() && (h == root || h.endsWith(".$root"))
        }
    }

    private fun emptyResponse(mime: String): WebResourceResponse =
        WebResourceResponse(mime, "UTF-8", ByteArrayInputStream(ByteArray(0)))

    // ---------------------------------------------------------------- 页面回调

    private inner class Client : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            val scheme = url.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                // intent:// market:// tel: 等一律不交给系统
                return true
            }
            // iframe / 播放器资源不拦截，只处理主框架导航
            if (!request.isForMainFrame) return false
            val host = url.host ?: return true
            if (isAllowedHost(host)) return false
            Log.i(TAG, "blocked external navigation: $url")
            toast("已拦截站外跳转")
            return true
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            if (!settings.adBlockEnabled) return null
            val url = request.url.toString().lowercase()
            return when {
                // 只拦广告样式。播放器模板也引用了 /iyads/js 下的通用库，
                // 直接拦脚本会导致播放器初始化失败。
                url.contains("ads.min.css") -> emptyResponse("text/css")
                else -> null
            }
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            progress = 0
            val playing = url?.contains("/p/") == true
            isPlayingPage = playing
            if (!playing) {
                lines = emptyList()
            }
        }

        override fun onPageCommitVisible(view: WebView, url: String?) {
            super.onPageCommitVisible(view, url)
            if (!url.isNullOrBlank()) {
                view.evaluateJavascript(PageInjector.INJECT_CSS_JS, null)
                if (playerPreferences.defaultPlayer != PlayerType.WEB) {
                    view.evaluateJavascript(PageInjector.DISABLE_WEB_PLAYER_JS, null)
                }
            }
        }

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            if (url.isNullOrBlank()) return

            view.evaluateJavascript(PageInjector.INJECT_JS, null)
            if (playerPreferences.defaultPlayer != PlayerType.WEB) {
                view.evaluateJavascript(PageInjector.DISABLE_WEB_PLAYER_JS, null)
            }
            view.evaluateJavascript(PageInjector.HOOK_PLAY_JS, null)
            applyContentBottomInset(view)

            if (pendingHistoryClear) {
                view.clearHistory()
                pendingHistoryClear = false
            }

            val playing = url.contains("/p/")
            isPlayingPage = playing
            if (!playing) {
                lines = emptyList()
                view.postDelayed({ extractNav(view) }, 600L)
                view.postDelayed({ extractNav(view) }, 2000L)
            } else {
                view.evaluateJavascript(PageInjector.TRACK_PROGRESS_JS, null)
                val (key, epKey) = historyTarget(url)
                val saved = historyStore.load().firstOrNull { it.key == key }
                    ?.episodes
                    ?.get(epKey)
                if (saved != null) {
                    val nearEnd = saved.durationMs > 0L &&
                        saved.positionMs > saved.durationMs - 30_000L
                    if (!nearEnd && saved.positionMs > 10_000L) {
                        view.postDelayed({
                            if (view.url?.let { historyTarget(it) } == key to epKey) {
                                view.evaluateJavascript(
                                    PageInjector.seekScript(saved.positionMs),
                                    null,
                                )
                            }
                        }, 1500L)
                    }
                }
                // 播放器脚本在页面末尾执行，稍等再取线路与标题
                view.postDelayed({ extractFromPage(view, url) }, 900L)
                view.postDelayed({ extractFromPage(view, url) }, 2500L)
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            super.onReceivedError(view, request, error)
            if (request.isForMainFrame) {
                toast("页面加载失败：${error.description}")
            }
        }
    }

    private fun extractFromPage(view: WebView, expectedUrl: String) {
        val current = view.url ?: return
        if (current != expectedUrl || !current.contains("/p/")) return
        view.evaluateJavascript(PageInjector.EXTRACT_LINES_JS, null)
        view.evaluateJavascript(PageInjector.EXTRACT_META_JS, null)
    }

    private fun extractNav(view: WebView) {
        val current = view.url ?: return
        if (current.contains("/p/")) return
        val host = Uri.parse(current).host ?: return
        if (!isAllowedHost(host)) return
        view.evaluateJavascript(PageInjector.EXTRACT_NAV_JS, null)
    }

    private inner class Chrome : WebChromeClient() {

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progress = newProgress
            if (newProgress == 100) {
                view.postDelayed({ extractNav(view) }, 300L)
            }
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            pageTitle = cleanTitle(title)
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) {
                callback.onCustomViewHidden()
                return
            }
            val decor = activity.window.decorView as? FrameLayout ?: return
            val params = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            view.setBackgroundColor(Color.BLACK)
            decor.addView(view, params)
            customView = view
            customViewCallback = callback
            isFullscreen = true

            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            WindowCompat.getInsetsController(activity.window, decor).apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }

        override fun onHideCustomView() {
            exitFullscreen()
        }

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message,
        ): Boolean {
            toast("已拦截弹出窗口")
            return false
        }

        override fun onJsAlert(
            view: WebView,
            url: String,
            message: String,
            result: JsResult,
        ): Boolean {
            Log.d(TAG, "js alert: $message")
            result.confirm()
            return true
        }

        override fun onJsConfirm(
            view: WebView,
            url: String,
            message: String,
            result: JsResult,
        ): Boolean {
            result.confirm()
            return true
        }

        override fun onJsPrompt(
            view: WebView,
            url: String,
            message: String,
            defaultValue: String?,
            result: JsPromptResult,
        ): Boolean {
            result.cancel()
            return true
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            Log.d(TAG, "console: ${consoleMessage.message()} @${consoleMessage.lineNumber()}")
            return true
        }
    }

    /** JS -> Kotlin 桥。WebView 的脚本线程，所有 UI 更新都投递回主线程。 */
    private inner class Bridge {

        /**
         * 网页点击了播放链接（集数 / 线路 / 立即播放）。
         * 返回 true 表示宿主接管，网页不再自己播放。
         */
        @JavascriptInterface
        fun onPlayClick(href: String, videoUrl: String, episodeName: String): Boolean {
            val player = playerPreferences.defaultPlayer
            if (player == PlayerType.WEB) return false
            val target = absoluteUrl(href) ?: return false

            activity.runOnUiThread {
                if (videoUrl.isNotBlank()) {
                    val line = VideoLine(episodeName.ifBlank { "默认线路" }, videoUrl)
                    when (player) {
                        PlayerType.MEDIA3 -> openWithMedia3At(line, target)
                        PlayerType.EXTERNAL -> {
                            rememberPlayChoice(
                                key = historyKey(target),
                                videoUrl = videoUrl,
                                player = "external",
                                pageUrl = target,
                                episodeName = episodeName,
                            )
                            openExternally(line)
                        }
                        PlayerType.WEB -> Unit
                    }
                } else {
                    // 拿不到直链（多是切换线路），先加载目标页，提取到 m3u8 后自动接管
                    autoPlayUrl = target
                    suppressMediaAutoPlay(true)
                    load(target)
                }
            }
            return true
        }

        @JavascriptInterface
        fun onLines(json: String) {
            activity.runOnUiThread {
                if (!isPlayingPage) return@runOnUiThread
                lines = parseLines(json)
                val url = webView.url
                if (url != null && url.contains("/p/")) {
                    val (key, epKey) = historyTarget(url)
                    val entry = historyStore.load().firstOrNull { it.key == key }
                    val isSeriesEntry = (entry?.seriesId ?: 0) > 0 &&
                        key.startsWith(SERIES_PREFIX)
                    if (isSeriesEntry) {
                        // 系列电影：只更新这一部的 m3u8，不要把线路当成新的一集。
                        historyStore.setVideoUrl(key, currentVideoUrl(), epKey)
                    } else {
                        historyStore.setVideoUrl(key, currentVideoUrl())
                        seedEpisodes(key, url, lines)
                    }
                    history = historyStore.load()
                }
                autoPlayIfReady()
            }
        }

        @JavascriptInterface
        fun onPageMeta(json: String) {
            activity.runOnUiThread {
                val url = webView.url ?: return@runOnUiThread
                if (!url.contains("/p/")) return@runOnUiThread
                val data = runCatching { JSONObject(json) }.getOrNull() ?: return@runOnUiThread
                recordHistory(
                    url = url,
                    rawTitle = data.optString("title"),
                    episode = data.optString("episode"),
                )
            }
        }

        @JavascriptInterface
        fun onProgress(positionMs: Long, durationMs: Long, episodeName: String) {
            activity.runOnUiThread {
                val url = webView.url ?: return@runOnUiThread
                if (!url.contains("/p/") || durationMs <= 0L) return@runOnUiThread
                val (key, epKey) = historyTarget(url)
                historyStore.updateProgress(
                    key = key,
                    episodeKey = epKey,
                    episodeName = episodeName,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    videoUrl = currentVideoUrl(),
                    url = url,
                )
                history = historyStore.load()
            }
        }

        @JavascriptInterface
        fun onNav(json: String) {
            activity.runOnUiThread {
                val url = webView.url ?: return@runOnUiThread
                if (url.contains("/p/")) return@runOnUiThread
                applyNav(json)
            }
        }
    }

    // ------------------------------------------------------------------ 栏目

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

    private fun applyNav(json: String) {
        val items = parseNav(json)
        if (items.size < 3) return

        navReady = true
        webView.removeCallbacks(navTimeoutTask)

        val serialized = navToJson(items)
        if (serialized != settings.navCacheJson || settings.navCacheBase != settings.baseUrl) {
            settings.saveNav(settings.baseUrl, serialized)
        }
        if (items != navItems) {
            navItems = items
        }
        normalizeNavConfig()
    }

    // -------------------------------------------------------- 栏目显示与排序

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

    /** 用户没手动调整过时，按屏幕能放下的数量自动截断勾选。 */
    fun limitNavSelection(maxTabs: Int) {
        // 默认不自动勾选任何栏目，由用户手动选择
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

    private fun parseLines(json: String): List<VideoLine> {        return runCatching {
            val array = JSONArray(json)
            val result = LinkedHashMap<String, VideoLine>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val url = item.optString("url")
                if (!url.startsWith("http")) continue
                val line = VideoLine(
                    name = item.optString("name").ifBlank { "第 ${i + 1} 集" },
                    url = url,
                    id = item.optString("id"),
                    current = item.optBoolean("current"),
                )
                result.putIfAbsent(url, line)
            }
            result.values.toList()
        }.getOrDefault(emptyList())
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
                history = historyStore.load()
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
        history = historyStore.load()
        if (epKey == "0") identifySeries(key, title)
    }

    private fun currentVideoUrl(): String =
        lines.firstOrNull { it.current }?.url ?: lines.firstOrNull()?.url ?: ""

    /** 把网页里的相对地址转成绝对地址。 */
    private fun absoluteUrl(href: String): String? {
        if (href.isBlank()) return null
        return runCatching { URL(URL(settings.baseUrl), href).toString() }.getOrNull()
    }

    /** 临时禁止网页自动播放，避免 App 播放器启动时网页也在出声。 */
    private fun suppressMediaAutoPlay(suppress: Boolean) {
        webView.settings.mediaPlaybackRequiresUserGesture = suppress
        if (suppress) {
            webView.postDelayed({
                if (autoPlayUrl != null) {
                    autoPlayUrl = null
                    webView.settings.mediaPlaybackRequiresUserGesture = false
                }
            }, 8000L)
        }
    }

    /** 暂停网页里正在播放的视频，进入 App 播放器时避免两边同时出声。 */
    private fun pauseWebVideos() {
        webView.evaluateJavascript(
            "(function(){var vs=document.querySelectorAll('video');" +
                "for(var i=0;i<vs.length;i++){try{vs[i].pause();}catch(e){}}})()",
            null,
        )
    }

    /** 点击网页线路后，目标页提取到 m3u8 时自动用默认播放器接管。 */
    private fun autoPlayIfReady() {
        val pending = autoPlayUrl ?: return
        val current = webView.url ?: return
        if (current != pending) return
        autoPlayUrl = null
        suppressMediaAutoPlay(false)
        val player = playerPreferences.defaultPlayer
        if (player == PlayerType.WEB) return
        val line = lines.firstOrNull { it.current } ?: lines.firstOrNull() ?: return
        when (player) {
            PlayerType.MEDIA3 -> openWithMedia3At(line, current)
            PlayerType.EXTERNAL -> {
                rememberPlayChoice(
                    key = historyKey(current),
                    videoUrl = line.url,
                    player = "external",
                    pageUrl = current,
                    episodeName = line.name,
                )
                openExternally(line)
            }
            PlayerType.WEB -> Unit
        }
        autoDownloadOnWifi(force = true)
    }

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

    private fun copyToClipboard(text: String) {
        val manager = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText("视频地址", text))
    }

    // ---------------------------------------------------------------- 生命周期

    fun onResume() {
        webView.onResume()
        refreshLastFrame()
        if (suspendWebMedia) {
            suspendWebMedia = false
            pauseWebVideos()
        }
    }

    fun onPause() {
        webView.onPause()
        CookieManager.getInstance().flush()
    }

    fun onDestroy() {
        historySync.onDestroy()
        PlayerProgressBus.listener = null
        PlayerLastFrameStore.onChanged = null
        lastFrameScope.cancel()
        webView.removeCallbacks(navTimeoutTask)
        exitFullscreen()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    private companion object {
        const val TAG = "WebFilm"
        const val NAV_TIMEOUT_MS = 3000L
        const val SERIES_PREFIX = "series:"
    }
}

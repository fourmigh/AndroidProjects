@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package org.caojun.player

import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.FileNotFoundException
import kotlin.math.roundToInt

/** Media3 / ExoPlayer 播放页，供宿主通过 [PlayerLauncher] 启动。 */
class Media3PlayerActivity : ComponentActivity() {

    private lateinit var player: ExoPlayer
    private var historyKey: String = ""
    private var episodeKey: String = ""
    private var mediaTitle: String = ""
    private var episodeName by mutableStateOf("")
    private var lastSavedPosition: Long = -1L
    private val episodeKeys = ArrayList<String>()
    private val episodeNames = ArrayList<String>()
    private val episodeUrls = ArrayList<String>()
    private val episodeHistoryKeys = ArrayList<String>()
    private var lastOrientation = Configuration.ORIENTATION_UNDEFINED
    private var playerViewRef: PlayerView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lastOrientation = resources.configuration.orientation
        applySystemBars(lastOrientation != Configuration.ORIENTATION_LANDSCAPE)

        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) {
            finish()
            return
        }
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        mediaTitle = title
        episodeName = intent.getStringExtra(EXTRA_EPISODE).orEmpty()
        historyKey = intent.getStringExtra(EXTRA_HISTORY_KEY).orEmpty()
        episodeKey = intent.getStringExtra(EXTRA_EPISODE_KEY).orEmpty()
        val referer = intent.getStringExtra(EXTRA_REFERER).orEmpty()
        val startMs = intent.getLongExtra(EXTRA_START_MS, 0L)
        val titleAlpha = intent.getFloatExtra(EXTRA_TITLE_ALPHA, 0.7f)
            .coerceIn(0f, 1f)
        PlayerOverlaySettings.update(titleAlpha)
        episodeKeys.addAll(
            intent.getStringArrayListExtra(EXTRA_EPISODE_KEYS) ?: emptyList()
        )
        episodeNames.addAll(
            intent.getStringArrayListExtra(EXTRA_EPISODE_NAMES) ?: emptyList()
        )
        episodeUrls.addAll(
            intent.getStringArrayListExtra(EXTRA_EPISODE_URLS) ?: emptyList()
        )
        episodeHistoryKeys.addAll(
            intent.getStringArrayListExtra(EXTRA_EPISODE_HISTORY_KEYS) ?: emptyList()
        )

        if (historyKey.isNotBlank()) {
            PlayerProgressBus.listener?.onVideoUrl(historyKey, url, episodeKey)
        }

        val upstream = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(
                mapOf(
                    "Referer" to referer,
                    "User-Agent" to DEFAULT_UA,
                )
            )
        val cache = PlayerVideoCache.get(this)
        val onlineCacheFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // 已下载的集只用本地缓存：缓存未命中时直接抛错，绝不回退到网络。
        val localCacheFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(offlineOnlyDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE)
        fun sourceFor(entry: MediaEntry): MediaSource {
            val dataSourceFactory: DataSource.Factory =
                if (entry.localOnly && entry.downloadUrl.isNotBlank()) {
                    LocalCacheDataSourceFactory(
                        context = applicationContext,
                        cache = cache,
                        cacheDataSourceFactory = localCacheFactory,
                        episodeUrl = entry.downloadUrl,
                    )
                } else {
                    onlineCacheFactory
                }
            return DefaultMediaSourceFactory(dataSourceFactory)
                .createMediaSource(entry.item)
        }
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(onlineCacheFactory))
            .build()
            .apply {
                addListener(
                    object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            // 播放期间阻止屏幕空闲休眠和调暗，暂停/播完自动释放。
                            if (isPlaying) {
                                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            } else {
                                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            }
                        }

                        override fun onMediaItemTransition(
                            mediaItem: MediaItem?,
                            reason: Int,
                        ) {
                            val index = currentMediaItemIndex
                            if (index in episodeKeys.indices) {
                                lastSavedPosition = -1L
                                episodeKey = episodeKeys[index]
                                episodeName = episodeNames[index]
                                val nextHistoryKey = episodeHistoryKeys
                                    .getOrNull(index)
                                    ?.takeIf { it.isNotBlank() }
                                if (nextHistoryKey != null && nextHistoryKey != historyKey) {
                                    historyKey = nextHistoryKey
                                }
                                val playedUrl = mediaItem
                                    ?.localConfiguration
                                    ?.uri
                                    ?.toString()
                                    ?.takeIf { it.isNotBlank() }
                                    ?: episodeUrls.getOrNull(index).orEmpty()
                                PlayerProgressBus.listener?.onVideoUrl(
                                    historyKey,
                                    playedUrl,
                                    episodeKey,
                                )
                                PlayerProgressBus.listener?.onEpisodeChanged(
                                    historyKey,
                                    episodeKey,
                                    episodeName,
                                )
                            }
                        }
                    }
                )
                if (episodeUrls.isNotEmpty()) {
                    val entries = episodeUrls.mapIndexed { index, episodeUrl ->
                        mediaEntryFor(
                            url = episodeUrl,
                            title = title,
                            episodeName = episodeNames.getOrNull(index).orEmpty(),
                        )
                    }
                    val sources = entries.map { sourceFor(it) }
                    val startIndex = episodeKeys.indices.firstOrNull { i ->
                        episodeKeys[i] == episodeKey &&
                            (episodeHistoryKeys.getOrNull(i).isNullOrBlank() ||
                                episodeHistoryKeys[i] == historyKey)
                    } ?: episodeKeys.indexOfFirst { it == episodeKey }.coerceAtLeast(0)
                    if (startIndex in episodeNames.indices) {
                        episodeName = episodeNames[startIndex]
                    }
                    setMediaSources(
                        sources,
                        startIndex,
                        if (startMs > 10_000L) startMs else 0L,
                    )
                } else {
                    val entry = mediaEntryFor(url, title, episodeName)
                    setMediaSource(
                        sourceFor(entry),
                        if (startMs > 10_000L) startMs else 0L,
                    )
                }
                prepare()
                playWhenReady = true
            }

        setContent {
            PlayerTheme {
                PlayerScreen(
                    player = player,
                    title = title,
                    episodeName = episodeName,
                    accent = PlayerPreferences(this).accentColor,
                    onSaveProgress = { saveProgress() },
                    onFullscreenChange = { fullscreen -> applyFullscreen(fullscreen) },
                    onRepair = { repairCurrentEpisode() },
                    onBack = { finish() },
                    onPlayerView = { playerViewRef = it },
                )
            }
        }
    }

    /**
     * 所有播放都只用本地缓存；有下载任务时使用下载任务的 URI。
     * 没有任务时用原始 URL，数据源会等待 ensureDownload 创建任务。
     */
    private fun mediaEntryFor(
        url: String,
        title: String,
        episodeName: String,
    ): MediaEntry {
        val download = runCatching {
            PlayerDownloads.find(this, url, title, episodeName)
        }.getOrNull()
        return if (download != null) {
            MediaEntry(
                item = download.request.toMediaItem(),
                localOnly = true,
                downloadUrl = download.request.uri.toString(),
            )
        } else {
            MediaEntry(
                item = MediaItem.fromUri(url),
                localOnly = true,
                downloadUrl = url,
            )
        }
    }

    private data class MediaEntry(
        val item: MediaItem,
        val localOnly: Boolean,
        val downloadUrl: String = "",
    )

    private fun repairCurrentEpisode() {
        val handler = PlayerRepairBus.repair
        if (handler == null) {
            Toast.makeText(this, "没有可用线路", Toast.LENGTH_SHORT).show()
            return
        }
        handler(
            PlayerRepairRequest(
                historyKey = historyKey,
                episodeKey = episodeKey,
                title = mediaTitle,
                episodeName = episodeName,
            )
        ) { success ->
            runOnUiThread {
                if (success) {
                    finish()
                } else {
                    Toast.makeText(this, "没有可用线路", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.orientation == lastOrientation) return
        lastOrientation = newConfig.orientation
        applySystemBars(newConfig.orientation != Configuration.ORIENTATION_LANDSCAPE)
    }

    private fun applyFullscreen(fullscreen: Boolean) {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        applySystemBars(!fullscreen)
    }

    private fun applySystemBars(show: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        // 状态栏始终隐藏，只切换底部系统导航栏的显示
        controller.hide(WindowInsetsCompat.Type.statusBars())
        if (show) {
            controller.show(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        }
    }

    private fun saveProgress() {
        if (!::player.isInitialized) return
        if (historyKey.isBlank() || episodeKey.isBlank()) return
        val duration = player.duration
        if (duration <= 0L) return
        val position = player.currentPosition.coerceAtLeast(0L)
        if (position == lastSavedPosition) return
        lastSavedPosition = position
        PlayerProgressBus.listener?.onProgress(
            key = historyKey,
            episodeKey = episodeKey,
            episodeName = episodeName,
            positionMs = position,
            durationMs = duration,
        )
    }

    /** 截取当前视频画面并保存最后播放快照，供宿主搜索页背景和续播使用。 */
    private fun captureLastFrame() {
        if (!::player.isInitialized) return
        if (historyKey.isBlank()) return
        val playerView = playerViewRef ?: return
        val videoView = playerView.videoSurfaceView ?: return
        val currentMs = player.currentPosition.coerceAtLeast(0L)
        val position = if (currentMs > 0L) currentMs else lastSavedPosition.coerceAtLeast(0L)
        val duration = player.duration.takeIf { it > 0L } ?: 0L
        val capturedAt = System.currentTimeMillis()
        val key = historyKey
        val epKey = episodeKey
        val epName = episodeName
        val title = mediaTitle
        val appContext = applicationContext

        fun save(bitmap: Bitmap) {
            val snapshot = LastPlaybackSnapshot(
                historyKey = key,
                episodeKey = epKey,
                episodeName = epName,
                title = title,
                positionMs = position,
                durationMs = duration,
                averageLuminance = PlayerLastFrameStore.averageLuminance(bitmap),
                capturedAt = capturedAt,
                imageWidth = bitmap.width,
                imageHeight = bitmap.height,
            )
            // 先在主线程发布到内存缓存，宿主返回搜索页时马上能读到；磁盘写入放后台。
            PlayerLastFrameStore.publish(snapshot, bitmap)
            Thread {
                runCatching { PlayerLastFrameStore(appContext).writeToDisk(bitmap, snapshot) }
            }.start()
        }

        when (videoView) {
            is SurfaceView -> {
                val width = videoView.width
                val height = videoView.height
                if (width <= 0 || height <= 0) return
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    PixelCopy.request(
                        videoView,
                        Rect(0, 0, width, height),
                        bitmap,
                        { result ->
                            if (result == PixelCopy.SUCCESS) {
                                save(bitmap)
                            } else {
                                bitmap.recycle()
                            }
                        },
                        Handler(Looper.getMainLooper()),
                    )
                } catch (_: Throwable) {
                    bitmap.recycle()
                }
            }
            is TextureView -> {
                val videoSize = player.videoSize
                if (videoSize.width <= 0 || videoSize.height <= 0) return
                val bitmap = runCatching { videoView.bitmap }.getOrNull()
                if (bitmap != null) {
                    val withSubtitles = overlaySubtitles(bitmap, playerView, videoView)
                    save(cropLetterbox(withSubtitles, videoSize))
                }
            }
        }
    }

    /**
     * 把 PlayerView 的字幕覆盖层合成到视频帧上。
     * TextureView.bitmap 只包含视频解码画面，外挂字幕由 SubtitleView 单独绘制。
     */
    private fun overlaySubtitles(
        videoBitmap: Bitmap,
        playerView: PlayerView,
        videoView: View,
    ): Bitmap {
        val subtitleView = playerView.subtitleView ?: return videoBitmap
        if (!subtitleView.isShown || subtitleView.width <= 0 || subtitleView.height <= 0) {
            return videoBitmap
        }
        val videoLocation = IntArray(2)
        val subtitleLocation = IntArray(2)
        videoView.getLocationInWindow(videoLocation)
        subtitleView.getLocationInWindow(subtitleLocation)
        val offsetX = subtitleLocation[0] - videoLocation[0]
        val offsetY = subtitleLocation[1] - videoLocation[1]
        val combined = runCatching {
            videoBitmap.copy(Bitmap.Config.ARGB_8888, true)
        }.getOrNull() ?: return videoBitmap
        val canvas = Canvas(combined)
        canvas.save()
        canvas.translate(offsetX.toFloat(), offsetY.toFloat())
        val drawn = runCatching { subtitleView.draw(canvas) }.isSuccess
        canvas.restore()
        if (!drawn) {
            combined.recycle()
            return videoBitmap
        }
        if (combined !== videoBitmap) videoBitmap.recycle()
        return combined
    }

    /** 去掉播放器为了适配屏幕而在视频四周留出的黑边。 */
    private fun cropLetterbox(
        bitmap: Bitmap,
        videoSize: androidx.media3.common.VideoSize,
    ): Bitmap {
        if (videoSize.width <= 0 || videoSize.height <= 0) return bitmap
        val rotated = videoSize.unappliedRotationDegrees % 180 != 0
        val displayWidth = (if (rotated) videoSize.height else videoSize.width).toFloat()
        val displayHeight = (if (rotated) videoSize.width else videoSize.height).toFloat()
        val pixelRatio = videoSize.pixelWidthHeightRatio.takeIf { it > 0f } ?: 1f
        val videoAspect = displayWidth * pixelRatio / displayHeight
        if (videoAspect <= 0f) return bitmap
        val viewAspect = bitmap.width.toFloat() / bitmap.height
        val cropWidth: Int
        val cropHeight: Int
        if (viewAspect > videoAspect) {
            cropHeight = bitmap.height
            cropWidth = (cropHeight * videoAspect).roundToInt().coerceIn(1, bitmap.width)
        } else {
            cropWidth = bitmap.width
            cropHeight = (cropWidth / videoAspect).roundToInt().coerceIn(1, bitmap.height)
        }
        if (cropWidth == bitmap.width && cropHeight == bitmap.height) return bitmap
        val left = (bitmap.width - cropWidth) / 2
        val top = (bitmap.height - cropHeight) / 2
        val cropped = runCatching {
            Bitmap.createBitmap(bitmap, left, top, cropWidth, cropHeight)
        }.getOrNull() ?: return bitmap
        if (cropped !== bitmap) bitmap.recycle()
        return cropped
    }

    override fun onPause() {
        if (::player.isInitialized && !isChangingConfigurations) {
            saveProgress()
            captureLastFrame()
            player.pause()
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (::player.isInitialized) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        playerViewRef = null
        if (::player.isInitialized) {
            saveProgress()
            player.release()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_EPISODE = "episode"
        const val EXTRA_HISTORY_KEY = "history_key"
        const val EXTRA_EPISODE_KEY = "episode_key"
        const val EXTRA_REFERER = "referer"
        const val EXTRA_START_MS = "start_ms"
        const val EXTRA_EPISODE_KEYS = "episode_keys"
        const val EXTRA_EPISODE_NAMES = "episode_names"
        const val EXTRA_EPISODE_URLS = "episode_urls"
        const val EXTRA_EPISODE_HISTORY_KEYS = "episode_history_keys"
        const val EXTRA_TITLE_ALPHA = "title_alpha"

        private const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
}

@Composable
private fun PlayerScreen(
    player: ExoPlayer,
    title: String,
    episodeName: String,
    accent: Int,
    onSaveProgress: () -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    onRepair: () -> Unit,
    onBack: () -> Unit,
    onPlayerView: (PlayerView) -> Unit = {},
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val titleAlpha by PlayerOverlaySettings.alpha.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    var isFullscreen by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    var downloadStatus by remember {
        mutableStateOf<PlayerDownloads.DownloadStatus?>(null)
    }
    var downloadStalled by remember { mutableStateOf(false) }
    var downloadNoTask by remember { mutableStateOf(false) }
    val preferences = remember { PlayerPreferences(context) }
    var gestureHint by remember { mutableStateOf<String?>(null) }
    var gestureHandler by remember { mutableStateOf<PlayerGestureHandler?>(null) }

    LaunchedEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                val problem = e.downloadProblem()
                if (problem != null) {
                    error = null
                    downloadStalled = problem is DownloadStalledException
                    downloadNoTask = problem is DownloadNoTaskException
                } else {
                    error = e.message ?: "playback error"
                    downloadStalled = false
                    downloadNoTask = false
                }
            }
        }
        player.addListener(listener)
        try {
            awaitCancellation()
        } finally {
            player.removeListener(listener)
        }
    }

    DisposableEffect(playerView) {
        onDispose {
            gestureHandler?.release()
        }
    }

    LaunchedEffect(gestureHandler, playerView) {
        val handler = gestureHandler ?: return@LaunchedEffect
        val view = playerView ?: return@LaunchedEffect
        view.setOnTouchListener(handler)
    }

    LaunchedEffect(playerView, isLandscape) {
        val view = playerView ?: return@LaunchedEffect
        val bottomBar = view.findViewById<View>(androidx.media3.ui.R.id.exo_bottom_bar)
        val timeBar = view.findViewById<View>(androidx.media3.ui.R.id.exo_progress)

        if (!isLandscape) {
            // 竖屏：点击屏幕显示中央按钮和底部栏，播放中 3 秒后 Media3
            // 会先隐藏中央按钮和底部时间/按钮，停在「只剩进度条」的状态。
            // 这里持续移除 hideProgressBar 回调，让进度条一直停在底部。
            view.setControllerShowTimeoutMs(3000)
            view.setControllerHideOnTouch(false)
            view.setControllerAutoShow(true)
            view.showController()
            controlsVisible = true

            val controller = view.findViewById<View>(
                androidx.media3.ui.R.id.exo_controller
            ) as? androidx.media3.ui.PlayerControlView
            val hideProgressBarRunnable = runCatching {
                val managerField = controller!!.javaClass
                    .getDeclaredField("controlViewLayoutManager")
                managerField.isAccessible = true
                val manager = managerField.get(controller)
                val runnableField = manager.javaClass
                    .getDeclaredField("hideProgressBarRunnable")
                runnableField.isAccessible = true
                runnableField.get(manager) as Runnable
            }.getOrNull()

            val firstOffset =
                view.resources.getDimension(androidx.media3.ui.R.dimen.exo_styled_bottom_bar_height) -
                    view.resources.getDimension(androidx.media3.ui.R.dimen.exo_styled_progress_bar_height)

            var lastY = timeBar?.translationY ?: 0f

            val keepProgressBar = ViewTreeObserver.OnPreDrawListener {
                if (controller != null && hideProgressBarRunnable != null) {
                    controller.removeCallbacks(hideProgressBarRunnable)
                }
                val y = timeBar?.translationY ?: 0f
                when {
                    // 第二段开始：进度条继续向下移出，标题栏同步向上滑出。
                    y > firstOffset + 0.5f && y > lastY -> {
                        if (controlsVisible) controlsVisible = false
                    }
                    // 进度条开始向上回位，标题栏同步滑入。
                    y < lastY - 0.01f -> {
                        if (!controlsVisible) controlsVisible = true
                    }
                }
                lastY = y
                true
            }
            val observer = view.viewTreeObserver
            observer.addOnPreDrawListener(keepProgressBar)
            try {
                awaitCancellation()
            } finally {
                if (observer.isAlive) observer.removeOnPreDrawListener(keepProgressBar)
            }
        }

        view.setControllerShowTimeoutMs(3000)
        view.setControllerHideOnTouch(false)
        view.setControllerAutoShow(true)
        bottomBar?.visibility = View.VISIBLE
        timeBar?.visibility = View.VISIBLE
        view.showController()

        if (timeBar == null) return@LaunchedEffect

        val res = view.resources
        // Media3 隐藏控制栏分两段：底栏和进度条先下移
        // (底栏高度 - 进度条高度)，停约 2 秒后进度条再移出屏幕。
        val firstOffset =
            res.getDimension(androidx.media3.ui.R.dimen.exo_styled_bottom_bar_height) -
                res.getDimension(androidx.media3.ui.R.dimen.exo_styled_progress_bar_height)

        var lastY = timeBar.translationY
        controlsVisible = true

        val listener = ViewTreeObserver.OnPreDrawListener {
            val y = timeBar.translationY
            when {
                // 第一段结束时只停在 firstOffset；超过它说明第二段开始，
                // 此时让标题栏同步向上滑出。
                y > firstOffset + 0.5f && y > lastY -> {
                    if (controlsVisible) controlsVisible = false
                }
                // 进度条开始向上回位，说明控制栏正在显示。
                y < lastY - 0.01f -> {
                    if (!controlsVisible) controlsVisible = true
                }
            }
            lastY = y
            true
        }
        val observer = timeBar.viewTreeObserver
        observer.addOnPreDrawListener(listener)
        try {
            awaitCancellation()
        } finally {
            if (observer.isAlive) observer.removeOnPreDrawListener(listener)
        }
    }

    LaunchedEffect(player) {
        while (true) {
            val url = player.currentMediaItem
                ?.localConfiguration
                ?.uri
                ?.toString()
            downloadStatus = if (url.isNullOrBlank()) {
                null
            } else {
                runCatching { PlayerDownloads.status(context, url) }.getOrNull()
            }
            delay(500)
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000)
            onSaveProgress()
        }
    }

    BackHandler {
        if (isFullscreen) {
            isFullscreen = false
            playerView?.setFullscreenButtonState(false)
            onFullscreenChange(false)
        } else {
            onBack()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ComposeColor.Black),
    ) {
        AndroidView(
            factory = { context ->
                (LayoutInflater.from(context)
                    .inflate(R.layout.player_view_texture, null) as PlayerView).apply {
                    useController = true
                    applyMedia3ButtonSettings(this, preferences)
                    setControllerShowTimeoutMs(3000)
                    setFullscreenButtonClickListener { fullscreen ->
                        isFullscreen = fullscreen
                        setFullscreenButtonState(fullscreen)
                        onFullscreenChange(fullscreen)
                    }
                    this.player = player
                    // Media3 进度条默认是白色，这里改成设置里的强调色
                    findViewById<DefaultTimeBar>(androidx.media3.ui.R.id.exo_progress)?.apply {
                        setPlayedColor(accent)
                        setScrubberColor(accent)
                        setBufferedColor(0x66FFFFFF)
                        setUnplayedColor(0x33FFFFFF)
                    }
                    // 缓冲圈默认跟随主题的蓝色，改成强调色
                    val accentTint = ColorStateList.valueOf(accent)
                    findViewById<ProgressBar>(androidx.media3.ui.R.id.exo_buffering)?.apply {
                        indeterminateTintList = accentTint
                    }
                    // 控制按钮默认白色，统一改成强调色
                    listOf(
                        androidx.media3.ui.R.id.exo_play_pause,
                        androidx.media3.ui.R.id.exo_rew,
                        androidx.media3.ui.R.id.exo_ffwd,
                        androidx.media3.ui.R.id.exo_prev,
                        androidx.media3.ui.R.id.exo_next,
                        androidx.media3.ui.R.id.exo_settings,
                        androidx.media3.ui.R.id.exo_fullscreen,
                        androidx.media3.ui.R.id.exo_minimal_fullscreen,
                        androidx.media3.ui.R.id.exo_subtitle,
                        androidx.media3.ui.R.id.exo_repeat_toggle,
                        androidx.media3.ui.R.id.exo_shuffle,
                        androidx.media3.ui.R.id.exo_vr,
                    ).forEach { id ->
                        findViewById<ImageView>(id)?.imageTintList = accentTint
                    }
                    this.player = player
                    val handler = PlayerGestureHandler(
                        context = context,
                        view = this,
                        player = player,
                        preferences = preferences,
                        onHint = { gestureHint = it },
                    )
                    setOnTouchListener(handler)
                    gestureHandler = handler
                    playerView = this
                    onPlayerView(this)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        AnimatedVisibility(
            visible = controlsVisible,
            enter = slideInVertically(
                initialOffsetY = { -it },
                animationSpec = tween(250, easing = LinearEasing),
            ) + fadeIn(tween(250, easing = LinearEasing)),
            exit = slideOutVertically(
                targetOffsetY = { -it },
                animationSpec = tween(250, easing = LinearEasing),
            ) + fadeOut(tween(250, easing = LinearEasing)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                ComposeColor.Black.copy(alpha = titleAlpha),
                                ComposeColor.Black.copy(alpha = titleAlpha * 0.8f),
                            )
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.defaultMinSize(
                        minWidth = 72.dp,
                        minHeight = 48.dp,
                    ),
                ) {
                    Text(stringResource(R.string.player_back), color = ComposeColor(accent))
                }
                Text(
                    text = when {
                        title.isBlank() -> episodeName
                        episodeName.isBlank() -> title
                        else -> "$title · $episodeName"
                    },
                    color = ComposeColor.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isLandscape) {
                    val status = downloadStatus
                    if (status is PlayerDownloads.DownloadStatus.Downloading ||
                        status is PlayerDownloads.DownloadStatus.Preparing
                    ) {
                        Text(
                            text = if (status is PlayerDownloads.DownloadStatus.Downloading) {
                                "下载中 ${status.percent.toInt()}%"
                            } else {
                                "准备下载…"
                            },
                            color = ComposeColor.White.copy(alpha = 0.8f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        }

        gestureHint?.let { hint ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(
                        ComposeColor.Black.copy(alpha = 0.72f),
                        RoundedCornerShape(10.dp),
                    )
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(
                    text = hint,
                    color = ComposeColor.White,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }

        val currentUrl = player.currentMediaItem
            ?.localConfiguration
            ?.uri
            ?.toString()
            .orEmpty()
        val currentId = if (currentUrl.isBlank()) {
            ""
        } else {
            PlayerDownloads.idFor(currentUrl)
        }
        val scope = rememberCoroutineScope()
        val status = downloadStatus

        if (!isLandscape &&
            (status is PlayerDownloads.DownloadStatus.Downloading ||
                status is PlayerDownloads.DownloadStatus.Preparing)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 120.dp)
                    .background(
                        ComposeColor.Black.copy(alpha = 0.65f),
                        RoundedCornerShape(8.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(
                    text = if (status is PlayerDownloads.DownloadStatus.Downloading) {
                        "下载中 ${status.percent.toInt()}%"
                    } else {
                        "准备下载…"
                    },
                    color = ComposeColor.White,
                )
            }
        }

        val retryPlayback: () -> Unit = {
            scope.launch {
                delay(500)
                player.prepare()
            }
            Unit
        }
        val redownload: () -> Unit = {
            PlayerDownloads.remove(context, currentId)
            scope.launch {
                delay(700)
                PlayerDownloads.enqueue(context, currentUrl, title, episodeName)
                PlayerDownloads.focus(context, currentId)
                delay(500)
                player.prepare()
            }
            Unit
        }

        when {
            downloadStalled -> DownloadProblemDialog(
                title = "下载没有进度",
                message = "网络或源站长时间没有返回数据，任务可能已卡住。",
                confirm = "重试",
                onConfirm = {
                    downloadStalled = false
                    player.prepare()
                },
                onDismiss = onBack,
            )

            downloadNoTask -> DownloadProblemDialog(
                title = "没有下载任务",
                message = "无法创建这一集的下载任务，请重试。",
                confirm = "重试",
                onConfirm = {
                    downloadNoTask = false
                    redownload()
                },
                onDismiss = onBack,
            )

            status is PlayerDownloads.DownloadStatus.Paused -> DownloadProblemDialog(
                title = "下载已暂停",
                message = "这一集下载已暂停，是否继续下载？",
                confirm = "继续下载",
                onConfirm = {
                    PlayerDownloads.resume(context, currentId)
                    retryPlayback()
                },
                onDismiss = onBack,
            )

            status is PlayerDownloads.DownloadStatus.WaitingForNetwork ->
                DownloadProblemDialog(
                    title = "移动网络下载已关闭",
                    message = "是否仅本次使用移动网络下载这一集？",
                    confirm = "仅本次下载",
                    onConfirm = {
                        PlayerDownloads.allowMobileOnceFor(context, currentId)
                        PlayerDownloads.focus(context, currentId)
                        retryPlayback()
                    },
                    onDismiss = onBack,
                )

            status is PlayerDownloads.DownloadStatus.Failed -> DownloadProblemDialog(
                title = "下载失败",
                message = status.reason,
                confirm = "自动修复",
                onConfirm = onRepair,
                onDismiss = onBack,
            )

            status is PlayerDownloads.DownloadStatus.Invalid -> DownloadProblemDialog(
                title = "下载内容已失效",
                message = "本地缓存内容不完整，需要重新下载。",
                confirm = "自动修复",
                onConfirm = onRepair,
                onDismiss = onBack,
            )
        }

        error?.let { message ->
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.player_error),
                    color = ComposeColor.White,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = message,
                    color = ComposeColor.White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = onBack) {
                    Text(stringResource(R.string.player_back))
                }
            }
        }
    }
}

/**
 * 只允许读本地缓存的数据源：一旦被调用，说明缓存未命中，直接抛错。
 * 已下载的集使用它，播放时不会回退到网络。
 */
private val offlineOnlyDataSourceFactory = object : DataSource.Factory {
    override fun createDataSource(): DataSource = object : BaseDataSource(true) {
        override fun open(dataSpec: DataSpec): Long =
            throw FileNotFoundException("OFFLINE_CACHE_MISS")

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            throw FileNotFoundException("OFFLINE_CACHE_MISS")

        override fun getUri(): Uri? = null

        override fun close() = Unit
    }
}

@Composable
private fun DownloadProblemDialog(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirm) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("退出") }
        },
    )
}

/** 取出下载等待/失败相关的异常，用于显示专门的提示。 */
private fun Throwable.downloadProblem(): Throwable? {
    var current: Throwable? = this
    while (current != null) {
        when (current) {
            is DownloadPausedException,
            is MobileDownloadDisabledException,
            is DownloadFailedException,
            is DownloadInvalidException,
            is DownloadNoTaskException,
            is DownloadStalledException -> return current
        }
        current = current.cause
    }
    return null
}



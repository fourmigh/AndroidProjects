@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package org.caojun.player

import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.DefaultTimeBar
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

/** Media3 / ExoPlayer 播放页，供宿主通过 [PlayerLauncher] 启动。 */
class Media3PlayerActivity : ComponentActivity() {

    private lateinit var player: ExoPlayer
    private var historyKey: String = ""
    private var episodeKey: String = ""
    private var episodeName: String = ""
    private var lastSavedPosition: Long = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val url = intent.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) {
            finish()
            return
        }
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        episodeName = intent.getStringExtra(EXTRA_EPISODE).orEmpty()
        historyKey = intent.getStringExtra(EXTRA_HISTORY_KEY).orEmpty()
        episodeKey = intent.getStringExtra(EXTRA_EPISODE_KEY).orEmpty()
        val referer = intent.getStringExtra(EXTRA_REFERER).orEmpty()
        val startMs = intent.getLongExtra(EXTRA_START_MS, 0L)

        if (historyKey.isNotBlank()) {
            PlayerProgressBus.listener?.onLastPlayerChanged(historyKey, PlayerType.MEDIA3)
            PlayerProgressBus.listener?.onVideoUrl(historyKey, url)
        }

        val upstream = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(
                mapOf(
                    "Referer" to referer,
                    "User-Agent" to DEFAULT_UA,
                )
            )
        val cacheFactory = CacheDataSource.Factory()
            .setCache(PlayerVideoCache.get(this))
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory))
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(url))
                prepare()
                if (startMs > 10_000L) seekTo(startMs)
                playWhenReady = true
            }

        setContent {
            PlayerTheme {
                PlayerScreen(
                    player = player,
                    title = title.ifBlank { episodeName },
                    accent = PlayerPreferences(this).accentColor,
                    onSaveProgress = { saveProgress() },
                    onFullscreenChange = { fullscreen -> applyFullscreen(fullscreen) },
                    onBack = { finish() },
                )
            }
        }
    }

    private fun applyFullscreen(fullscreen: Boolean) {
        requestedOrientation = if (fullscreen) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (fullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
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

    override fun onPause() {
        super.onPause()
        if (::player.isInitialized) {
            saveProgress()
            player.pause()
        }
    }

    override fun onDestroy() {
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

        private const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
}

@Composable
private fun PlayerScreen(
    player: ExoPlayer,
    title: String,
    accent: Int,
    onSaveProgress: () -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    var error by remember { mutableStateOf<String?>(null) }
    var isFullscreen by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var playerView by remember { mutableStateOf<PlayerView?>(null) }

    LaunchedEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                error = e.message ?: "playback error"
            }
        }
        player.addListener(listener)
        try {
            awaitCancellation()
        } finally {
            player.removeListener(listener)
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
                PlayerView(context).apply {
                    useController = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setControllerShowTimeoutMs(3000)
                    setFullscreenButtonClickListener { fullscreen ->
                        isFullscreen = fullscreen
                        setFullscreenButtonState(fullscreen)
                        onFullscreenChange(fullscreen)
                    }
                    setControllerVisibilityListener(
                        PlayerView.ControllerVisibilityListener { visibility ->
                            controlsVisible = visibility == View.VISIBLE
                        }
                    )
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
                    playerView = this
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        AnimatedVisibility(
            visible = !isFullscreen || controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                ComposeColor.Black.copy(alpha = 0.7f),
                                ComposeColor.Transparent,
                            )
                        )
                    )
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack) {
                    Text(stringResource(R.string.player_back), color = ComposeColor(accent))
                }
                Text(
                    text = title,
                    color = ComposeColor.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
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



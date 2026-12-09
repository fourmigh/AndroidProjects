@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package org.caojun.player

import android.content.Context
import android.content.SharedPreferences
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.RepeatModeUtil
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

private const val PREVIEW_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

/** 把 Media3 控制栏按钮设置应用到真实播放器或设置页预览。 */
internal fun applyMedia3ButtonSettings(
    view: PlayerView,
    preferences: PlayerPreferences,
) {
    view.setShowBuffering(
        if (preferences.showBuffering) {
            PlayerView.SHOW_BUFFERING_WHEN_PLAYING
        } else {
            PlayerView.SHOW_BUFFERING_NEVER
        }
    )
    view.setShowRewindButton(preferences.showRewind)
    view.setShowFastForwardButton(preferences.showFastForward)
    view.setShowPreviousButton(preferences.showPrevious)
    view.setShowNextButton(preferences.showNext)
    view.setShowSubtitleButton(preferences.showSubtitle)
    view.setRepeatToggleModes(
        if (preferences.showRepeat) {
            RepeatModeUtil.REPEAT_TOGGLE_MODE_ONE or
                RepeatModeUtil.REPEAT_TOGGLE_MODE_ALL
        } else {
            RepeatModeUtil.REPEAT_TOGGLE_MODE_NONE
        }
    )
    view.setShowShuffleButton(preferences.showShuffle)
    view.setShowVrButton(preferences.showVr)
    view.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.visibility =
        if (preferences.showPlayPause) View.VISIBLE else View.GONE
    view.findViewById<View>(androidx.media3.ui.R.id.exo_time)?.visibility =
        if (preferences.showTime) View.VISIBLE else View.GONE
    view.findViewById<View>(androidx.media3.ui.R.id.exo_progress)?.visibility =
        if (preferences.showProgress) View.VISIBLE else View.GONE
    view.findViewById<View>(androidx.media3.ui.R.id.exo_settings)?.visibility =
        if (preferences.showSettings) View.VISIBLE else View.GONE
    view.findViewById<View>(androidx.media3.ui.R.id.exo_fullscreen)?.visibility =
        if (preferences.showFullscreen) View.VISIBLE else View.GONE
    view.findViewById<View>(androidx.media3.ui.R.id.exo_minimal_fullscreen)?.visibility =
        if (preferences.showMinimalFullscreen) View.VISIBLE else View.GONE
}

/**
 * 设置页顶部的播放器预览。
 *
 * 优先随机播放一个已下载完成的视频，没有下载时随机播放历史里的在线视频。
 * 预览静音、循环播放，控制栏常显，按钮开关实时生效。
 */
@Composable
internal fun Media3SettingsPreview(
    preferences: PlayerPreferences,
    onlinePreviewUrls: List<String>,
    referer: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var settingsVersion by remember { mutableIntStateOf(0) }
    var previewView by remember { mutableStateOf<PlayerView?>(null) }

    DisposableEffect(context) {
        val prefs = context.getSharedPreferences(
            PlayerPreferences.PREFS_NAME,
            Context.MODE_PRIVATE,
        )
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            settingsVersion++
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    LaunchedEffect(settingsVersion, previewView) {
        previewView?.let { view ->
            applyMedia3ButtonSettings(view, preferences)
        }
    }

    val previewUrl = remember {
        runCatching {
            val downloaded = PlayerDownloads.list(context)
                .filter { it.state == Download.STATE_COMPLETED }
                .mapNotNull {
                    it.request.uri.toString().takeIf(String::isNotBlank)
                }
            downloaded.randomOrNull()
                ?: onlinePreviewUrls.filter { it.isNotBlank() }.randomOrNull()
        }.getOrNull()
    }

    if (previewUrl.isNullOrBlank()) {
        // 没有可用视频时只显示黑色控制栏，开关仍然实时生效。
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = true
                    setControllerShowTimeoutMs(0)
                    setControllerHideOnTouch(false)
                    setControllerAutoShow(false)
                    setFullscreenButtonClickListener { }
                    showController()
                    applyMedia3ButtonSettings(this, preferences)
                    previewView = this
                }
            },
            update = { view ->
                applyMedia3ButtonSettings(view, preferences)
            },
            modifier = modifier,
        )
        return
    }

    val cacheFactory = remember {
        val upstream = DefaultHttpDataSource.Factory().apply {
            val headers = buildMap {
                put("User-Agent", PREVIEW_USER_AGENT)
                if (referer.isNotBlank()) {
                    put("Referer", referer)
                }
            }
            setDefaultRequestProperties(headers)
        }
        CacheDataSource.Factory()
            .setCache(PlayerVideoCache.get(context))
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    AndroidView(
        factory = { ctx ->
            val previewPlayer = ExoPlayer.Builder(ctx)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    /* handleAudioFocus= */ false,
                )
                .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory))
                .build()
                .apply {
                    volume = 0f
                    repeatMode = Player.REPEAT_MODE_ONE
                    setMediaItem(MediaItem.fromUri(previewUrl))
                    prepare()
                    playWhenReady = true
                }
            PlayerView(ctx).apply {
                useController = true
                setControllerShowTimeoutMs(0)
                setControllerHideOnTouch(false)
                setControllerAutoShow(false)
                setFullscreenButtonClickListener { }
                this.player = previewPlayer
                showController()
                applyMedia3ButtonSettings(this, preferences)
                previewView = this
                tag = previewPlayer
            }
        },
        update = { view ->
            applyMedia3ButtonSettings(view, preferences)
        },
        onRelease = { view ->
            (view.tag as? ExoPlayer)?.release()
            view.tag = null
            if (previewView === view) {
                previewView = null
            }
        },
        modifier = modifier,
    )
}

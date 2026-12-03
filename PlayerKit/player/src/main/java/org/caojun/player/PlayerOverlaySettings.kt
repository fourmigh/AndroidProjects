package org.caojun.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 浮层透明度：底部导航栏、播放器标题栏等共用。
 *
 * WebFilm 在设置变化时调用 [update]，播放器通过 [alpha] 实时观察，
 * 播放中调整设置也能立即生效。
 */
object PlayerOverlaySettings {

    private val _alpha = MutableStateFlow(0.82f)

    val alpha: StateFlow<Float> = _alpha.asStateFlow()

    fun update(value: Float) {
        _alpha.value = value.coerceIn(0.3f, 1f)
    }

    fun current(): Float = _alpha.value
}

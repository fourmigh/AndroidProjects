package org.caojun.touchpad.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.caojun.touchpad.R
import org.caojun.touchpad.TouchpadConnectionState
import org.caojun.touchpad.TouchpadController
import org.caojun.touchpad.TouchpadUiState
import org.caojun.touchpad.core.TouchPoint
import org.caojun.touchpad.core.TouchpadAction
import org.caojun.touchpad.core.TouchpadGestureEngine
import org.caojun.touchpad.core.TouchpadMode
import org.caojun.touchpad.transport.FakeTouchpadTransport
import org.caojun.touchpad.transport.TouchpadTarget
import java.util.Locale
import kotlin.math.abs

/**
 * 全屏无线触摸板界面：
 * - 整屏是手势操作区，支持「播放手势」和「鼠标」两种模式，顶部可切换；
 * - 顶部悬浮条只放退出按钮、目标设备/连接状态和模式切换，落在条上的触摸不会传给手势区；
 * - 手势动作会在屏幕中间短暂提示；
 * - 显示期间保持屏幕常亮并强制横屏（支持左右翻转），退出时恢复。
 *
 * 宿主负责创建并连接 [TouchpadController]，并处理 [onClose] 退出界面。
 */
@Composable
fun WirelessTouchpadScreen(
    controller: TouchpadController,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var uiState by remember(controller) { mutableStateOf(controller.uiState) }
    var hint by remember { mutableStateOf<String?>(null) }
    var hintVersion by remember { mutableIntStateOf(0) }

    val context = LocalContext.current
    val view = LocalView.current
    val activity = context.findActivity()
    DisposableEffect(view, activity) {
        val previousKeepScreenOn = view.keepScreenOn
        view.keepScreenOn = true
        val previousOrientation = activity?.requestedOrientation
        if (activity != null) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            view.keepScreenOn = previousKeepScreenOn
            if (activity != null && previousOrientation != null) {
                activity.requestedOrientation = previousOrientation
            }
        }
    }

    DisposableEffect(controller) {
        controller.onUiStateChanged = { uiState = it }
        controller.onAction = { action ->
            val text = actionHint(context, action)
            if (text != null) {
                hint = text
                hintVersion += 1
            }
        }
        onDispose {
            controller.onUiStateChanged = null
            controller.onAction = null
            controller.cancelGesture(SystemClock.uptimeMillis())
        }
    }

    LaunchedEffect(hintVersion) {
        if (hintVersion > 0) {
            delay(1200)
            hint = null
        }
    }

    BackHandler(onBack = onClose)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF090B10)),
    ) {
        GestureArea(
            controller = controller,
            modifier = Modifier.fillMaxSize(),
        )

        if (uiState.mode == TouchpadMode.PLAYER) {
            // 左右半区提示
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                        ),
                    )
                    .padding(top = 68.dp, start = 24.dp, end = 24.dp),
            ) {
                Text(
                    text = stringResource(R.string.touchpad_zone_brightness),
                    modifier = Modifier.weight(1f),
                    color = Color.White.copy(alpha = 0.20f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.touchpad_zone_volume),
                    modifier = Modifier.weight(1f),
                    color = Color.White.copy(alpha = 0.20f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
            }

            // 左右半区分隔线
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxHeight()
                    .padding(vertical = 88.dp)
                    .width(1.dp)
                    .background(Color.White.copy(alpha = 0.08f)),
            )
        }

        // 底部手势说明
        Text(
            text = stringResource(
                when (uiState.mode) {
                    TouchpadMode.PLAYER -> R.string.touchpad_guide_player
                    TouchpadMode.MOUSE -> R.string.touchpad_guide_mouse
                },
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
            color = Color.White.copy(alpha = 0.32f),
            fontSize = 11.sp,
            lineHeight = 16.sp,
            textAlign = TextAlign.Center,
        )

        TopBar(
            state = uiState,
            onClose = onClose,
            onModeChange = { newMode ->
                controller.setMode(newMode, SystemClock.uptimeMillis())
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        hint?.let { text ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.58f))
                    .padding(horizontal = 22.dp, vertical = 12.dp),
            ) {
                Text(
                    text = text,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun GestureArea(
    controller: TouchpadController,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.pointerInput(controller) {
            awaitPointerEventScope {
                var activeIds = emptySet<Int>()
                while (true) {
                    val event = awaitPointerEvent()
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    val height = size.height.toFloat().coerceAtLeast(1f)
                    val pressed = event.changes.filter { it.pressed }
                    val ids = pressed.map { it.id.value.toInt() }.toSet()
                    val timeMs = event.changes.firstOrNull()?.uptimeMillis
                        ?: SystemClock.uptimeMillis()
                    val points = pressed.map { change ->
                        TouchPoint(
                            id = change.id.value.toInt(),
                            x = (change.position.x / width).coerceIn(0f, 1f),
                            y = (change.position.y / height).coerceIn(0f, 1f),
                        )
                    }
                    val hasNew = ids.any { it !in activeIds }
                    val hasRemoved = activeIds.any { it !in ids }
                    when {
                        hasNew -> controller.onTouchDown(points, timeMs)
                        hasRemoved -> controller.onTouchUp(points, timeMs)
                        pressed.isNotEmpty() -> controller.onTouchMove(points, timeMs)
                    }
                    activeIds = ids
                    event.changes.forEach { it.consume() }
                }
            }
        },
    )
}

@Composable
private fun TopBar(
    state: TouchpadUiState,
    onClose: () -> Unit,
    onModeChange: (TouchpadMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                ),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xD9141922))
            // 拦截落在顶栏上的触摸，避免同时触发下层手势区
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 8.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.10f))
                .clickable(role = Role.Button, onClick = onClose)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.touchpad_exit),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 124.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(statusColor(state.connection)),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = state.targetName ?: stringResource(R.string.touchpad_title_default),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = statusLabel(state),
                color = statusColor(state.connection),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModePill(
                label = stringResource(R.string.touchpad_mode_player),
                selected = state.mode == TouchpadMode.PLAYER,
                onClick = { onModeChange(TouchpadMode.PLAYER) },
            )
            Spacer(Modifier.width(4.dp))
            ModePill(
                label = stringResource(R.string.touchpad_mode_mouse),
                selected = state.mode == TouchpadMode.MOUSE,
                onClick = { onModeChange(TouchpadMode.MOUSE) },
            )
        }
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(
                if (selected) {
                    Color(0xFF2563EB).copy(alpha = 0.88f)
                } else {
                    Color.White.copy(alpha = 0.08f)
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.65f),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun statusLabel(state: TouchpadUiState): String = when (state.connection) {
    TouchpadConnectionState.DISCONNECTED ->
        state.message ?: stringResource(R.string.touchpad_status_disconnected)
    TouchpadConnectionState.CONNECTING -> stringResource(R.string.touchpad_status_connecting)
    TouchpadConnectionState.CONNECTED -> stringResource(R.string.touchpad_status_connected)
    TouchpadConnectionState.FAILED ->
        state.message ?: stringResource(R.string.touchpad_status_failed)
}

private fun statusColor(connection: TouchpadConnectionState): Color = when (connection) {
    TouchpadConnectionState.DISCONNECTED -> Color(0xFF94A3B8)
    TouchpadConnectionState.CONNECTING -> Color(0xFFFBBF24)
    TouchpadConnectionState.CONNECTED -> Color(0xFF4ADE80)
    TouchpadConnectionState.FAILED -> Color(0xFFF87171)
}

private fun actionHint(context: Context, action: TouchpadAction): String? = when (action) {
    is TouchpadAction.BrightnessDelta -> if (action.delta >= 0f) {
        context.getString(R.string.touchpad_hint_brightness_up)
    } else {
        context.getString(R.string.touchpad_hint_brightness_down)
    }
    is TouchpadAction.VolumeDelta -> if (action.delta >= 0f) {
        context.getString(R.string.touchpad_hint_volume_up)
    } else {
        context.getString(R.string.touchpad_hint_volume_down)
    }
    TouchpadAction.SeekBegin -> context.getString(R.string.touchpad_hint_seek_adjust)
    is TouchpadAction.SeekMove -> {
        val seconds = abs(action.ratio) * TouchpadGestureEngine.DEFAULT_SEEK_RANGE_SECONDS
        if (seconds < 1f) {
            context.getString(R.string.touchpad_hint_seek_adjust)
        } else if (action.ratio >= 0f) {
            context.getString(R.string.touchpad_hint_seek_forward, formatSeconds(seconds))
        } else {
            context.getString(R.string.touchpad_hint_seek_backward, formatSeconds(seconds))
        }
    }
    is TouchpadAction.SeekEnd -> null
    TouchpadAction.PlayPause -> context.getString(R.string.touchpad_hint_play_pause)
    is TouchpadAction.FullScreen -> if (action.enter) {
        context.getString(R.string.touchpad_hint_fullscreen_enter)
    } else {
        context.getString(R.string.touchpad_hint_fullscreen_exit)
    }
    TouchpadAction.MinimizeWindow -> context.getString(R.string.touchpad_hint_minimize_window)
    TouchpadAction.CloseWindow -> context.getString(R.string.touchpad_hint_close_player)
    is TouchpadAction.MouseMove -> null
    TouchpadAction.LeftClick -> context.getString(R.string.touchpad_hint_left_click)
    TouchpadAction.RightClick -> context.getString(R.string.touchpad_hint_right_click)
    is TouchpadAction.MouseScroll -> context.getString(R.string.touchpad_hint_scroll)
}

private fun formatSeconds(seconds: Float): String {
    val total = seconds.toInt()
    return String.format(Locale.US, "%d:%02d", total / 60, total % 60)
}

@Preview(widthDp = 780, heightDp = 360, showBackground = true)
@Composable
private fun WirelessTouchpadScreenPreview() {
    val controller = remember {
        TouchpadController(FakeTouchpadTransport()).apply {
            connect(
                TouchpadTarget(
                    deviceId = "preview",
                    deviceName = "我的 Mac",
                    host = "192.168.1.10",
                    port = 51888,
                ),
            )
        }
    }
    WirelessTouchpadScreen(controller = controller, onClose = {})
}

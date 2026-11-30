package org.caojun.widgets.progress

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.caojun.widgets.theme.LocalWidgetColors

/** 一层进度：fraction 范围为 0f..1f，后添加的层画在上面。 */
data class ProgressLayer(
    val fraction: Float,
    val color: Color,
)

/**
 * 支持任意层数的进度条。
 *
 * 底层是 [trackColor]（总长度），之后按 [layers] 顺序叠加。
 * 颜色由调用方传入，控件本身不硬编码。
 */
@Composable
fun MultiProgressBar(
    layers: List<ProgressLayer>,
    modifier: Modifier = Modifier,
    trackColor: Color = LocalWidgetColors.current.muted,
    height: Dp = 4.dp,
    cornerRadius: Dp = 2.dp,
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(cornerRadius))
            .background(trackColor),
    ) {
        layers.forEach { layer ->
            val fraction = layer.fraction.coerceIn(0f, 1f)
            if (fraction <= 0f) return@forEach
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(layer.color),
            )
        }
    }
}

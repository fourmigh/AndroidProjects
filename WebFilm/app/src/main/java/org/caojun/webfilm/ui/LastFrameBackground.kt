package org.caojun.webfilm.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 生成整张截图的模糊氛围底图：缩到很小后做软件盒式模糊，再放大。
 * 不依赖 Android 12 的 RenderEffect，所有版本都能用，内存占用也极小。
 */
fun createAmbientBitmap(
    source: Bitmap,
    sampleSize: Int = 48,
    blurRadius: Int = 2,
    blurPasses: Int = 3,
): Bitmap {
    val maxSide = max(source.width, source.height).coerceAtLeast(1)
    val scale = sampleSize.toFloat() / maxSide
    val width = (source.width * scale).roundToInt().coerceAtLeast(1)
    val height = (source.height * scale).roundToInt().coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(source, width, height, true)
    val pixels = IntArray(width * height)
    small.getPixels(pixels, 0, width, 0, 0, width, height)
    if (small !== source) small.recycle()
    var blurredPixels = pixels
    repeat(blurPasses) {
        blurredPixels = boxBlur(blurredPixels, width, height, blurRadius)
    }
    val blurred = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    blurred.setPixels(blurredPixels, 0, width, 0, 0, width, height)

    val target = 256
    if (max(width, height) >= target) return blurred
    val upScale = target.toFloat() / max(width, height)
    val upWidth = (width * upScale).roundToInt().coerceAtLeast(1)
    val upHeight = (height * upScale).roundToInt().coerceAtLeast(1)
    val upscaled = Bitmap.createScaledBitmap(blurred, upWidth, upHeight, true)
    blurred.recycle()
    return upscaled
}

private fun boxBlur(source: IntArray, width: Int, height: Int, radius: Int): IntArray {
    val horizontal = IntArray(source.size)
    val result = IntArray(source.size)
    for (y in 0 until height) {
        for (x in 0 until width) {
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            var count = 0
            for (dx in -radius..radius) {
                val sx = (x + dx).coerceIn(0, width - 1)
                val p = source[y * width + sx]
                a += (p ushr 24) and 0xFF
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
                count++
            }
            horizontal[y * width + x] =
                ((a / count) shl 24) or ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
        }
    }
    for (y in 0 until height) {
        for (x in 0 until width) {
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            var count = 0
            for (dy in -radius..radius) {
                val sy = (y + dy).coerceIn(0, height - 1)
                val p = horizontal[sy * width + x]
                a += (p ushr 24) and 0xFF
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
                count++
            }
            result[y * width + x] =
                ((a / count) shl 24) or ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
        }
    }
    return result
}

/**
 * 搜索页背景。
 * - 方向一致：清晰截图铺满裁剪，叠加按亮度调整的遮罩；
 * - 方向不一致：用整图生成的模糊氛围图铺满，避免横屏图在竖屏上只露出中间一小条。
 */
@Composable
fun LastFrameBackdrop(
    image: ImageBitmap,
    ambient: ImageBitmap,
    orientationMismatch: Boolean,
    averageLuminance: Double,
    modifier: Modifier = Modifier,
) {
    val luminance = averageLuminance.toFloat().coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E0E12)),
    ) {
        if (orientationMismatch) {
            Image(
                bitmap = ambient,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        val baseScrim = if (orientationMismatch) {
            (0.48f + 0.22f * luminance).coerceIn(0.45f, 0.72f)
        } else {
            (0.22f + 0.46f * luminance).coerceIn(0.22f, 0.70f)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = baseScrim)),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.28f),
                        0.45f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.55f),
                    )
                ),
        )
    }
}

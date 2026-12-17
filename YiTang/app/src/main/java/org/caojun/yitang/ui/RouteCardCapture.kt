package org.caojun.yitang.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.caojun.yitang.R
import org.caojun.yitang.domain.ScoredRoute
import org.caojun.yitang.ui.theme.MixedTheme
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

/**
 * 长按路线卡片分享：把整张选中卡片（含完整展开的详情）离屏渲染成一张 PNG，
 * 再通过 FileProvider 调起系统分享。
 *
 * 离屏 ComposeView 以固定宽度 + 高度不限（UNSPECIFIED）测量，因此卡片再长也会
 * 完整画进一张长图，不受屏幕高度与 LazyColumn 视口限制。
 */
suspend fun shareRouteCardImage(
    context: Context,
    widthPx: Int,
    scored: ScoredRoute,
    originLabel: String,
    destLabel: String,
): Boolean = withContext(Dispatchers.Main) {
    val bitmap = renderRouteCardBitmap(
        context = context,
        widthPx = widthPx,
        scored = scored,
        originLabel = originLabel,
        destLabel = destLabel,
    )
    if (bitmap == null) {
        Toast.makeText(context, R.string.share_capture_failed, Toast.LENGTH_SHORT).show()
        return@withContext false
    }
    val uri = withContext(Dispatchers.IO) { saveShareBitmap(context, bitmap) }
    bitmap.recycle()
    if (uri == null) {
        Toast.makeText(context, R.string.share_capture_failed, Toast.LENGTH_SHORT).show()
        return@withContext false
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(send, context.getString(R.string.share_chooser_title))
    return@withContext try {
        val activity = context.findActivity()
        if (activity != null) {
            activity.startActivity(chooser)
        } else {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        }
        true
    } catch (_: Exception) {
        Toast.makeText(context, R.string.share_capture_failed, Toast.LENGTH_SHORT).show()
        false
    }
}

private suspend fun renderRouteCardBitmap(
    context: Context,
    widthPx: Int,
    scored: ScoredRoute,
    originLabel: String,
    destLabel: String,
): Bitmap? {
    val activity = context.findActivity() ?: return null
    val container = activity.findViewById<ViewGroup>(android.R.id.content) ?: return null
    return suspendCancellableCoroutine { cont ->
        // 不设置 parent composition context：挂到 Activity 内容视图后由 ViewTree 的 window recomposer 自动创建组合
        val composeView = ComposeView(context)
        var started = false
        var finished = false
        var timeout: Runnable? = null

        fun cleanup() {
            timeout?.let { composeView.removeCallbacks(it) }
            if (composeView.parent != null) container.removeView(composeView)
            runCatching { composeView.disposeComposition() }
        }

        fun finish(bitmap: Bitmap?) {
            if (finished) return
            finished = true
            cleanup()
            if (cont.isActive) cont.resume(bitmap)
        }

        composeView.setContent {
            MixedTheme {
                SideEffect {
                    if (!started) {
                        started = true
                        // 等首次组合提交后再用「固定宽度 + 高度不限」测量完整卡片
                        composeView.post {
                            try {
                                val widthSpec = View.MeasureSpec.makeMeasureSpec(
                                    widthPx, View.MeasureSpec.EXACTLY
                                )
                                val heightSpec = View.MeasureSpec.makeMeasureSpec(
                                    0, View.MeasureSpec.UNSPECIFIED
                                )
                                composeView.measure(widthSpec, heightSpec)
                                val w = composeView.measuredWidth
                                val h = composeView.measuredHeight
                                if (w <= 0 || h <= 0) {
                                    finish(null)
                                    return@post
                                }
                                composeView.layout(0, 0, w, h)
                                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                composeView.draw(Canvas(bitmap))
                                finish(bitmap)
                            } catch (_: Throwable) {
                                finish(null)
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    RouteCard(
                        scored = scored,
                        selected = true,
                        expanded = true,
                        originLabel = originLabel,
                        destLabel = destLabel,
                        onClick = {},
                        onShowMap = {},
                        exportMode = true,
                    )
                }
            }
        }
        // 放到屏幕外避免闪烁；保持 VISIBLE 以便正常组合和绘制
        composeView.translationX = -100_000f
        container.addView(
            composeView,
            ViewGroup.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        val timeoutRunnable = Runnable { if (!finished) finish(null) }
        timeout = timeoutRunnable
        composeView.postDelayed(timeoutRunnable, 5_000L)
        cont.invokeOnCancellation {
            if (!finished) {
                finished = true
                cleanup()
            }
        }
    }
}

private fun saveShareBitmap(context: Context, bitmap: Bitmap): Uri? = runCatching {
    val dir = File(context.cacheDir, "share").apply { mkdirs() }
    // 只保留最新一张分享图，清理旧文件
    dir.listFiles()?.forEach { file ->
        if (file.isFile && file.name.startsWith("route_")) file.delete()
    }
    val name = "route_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.png"
    val file = File(dir, name)
    FileOutputStream(file).use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
    }
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}.getOrNull()

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

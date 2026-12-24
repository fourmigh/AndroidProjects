package org.caojun.yitang.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.caojun.yitang.BuildConfig
import org.caojun.yitang.domain.LatLng as DomainLatLng
import org.caojun.yitang.domain.Leg
import org.caojun.yitang.domain.Route
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/**
 * lite 版路线地图：用高德静态地图 Web API 做底图，再用 Compose Canvas 叠加路线折线与起终点。
 *
 * 不依赖高德 Android SDK，只需要 Web 服务 Key。底图加载失败、未配置 Key 或加载中时，
 * 自动退回纯 Canvas 自绘（按路线范围自适应缩放）的示意图。
 */
@Composable
fun RouteMapView(
    route: Route?,
    modifier: Modifier = Modifier,
    fitPaddingDp: Int = 40,
    interactive: Boolean = true,
) {
    val background = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    val density = LocalDensity.current
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    val paddingPx = with(density) { fitPaddingDp.dp.toPx() }

    val spec = remember(route, viewSize, paddingPx) {
        if (route == null || viewSize.width <= 0 || viewSize.height <= 0) {
            null
        } else {
            fitStaticMapSpec(route, viewSize.width, viewSize.height, paddingPx)
        }
    }
    val bitmap = rememberStaticMapBitmap(spec)

    Box(
        modifier
            .clipToBounds()
            .background(background)
            .onSizeChanged { viewSize = it },
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.Center,
                modifier = Modifier.matchParentSize(),
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            val currentRoute = route ?: return@Canvas
            if (bitmap != null && spec != null) {
                drawRoute(route = currentRoute, focus = null) { p ->
                    spec.projection.project(p, size)
                }
            } else {
                drawRouteAdaptive(currentRoute, focus = null, fitPaddingPx = paddingPx)
            }
        }
    }
}

/**
 * lite 版换乘点地图：以 [point] 为中心加载静态地图底图，画出整条路线并用蓝点高亮 [point]。
 *
 * 与 full 版一致：视图中心是换乘点，缩放级别约为 [zoom]，路线可能超出屏幕被裁剪。
 * 底图不可用时退回自绘整条路线并高亮换乘点。
 */
@Composable
fun PointMapView(
    route: Route?,
    point: DomainLatLng,
    title: String,
    zoom: Float = 17.5f,
    modifier: Modifier = Modifier,
) {
    val background = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    var viewSize by remember { mutableStateOf(IntSize.Zero) }

    val spec = remember(point, viewSize, zoom) {
        if (viewSize.width <= 0 || viewSize.height <= 0) {
            null
        } else {
            pointStaticMapSpec(point, viewSize.width, viewSize.height, zoom)
        }
    }
    val bitmap = rememberStaticMapBitmap(spec)

    Box(
        modifier
            .clipToBounds()
            .background(background)
            .onSizeChanged { viewSize = it },
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.Center,
                modifier = Modifier.matchParentSize(),
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            if (bitmap != null && spec != null) {
                if (route != null) {
                    drawRoute(route = route, focus = point) { p ->
                        spec.projection.project(p, size)
                    }
                } else {
                    drawPoint(point)
                }
            } else if (route != null) {
                drawRouteAdaptive(route, focus = point, fitPaddingPx = 24.dp.toPx())
            } else {
                drawPoint(point)
            }
        }
    }
}

@Composable
private fun rememberStaticMapBitmap(spec: StaticMapSpec?): Bitmap? {
    val key = BuildConfig.AMAP_WEB_KEY
    val appContext = LocalContext.current.applicationContext
    val state by produceState<Bitmap?>(
        initialValue = spec?.let { LiteStaticMapLoader.cached(it.cacheKey) },
        spec?.cacheKey,
        key,
    ) {
        val current = spec
        if (current == null || key.isEmpty()) {
            value = null
            return@produceState
        }
        value = LiteStaticMapLoader.cached(current.cacheKey)
            ?: LiteStaticMapLoader.load(appContext, current.cacheKey, current.url(key))
    }
    return state
}

// ---------------------------------------------------------------------------
// 静态地图参数与 Web 墨卡托投影
// ---------------------------------------------------------------------------

private const val TILE_SIZE = 256.0
private const val IMAGE_SCALE = 2
private const val MAX_STATIC_MAP_SIZE = 1024
private const val MIN_ZOOM = 1
private const val MAX_ZOOM = 17
private const val MIN_NORM_SPAN = 1e-6
private const val SHANGHAI_LAT = 31.2304
private const val SHANGHAI_LNG = 121.4737
private const val MAX_MERCATOR_LAT = 85.05112878

/** 一次静态地图请求的参数及投影所需视图尺寸（不含 Key）。 */
private data class StaticMapSpec(
    val center: DomainLatLng,
    val zoom: Int,
    val logicalWidth: Int,
    val logicalHeight: Int,
    val viewWidth: Int,
    val viewHeight: Int,
    val scale: Int = IMAGE_SCALE,
) {
    val cacheKey: String =
        "${formatCoord(center.lng)},${formatCoord(center.lat)}|$zoom|" +
            "${logicalWidth}x$logicalHeight|$scale"

    val projection: StaticMapProjection by lazy {
        // 位图按 ContentScale.Crop 铺满视图并居中裁剪：
        // 1 逻辑像素 = max(viewW / logicalW, viewH / logicalH) 个屏幕像素
        val screenPerLogical = max(
            viewWidth.toDouble() / logicalWidth,
            viewHeight.toDouble() / logicalHeight,
        )
        StaticMapProjection(center, zoom, screenPerLogical.toFloat())
    }

    fun url(key: String): String =
        "https://restapi.amap.com/v3/staticmap" +
            "?location=${formatCoord(center.lng)},${formatCoord(center.lat)}" +
            "&zoom=$zoom" +
            "&size=${logicalWidth}*${logicalHeight}" +
            "&scale=$scale" +
            "&key=${URLEncoder.encode(key, "UTF-8")}"
}

/**
 * 与高德静态地图一致的 Web 墨卡托投影：世界宽高 `256 * 2^zoom` 个逻辑像素，
 * 中心 [center] 映射到视图中心；[screenPerLogicalPx] 把逻辑像素换算成屏幕像素。
 */
private class StaticMapProjection(
    center: DomainLatLng,
    zoom: Int,
    screenPerLogicalPx: Float,
) {
    private val scale: Double = TILE_SIZE * 2.0.pow(zoom) * screenPerLogicalPx
    private val centerX: Double = normX(center.lng)
    private val centerY: Double = normY(center.lat)

    fun project(p: DomainLatLng, canvas: Size): Offset = Offset(
        x = (canvas.width / 2.0 + (normX(p.lng) - centerX) * scale).toFloat(),
        y = (canvas.height / 2.0 + (normY(p.lat) - centerY) * scale).toFloat(),
    )
}

private fun formatCoord(value: Double): String =
    String.format(Locale.US, "%.6f", value)

private fun normX(lng: Double): Double = (lng + 180.0) / 360.0

private fun normY(lat: Double): Double {
    val clamped = lat.coerceIn(-MAX_MERCATOR_LAT, MAX_MERCATOR_LAT)
    val rad = Math.toRadians(clamped)
    return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0
}

private fun latFromNormY(y: Double): Double =
    Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y))))

private fun fitStaticMapSpec(
    route: Route,
    viewWidth: Int,
    viewHeight: Int,
    paddingPx: Float,
): StaticMapSpec? {
    val points = route.legs.flatMap { it.plottablePoints() }
    if (points.isEmpty()) return null

    var minX = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    points.forEach { p ->
        val x = normX(p.lng)
        val y = normY(p.lat)
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
    }
    val center = DomainLatLng(
        lng = (minX + maxX) / 2.0 * 360.0 - 180.0,
        lat = latFromNormY((minY + maxY) / 2.0),
    )

    val logicalW = ((viewWidth + IMAGE_SCALE - 1) / IMAGE_SCALE).coerceIn(1, MAX_STATIC_MAP_SIZE)
    val logicalH = ((viewHeight + IMAGE_SCALE - 1) / IMAGE_SCALE).coerceIn(1, MAX_STATIC_MAP_SIZE)
    val screenPerLogical = max(
        viewWidth.toDouble() / logicalW,
        viewHeight.toDouble() / logicalH,
    )
    // 与自绘一致：内边距不超过较短边的 1/3
    val padding = paddingPx.coerceAtMost(min(viewWidth, viewHeight) / 3f)
    val availableW = (viewWidth - padding * 2).toDouble().coerceAtLeast(1.0)
    val availableH = (viewHeight - padding * 2).toDouble().coerceAtLeast(1.0)
    val spanX = (maxX - minX).coerceAtLeast(MIN_NORM_SPAN)
    val spanY = (maxY - minY).coerceAtLeast(MIN_NORM_SPAN)
    // 高德静态地图只接受 1~17 的整数 zoom：取能完整容纳路线包围盒的最大整数级别
    val zoomX = log2(availableW / (spanX * TILE_SIZE * screenPerLogical))
    val zoomY = log2(availableH / (spanY * TILE_SIZE * screenPerLogical))
    val zoom = floor(min(zoomX, zoomY)).toInt().coerceIn(MIN_ZOOM, MAX_ZOOM)

    return StaticMapSpec(
        center = center,
        zoom = zoom,
        logicalWidth = logicalW,
        logicalHeight = logicalH,
        viewWidth = viewWidth,
        viewHeight = viewHeight,
    )
}

private fun pointStaticMapSpec(
    point: DomainLatLng,
    viewWidth: Int,
    viewHeight: Int,
    zoom: Float,
): StaticMapSpec {
    val center = if (point.isPlottable()) point else DomainLatLng(SHANGHAI_LNG, SHANGHAI_LAT)
    val logicalW = ((viewWidth + IMAGE_SCALE - 1) / IMAGE_SCALE).coerceIn(1, MAX_STATIC_MAP_SIZE)
    val logicalH = ((viewHeight + IMAGE_SCALE - 1) / IMAGE_SCALE).coerceIn(1, MAX_STATIC_MAP_SIZE)
    return StaticMapSpec(
        center = center,
        zoom = zoom.roundToInt().coerceIn(MIN_ZOOM, MAX_ZOOM),
        logicalWidth = logicalW,
        logicalHeight = logicalH,
        viewWidth = viewWidth,
        viewHeight = viewHeight,
    )
}

// ---------------------------------------------------------------------------
// 静态地图下载与内存缓存
// ---------------------------------------------------------------------------

private const val MAX_CACHE_BYTES = 24 * 1024 * 1024
private const val MAX_DISK_BYTES = 32L * 1024 * 1024
private const val MAX_DOWNLOAD_BYTES = 8 * 1024 * 1024
private const val CONNECT_TIMEOUT_MS = 8_000
private const val READ_TIMEOUT_MS = 12_000

/**
 * 静态地图图片的两层缓存：
 * - 内存 LruCache（24MB）：同一进程内避免重复请求；
 * - 磁盘 cacheDir/static_maps（32MB）：按最近使用时间清理，重启应用后仍可复用。
 */
private object LiteStaticMapLoader {
    private val memoryCache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    private val diskLock = Any()

    fun cached(key: String): Bitmap? = memoryCache.get(key)

    suspend fun load(context: Context, key: String, url: String): Bitmap? {
        memoryCache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, CACHE_DIR_NAME)
            val file = File(dir, fileName(key))
            loadFromDisk(file)?.let { bitmap ->
                memoryCache.put(key, bitmap)
                synchronized(diskLock) { file.setLastModified(System.currentTimeMillis()) }
                return@withContext bitmap
            }
            val bytes = downloadBytes(url) ?: return@withContext null
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: return@withContext null
            memoryCache.put(key, bitmap)
            saveToDisk(dir, file, bytes)
            bitmap
        }
    }

    private fun loadFromDisk(file: File): Bitmap? {
        synchronized(diskLock) {
            if (!file.isFile) return null
            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
            if (bitmap == null) {
                // 损坏或半截文件：删掉让后续重新下载
                file.delete()
            }
            return bitmap
        }
    }

    private fun saveToDisk(dir: File, file: File, bytes: ByteArray) {
        synchronized(diskLock) {
            runCatching {
                if (!dir.isDirectory) dir.mkdirs()
                // 先写临时文件再改名，避免进程被杀时留下半截 PNG
                val tmp = File(dir, file.name + ".tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(file)) {
                    file.delete()
                    if (!tmp.renameTo(file)) {
                        tmp.copyTo(file, overwrite = true)
                        tmp.delete()
                    }
                }
                trimDisk(dir, keep = file)
            }
        }
    }

    private fun trimDisk(dir: File, keep: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".png") }
            ?.sortedBy { it.lastModified() }
            ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_BYTES) return
        for (f in files) {
            if (total <= MAX_DISK_BYTES) break
            if (f.absolutePath == keep.absolutePath) continue
            val size = f.length()
            if (f.delete()) total -= size
        }
    }

    private fun fileName(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) } + ".png"
    }

    private fun downloadBytes(url: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("Accept", "image/png,image/*")
            }
            if (conn.responseCode !in 200..299) return null
            val contentType = conn.contentType.orEmpty().lowercase(Locale.US)
            // 高德参数/Key 错误时可能返回 200 + JSON
            if (contentType.startsWith("application/json") || contentType.startsWith("text/")) {
                return null
            }
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) break
                    total += read
                    if (total > MAX_DOWNLOAD_BYTES) return null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

private const val CACHE_DIR_NAME = "static_maps"

// ---------------------------------------------------------------------------
// Canvas 绘制
// ---------------------------------------------------------------------------

private fun DrawScope.drawRoute(
    route: Route,
    focus: DomainLatLng?,
    project: (DomainLatLng) -> Offset,
) {
    val points = route.legs.flatMap { it.plottablePoints() }
    if (points.isEmpty()) return
    drawRouteWithProjection(route, points, focus, project)
}

private fun DrawScope.drawRouteWithProjection(
    route: Route,
    points: List<DomainLatLng>,
    focus: DomainLatLng?,
    project: (DomainLatLng) -> Offset,
) {
    route.legs.forEach { leg -> drawLeg(leg, project) }

    drawEndpoint(points.first(), Color(0xFF2DA44E), project)
    drawEndpoint(points.last(), Color(0xFFCF222E), project)

    if (focus != null && focus.isPlottable()) {
        val c = project(focus)
        drawCircle(Color.White, radius = FOCUS_RADIUS + 3f, center = c)
        drawCircle(Color(0xFF1E88E5), radius = FOCUS_RADIUS, center = c)
    }
}

private fun DrawScope.drawEndpoint(
    point: DomainLatLng,
    color: Color,
    project: (DomainLatLng) -> Offset,
) {
    val center = project(point)
    drawCircle(Color.White, radius = START_RADIUS + 2f, center = center)
    drawCircle(color, radius = START_RADIUS, center = center)
}

/** 无底图时的兜底：按路线范围自适应缩放，所有点完整落在画布内。 */
private fun DrawScope.drawRouteAdaptive(
    route: Route,
    focus: DomainLatLng?,
    fitPaddingPx: Float,
) {
    val points = route.legs.flatMap { it.plottablePoints() }
    if (points.isEmpty()) return

    val minLng = points.minOf { it.lng }
    val maxLng = points.maxOf { it.lng }
    val minLat = points.minOf { it.lat }
    val maxLat = points.maxOf { it.lat }
    val midLng = (minLng + maxLng) / 2.0
    val midLat = (minLat + maxLat) / 2.0
    val cosLat = cos(Math.toRadians(midLat)).coerceAtLeast(0.01)

    val padding = fitPaddingPx.coerceAtMost(min(size.width, size.height) / 3f)
    val availableWidth = (size.width - padding * 2).coerceAtLeast(1f)
    val availableHeight = (size.height - padding * 2).coerceAtLeast(1f)
    // 很小的范围给一个最小跨度，避免缩放到单点导致比例失真
    val xSpan = ((maxLng - minLng) * cosLat).coerceAtLeast(MIN_SPAN_DEG)
    val ySpan = (maxLat - minLat).coerceAtLeast(MIN_SPAN_DEG)
    val scale = min(availableWidth / xSpan, availableHeight / ySpan)
    val centerX = size.width / 2f
    val centerY = size.height / 2f

    fun project(p: DomainLatLng): Offset = Offset(
        x = centerX + ((p.lng - midLng) * cosLat * scale).toFloat(),
        y = centerY - ((p.lat - midLat) * scale).toFloat(),
    )

    drawRouteWithProjection(route, points, focus, ::project)
}

private fun DrawScope.drawLeg(leg: Leg, project: (DomainLatLng) -> Offset) {
    val pts = leg.plottablePoints()
    if (pts.size < 2) return
    val path = Path().apply {
        val first = project(pts.first())
        moveTo(first.x, first.y)
        for (i in 1 until pts.size) {
            val p = project(pts[i])
            lineTo(p.x, p.y)
        }
    }
    val dotted = legIsDotted(leg)
    drawPath(
        path = path,
        color = legColor(leg),
        style = Stroke(
            width = if (dotted) 5f else 7f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
            pathEffect = if (dotted) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null,
        ),
    )
}

private fun DrawScope.drawPoint(point: DomainLatLng) {
    if (!point.isPlottable()) return
    val c = Offset(size.width / 2f, size.height / 2f)
    drawCircle(Color.White, radius = FOCUS_RADIUS + 3f, center = c)
    drawCircle(Color(0xFF1E88E5), radius = FOCUS_RADIUS, center = c)
}

private fun Leg.plottablePoints(): List<DomainLatLng> {
    val polyline = polyline.filter { it.isPlottable() }
    if (polyline.isNotEmpty()) return polyline
    return listOf(from.location, to.location).filter { it.isPlottable() }
}

private fun DomainLatLng.isPlottable(): Boolean = !(lat == 0.0 && lng == 0.0)

private const val MIN_SPAN_DEG = 0.002
private const val START_RADIUS = 7f
private const val FOCUS_RADIUS = 7f

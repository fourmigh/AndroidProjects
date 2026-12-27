package org.caojun.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/** 退出播放器时保存的最后播放快照，用于宿主展示最后画面并续播。 */
data class LastPlaybackSnapshot(
    val historyKey: String,
    val episodeKey: String,
    val episodeName: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    /** 截图平均亮度 0~1，宿主可用于自适应深色遮罩强度。 */
    val averageLuminance: Double,
    val capturedAt: Long,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
)

/**
 * 保存最近一次退出播放器时的画面截图和快照（仅存本机 App 私有目录）。
 * 文件位于 `filesDir/last-frame/last-frame.jpg` 与 `last-frame.json`。
 *
 * 最新一次截图会同时缓存在进程内存里，并通过 [onChanged] 通知宿主；
 * 进程重启后从磁盘恢复。
 */
class PlayerLastFrameStore(context: Context) {

    private val dir = File(context.applicationContext.filesDir, "last-frame")
    private val frameFile = File(dir, FRAME_NAME)
    private val snapshotFile = File(dir, SNAPSHOT_NAME)
    private val lock = Any()

    fun loadSnapshot(): LastPlaybackSnapshot? = synchronized(lock) {
        cached?.let { return@synchronized it.snapshot }
        readSnapshotLocked()
    }

    fun loadBitmap(maxDimension: Int = MAX_DIMENSION): Bitmap? = synchronized(lock) {
        cached?.let { return@synchronized it.bitmap }
        if (!frameFile.isFile) return@synchronized null
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(frameFile.absolutePath, bounds)
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            val limit = maxDimension.coerceAtLeast(1)
            while (maxSide / (sample * 2) >= limit) sample *= 2
            BitmapFactory.decodeFile(
                frameFile.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        }.getOrNull()
    }

    /** 同时更新内存缓存和磁盘。宿主界面应立即看到新快照时可在主线程调用。 */
    fun save(bitmap: Bitmap?, snapshot: LastPlaybackSnapshot) {
        publish(snapshot, bitmap)
        writeToDisk(bitmap, snapshot)
    }

    /** 只写磁盘，通常放到后台线程；内存缓存由 [publish] 提前更新。 */
    fun writeToDisk(bitmap: Bitmap?, snapshot: LastPlaybackSnapshot) = synchronized(lock) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            writeBytesAtomic(
                snapshotFile,
                encodeSnapshot(snapshot).toByteArray(Charsets.UTF_8),
            )
        }
        if (bitmap == null) {
            frameFile.delete()
            return@synchronized
        }
        runCatching {
            val scaled = downscaled(bitmap, MAX_DIMENSION)
            val tmp = File(dir, "$FRAME_NAME.tmp")
            FileOutputStream(tmp).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            if (scaled !== bitmap) scaled.recycle()
            if (!tmp.renameTo(frameFile)) {
                frameFile.delete()
                tmp.renameTo(frameFile)
            }
        }.onFailure {
            frameFile.delete()
        }
    }

    fun clear() {
        synchronized(lock) {
            frameFile.delete()
            snapshotFile.delete()
        }
        publish(null, null)
    }

    private fun readSnapshotLocked(): LastPlaybackSnapshot? {
        if (!snapshotFile.isFile) return null
        return runCatching {
            decodeSnapshot(snapshotFile.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    private fun writeBytesAtomic(file: File, bytes: ByteArray) {
        val tmp = File(dir, "${file.name}.tmp")
        FileOutputStream(tmp).use { it.write(bytes) }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        private const val FRAME_NAME = "last-frame.jpg"
        private const val SNAPSHOT_NAME = "last-frame.json"
        private const val MAX_DIMENSION = 1600
        private const val JPEG_QUALITY = 80

        private data class CachedFrame(
            val snapshot: LastPlaybackSnapshot?,
            val bitmap: Bitmap?,
        )

        @Volatile
        private var cached: CachedFrame? = null

        /** 最新最后画面变化时回调（在主线程触发调用方的线程上），宿主据此刷新界面。 */
        @Volatile
        var onChanged: (() -> Unit)? = null

        /** 立即发布新的最后画面到进程内缓存，并通知宿主。null 表示已清空。 */
        fun publish(snapshot: LastPlaybackSnapshot?, bitmap: Bitmap?) {
            cached = CachedFrame(snapshot, bitmap)
            onChanged?.invoke()
        }

        fun encodeSnapshot(snapshot: LastPlaybackSnapshot): String =
            JSONObject()
                .put("historyKey", snapshot.historyKey)
                .put("episodeKey", snapshot.episodeKey)
                .put("episodeName", snapshot.episodeName)
                .put("title", snapshot.title)
                .put("positionMs", snapshot.positionMs)
                .put("durationMs", snapshot.durationMs)
                .put("averageLuminance", snapshot.averageLuminance)
                .put("capturedAt", snapshot.capturedAt)
                .put("imageWidth", snapshot.imageWidth)
                .put("imageHeight", snapshot.imageHeight)
                .toString()

        fun decodeSnapshot(raw: String): LastPlaybackSnapshot? = runCatching {
            val json = JSONObject(raw)
            LastPlaybackSnapshot(
                historyKey = json.optString("historyKey"),
                episodeKey = json.optString("episodeKey"),
                episodeName = json.optString("episodeName"),
                title = json.optString("title"),
                positionMs = json.optLong("positionMs"),
                durationMs = json.optLong("durationMs"),
                averageLuminance = json.optDouble("averageLuminance", 0.0)
                    .takeUnless { it.isNaN() } ?: 0.0,
                capturedAt = json.optLong("capturedAt"),
                imageWidth = json.optInt("imageWidth"),
                imageHeight = json.optInt("imageHeight"),
            )
        }.getOrNull()

        /** 截图方向与容器方向不一致（例如横屏视频截图配竖屏搜索页）。 */
        fun isOrientationMismatch(
            imageWidth: Int,
            imageHeight: Int,
            containerWidth: Int,
            containerHeight: Int,
        ): Boolean {
            if (imageWidth <= 0 || imageHeight <= 0 ||
                containerWidth <= 0 || containerHeight <= 0
            ) {
                return false
            }
            return (imageWidth > imageHeight) != (containerWidth > containerHeight)
        }

        /** 截图平均亮度 0~1。 */
        fun averageLuminance(bitmap: Bitmap): Double {
            if (bitmap.width <= 0 || bitmap.height <= 0) return 0.0
            val sample = Bitmap.createScaledBitmap(bitmap, 16, 16, true)
            val pixels = IntArray(sample.width * sample.height)
            sample.getPixels(pixels, 0, sample.width, 0, 0, sample.width, sample.height)
            if (sample !== bitmap) sample.recycle()
            var total = 0.0
            for (pixel in pixels) {
                val r = ((pixel shr 16) and 0xFF) / 255.0
                val g = ((pixel shr 8) and 0xFF) / 255.0
                val b = (pixel and 0xFF) / 255.0
                total += 0.2126 * r + 0.7152 * g + 0.0722 * b
            }
            return (total / pixels.size).coerceIn(0.0, 1.0)
        }

        private fun downscaled(bitmap: Bitmap, maxDimension: Int): Bitmap {
            val maxSide = maxOf(bitmap.width, bitmap.height)
            if (maxSide <= maxDimension) return bitmap
            val scale = maxDimension.toFloat() / maxSide
            val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(bitmap, width, height, true)
        }
    }
}

package org.caojun.shizuku

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 调试日志。
 *
 * 部分 ROM 的 logcat 缓冲区被关闭，客户端问题只能靠文件排查。
 * 仅对 debuggable 的包写文件，release 包自动关闭。
 */
internal object ShellBridgeDebugLog {

    private const val TAG = "ShellBridge"
    private const val FILE_NAME = "shellbridge-debug.log"

    @Volatile
    private var file: File? = null

    @Volatile
    private var enabled = false

    private val format = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        if (file != null) return
        synchronized(this) {
            if (file != null) return
            enabled = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            file = File(context.filesDir, FILE_NAME)
        }
    }

    fun log(message: String) {
        Log.d(TAG, message)
        if (!enabled) return
        val target = file ?: return
        runCatching {
            target.appendText("${format.format(Date())} $message\n")
        }
    }

    fun reset(context: Context) {
        init(context)
        runCatching { file?.delete() }
    }
}

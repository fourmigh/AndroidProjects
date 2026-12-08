package org.caojun.shizukuledger

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 轻量诊断日志，替代 ShotOCR 的 BatchDiagnostics。 */
object Diagnostics {

    private const val TAG = "ShizukuLedger/Diag"
    private const val MAX_RAW_TEXT = 2000

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        if (logFile != null) return
        logFile = File(context.applicationContext.filesDir, "auto_diag.log")
    }

    fun log(stage: String, vararg fields: Pair<String, Any?>) {
        write(stage, fields, null)
    }

    fun raw(stage: String, text: String, vararg fields: Pair<String, Any?>) {
        write(stage, fields, text)
    }

    fun warn(stage: String, vararg fields: Pair<String, Any?>) {
        write(stage, fields, null, warn = true)
    }

    fun error(stage: String, throwable: Throwable, vararg fields: Pair<String, Any?>) {
        val combined = fields.toList() + (
            "error" to (throwable.message ?: throwable.javaClass.simpleName)
            )
        write(stage, combined.toTypedArray(), null, warn = true)
    }

    private fun write(
        stage: String,
        fields: Array<out Pair<String, Any?>>,
        text: String?,
        warn: Boolean = false
    ) {
        val line = buildString {
            append("Diag|time=")
                .append(SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date()))
                .append("|stage=")
                .append(stage)
            fields.forEach { (key, value) ->
                append('|').append(key).append('=').append(value)
            }
            if (text != null) {
                append("|text=")
                    .append(text.replace('\n', ' ').replace('\r', ' ').take(MAX_RAW_TEXT))
            }
        }
        if (warn) Log.w(TAG, line) else Log.i(TAG, line)
        runCatching { logFile?.appendText(line + "\n", Charsets.UTF_8) }
    }
}

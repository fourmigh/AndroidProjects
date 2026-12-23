package org.caojun.kuaishoucheckin.automation

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class RunLogEntry(
    val title: String,
    val mode: String,
    val status: String,
    val attempts: Int,
    val detail: String
)

data class RunLog(
    val timestamp: Long,
    val dryRun: Boolean,
    val message: String,
    val durationMs: Long,
    val entries: List<RunLogEntry>,
    val debugLines: List<String>
)

object RunLogStore {
    private const val PREFS = "checkin_log"
    private const val KEY_LAST = "last"

    fun save(context: Context, log: RunLog) {
        val json = JSONObject().apply {
            put("timestamp", log.timestamp)
            put("dryRun", log.dryRun)
            put("message", log.message)
            put("durationMs", log.durationMs)
            put("entries", JSONArray().apply {
                log.entries.forEach { entry ->
                    put(JSONObject().apply {
                        put("title", entry.title)
                        put("mode", entry.mode)
                        put("status", entry.status)
                        put("attempts", entry.attempts)
                        put("detail", entry.detail)
                    })
                }
            })
            put("debugLines", JSONArray(log.debugLines))
        }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST, json.toString())
            .apply()
    }

    fun load(context: Context): RunLog? {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST, null)
            ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val entries = mutableListOf<RunLogEntry>()
            val array = json.optJSONArray("entries") ?: JSONArray()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                entries.add(
                    RunLogEntry(
                        title = item.optString("title"),
                        mode = item.optString("mode"),
                        status = item.optString("status"),
                        attempts = item.optInt("attempts"),
                        detail = item.optString("detail")
                    )
                )
            }
            val debugLines = mutableListOf<String>()
            val debugArray = json.optJSONArray("debugLines") ?: JSONArray()
            for (i in 0 until debugArray.length()) {
                debugLines.add(debugArray.optString(i))
            }
            RunLog(
                timestamp = json.optLong("timestamp"),
                dryRun = json.optBoolean("dryRun"),
                message = json.optString("message"),
                durationMs = json.optLong("durationMs"),
                entries = entries,
                debugLines = debugLines
            )
        }.getOrNull()
    }
}

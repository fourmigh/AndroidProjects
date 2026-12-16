package org.caojun.yitang.data

import android.content.Context
import org.caojun.yitang.domain.PlanCacheEntry
import java.io.File

/**
 * 规划缓存的落盘读写（永久保存，直到用户点「清空缓存」）。
 *
 * 写临时文件再 rename 覆盖，避免写到一半被杀进程导致缓存文件损坏。
 */
class PlanCacheStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, FILE_NAME)

    fun load(): List<PlanCacheEntry> = runCatching {
        if (!file.exists()) emptyList() else PlanCacheCodec.decode(file.readText(Charsets.UTF_8))
    }.getOrDefault(emptyList())

    @Synchronized
    fun save(entries: List<PlanCacheEntry>) {
        runCatching {
            val text = PlanCacheCodec.encode(entries)
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        }
    }

    private companion object {
        const val FILE_NAME = "plan_cache.json"
    }
}

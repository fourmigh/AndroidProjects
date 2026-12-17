package org.caojun.yitang.data

import android.content.Context
import org.caojun.yitang.domain.RawPlanSnapshot
import java.io.File

/**
 * 原始数据缓存落盘（永久保存，直到用户清空缓存）。
 *
 * 与最终结果缓存 `plan_cache.json` 分文件：原始响应与骑行参数无关，
 * 改参数或切换方案类型时可用它本地重算。
 */
class RawPlanCacheStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, FILE_NAME)

    fun load(): List<RawPlanSnapshot> = runCatching {
        if (!file.exists()) emptyList() else RawPlanCacheCodec.decode(file.readText(Charsets.UTF_8))
    }.getOrDefault(emptyList())

    @Synchronized
    fun save(snapshots: List<RawPlanSnapshot>) {
        runCatching {
            val text = RawPlanCacheCodec.encode(snapshots)
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        }
    }

    private companion object {
        const val FILE_NAME = "raw_plan_cache.json"
    }
}

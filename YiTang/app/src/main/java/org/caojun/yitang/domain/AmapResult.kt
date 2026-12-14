package org.caojun.yitang.domain

/**
 * 高德接口的统一返回。
 * status=1 时 info 恒为 "OK"；status=0 时 info 是错误码（INVALID_USER_KEY 等）。
 *
 * 放在 domain 是因为 planner / parser 都要用它：
 * 放 data 会让 domain 反向依赖 data。
 */
sealed interface AmapResult<out T> {
    data class Ok<T>(val value: T) : AmapResult<T>
    data class Err(val info: String, val infocode: String) : AmapResult<Nothing> {
        /** 是否是配额用尽，UI 层据此给不同提示 */
        val isQuota: Boolean get() = info.contains("OVER_LIMIT") || info.contains("DAILY")
        /** 是否是 Key 配置问题 */
        val isKeyProblem: Boolean get() = info.contains("USERKEY") || info.contains("INVALID_USER")
        /** 是否是网络层失败（非高德返回） */
        val isNetwork: Boolean get() = info.startsWith("NETWORK_")
        /** 是否是响应体畸形 */
        val isMalformed: Boolean get() = info == "MALFORMED_BODY"
    }

    companion object {
        fun <T> ok(value: T): AmapResult<T> = Ok(value)
        fun err(info: String, infocode: String): AmapResult<Nothing> = Err(info, infocode)
    }
}

inline fun <T, R> AmapResult<T>.map(transform: (T) -> R): AmapResult<R> = when (this) {
    is AmapResult.Ok -> AmapResult.Ok(transform(value))
    is AmapResult.Err -> this
}

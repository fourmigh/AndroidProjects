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
        /** 错误类别，UI 与重试逻辑都按它分支，不再各自 contains 字符串 */
        val kind: AmapErrorKind = AmapErrorKind.of(info)
    }

    companion object {
        fun <T> ok(value: T): AmapResult<T> = Ok(value)
        fun err(info: String, infocode: String): AmapResult<Nothing> = Err(info, infocode)
    }
}

/**
 * 错误分类。匹配顺序即优先级，分支互斥后 UI 就不用再写 `when { err.isX && ... }`。
 *
 * [NETWORK] / [MALFORMED] 是本项目自造的 info（见 `AmapApi.call`），
 * 其余都是高德原始错误码片段。
 */
enum class AmapErrorKind {
    /** QPS 超限（`CUQPS_HAS_EXCEEDED_THE_LIMIT`），值得等一下重试 */
    RATE_LIMIT,

    /** Key 无效 / 平台不匹配 / SCCode 不对 */
    KEY,

    /** 当日或总量配额用尽 */
    QUOTA,

    /** 网络层失败 */
    NETWORK,

    /** 响应体畸形 */
    MALFORMED,

    /** 其他业务错误 */
    OTHER;

    companion object {
        fun of(info: String): AmapErrorKind = when {
            info.contains("CUQPS") -> RATE_LIMIT
            info.contains("USERKEY") || info.contains("INVALID_USER") -> KEY
            info.contains("OVER_LIMIT") || info.contains("DAILY") -> QUOTA
            info.startsWith("NETWORK_") -> NETWORK
            info == "MALFORMED_BODY" -> MALFORMED
            else -> OTHER
        }
    }
}

inline fun <T, R> AmapResult<T>.map(transform: (T) -> R): AmapResult<R> = when (this) {
    is AmapResult.Ok -> AmapResult.Ok(transform(value))
    is AmapResult.Err -> this
}

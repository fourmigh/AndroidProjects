package org.caojun.nudgelane.core.outline

/**
 * 静态 Outline 访问密钥解析结果。
 */
data class OutlineKey(
    val host: String,
    val port: Int,
    val method: String,
    val password: String,
    val name: String,
    val hasName: Boolean = false,
    val warnings: List<OutlineWarning> = emptyList(),
) {
    /** 供界面展示的节点标题；密钥未带名称时回退到 host:port。 */
    val displayName: String
        get() = name.ifBlank { "$host:$port" }
}

/** 解析时可以被安全忽略、但需要告知用户的密钥参数。 */
enum class OutlineWarning(val wire: String) {
    PREFIX_IGNORED("prefix_ignored"),
    PLUGIN_IGNORED("plugin_ignored"),
    ;

    companion object {
        fun fromWire(value: String): OutlineWarning? = entries.firstOrNull { it.wire == value }
    }
}

/** 解析失败原因；[wire] 与共享测试向量中的 expectError 对应。 */
enum class OutlineError(val wire: String) {
    EMPTY_INPUT("empty_input"),
    NOT_SS("not_ss"),
    DYNAMIC_KEY_UNSUPPORTED("dynamic_key_unsupported"),
    INVALID_ENCODING("invalid_encoding"),
    INVALID_ENDPOINT("invalid_endpoint"),
    MISSING_CREDENTIALS("missing_credentials"),
    UNSUPPORTED_METHOD("unsupported_method"),
}

sealed interface OutlineParseResult {
    data class Success(val key: OutlineKey) : OutlineParseResult
    data class Failure(val error: OutlineError, val detail: String? = null) : OutlineParseResult
}

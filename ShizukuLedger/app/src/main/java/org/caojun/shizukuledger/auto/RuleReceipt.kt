package org.caojun.shizukuledger.auto

/** 规则解析结果，字段与 ShotOCR 的 ReceiptData 对齐，但不依赖 llm-parser。 */
data class RuleReceipt(
    val amount: Double?,
    val discount: Double?,
    val originalAmount: Double?,
    val storeName: String?,
    val paymentTime: String?,
    val paymentMethod: String?,
    val orderNumber: String?,
    val rawText: String,
    val sourceApp: String?
)

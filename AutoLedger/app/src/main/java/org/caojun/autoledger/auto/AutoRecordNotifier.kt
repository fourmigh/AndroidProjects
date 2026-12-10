package org.caojun.autoledger.auto

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.caojun.autoledger.Diagnostics
import org.caojun.autoledger.R
import org.caojun.shotocr.accounting.ui.ConfirmActivity
import org.caojun.shotocr.database.data.AppDatabase
import org.caojun.shotocr.database.data.ReceiptEntity
import kotlin.math.abs

/**
 * 自动记账的通知与查重入口，供 Shizuku 轮询和微信无障碍服务共用。
 */
object AutoRecordNotifier {

    const val CHANNEL_CONFIRM = "auto_record_confirm"
    const val ID_CONFIRM = 2002
    const val ID_DUPLICATE = 2003

    fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CONFIRM,
                context.getString(R.string.auto_record_confirm_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.auto_record_confirm_channel_desc)
            }
        )
    }

    /** 查重通过后发通知并尝试拉起确认页；返回是否已经处理。 */
    suspend fun handle(
        context: Context,
        receipt: RuleReceipt,
        rawText: String,
        sourceApp: String
    ): Boolean {
        val duplicate = withContext(Dispatchers.IO) {
            findDuplicate(context, receipt, sourceApp)
        }
        if (duplicate != null) {
            Diagnostics.log(
                "auto_duplicate",
                "id" to duplicate.id,
                "order" to receipt.orderNumber,
                "time" to receipt.paymentTime
            )
            postDuplicate(context, duplicate)
            return true
        }

        Diagnostics.log(
            "auto_rule",
            "amount" to receipt.amount,
            "original" to receipt.originalAmount,
            "discount" to receipt.discount,
            "store" to receipt.storeName,
            "time" to receipt.paymentTime,
            "order" to receipt.orderNumber
        )
        postConfirm(context, receipt, rawText, sourceApp)
        return true
    }

    suspend fun findDuplicate(
        context: Context,
        rule: RuleReceipt,
        sourceApp: String
    ): ReceiptEntity? {
        val dao = AppDatabase.getInstance(context).receiptDao()

        if (!rule.orderNumber.isNullOrBlank()) {
            dao.getByOrderNumberExcludingId(rule.orderNumber, sourceApp, -1L)?.let { return it }
        }

        if (!rule.paymentTime.isNullOrBlank()) {
            val prefix = rule.paymentTime.take(16)
            val candidates = dao.getByPaymentTimePrefix(sourceApp, "$prefix%")
            candidates.firstOrNull { entity ->
                sameAmount(entity.amount, rule.amount) &&
                    sameMerchant(entity.storeName, rule.storeName)
            }?.let { return it }

            // 支付宝等有秒级时间，保留精确匹配兜底
            dao.getByPaymentTimeExcludingId(rule.paymentTime, sourceApp, -1L)?.let { return it }
        }

        return null
    }

    private fun postDuplicate(context: Context, entity: ReceiptEntity) {
        val intent = Intent(context, ConfirmActivity::class.java).apply {
            putExtra("receipt_id", entity.id)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            ID_DUPLICATE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = buildString {
            append(context.getString(R.string.auto_record_duplicate))
            entity.amount.takeIf { it.isNotBlank() }?.let { append("  ¥$it") }
            entity.storeName.takeIf { it.isNotBlank() }?.let { append("  $it") }
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_CONFIRM)
            .setContentTitle(context.getString(R.string.auto_record_duplicate_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                .notify(ID_DUPLICATE, notification)
        }.onSuccess {
            Diagnostics.log("auto_duplicate_posted", "id" to ID_DUPLICATE)
        }.onFailure {
            Diagnostics.error("auto_duplicate_post_failed", it)
        }
    }

    private fun postConfirm(
        context: Context,
        receiptData: RuleReceipt,
        rawText: String,
        sourceApp: String
    ) {
        val intent = Intent(context, ConfirmActivity::class.java).apply {
            putExtra("screenshot_uri", "")
            putExtra("raw_text", rawText)
            putExtra("amount", receiptData.amount?.toString() ?: "")
            putExtra("discount", receiptData.discount?.toString() ?: "")
            putExtra("original_amount", receiptData.originalAmount?.toString() ?: "")
            putExtra("store_name", receiptData.storeName ?: "")
            putExtra("payment_time", receiptData.paymentTime ?: "")
            putExtra("payment_method", receiptData.paymentMethod ?: "")
            putExtra("order_number", receiptData.orderNumber ?: "")
            putExtra("source_app", sourceApp)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            ID_CONFIRM,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = buildString {
            append(context.getString(R.string.auto_record_confirm_text))
            receiptData.amount?.let { append("  ¥$it") }
            receiptData.storeName?.takeIf { it.isNotBlank() }?.let { append("  $it") }
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_CONFIRM)
            .setContentTitle(context.getString(R.string.auto_record_confirm_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)

        // 后台服务直接拉起确认页可能被系统限制，失败时至少留下通知。
        runCatching {
            context.startActivity(intent)
        }.onFailure {
            Diagnostics.warn("auto_start_confirm_failed", "error" to it.message)
        }
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                .notify(ID_CONFIRM, builder.build())
        }.onFailure {
            Diagnostics.error("auto_confirm_post_failed", it)
        }
        Diagnostics.log(
            "auto_confirm_posted",
            "amount" to receiptData.amount,
            "store" to receiptData.storeName,
            "source" to sourceApp
        )
    }

    private fun sameAmount(stored: String, expected: Double?): Boolean {
        if (expected == null) return false
        val value = stored.toDoubleOrNull() ?: return false
        return abs(value - expected) < 0.001
    }

    private fun sameMerchant(stored: String, expected: String?): Boolean {
        if (expected.isNullOrBlank()) return false
        val left = stored.trim()
        val right = expected.trim()
        if (left.isEmpty() || right.isEmpty()) return false
        return left == right || left.contains(right) || right.contains(left)
    }
}

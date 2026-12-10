package org.caojun.shotocr.accounting.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.caojun.shotocr.accounting.AccountingManager
import org.caojun.shotocr.accounting.CorrectionHooks
import org.caojun.shotocr.accounting.EditableReceipt
import org.caojun.shotocr.accounting.data.toEditableReceipt
import org.caojun.shotocr.classification.repository.CategoryRepository
import org.caojun.shotocr.database.data.AppDatabase
import org.caojun.shotocr.classification.repository.CategoryRuleRepository
import org.caojun.shotocr.classification.classifier.CategoryClassifier
import java.io.ByteArrayOutputStream

class ConfirmActivity : ComponentActivity() {

    companion object {
        private const val TAG = "ShotOCR/Confirm"
        private const val IMAGE_QUALITY = 80
    }

    private var pendingDeleteUri: Uri? = null
    private var deleteFinishesActivity = true

    private val deleteLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            Log.d(TAG, "Screenshot deleted successfully")
        } else {
            Log.d(TAG, "Screenshot deletion cancelled or failed")
        }
        pendingDeleteUri = null
        if (deleteFinishesActivity) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        CategoryRepository.init(this)
        CategoryRuleRepository.init(this)

        val deleteUri = intent.getStringExtra("delete_screenshot_uri")
        val receiptId = intent.getLongExtra("receipt_id", -1)

        if (receiptId > 0) {
            loadExistingReceipt(receiptId, deleteUri?.takeIf { it.isNotEmpty() })
            return
        }

        if (!deleteUri.isNullOrEmpty()) {
            deleteScreenshot(Uri.parse(deleteUri))
            return
        }

        val uriString = intent.getStringExtra("screenshot_uri") ?: ""
        val rawText = intent.getStringExtra("raw_text") ?: ""
        val amount = intent.getStringExtra("amount") ?: ""
        val discount = intent.getStringExtra("discount") ?: ""
        val originalAmount = intent.getStringExtra("original_amount") ?: ""
        val storeName = intent.getStringExtra("store_name") ?: ""
        val paymentTime = intent.getStringExtra("payment_time") ?: ""
        val paymentMethod = intent.getStringExtra("payment_method") ?: ""
        val orderNumber = intent.getStringExtra("order_number") ?: ""
        val sourceApp = intent.getStringExtra("source_app") ?: ""
        val screenshotImage = intent.getByteArrayExtra("screenshot_image")

        loadNewReceipt(
            uriString, rawText, amount, discount, originalAmount,
            storeName, paymentTime, paymentMethod, orderNumber, sourceApp,
            screenshotImage
        )
    }

    private fun loadExistingReceipt(receiptId: Long, duplicateScreenshotUri: String?) {
        lifecycleScope.launch {
            val receipt = AccountingManager.getById(receiptId)
            if (receipt != null) {
                val deleteUri = duplicateScreenshotUri?.let { Uri.parse(it) }
                setContent {
                    MaterialTheme {
                        ConfirmScreen(
                            receipt = receipt,
                            onSaved = { savedReceipt -> handleSave(savedReceipt) },
                            onCancel = { finish() },
                            onDeleteScreenshot = {
                                deleteUri?.let { deleteScreenshot(it, finishAfter = false) }
                            },
                            initialDeleteScreenshot = deleteUri != null,
                            onRememberCorrection = { json ->
                                CorrectionHooks.remember?.invoke(receipt.rawText, json)
                            }
                        )
                    }
                }
            } else {
                Log.e(TAG, "Receipt not found: $receiptId")
                if (!duplicateScreenshotUri.isNullOrEmpty()) {
                    deleteScreenshot(Uri.parse(duplicateScreenshotUri))
                } else {
                    finish()
                }
            }
        }
    }

    private fun loadNewReceipt(
        uriString: String,
        rawText: String,
        amount: String,
        discount: String,
        originalAmount: String,
        storeName: String,
        paymentTime: String,
        paymentMethod: String,
        orderNumber: String,
        sourceApp: String,
        screenshotImage: ByteArray?
    ) {
        val screenshotUri = if (uriString.isNotEmpty()) Uri.parse(uriString) else Uri.EMPTY

        lifecycleScope.launch {
            val imageBytes = screenshotImage ?: if (screenshotUri != Uri.EMPTY) {
                compressImage(screenshotUri)
            } else null

            val suggestedCategoryId = CategoryClassifier.suggest(storeName, rawText)

            val receipt = EditableReceipt(
                screenshotUri = screenshotUri,
                screenshotImage = imageBytes,
                rawText = rawText,
                amount = amount,
                discount = discount,
                originalAmount = originalAmount,
                storeName = storeName,
                paymentTime = paymentTime,
                paymentMethod = paymentMethod,
                orderNumber = orderNumber,
                sourceApp = sourceApp,
                categoryId = suggestedCategoryId ?: EditableReceipt.DEFAULT_CATEGORY_ID,
                origin = EditableReceipt.ORIGIN_MANUAL
            )

            val duplicate = withContext(Dispatchers.IO) {
                findDuplicate(receipt)
            }
            val editable = if (duplicate != null) {
                receipt.copy(id = duplicate.id, categoryId = duplicate.categoryId)
            } else {
                receipt
            }

            setContent {
                MaterialTheme {
                    ConfirmScreen(
                        receipt = editable,
                        duplicateReceipt = duplicate,
                        onSaved = { savedReceipt -> handleSave(savedReceipt) },
                        onCancel = { finish() },
                        onDeleteScreenshot = { deleteScreenshot(editable.screenshotUri) },
                        askDeleteOnCancel = editable.screenshotUri != Uri.EMPTY,
                        autoSuggestedCategoryId = suggestedCategoryId,
                        onRememberCorrection = { json ->
                            CorrectionHooks.remember?.invoke(rawText, json)
                        },
                        onOpenDuplicate = { existing -> openExistingReceipt(existing.id) }
                    )
                }
            }
        }
    }

    private suspend fun findDuplicate(receipt: EditableReceipt): EditableReceipt? {
        val dao = AppDatabase.getInstance(this).receiptDao()
        val excludeId = receipt.id.coerceAtLeast(-1L)
        if (receipt.orderNumber.isNotBlank()) {
            dao.getByOrderNumberExcludingId(
                receipt.orderNumber,
                receipt.sourceApp,
                excludeId
            )?.let { return it.toEditableReceipt() }
        }
        if (receipt.paymentTime.isNotBlank()) {
            dao.getByPaymentTimeExcludingId(
                receipt.paymentTime,
                receipt.sourceApp,
                excludeId
            )?.let { return it.toEditableReceipt() }
        }
        return null
    }

    private fun openExistingReceipt(id: Long) {
        startActivity(
            Intent(this, ConfirmActivity::class.java).apply {
                putExtra("receipt_id", id)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        )
    }

    private fun handleSave(savedReceipt: EditableReceipt) {
        lifecycleScope.launch {
            if (savedReceipt.paymentTime.isBlank()) {
                Toast.makeText(
                    this@ConfirmActivity,
                    org.caojun.shotocr.accounting.R.string.payment_time_required,
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            val duplicate = withContext(Dispatchers.IO) {
                findDuplicate(savedReceipt)
            }
            if (duplicate != null) {
                Toast.makeText(
                    this@ConfirmActivity,
                    org.caojun.shotocr.accounting.R.string.duplicate_bill_save_block,
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            if (savedReceipt.id > 0) {
                AccountingManager.update(savedReceipt)
            } else {
                AccountingManager.save(savedReceipt)
            }

            if (savedReceipt.screenshotUri != Uri.EMPTY) {
                deleteScreenshot(savedReceipt.screenshotUri)
            } else {
                finish()
            }
        }
    }

    private fun deleteScreenshot(screenshotUri: Uri, finishAfter: Boolean = true) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val pendingIntent = MediaStore.createDeleteRequest(
                    contentResolver,
                    listOf(screenshotUri)
                )
                pendingDeleteUri = screenshotUri
                deleteFinishesActivity = finishAfter
                deleteLauncher.launch(
                    IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create delete request", e)
                if (finishAfter) finish()
            }
        } else {
            try {
                contentResolver.delete(screenshotUri, null, null)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to delete screenshot", e)
            }
            if (finishAfter) finish()
        }
    }

    private suspend fun compressImage(screenshotUri: Uri): ByteArray? {
        return withContext(Dispatchers.IO) {
            try {
                contentResolver.openInputStream(screenshotUri)?.use { input ->
                    val bitmap = BitmapFactory.decodeStream(input)
                    val outputStream = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, IMAGE_QUALITY, outputStream)
                    bitmap.recycle()
                    outputStream.toByteArray()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to compress image", e)
                null
            }
        }
    }
}

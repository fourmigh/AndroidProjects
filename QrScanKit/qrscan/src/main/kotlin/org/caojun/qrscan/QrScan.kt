package org.caojun.qrscan

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/**
 * 由 [rememberQrScanLauncher] 返回的启动器，用于从 Compose 中打开扫码页。
 */
class QrScanLauncher internal constructor(
    private val launchAction: (prompt: String?, orientationLocked: Boolean) -> Unit,
) {
    /**
     * 打开扫码页。
     * @param prompt 覆盖默认提示文案，null 使用模块默认文案
     * @param orientationLocked 是否锁定竖屏
     */
    fun launch(prompt: String? = null, orientationLocked: Boolean = true) {
        launchAction(prompt, orientationLocked)
    }
}

/**
 * 记住一个二维码扫码启动器；扫码取消或结果为空时回调 null。
 * 相机权限由扫码页（zxing-android-embedded）自行申请，宿主的清单由本模块自动合并 CAMERA 权限。
 */
@Composable
fun rememberQrScanLauncher(
    prompt: String? = null,
    onResult: (String?) -> Unit,
): QrScanLauncher {
    val defaultPrompt = stringResource(R.string.qrscan_prompt)
    val resolvedPrompt = prompt ?: defaultPrompt
    val launcher = rememberLauncherForActivityResult(ScanContract()) { result ->
        onResult(QrResultNormalizer.normalize(result.contents))
    }
    return remember(launcher, resolvedPrompt) {
        QrScanLauncher { overridePrompt, orientationLocked ->
            val options = ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(overridePrompt ?: resolvedPrompt)
                .setBeepEnabled(false)
                .setOrientationLocked(orientationLocked)
                .setBarcodeImageEnabled(false)
            launcher.launch(options)
        }
    }
}

/**
 * 扫码结果规范化：去掉首尾空白与换行，空白结果视为取消。
 */
object QrResultNormalizer {
    fun normalize(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        return trimmed.ifEmpty { null }
    }
}

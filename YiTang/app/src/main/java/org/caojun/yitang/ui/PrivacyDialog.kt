package org.caojun.yitang.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.caojun.yitang.R

/**
 * 首次启动的高德隐私合规弹窗。
 *
 * 必须由用户明确同意后才能构造 MapView / 定位 / 搜索，
 * 否则高德 SDK 会白屏或返回错误（见 README 第五节）。
 */
@Composable
fun PrivacyDialog(onAgree: () -> Unit, onExit: () -> Unit) {
    AlertDialog(
        onDismissRequest = { /* 必须表态，不允许点外部关闭 */ },
        title = { Text(stringResource(R.string.privacy_title)) },
        text = { Text(stringResource(R.string.privacy_message)) },
        confirmButton = {
            TextButton(onClick = onAgree) {
                Text(stringResource(R.string.privacy_agree))
            }
        },
        dismissButton = {
            TextButton(onClick = onExit) {
                Text(stringResource(R.string.privacy_exit))
            }
        },
    )
}

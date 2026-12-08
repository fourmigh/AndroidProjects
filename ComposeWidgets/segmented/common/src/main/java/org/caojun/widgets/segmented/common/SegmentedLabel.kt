package org.caojun.widgets.segmented.common

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.style.TextOverflow

/** 两个风格实现共用的默认选项文本。 */
@Composable
fun SegmentedLabel(text: String) {
    Text(
        text = text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

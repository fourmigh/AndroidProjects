package org.caojun.widgets.segmented.material3

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonColors
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.caojun.widgets.segmented.common.SegmentedLabel

/**
 * Material3 风格的单选分段控件，固定等宽，默认使用主题 primary 作为选中色。
 *
 * @param options 选项列表
 * @param selected 当前选中项
 * @param onSelected 选择回调（返回选中项）
 * @param showIcon 是否显示 Material3 默认的选中图标
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> SegmentedControl(
    options: List<T>,
    selected: T,
    onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (T) -> Unit = { SegmentedLabel(it.toString()) },
    showIcon: Boolean = false,
    colors: SegmentedButtonColors = defaultSegmentedControlColors(),
) {
    if (options.isEmpty()) return
    val selectedIndex = options.indexOf(selected)

    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { itemIndex, item ->
            SegmentedButton(
                selected = itemIndex == selectedIndex,
                onClick = { onSelected(item) },
                shape = SegmentedButtonDefaults.itemShape(
                    index = itemIndex,
                    count = options.size
                ),
                modifier = Modifier.weight(1f),
                icon = if (showIcon) {
                    { SegmentedButtonDefaults.Icon(itemIndex == selectedIndex) }
                } else {
                    {}
                },
                colors = colors
            ) {
                label(item)
            }
        }
    }
}

/** 与当前 App 一致的分段控件配色。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun defaultSegmentedControlColors(): SegmentedButtonColors =
    SegmentedButtonDefaults.colors(
        activeContainerColor = MaterialTheme.colorScheme.primary,
        activeContentColor = MaterialTheme.colorScheme.onPrimary,
        inactiveContainerColor = MaterialTheme.colorScheme.surface,
        inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant
    )

package org.caojun.yitang.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.caojun.widgets.segmented.widgettheme.SegmentedControl
import org.caojun.yitang.R
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.domain.TransportMode
import java.util.Locale
import kotlin.math.roundToInt

private enum class EditTarget { WALK, RIDE, SPEED }

/**
 * 「骑行参数」卡片：默认折叠。
 *
 * - 方案类型用分段控件三选一（地铁 / 公交 / 都查）；
 * - 每个参数前有两项分段控件「开 / 关」：关掉只是本次查询不参与该判断，数值仍保留；
 * - 数字用输入框而不是滑块：滑块上限会被写死在控件里，用户想设 20km 就该能设 20km。
 *   距离单位：骑行用**公里**，步行用**米**。
 */
@Composable
fun RideSettingsCard(
    settings: RideSettings,
    onChange: (RideSettings) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<EditTarget?>(null) }

    val modeLabel = stringResource(
        when (settings.transportMode) {
            TransportMode.METRO -> R.string.mode_metro
            TransportMode.BUS -> R.string.mode_bus
            TransportMode.ALL -> R.string.mode_all
        }
    )

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ride_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(
                        R.string.ride_summary,
                        modeLabel,
                        settings.minWalkM,
                        formatKm(settings.maxRideM),
                        settings.rideSpeedKmh,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(
                        if (expanded) R.string.symbol_collapse else R.string.symbol_expand
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }

            if (expanded) {
                ModeSettingRow(
                    mode = settings.transportMode,
                    onChange = { onChange(settings.copy(transportMode = it)) },
                    hint = stringResource(
                        when (settings.transportMode) {
                            TransportMode.METRO -> R.string.mode_metro_hint
                            TransportMode.BUS -> R.string.mode_bus_hint
                            TransportMode.ALL -> R.string.mode_all_hint
                        }
                    ),
                )
                NumberSettingRow(
                    label = stringResource(R.string.ride_min_walk),
                    enabled = settings.minWalkEnabled,
                    onEnabledChange = { onChange(settings.copy(minWalkEnabled = it)) },
                    hint = when {
                        settings.minWalkEnabled -> stringResource(
                            R.string.ride_min_walk_hint_on, settings.minWalkM
                        )
                        else -> stringResource(R.string.ride_min_walk_hint_off)
                    },
                    valueText = "${settings.minWalkM}",
                    unit = stringResource(R.string.unit_meter),
                    onDecrease = {
                        onChange(settings.copy(minWalkM = settings.minWalkM - 100))
                    },
                    onIncrease = {
                        onChange(settings.copy(minWalkM = settings.minWalkM + 100))
                    },
                    onEdit = { editing = EditTarget.WALK },
                )
                NumberSettingRow(
                    label = stringResource(R.string.ride_max),
                    enabled = settings.maxRideEnabled,
                    onEnabledChange = { onChange(settings.copy(maxRideEnabled = it)) },
                    hint = when {
                        settings.maxRideEnabled -> stringResource(
                            R.string.ride_max_hint_on, formatKm(settings.maxRideM)
                        )
                        else -> stringResource(R.string.ride_max_hint_off)
                    },
                    valueText = formatKm(settings.maxRideM),
                    unit = stringResource(R.string.unit_kilometer),
                    onDecrease = {
                        onChange(settings.copy(maxRideM = settings.maxRideM - 500))
                    },
                    onIncrease = {
                        onChange(settings.copy(maxRideM = settings.maxRideM + 500))
                    },
                    onEdit = { editing = EditTarget.RIDE },
                )
                NumberSettingRow(
                    label = stringResource(R.string.ride_speed),
                    enabled = settings.rideSpeedEnabled,
                    onEnabledChange = { onChange(settings.copy(rideSpeedEnabled = it)) },
                    hint = when {
                        settings.rideSpeedEnabled -> stringResource(
                            R.string.ride_speed_hint_on, settings.rideSpeedKmh
                        )
                        else -> stringResource(R.string.ride_speed_hint_off)
                    },
                    valueText = "${settings.rideSpeedKmh}",
                    unit = stringResource(R.string.unit_speed),
                    onDecrease = {
                        onChange(settings.copy(rideSpeedKmh = settings.rideSpeedKmh - 1))
                    },
                    onIncrease = {
                        onChange(settings.copy(rideSpeedKmh = settings.rideSpeedKmh + 1))
                    },
                    onEdit = { editing = EditTarget.SPEED },
                )
                ToggleSettingRow(
                    label = stringResource(R.string.ride_station_enum),
                    checked = settings.stationEnumEnabled,
                    onCheckedChange = { onChange(settings.copy(stationEnumEnabled = it)) },
                    hint = stringResource(
                        if (settings.stationEnumEnabled) R.string.ride_station_enum_hint_on
                        else R.string.ride_station_enum_hint_off
                    ),
                )
                TextButton(onClick = { onChange(RideSettings.DEFAULT) }) {
                    Text(stringResource(R.string.ride_restore))
                }
            }
        }
    }

    when (editing) {
        EditTarget.WALK -> NumberEditDialog(
            title = stringResource(R.string.ride_dialog_min_walk),
            initial = "${settings.minWalkM}",
            unit = stringResource(R.string.unit_meter),
            decimal = false,
            onConfirm = { value ->
                onChange(settings.copy(minWalkM = value.toInt()))
                editing = null
            },
            onDismiss = { editing = null },
        )
        EditTarget.RIDE -> NumberEditDialog(
            title = stringResource(R.string.ride_dialog_max),
            initial = formatKm(settings.maxRideM),
            unit = stringResource(R.string.unit_kilometer),
            decimal = true,
            onConfirm = { value ->
                onChange(settings.copy(maxRideM = (value * 1000).roundToInt()))
                editing = null
            },
            onDismiss = { editing = null },
        )
        EditTarget.SPEED -> NumberEditDialog(
            title = stringResource(R.string.ride_dialog_speed),
            initial = "${settings.rideSpeedKmh}",
            unit = stringResource(R.string.unit_speed),
            decimal = false,
            onConfirm = { value ->
                onChange(settings.copy(rideSpeedKmh = value.toInt()))
                editing = null
            },
            onDismiss = { editing = null },
        )
        null -> Unit
    }
}

@Composable
private fun ModeSettingRow(
    mode: TransportMode,
    onChange: (TransportMode) -> Unit,
    hint: String,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.ride_mode),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            SegmentedControl(
                options = TransportMode.entries,
                selected = mode,
                onSelected = onChange,
                modifier = Modifier.width(168.dp),
                label = {
                    Text(
                        stringResource(
                            when (it) {
                                TransportMode.METRO -> R.string.mode_metro
                                TransportMode.BUS -> R.string.mode_bus
                                TransportMode.ALL -> R.string.mode_all
                            }
                        )
                    )
                },
            )
        }
        SettingHint(hint)
    }
}

@Composable
private fun NumberSettingRow(
    label: String,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    hint: String,
    valueText: String,
    unit: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    onEdit: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            ToggleSegmented(checked = enabled, onCheckedChange = onEnabledChange)
            Spacer(Modifier.width(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.alpha(if (enabled) 1f else 0.38f),
            ) {
                TextButton(
                    onClick = onDecrease,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.size(32.dp),
                ) {
                    Text(
                        stringResource(R.string.symbol_decrease),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier
                        .clickable(onClick = onEdit)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
                TextButton(
                    onClick = onIncrease,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.size(32.dp),
                ) {
                    Text(
                        stringResource(R.string.symbol_increase),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = unit,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }
        }
        SettingHint(hint)
    }
}

@Composable
private fun ToggleSettingRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    hint: String,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            ToggleSegmented(checked = checked, onCheckedChange = onCheckedChange)
        }
        SettingHint(hint)
    }
}

/** 控件下方的小字说明，随当前开关/数值变化。 */
@Composable
private fun SettingHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
        modifier = Modifier.padding(top = 2.dp),
    )
}

/** 开关用两项分段控件「开 / 关」，与方案类型保持同一套控件风格。 */
@Composable
private fun ToggleSegmented(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    SegmentedControl(
        options = listOf(true, false),
        selected = checked,
        onSelected = onCheckedChange,
        modifier = modifier.width(76.dp),
        label = {
            Text(
                text = stringResource(if (it) R.string.toggle_on else R.string.toggle_off),
                style = MaterialTheme.typography.labelSmall,
            )
        },
    )
}

@Composable
private fun NumberEditDialog(
    title: String,
    initial: String,
    unit: String,
    decimal: Boolean,
    onConfirm: (Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    Dialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        error = null
                    },
                    singleLine = true,
                    suffix = { Text(unit) },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number
                    ),
                )
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                    TextButton(onClick = {
                        val value = text.trim().toDoubleOrNull()
                        if (value == null) {
                            error = context.getString(R.string.ride_invalid_number)
                        } else {
                            onConfirm(value)
                        }
                    }) { Text(stringResource(R.string.action_confirm)) }
                }
            }
        }
    }
}

private fun formatKm(meters: Int): String =
    String.format(Locale.US, "%.1f", meters / 1000.0)

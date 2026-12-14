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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.caojun.yitang.R
import org.caojun.yitang.domain.RideSettings
import java.util.Locale
import kotlin.math.roundToInt

private enum class EditTarget { WALK, RIDE, SPEED }

/**
 * 「骑行参数」卡片：默认折叠，展开后三个数字输入。
 *
 * 用数字输入而不是滑块：滑块的上限会被写死在控件里，
 * 用户想设 20km 就该能设 20km。距离单位：骑行用**公里**，步行用**米**。
 */
@Composable
fun RideSettingsCard(
    settings: RideSettings,
    onChange: (RideSettings) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<EditTarget?>(null) }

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
                NumberSettingRow(
                    label = stringResource(R.string.ride_min_walk),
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
private fun NumberSettingRow(
    label: String,
    valueText: String,
    unit: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    onEdit: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(76.dp),
        )
        TextButton(
            onClick = onDecrease,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.size(36.dp),
        ) {
            Text(stringResource(R.string.symbol_decrease), style = MaterialTheme.typography.titleMedium)
        }
        Text(
            text = valueText,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .clickable(onClick = onEdit)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
        TextButton(
            onClick = onIncrease,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.size(36.dp),
        ) {
            Text(stringResource(R.string.symbol_increase), style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = unit,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
        )
    }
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

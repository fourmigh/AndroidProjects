package org.caojun.yitang.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.caojun.widgets.segmented.widgettheme.SegmentedControl
import org.caojun.yitang.R
import org.caojun.yitang.domain.ConnectionPreference
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.ui.settings.NumberEditDialog
import org.caojun.yitang.ui.settings.NumberSettingRow
import org.caojun.yitang.ui.settings.SettingHint
import org.caojun.yitang.ui.settings.SettingsCard
import org.caojun.yitang.ui.settings.ToggleSettingRow
import org.caojun.yitang.ui.settings.formatKm
import kotlin.math.roundToInt

private enum class EditTarget { WALK, RIDE, SPEED }

/**
 * 「骑行参数」卡片：默认折叠。
 *
 * - 方案类型固定为都查，不提供切换；新增「排序偏好」两项分段控件（总时长优先 / 骑行距离优先）；
 * - 每个参数前有两项分段控件「开 / 关」：关掉只是本次查询不参与该判断，数值仍保留；
 * - 数字用输入框而不是滑块：滑块上限会被写死在控件里，用户想设 20km 就该能设 20km。
 *   距离单位：骑行用**公里**，步行用**米**。
 * - 卡片壳、开关、数字行与弹窗来自 [org.caojun.yitang.ui.settings]，缓存设置页复用同一套。
 */
@Composable
fun RideSettingsCard(
    settings: RideSettings,
    onChange: (RideSettings) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<EditTarget?>(null) }

    val preferenceLabel = stringResource(
        when (settings.connectionPreference) {
            ConnectionPreference.SHORTEST_DURATION -> R.string.connection_shortest_duration
            ConnectionPreference.SHORTEST_RIDE_DISTANCE -> R.string.connection_shortest_ride_distance
        }
    )

    SettingsCard(
        title = stringResource(R.string.ride_title),
        summary = stringResource(
            R.string.ride_summary,
            preferenceLabel,
            settings.minWalkM,
            formatKm(settings.maxRideM),
            settings.rideSpeedKmh,
        ),
        expanded = expanded,
        onExpandedChange = { expanded = it },
    ) {
        ConnectionPreferenceSettingRow(
            preference = settings.connectionPreference,
            onChange = { onChange(settings.copy(connectionPreference = it)) },
            hint = stringResource(
                when (settings.connectionPreference) {
                    ConnectionPreference.SHORTEST_DURATION ->
                        R.string.ride_connection_shortest_duration_hint
                    ConnectionPreference.SHORTEST_RIDE_DISTANCE ->
                        R.string.ride_connection_shortest_ride_distance_hint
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
private fun ConnectionPreferenceSettingRow(
    preference: ConnectionPreference,
    onChange: (ConnectionPreference) -> Unit,
    hint: String,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.ride_connection_pref),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            SegmentedControl(
                options = ConnectionPreference.entries,
                selected = preference,
                onSelected = onChange,
                modifier = Modifier.width(196.dp),
                label = {
                    Text(
                        stringResource(
                            when (it) {
                                ConnectionPreference.SHORTEST_DURATION ->
                                    R.string.connection_shortest_duration
                                ConnectionPreference.SHORTEST_RIDE_DISTANCE ->
                                    R.string.connection_shortest_ride_distance
                            }
                        )
                    )
                },
            )
        }
        SettingHint(hint)
    }
}

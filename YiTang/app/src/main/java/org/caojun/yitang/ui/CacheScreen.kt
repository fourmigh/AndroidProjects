package org.caojun.yitang.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.caojun.yitang.R
import org.caojun.yitang.domain.CacheSettings
import org.caojun.yitang.domain.PlanCacheEntry
import org.caojun.yitang.domain.RideSettings
import org.caojun.yitang.domain.ConnectionPreference
import org.caojun.yitang.ui.settings.NumberEditDialog
import org.caojun.yitang.ui.settings.NumberSettingRow
import org.caojun.yitang.ui.settings.SettingsCard
import org.caojun.yitang.ui.settings.ToggleSettingRow
import org.caojun.yitang.ui.settings.formatKm
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class CacheEdit { MIN_TRIP, MATCH_RADIUS }

/**
 * 缓存页：缓存设置 + 按骑行参数分组的缓存线路列表。
 * 点某条缓存进入只读方案页（复用 RoutesScreen，不请求高德）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CacheScreen(
    controller: PlanController,
    onBack: () -> Unit,
    onOpenEntry: (PlanCacheEntry) -> Unit,
) {
    val entries = controller.cacheEntries
    val currentSettings = controller.rideSettings
    // 当前骑行参数始终在选项里（即使暂无缓存），再附上缓存里出现过的其它参数组合
    val groups = remember(entries, currentSettings) {
        val distinct = entries.map { it.settings }.distinct()
        if (distinct.any { it == currentSettings }) distinct else listOf(currentSettings) + distinct
    }
    var selectedSettings by remember(currentSettings) { mutableStateOf(currentSettings) }
    var menuExpanded by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.cache_title)) },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CacheSettingsCard(
                settings = controller.cacheSettings,
                entryCount = entries.size,
                onChange = { controller.updateCacheSettings(it) },
                onClear = { controller.clearCache() },
            )

            if (entries.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.cache_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                    )
                }
            } else {
                // 骑行参数选择：一行单行跑马灯摘要 + 下拉菜单列出所有参数组合（不藏到屏幕外）
                Box(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = groups.size > 1) { menuExpanded = true }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.ride_title),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.width(12.dp))
                        MarqueeText(
                            text = settingsLabel(selectedSettings),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (groups.size > 1) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.symbol_collapse),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        groups.forEach { group ->
                            val selected = group == selectedSettings
                            DropdownMenuItem(
                                text = {
                                    MarqueeText(
                                        text = settingsLabel(group),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        bold = selected,
                                    )
                                },
                                onClick = {
                                    selectedSettings = group
                                    menuExpanded = false
                                },
                            )
                        }
                    }
                }

                val visible = entries
                    .filter { it.settings == selectedSettings }
                    .sortedByDescending { it.createdAtMs }
                if (visible.isEmpty()) {
                    Text(
                        text = stringResource(
                            if (selectedSettings == currentSettings) {
                                R.string.cache_group_current_empty
                            } else {
                                R.string.cache_group_empty
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(visible, key = { it.id }) { entry ->
                            CacheEntryRow(entry = entry, onClick = { onOpenEntry(entry) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CacheSettingsCard(
    settings: CacheSettings,
    entryCount: Int,
    onChange: (CacheSettings) -> Unit,
    onClear: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CacheEdit?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    val enabledLabel = stringResource(
        if (settings.cacheEnabled) R.string.toggle_on else R.string.toggle_off
    )

    SettingsCard(
        title = stringResource(R.string.cache_settings_title),
        summary = stringResource(
            R.string.cache_summary,
            enabledLabel,
            settings.minTripM,
            settings.matchRadiusM,
        ),
        expanded = expanded,
        onExpandedChange = { expanded = it },
    ) {
        ToggleSettingRow(
            label = stringResource(R.string.cache_enabled),
            checked = settings.cacheEnabled,
            onCheckedChange = { onChange(settings.copy(cacheEnabled = it)) },
            hint = stringResource(
                if (settings.cacheEnabled) R.string.cache_enabled_hint_on
                else R.string.cache_enabled_hint_off
            ),
        )
        NumberSettingRow(
            label = stringResource(R.string.cache_min_trip),
            enabled = settings.minTripEnabled,
            onEnabledChange = { onChange(settings.copy(minTripEnabled = it)) },
            hint = if (settings.minTripEnabled) {
                stringResource(R.string.cache_min_trip_hint_on, settings.minTripM)
            } else {
                stringResource(R.string.cache_min_trip_hint_off)
            },
            valueText = "${settings.minTripM}",
            unit = stringResource(R.string.unit_meter),
            onDecrease = { onChange(settings.copy(minTripM = settings.minTripM - 100)) },
            onIncrease = { onChange(settings.copy(minTripM = settings.minTripM + 100)) },
            onEdit = { editing = CacheEdit.MIN_TRIP },
        )
        NumberSettingRow(
            label = stringResource(R.string.cache_match_radius),
            enabled = settings.matchRadiusEnabled,
            onEnabledChange = { onChange(settings.copy(matchRadiusEnabled = it)) },
            hint = if (settings.matchRadiusEnabled) {
                stringResource(R.string.cache_match_radius_hint_on, settings.matchRadiusM)
            } else {
                stringResource(R.string.cache_match_radius_hint_off)
            },
            valueText = "${settings.matchRadiusM}",
            unit = stringResource(R.string.unit_meter),
            onDecrease = { onChange(settings.copy(matchRadiusM = settings.matchRadiusM - 100)) },
            onIncrease = { onChange(settings.copy(matchRadiusM = settings.matchRadiusM + 100)) },
            onEdit = { editing = CacheEdit.MATCH_RADIUS },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = { confirmClear = true },
                enabled = entryCount > 0,
            ) {
                Text(stringResource(R.string.cache_clear))
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.cache_count, entryCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
        }
    }

    when (editing) {
        CacheEdit.MIN_TRIP -> NumberEditDialog(
            title = stringResource(R.string.cache_dialog_min_trip),
            initial = "${settings.minTripM}",
            unit = stringResource(R.string.unit_meter),
            decimal = false,
            onConfirm = { value ->
                onChange(settings.copy(minTripM = value.toInt()))
                editing = null
            },
            onDismiss = { editing = null },
        )
        CacheEdit.MATCH_RADIUS -> NumberEditDialog(
            title = stringResource(R.string.cache_dialog_match_radius),
            initial = "${settings.matchRadiusM}",
            unit = stringResource(R.string.unit_meter),
            decimal = false,
            onConfirm = { value ->
                onChange(settings.copy(matchRadiusM = value.toInt()))
                editing = null
            },
            onDismiss = { editing = null },
        )
        null -> Unit
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.cache_clear_title)) },
            text = { Text(stringResource(R.string.cache_clear_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClear()
                }) { Text(stringResource(R.string.action_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MarqueeText(
    text: String,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    bold: Boolean = false,
) {
    Text(
        text = text,
        style = style,
        color = color,
        fontWeight = if (bold) FontWeight.SemiBold else null,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        modifier = modifier.basicMarquee(
            initialDelayMillis = 800,
            repeatDelayMillis = 1200,
            velocity = 30.dp,
        ),
    )
}

@Composable
private fun settingsLabel(settings: RideSettings): String {
    val preferenceLabel = stringResource(
        when (settings.connectionPreference) {
            ConnectionPreference.SHORTEST_DURATION -> R.string.connection_shortest_duration
            ConnectionPreference.SHORTEST_RIDE_DISTANCE -> R.string.connection_shortest_ride_distance
        }
    )
    val base = stringResource(
        R.string.ride_summary,
        preferenceLabel,
        settings.minWalkM,
        formatKm(settings.maxRideM),
        settings.rideSpeedKmh,
    )
    val offLabels = buildList {
        if (!settings.minWalkEnabled) add(stringResource(R.string.ride_min_walk))
        if (!settings.maxRideEnabled) add(stringResource(R.string.ride_max))
        if (!settings.rideSpeedEnabled) add(stringResource(R.string.ride_speed))
        if (!settings.stationEnumEnabled) add(stringResource(R.string.ride_station_enum))
    }
    val suffix = if (offLabels.isEmpty()) {
        ""
    } else {
        stringResource(R.string.cache_params_off_suffix, offLabels.joinToString("、"))
    }
    return base + suffix
}

@Composable
private fun CacheEntryRow(entry: PlanCacheEntry, onClick: () -> Unit) {
    val time = remember(entry.createdAtMs) {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(entry.createdAtMs))
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.routes_origin_to_dest,
                        entry.origin.name,
                        entry.destination.name,
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(
                        R.string.cache_item_subtitle,
                        stringResource(R.string.cache_routes_count, entry.result.routes.size),
                        time,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }
            Text(
                text = stringResource(R.string.symbol_expand),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

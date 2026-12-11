package org.caojun.quotamonitor.ui

import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.caojun.quotamonitor.R
import org.caojun.quotamonitor.model.PlatformConfig
import org.caojun.quotamonitor.model.PlatformState
import org.caojun.quotamonitor.model.QuotaItem
import org.caojun.quotamonitor.model.QuotaSnapshot
import org.caojun.quotamonitor.model.Source
import org.caojun.quotamonitor.model.SyncStatus
import org.caojun.quotamonitor.ui.theme.QuotaColors
import org.caojun.quotamonitor.ui.theme.progressColor
import org.caojun.quotamonitor.viewmodel.HiddenWebFrame
import org.caojun.quotamonitor.viewmodel.QuotaController
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    controller: QuotaController,
    onOpenConsole: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onRecognize: (String) -> Unit,
) {
    val enabled = controller.configs.filter { it.enabled }
    Scaffold(
        containerColor = QuotaColors.current.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.dashboard_title), fontWeight = FontWeight.Bold)
                        Text(
                            stringResource(R.string.dashboard_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = QuotaColors.current.textSecondary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = QuotaColors.current.background,
                    titleContentColor = QuotaColors.current.textPrimary,
                    actionIconContentColor = QuotaColors.current.accent,
                ),
                actions = {
                    IconButton(onClick = { controller.refreshAll() }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = stringResource(R.string.action_refresh_all),
                            tint = QuotaColors.current.accent,
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = stringResource(R.string.action_settings),
                            tint = QuotaColors.current.accent,
                        )
                    }
                },
            )
        },
        bottomBar = { FooterBar() },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            // 常驻隐藏 WebView 宿主：全尺寸、置于内容下层、不拦截触摸。
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    HiddenWebFrame(context).also { frame ->
                        frame.addOnAttachStateChangeListener(
                            object : android.view.View.OnAttachStateChangeListener {
                                override fun onViewAttachedToWindow(v: android.view.View) {
                                    controller.bindHidden(frame as ViewGroup)
                                }

                                override fun onViewDetachedFromWindow(v: android.view.View) = Unit
                            },
                        )
                    }
                },
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(QuotaColors.current.background)
                    .padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (enabled.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.settings_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = QuotaColors.current.textSecondary,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    }
                }
                items(enabled, key = { it.id }) { config ->
                    PlatformCard(
                        config = config,
                        state = controller.states[config.id] ?: PlatformState(),
                        onRefresh = { controller.refresh(config.id) },
                        onOpenConsole = { onOpenConsole(config.id) },
                        onRecognize = { onRecognize(config.id) },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 平台卡片

@Composable
private fun PlatformCard(
    config: PlatformConfig,
    state: PlatformState,
    onRefresh: () -> Unit,
    onOpenConsole: () -> Unit,
    onRecognize: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = QuotaColors.current.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, QuotaColors.current.border),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    config.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = QuotaColors.current.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                StatusChip(state)
            }

            state.snapshot?.planName?.let { plan ->
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.plan_label, plan),
                    style = MaterialTheme.typography.bodyMedium,
                    color = QuotaColors.current.accent,
                    fontWeight = FontWeight.Medium,
                )
            }

            Spacer(Modifier.height(12.dp))

            when (state.status) {
                SyncStatus.IDLE -> EmptyHint(stringResource(R.string.hint_not_synced))

                SyncStatus.LOADING -> {
                    if (state.snapshot == null) {
                        EmptyHint(stringResource(R.string.hint_loading))
                    } else {
                        state.snapshot.items.forEach { MetricRow(it) }
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (state.progress.coerceIn(0, 100)) / 100f },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        color = QuotaColors.current.accent,
                        trackColor = QuotaColors.current.border,
                    )
                }

                SyncStatus.NEED_LOGIN -> {
                    EmptyHint(stringResource(R.string.hint_need_login))
                    Text(
                        state.message ?: stringResource(R.string.login_hint_default),
                        style = MaterialTheme.typography.bodySmall,
                        color = QuotaColors.current.warn,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                SyncStatus.ERROR -> {
                    state.snapshot?.let { snap ->
                        if (snap.items.isEmpty() && snap.lines.isEmpty()) {
                            EmptyHint(stringResource(R.string.hint_sync_failed))
                        } else {
                            snap.items.forEach { MetricRow(it) }
                        }
                    } ?: EmptyHint(stringResource(R.string.hint_sync_failed))
                    Text(
                        state.message ?: stringResource(R.string.hint_unknown_error),
                        style = MaterialTheme.typography.bodySmall,
                        color = QuotaColors.current.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                SyncStatus.OK -> {
                    val snap = state.snapshot
                    if (snap == null || (snap.items.isEmpty() && snap.lines.isEmpty())) {
                        EmptyHint(stringResource(R.string.hint_no_quota_data))
                    } else {
                        if (snap.items.isEmpty()) {
                            snap.lines.take(8).forEach { line ->
                                Text(
                                    line,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = QuotaColors.current.textPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(vertical = 1.dp),
                                )
                            }
                        } else {
                            snap.items.forEach { MetricRow(it) }
                        }
                        resetSummary(snap)?.let { reset ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                reset,
                                style = MaterialTheme.typography.bodySmall,
                                color = QuotaColors.current.warn,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(
                                    R.string.updated_at,
                                    formatTime(snap.capturedAt, stringResource(R.string.time_pattern)),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = QuotaColors.current.textSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                stringResource(
                                    if (snap.source == Source.NETWORK) {
                                        R.string.source_network
                                    } else {
                                        R.string.source_dom
                                    },
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = QuotaColors.current.textSecondary,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = state.status != SyncStatus.LOADING,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.action_refresh))
                }
                FilledTonalButton(
                    onClick = onOpenConsole,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        stringResource(
                            if (state.status == SyncStatus.NEED_LOGIN) {
                                R.string.action_login
                            } else {
                                R.string.action_open_page
                            },
                        ),
                    )
                }
            }
            if (state.status == SyncStatus.ERROR) {
                TextButton(onClick = onRecognize) {
                    Text(stringResource(R.string.action_recognize), color = QuotaColors.current.accent)
                }
            }
        }
    }
}

@Composable
private fun StatusChip(state: PlatformState) {
    val (label, color) = when (state.status) {
        SyncStatus.IDLE -> stringResource(R.string.status_idle) to QuotaColors.current.textSecondary
        SyncStatus.LOADING -> stringResource(R.string.status_loading) to QuotaColors.current.accent
        SyncStatus.NEED_LOGIN -> stringResource(R.string.status_need_login) to QuotaColors.current.warn
        SyncStatus.OK -> stringResource(R.string.status_ok) to QuotaColors.current.ok
        SyncStatus.ERROR -> stringResource(R.string.status_error) to QuotaColors.current.error
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        if (state.status == SyncStatus.LOADING) {
            CircularProgressIndicator(
                modifier = Modifier.size(10.dp),
                strokeWidth = 1.5.dp,
                color = QuotaColors.current.accent,
            )
            Spacer(Modifier.width(6.dp))
        } else {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(color, RoundedCornerShape(50)),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(label, fontSize = 11.sp, color = color, fontWeight = FontWeight.Medium)
    }
}

// ---------------------------------------------------------------- 单项额度

@Composable
private fun MetricRow(item: QuotaItem) {
    val fraction = item.fraction
    val color = progressColor(fraction)
    Column(modifier = Modifier.padding(vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    item.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = QuotaColors.current.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                item.resetHint?.let { hint ->
                    Text(
                        hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = QuotaColors.current.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                valueText(item),
                style = MaterialTheme.typography.bodyMedium,
                color = color,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(5.dp))
        LinearProgressIndicator(
            progress = { fraction ?: 0f },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp),
            color = color,
            trackColor = color.copy(alpha = 0.14f),
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
    }
}

@Composable
private fun valueText(item: QuotaItem): String = when {
    item.used != null && item.total != null -> {
        val pair = stringResource(
            R.string.value_pair,
            formatNumber(item.used),
            formatNumber(item.total),
        )
        val percent = item.percent
        if (percent != null) {
            pair + stringResource(R.string.value_percent_in_parens, formatPercentText(item.percentText, percent))
        } else {
            pair
        }
    }
    item.percent != null ->
        formatPercentText(item.percentText, item.percent) + stringResource(R.string.percent_suffix)
    item.used != null -> formatNumber(item.used)
    else -> stringResource(R.string.value_placeholder)
}

/**
 * 格式化百分比数值（不含 % 符号）：
 * 优先展示网页原始文本（小数位与网页完全一致），否则去掉尾随零兜底。
 * 绝不写死小数位数。
 */
internal fun formatPercentText(text: String?, value: Double): String {
    val trimmed = text?.trim()
    if (!trimmed.isNullOrEmpty() && trimmed.matches(Regex("""\d+(\.\d+)?"""))) {
        return trimmed
    }
    // 去尾随零：29.0 → "29"，13.510 → "13.51"，100.0 → "100"
    return BigDecimal.valueOf(value)
        .stripTrailingZeros()
        .toPlainString()
}

/** 数字格式化，缩写后缀走字符串资源。 */
@Composable
private fun formatNumber(v: Double): String {
    val abs = abs(v)
    return when {
        abs >= 1_000_000_000 ->
            oneDecimal(v / 1_000_000_000) + stringResource(R.string.compact_billion)
        abs >= 1_000_000 ->
            oneDecimal(v / 1_000_000) + stringResource(R.string.compact_million)
        abs >= 10_000 ->
            oneDecimal(v / 1_000) + stringResource(R.string.compact_thousand)
        v == v.toLong().toDouble() -> String.format(Locale.US, "%,d", v.toLong())
        else -> twoDecimals(v)
    }
}

private fun oneDecimal(v: Double): String = String.format(Locale.US, "%.1f", v)

private fun twoDecimals(v: Double): String = String.format(Locale.US, "%.2f", v)

private fun formatTime(ts: Long, pattern: String): String =
    SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ts))

/** 套餐级汇总：“剩余 28天 · 结束于 2026-12-20 23:59”（模板走字符串资源）。 */
@Composable
private fun resetSummary(snapshot: QuotaSnapshot): String? {
    val remain = snapshot.remainText
    val end = snapshot.endText
    return when {
        remain != null && end != null -> stringResource(
            R.string.reset_summary,
            stringResource(R.string.reset_remain, remain),
            stringResource(R.string.reset_end, end),
        )
        remain != null -> stringResource(R.string.reset_remain, remain)
        end != null -> stringResource(R.string.reset_end, end)
        else -> null
    }
}

// ---------------------------------------------------------------- 其他

@Composable
private fun EmptyHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = QuotaColors.current.textSecondary,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

/** 固定在屏幕底部的说明文字，与底边留出一个字的高度。 */
@Composable
private fun FooterBar() {
    Surface(
        color = QuotaColors.current.background,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            stringResource(R.string.footer_note),
            style = MaterialTheme.typography.bodySmall,
            color = QuotaColors.current.textSecondary,
            modifier = Modifier
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        )
    }
}

package org.caojun.quicksettings.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.caojun.quicksettings.MainViewModel
import org.caojun.quicksettings.UiState
import org.caojun.quicksettings.settings.SettingEntry
import org.caojun.quicksettings.settings.SettingsCatalog
import org.caojun.quicksettings.settings.SettingsNavigator
import org.caojun.shizuku.ShizukuState
import org.caojun.shizuku.autoreturn.ShizukuLaunchResult
import org.caojun.shizuku.waitingoverlay.ShizukuWaitingOverlay
import org.caojun.widgets.theme.LocalWidgetColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var query by rememberSaveable { mutableStateOf("") }

    // 悬浮窗权限是启动 Shizuku 后自动返回的前置条件：没有就先授权，授权后继续启动。
    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (ShizukuWaitingOverlay.isPermissionGranted(context)) {
            viewModel.openShizuku()
        }
    }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeMessage()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("快捷设置") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "permission") {
                PermissionStatusCard(
                    state = state,
                    onAuthorize = viewModel::authorize,
                    onRequestShizuku = viewModel::requestShizukuPermission,
                    onOpenShizuku = {
                        if (viewModel.openShizuku() ==
                            ShizukuLaunchResult.NEEDS_OVERLAY_PERMISSION
                        ) {
                            overlayLauncher.launch(
                                ShizukuWaitingOverlay.permissionIntent(context)
                            )
                        }
                    },
                )
            }
            item(key = "wireless") {
                WirelessDebugCard(
                    state = state,
                    onToggle = viewModel::toggle,
                    onOpenSystemPage = { openWirelessPage(context, viewModel) },
                )
            }
            item(key = "search") {
                SearchField(query = query, onQueryChange = { query = it })
            }

            if (query.isBlank()) {
                SettingsCatalog.groups.forEach { group ->
                    item(key = "group-$group") { GroupHeader(group) }
                    items(SettingsCatalog.inGroup(group), key = { it.id }) { entry ->
                        SettingRow(entry = entry) { openEntry(context, viewModel, entry) }
                    }
                }
            } else {
                val results = SettingsCatalog.search(query)
                if (results.isEmpty()) {
                    item(key = "empty") { EmptyResult() }
                } else {
                    items(results, key = { it.id }) { entry ->
                        SettingRow(entry = entry) { openEntry(context, viewModel, entry) }
                    }
                }
                item(key = "system-search") {
                    SystemSearchRow(query) {
                        if (!SettingsNavigator.openSystemSearch(context, query)) {
                            viewModel.notify("无法打开系统设置搜索")
                        }
                    }
                }
            }

            item(key = "bottom-space") { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun PermissionStatusCard(
    state: UiState,
    onAuthorize: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
) {
    val colors = LocalWidgetColors.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.container),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                state.canWrite -> {
                    Text(
                        text = "一键开关已就绪",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.accent,
                    )
                    Text(
                        text = "已获得系统设置权限，之后不再需要 Shizuku。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onContainer,
                    )
                }

                state.shizuku == ShizukuState.READY -> {
                    Text(
                        text = "用 Shizuku 授权一次",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "点开关会自动授权；授权永久有效，Shizuku 退出也不影响。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onContainer,
                    )
                    Button(onClick = onAuthorize, enabled = !state.busy) {
                        Text("立即授权")
                    }
                }

                state.shizuku == ShizukuState.PERMISSION_DENIED -> {
                    Text(
                        text = "Shizuku 已运行，尚未授权本应用",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "在 Shizuku 的授权弹窗里允许本应用，才能执行一次性授权。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onContainer,
                    )
                    Button(onClick = onRequestShizuku) {
                        Text("授权 Shizuku")
                    }
                }

                state.shizuku == ShizukuState.NOT_RUNNING -> {
                    Text(
                        text = "Shizuku 未运行",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "打开 Shizuku 并完成激活，再回来授权。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onContainer,
                    )
                    Button(onClick = onOpenShizuku) {
                        Text("打开 Shizuku")
                    }
                }

                else -> {
                    Text(
                        text = "未安装 Shizuku",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "没有 Shizuku 时仍可一键直达系统无线调试页，但无法直接切换开关。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onContainer,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text("搜索设置项：WiFi、蓝牙、开发者…") },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = "清空")
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun GroupHeader(group: String) {
    val colors = LocalWidgetColors.current
    Text(
        text = group,
        style = MaterialTheme.typography.labelLarge,
        color = colors.accent,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun SettingRow(entry: SettingEntry, onClick: () -> Unit) {
    val colors = LocalWidgetColors.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = colors.container),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = entry.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onContainer,
                )
            }
            Text(
                text = "›",
                style = MaterialTheme.typography.titleLarge,
                color = colors.onContainer,
            )
        }
    }
}

@Composable
private fun SystemSearchRow(query: String, onClick: () -> Unit) {
    val colors = LocalWidgetColors.current
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Text(
            text = "在系统设置中搜索「$query」",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.accent,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
        )
    }
}

@Composable
private fun EmptyResult() {
    val colors = LocalWidgetColors.current
    Text(
        text = "没有匹配的内置设置项，试试下面的系统搜索。",
        style = MaterialTheme.typography.bodySmall,
        color = colors.onContainer,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

private fun openEntry(context: Context, viewModel: MainViewModel, entry: SettingEntry) {
    if (!SettingsNavigator.openEntry(context, entry)) {
        viewModel.notify("无法打开「${entry.title}」")
    }
}

private fun openWirelessPage(context: Context, viewModel: MainViewModel) {
    if (!SettingsNavigator.openWirelessDebugging(context)) {
        viewModel.notify("无法打开无线调试页，请手动进入开发者选项")
    }
}

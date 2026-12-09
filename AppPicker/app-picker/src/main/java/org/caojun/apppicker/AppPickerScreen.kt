package org.caojun.apppicker

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AppPickerScreen(
    initialSelected: Set<String>,
    recommendedPrefixes: Set<String> = emptySet(),
    recommendedTitle: String = "",
    othersTitle: String = "",
    onSave: (Set<String>) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val repository = remember { InstalledAppRepository(context) }
    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(initialSelected) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            repository.loadLaunchableApps()
        }
        loading = false
    }

    val visibleApps = remember(apps, query) {
        val filtered = if (query.isBlank()) {
            apps
        } else {
            apps.filter {
                it.label.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
        }
        val collator = Collator.getInstance(Locale.SIMPLIFIED_CHINESE).apply {
            strength = Collator.PRIMARY
        }
        filtered.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    val recommendedApps = remember(visibleApps, recommendedPrefixes) {
        if (recommendedPrefixes.isEmpty()) {
            emptyList()
        } else {
            visibleApps.filter { app ->
                recommendedPrefixes.any { app.packageName.startsWith(it) }
            }
        }
    }

    val otherApps = remember(visibleApps, recommendedPrefixes) {
        if (recommendedPrefixes.isEmpty()) {
            visibleApps
        } else {
            visibleApps.filterNot { app ->
                recommendedPrefixes.any { app.packageName.startsWith(it) }
            }
        }
    }

    val showHeaders = recommendedApps.isNotEmpty() && otherApps.isNotEmpty()

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.app_picker_cancel))
                }
                Text(
                    text = stringResource(R.string.app_picker_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center
                )
                TextButton(onClick = { onSave(selected) }) {
                    Text(stringResource(R.string.app_picker_save))
                }
            }

            Text(
                text = stringResource(R.string.app_picker_selected_count, selected.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text(stringResource(R.string.app_picker_search)) },
                singleLine = true
            )

            when {
                loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }

                visibleApps.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.app_picker_empty),
                        color = MaterialTheme.colorScheme.outline
                    )
                }

                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    if (showHeaders) {
                        item(key = "group-recommended") {
                            GroupHeader(recommendedTitle)
                        }
                    }
                    items(recommendedApps, key = { "r-${it.packageName}" }) { app ->
                        AppRow(
                            app = app,
                            checked = app.packageName in selected,
                            onToggle = {
                                selected = if (app.packageName in selected) {
                                    selected - app.packageName
                                } else {
                                    selected + app.packageName
                                }
                            }
                        )
                    }
                    if (showHeaders) {
                        item(key = "group-others") {
                            GroupHeader(othersTitle)
                        }
                    }
                    items(otherApps, key = { "o-${it.packageName}" }) { app ->
                        AppRow(
                            app = app,
                            checked = app.packageName in selected,
                            onToggle = {
                                selected = if (app.packageName in selected) {
                                    selected - app.packageName
                                } else {
                                    selected + app.packageName
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(title: String) {
    if (title.isBlank()) return
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
    )
}

@Composable
private fun AppRow(
    app: InstalledApp,
    checked: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Column {
            Text(
                text = app.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

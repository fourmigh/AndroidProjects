package org.caojun.yitang.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import org.caojun.yitang.data.AmapLocationProvider
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.Poi

private enum class Field { ORIGIN, DEST }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    controller: PlanController,
    origin: Place?,
    dest: Place?,
    planning: Boolean,
    onOrigin: (Place?) -> Unit,
    onDest: (Place?) -> Unit,
    onSubmit: () -> Unit,
    onOpenSetup: () -> Unit,
) {
    var picker by remember { mutableStateOf<Field?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("一趟") },
                actions = {
                    TextButton(onClick = onOpenSetup) { Text("Key 自检") }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp),
            ) {
                LocationRow(
                    label = "起点",
                    value = origin?.name?.ifEmpty { null } ?: "选择起点",
                    filled = origin != null,
                    onClick = { picker = Field.ORIGIN },
                )
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                )
                LocationRow(
                    label = "终点",
                    value = dest?.name?.ifEmpty { null } ?: "选择终点",
                    filled = dest != null,
                    onClick = { picker = Field.DEST },
                )
            }

            Text(
                text = "当前城市：${PlanController.CITY_NAME}（${PlanController.CITY_CODE}）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
            )

            Button(
                onClick = onSubmit,
                enabled = origin != null && dest != null && !planning,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                if (planning) {
                    CircularProgressIndicator(
                        modifier = Modifier.width(20.dp).height(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("规划中…")
                } else {
                    Text("查路线", fontWeight = FontWeight.SemiBold)
                }
            }

            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
                ),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("支持", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text("· 公交/地铁 + 首末段骑行（自动判断值不值得骑）",
                        style = MaterialTheme.typography.bodySmall)
                    Text("· 同一条路线给出多套方案，按等效时间排序",
                        style = MaterialTheme.typography.bodySmall)
                    Text("· 首末接驳优先用地铁出入口，比站中心更准",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    when (picker) {
        Field.ORIGIN -> PlacePickerDialog(
            controller = controller,
            title = "选择起点",
            allowCurrentLocation = true,
            onPick = { onOrigin(it); picker = null },
            onDismiss = { picker = null },
        )
        Field.DEST -> PlacePickerDialog(
            controller = controller,
            title = "选择终点",
            allowCurrentLocation = false,
            onPick = { onDest(it); picker = null },
            onDismiss = { picker = null },
        )
        null -> Unit
    }
}

@Composable
private fun LocationRow(
    label: String,
    value: String,
    filled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(8.dp)
                .height(8.dp)
                .background(
                    color = if (label == "起点") Color(0xFF2DA44E) else Color(0xFFCF222E),
                    shape = CircleShape,
                ),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = if (filled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
            modifier = Modifier.weight(1f),
        )
        Text(
            "选择",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 地点选择弹窗：关键字搜索 + （起点可）用当前位置。
 *
 * 搜索与候选状态放在 [PlanController] 里，避免弹窗自己再建一套 API 与协程。
 * 城市固定上海；定位走 [AmapLocationProvider]，权限被拒时给提示而不是静默失败。
 */
@Composable
fun PlacePickerDialog(
    controller: PlanController,
    title: String,
    allowCurrentLocation: Boolean,
    onPick: (Place) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var locating by remember { mutableStateOf(false) }
    var locateError by remember { mutableStateOf<String?>(null) }

    // 每次打开都清掉上一次的候选，避免看到陈旧的搜索结果
    LaunchedEffect(Unit) { controller.clearCandidates() }

    fun locateNow() {
        locating = true
        locateError = null
        AmapLocationProvider(context).locateOnce { fix ->
            locating = false
            if (fix == null) {
                locateError = "定位失败，请检查定位权限或稍后重试"
            } else {
                onPick(
                    Place(
                        name = fix.address.ifEmpty { "当前位置" },
                        location = fix.location,
                        cityCode = PlanController.CITY_CODE,
                    )
                )
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) locateNow() else locateError = "没有定位权限"
    }

    fun startLocate() {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) locateNow()
        else permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    Dialog(onDismissRequest = { controller.clearCandidates(); onDismiss() }) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)

                if (allowCurrentLocation) {
                    OutlinedButton(
                        onClick = { startLocate() },
                        enabled = !locating,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (locating) {
                            CircularProgressIndicator(
                                Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("定位中…")
                        } else {
                            Text("使用当前位置")
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("搜索地点") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { controller.search(query) },
                        enabled = query.isNotBlank() && !controller.searching,
                    ) {
                        if (controller.searching) {
                            CircularProgressIndicator(
                                Modifier.width(16.dp).height(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text("搜索")
                        }
                    }
                }

                (locateError ?: controller.searchError)?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (controller.candidates.isNotEmpty()) {
                    HorizontalDivider()
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                    ) {
                        items(controller.candidates, key = { it.id + it.name }) { poi ->
                            CandidateRow(poi) {
                                onPick(
                                    Place(
                                        name = poi.name,
                                        location = poi.location,
                                        cityCode = poi.cityCode.ifEmpty { PlanController.CITY_CODE },
                                    )
                                )
                            }
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { controller.clearCandidates(); onDismiss() }) {
                        Text("取消")
                    }
                }
            }
        }
    }
}

@Composable
private fun CandidateRow(poi: Poi, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(poi.name, style = MaterialTheme.typography.bodyMedium)
        if (poi.address.isNotEmpty()) {
            Text(
                poi.address,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
            )
        }
    }
}

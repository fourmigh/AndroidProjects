package org.caojun.yitang.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import org.caojun.yitang.BuildConfig
import org.caojun.yitang.R
import org.caojun.yitang.data.AmapLocationProvider
import org.caojun.yitang.domain.City
import org.caojun.yitang.domain.Place
import org.caojun.yitang.domain.Poi
import org.caojun.yitang.domain.RideSettings

private enum class Field { ORIGIN, DEST }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    controller: PlanController,
    origin: Place?,
    dest: Place?,
    planning: Boolean,
    rideSettings: RideSettings,
    onRideSettingsChange: (RideSettings) -> Unit,
    onOrigin: (Place?) -> Unit,
    onDest: (Place?) -> Unit,
    onSubmit: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenCache: () -> Unit,
) {
    var picker by remember { mutableStateOf<Field?>(null) }
    var cityPicker by remember { mutableStateOf(false) }
    val swapDescription = stringResource(R.string.home_swap_desc)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    TextButton(onClick = onOpenCache) {
                        Text(stringResource(R.string.home_cache))
                    }
                    // Key 自检只是开发调试入口，release 包不显示
                    if (BuildConfig.DEBUG) {
                        TextButton(onClick = onOpenSetup) {
                            Text(stringResource(R.string.home_setup))
                        }
                    }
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
                Column {
                    LocationRow(
                        label = stringResource(R.string.home_origin),
                        isOrigin = true,
                        value = origin?.name?.ifEmpty { null } ?: stringResource(R.string.home_origin_hint),
                        filled = origin != null,
                        onClick = { picker = Field.ORIGIN },
                    )

                    // 分割线 + 右侧对调按钮：同一个 Box 内垂直居中，按钮圆心始终压在线上
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(30.dp)
                            .padding(horizontal = 16.dp),
                    ) {
                        HorizontalDivider(
                            modifier = Modifier.align(Alignment.Center),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .size(30.dp)
                                .clip(CircleShape)
                                // 用卡片底色遮住身后的分割线
                                .background(MaterialTheme.colorScheme.surface)
                                .border(
                                    width = 1.dp,
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                                    shape = CircleShape,
                                )
                                .clickable(enabled = origin != null || dest != null) {
                                    val o = origin
                                    val d = dest
                                    onOrigin(d)
                                    onDest(o)
                                }
                                .semantics { contentDescription = swapDescription },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.home_swap_symbol),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    LocationRow(
                        label = stringResource(R.string.home_dest),
                        isOrigin = false,
                        value = dest?.name?.ifEmpty { null } ?: stringResource(R.string.home_dest_hint),
                        filled = dest != null,
                        onClick = { picker = Field.DEST },
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { cityPicker = true }
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        R.string.home_city,
                        controller.city.name,
                        controller.city.code,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.city_modify),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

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
                    Text(stringResource(R.string.home_planning))
                } else {
                    Text(stringResource(R.string.home_search), fontWeight = FontWeight.SemiBold)
                }
            }

            // 下方可滚动：一趟的特点（可折叠）+ 骑行参数（可折叠）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SupportCard()
                RideSettingsCard(
                    settings = rideSettings,
                    onChange = onRideSettingsChange,
                )
            }
        }
    }

    when (picker) {
        Field.ORIGIN -> PlacePickerDialog(
            controller = controller,
            title = stringResource(R.string.picker_origin),
            allowCurrentLocation = true,
            onPick = { onOrigin(it); picker = null },
            onDismiss = { picker = null },
        )
        Field.DEST -> PlacePickerDialog(
            controller = controller,
            title = stringResource(R.string.picker_dest),
            allowCurrentLocation = false,
            onPick = { onDest(it); picker = null },
            onDismiss = { picker = null },
        )
        null -> Unit
    }

    if (cityPicker) {
        CityPickerDialog(
            controller = controller,
            onDismiss = {
                controller.clearCitySearch()
                cityPicker = false
            },
        )
    }
}

/** 「一趟的特点」卡片：默认收起，点标题展开。 */
@Composable
private fun SupportCard() {
    var expanded by remember { mutableStateOf(false) }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
        ),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.home_support_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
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
                Text(stringResource(R.string.home_support_1), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.home_support_2), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.home_support_3), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.home_support_4), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun LocationRow(
    label: String,
    isOrigin: Boolean,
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
                    color = if (isOrigin) Color(0xFF2DA44E) else Color(0xFFCF222E),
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
    }
}

/**
 * 地点选择弹窗：关键字搜索 + （起点可）用当前位置。
 *
 * 搜索与候选状态放在 [PlanController] 里，避免弹窗自己再建一套 API 与协程。
 * 城市取当前城市（可定位或手动修改）；定位走 [AmapLocationProvider]，权限被拒时给提示而不是静默失败。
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
                locateError = context.getString(R.string.picker_locate_failed)
            } else {
                val cityName = fix.cityName.ifEmpty { controller.city.name }
                val cityCode = fix.cityCode.ifEmpty { controller.city.code }
                // 定位到的城市写回当前城市，首页城市行与后续搜索都会跟着变
                if (fix.cityCode.isNotEmpty()) {
                    controller.updateCity(City(cityName, cityCode))
                }
                onPick(
                    Place(
                        name = fix.address.ifEmpty {
                            context.getString(R.string.picker_current_location)
                        },
                        location = fix.location,
                        cityCode = cityCode,
                    )
                )
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) locateNow() else locateError = context.getString(R.string.picker_no_permission)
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
                            Text(stringResource(R.string.picker_locating))
                        } else {
                            Text(stringResource(R.string.picker_use_current))
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text(stringResource(R.string.picker_search_hint)) },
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
                            Text(stringResource(R.string.action_search))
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
                                        cityCode = poi.cityCode.ifEmpty { controller.city.code },
                                    )
                                )
                            }
                        }
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { controller.clearCandidates(); onDismiss() }) {
                        Text(stringResource(R.string.action_cancel))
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

/**
 * 城市选择弹窗：按城市名搜索（高德行政区查询），或直接用当前位置识别。
 * 选中后写回 [PlanController.city] 并持久化。
 */
@Composable
private fun CityPickerDialog(
    controller: PlanController,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var locating by remember { mutableStateOf(false) }
    var locateError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { controller.clearCitySearch() }

    fun locateNow() {
        locating = true
        locateError = null
        AmapLocationProvider(context).locateOnce { fix ->
            locating = false
            if (fix == null) {
                locateError = context.getString(R.string.picker_locate_failed)
            } else if (fix.cityCode.isEmpty()) {
                locateError = context.getString(R.string.city_not_found)
            } else {
                controller.updateCity(
                    City(fix.cityName.ifEmpty { fix.cityCode }, fix.cityCode)
                )
                onDismiss()
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) locateNow() else locateError = context.getString(R.string.picker_no_permission)
    }

    fun startLocate() {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) locateNow()
        else permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(16.dp)) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.city_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            locateError = null
                            controller.clearCitySearch()
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.city_search_hint)) },
                    )
                    Button(
                        onClick = { controller.searchCity(query) },
                        enabled = !controller.citySearching && query.isNotBlank(),
                    ) {
                        if (controller.citySearching) {
                            CircularProgressIndicator(
                                Modifier.width(16.dp).height(16.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text(stringResource(R.string.action_search))
                        }
                    }
                }
                OutlinedButton(
                    onClick = { startLocate() },
                    enabled = !locating,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (locating) {
                        CircularProgressIndicator(
                            Modifier.width(16.dp).height(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.picker_locating))
                    } else {
                        Text(stringResource(R.string.city_use_current))
                    }
                }
                locateError?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                controller.cityError?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (controller.cityCandidates.isNotEmpty()) {
                    LazyColumn(Modifier.heightIn(max = 220.dp)) {
                        items(controller.cityCandidates) { city ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        controller.updateCity(city)
                                        onDismiss()
                                    }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = city.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = city.code,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            }
        }
    }
}

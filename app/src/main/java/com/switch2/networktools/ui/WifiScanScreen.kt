package com.switch2.networktools.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.switch2.networktools.data.WifiInspector
import com.switch2.networktools.model.WifiChannels
import com.switch2.networktools.model.WifiSsidGroup
import com.switch2.networktools.model.ChannelGroup
import com.switch2.networktools.model.Compatibility
import com.switch2.networktools.model.ScannedWifi
import com.switch2.networktools.model.SupportLevel
import com.switch2.networktools.model.SwitchCompatibility
import com.switch2.networktools.model.SwitchDevice
import com.switch2.networktools.model.SwitchRegion
import com.switch2.networktools.model.SwitchVariant
import com.switch2.networktools.model.WifiStatus

@Composable
fun WifiScanScreen(
    state: WifiUiState,
    viewModel: MainViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Re-read the associated link whenever this tab is opened, so a channel/band change made
    // while the app was in the background is not shown stale.
    LaunchedEffect(Unit) { viewModel.refreshNetwork() }
    val scanPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        // Some Android 13+ builds still require location as well as Nearby Devices for scan
        // results; request both only after the user taps Scan.
        arrayOf(
            Manifest.permission.NEARBY_WIFI_DEVICES,
            Manifest.permission.ACCESS_FINE_LOCATION,
        )
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    var showLocationDialog by rememberSaveable { mutableStateOf(false) }
    var showPermissionDialog by rememberSaveable { mutableStateOf(false) }
    var showInfoDialog by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val granted = scanPermissions.all { permission ->
            ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
        }
        if (granted) {
            if (viewModel.isLocationEnabled()) {
                viewModel.scanSurroundingWifi()
            } else {
                showLocationDialog = true
            }
        } else {
            showPermissionDialog = true
        }
    }

    val onScanClick: () -> Unit = {
        when {
            state.isScanning -> Unit
            !viewModel.isLocationEnabled() -> showLocationDialog = true
            scanPermissions.all { permission ->
                ContextCompat.checkSelfPermission(context, permission) ==
                    PackageManager.PERMISSION_GRANTED
            } -> viewModel.scanSurroundingWifi()
            else -> permissionLauncher.launch(scanPermissions)
        }
    }
    val channelCounts = remember(state.scanned) {
        WifiChannels.commonChannelCounts(state.scanned)
    }
    val groups = remember(state.scanned) {
        WifiChannels.groupBySsid(state.scanned)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "current") {
            CurrentWifiCard(
                state = state,
                onDeviceChange = viewModel::setSwitchDevice,
                onVariantChange = viewModel::setSwitchVariant,
            )
        }

        item(key = "scan_control") {
            ScanControlCard(state = state, onScanClick = onScanClick)
        }

        if (state.hasScanned && state.scanned.isNotEmpty()) {
            item(key = "channel_counts") { ChannelCountsCard(channelCounts) }
            item(key = "scan_header") {
                Text(
                    "附近 Wi-Fi（${groups.size}）",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            items(groups, key = { group -> group.networks.first().bssid + group.ssid }) { group ->
                WifiSsidCard(
                    group = group,
                    connectedBssid = state.status.bssid,
                    device = state.device,
                    variant = state.variant,
                )
            }
        }

        item(key = "matrix") {
            CompatibilityMatrixCard(
                device = state.device,
                onOpenInfo = { showInfoDialog = true },
            )
        }
    }

    if (showLocationDialog) {
        AlertDialog(
            onDismissRequest = { showLocationDialog = false },
            title = { Text("开启系统定位") },
            text = { Text("Wi-Fi 扫描需要开启系统定位。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLocationDialog = false
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                        }
                    },
                ) {
                    Text("去设置")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLocationDialog = false }) { Text("取消") }
            },
        )
    }

    if (showPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showPermissionDialog = false },
            title = { Text("需要权限") },
            text = {
                Text(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        "请允许“附近的设备”和“定位”权限后再扫描。"
                    } else {
                        "请允许“定位”权限后再扫描。"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPermissionDialog = false
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        }
                    },
                ) {
                    Text("去设置")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermissionDialog = false }) { Text("取消") }
            },
        )
    }

    if (showInfoDialog) {
        CompatibilityInfoDialog(onDismiss = { showInfoDialog = false })
    }
}

@Composable
private fun CurrentWifiCard(
    state: WifiUiState,
    onDeviceChange: (SwitchDevice) -> Unit,
    onVariantChange: (SwitchVariant) -> Unit,
) {
    val status = state.status
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("当前连接的 Wi-Fi", style = MaterialTheme.typography.titleMedium)

            if (status.vpnActive) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "VPN 已开启，默认 DNS 可能来自代理。",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            if (!status.connected) {
                Text(
                    "未连接 Wi-Fi",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (status.dnsServers.isNotEmpty()) {
                    InfoRow("默认 DNS", status.dnsServers.joinToString("、"))
                }
            } else {
                InfoRow("频段", status.band.label)
                InfoRow("信道 / 频率", formatChannelFrequency(status))
                InfoRow("Wi-Fi 代数", status.wifiGeneration ?: "未知")
                InfoRow("链路速率", status.linkSpeedMbps?.let { "$it Mbps" } ?: "未知")
                InfoRow("信号强度", status.rssiDbm?.let { "$it dBm" } ?: "未知")
                InfoRow(
                    "默认 DNS",
                    status.dnsServers.takeIf { it.isNotEmpty() }?.joinToString("、")
                        ?: "未知",
                )
            }

            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Text("设备与版本", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionMenu(
                    selected = state.device,
                    options = SwitchDevice.entries,
                    labelOf = { it.label },
                    onSelect = onDeviceChange,
                    modifier = Modifier.weight(1f),
                )
                SelectionMenu(
                    selected = state.variant,
                    options = SwitchVariant.entries,
                    labelOf = { it.label },
                    onSelect = onVariantChange,
                    modifier = Modifier.weight(1f),
                )
            }
            if (status.connected) {
                CompatibilityBanner(
                    compatibility = SwitchCompatibility.compatibility(
                        status.band,
                        status.channel,
                        state.device,
                        state.variant,
                    ),
                )
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.36f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(0.64f),
        )
    }
}

private fun formatChannelFrequency(status: WifiStatus): String {
    val channel = status.channel
    val frequency = status.frequencyMhz
    return when {
        channel != null && frequency != null -> "$channel · $frequency MHz"
        channel != null -> channel.toString()
        frequency != null -> "$frequency MHz"
        else -> "未知"
    }
}

@Composable
private fun <T> SelectionMenu(
    selected: T,
    options: List<T>,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                labelOf(selected),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(labelOf(option)) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun compatibilityColors(level: SupportLevel): Pair<Color, Color> = when (level) {
    SupportLevel.Supported -> MaterialTheme.colorScheme.primaryContainer to
        MaterialTheme.colorScheme.onPrimaryContainer
    SupportLevel.Dfs -> MaterialTheme.colorScheme.tertiaryContainer to
        MaterialTheme.colorScheme.onTertiaryContainer
    SupportLevel.Unsupported -> MaterialTheme.colorScheme.errorContainer to
        MaterialTheme.colorScheme.onErrorContainer
    SupportLevel.Unknown -> MaterialTheme.colorScheme.surfaceVariant to
        MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun CompatibilityBanner(
    compatibility: Compatibility,
) {
    val (container, content) = compatibilityColors(compatibility.level)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = container,
            contentColor = content,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                "${compatibility.level.symbol} ${compatibility.title}",
                style = MaterialTheme.typography.titleSmall,
            )
            if (compatibility.detail.isNotBlank()) {
                Text(compatibility.detail, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun CompatibilityTag(compatibility: Compatibility) {
    val (container, content) = compatibilityColors(compatibility.level)
    Surface(
        color = container,
        contentColor = content,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            "${compatibility.level.symbol} ${compatibility.title}",
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun ScanControlCard(
    state: WifiUiState,
    onScanClick: () -> Unit,
) {
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onScanClick,
                enabled = !state.isScanning,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = if (state.hasScanned) Icons.Default.Refresh else Icons.Default.Search,
                    contentDescription = null,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        state.isScanning -> "正在扫描…"
                        state.hasScanned -> "重新扫描"
                        else -> "扫描周围 Wi-Fi"
                    },
                )
            }
            if (state.isScanning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            state.scanMessage?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
    }
}

@Composable
private fun ChannelCountsCard(counts: Map<Int, Int>) {
    val recommended = WifiChannels.recommendedChannel(counts)
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("5 GHz 通用信道占用", style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WifiChannels.COMMON_5G_CHANNELS.forEach { channel ->
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text("$channel", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${counts[channel] ?: 0} 个邻居",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (recommended != null) {
                Text(
                    "推荐：信道 $recommended（${counts[recommended] ?: 0} 个邻居）",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun WifiSsidCard(
    group: WifiSsidGroup,
    connectedBssid: String?,
    device: SwitchDevice,
    variant: SwitchVariant,
) {
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    group.ssid,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (group.networks.size > 1) {
                    Text(
                        "${group.networks.size} 个频段",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            group.networks.forEach { wifi ->
                val connected = connectedBssid != null &&
                    wifi.bssid.equals(connectedBssid, ignoreCase = true)
                BandRow(
                    wifi = wifi,
                    connected = connected,
                    device = device,
                    variant = variant,
                )
            }
        }
    }
}

@Composable
private fun BandRow(
    wifi: ScannedWifi,
    connected: Boolean,
    device: SwitchDevice,
    variant: SwitchVariant,
) {
    val compatibility = SwitchCompatibility.compatibility(
        wifi.band,
        wifi.channel,
        device,
        variant,
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                buildString {
                    append(wifi.band.label)
                    append(" · ").append(wifi.channel?.let { "信道 $it" } ?: "信道未知")
                    append(" · ").append(wifi.frequencyMhz).append(" MHz")
                    append(" · ").append(wifi.channelWidthLabel)
                    wifi.wifiGeneration?.let { append(" · ").append(it) }
                },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Text("${wifi.rssiDbm} dBm", style = MaterialTheme.typography.labelLarge)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompatibilityTag(compatibility)
            if (connected) {
                Text(
                    "已连接",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun CompatibilityMatrixCard(
    device: SwitchDevice,
    onOpenInfo: () -> Unit,
) {
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${device.label} 信道兼容性",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onOpenInfo) { Text("数据说明") }
            }
            Text(
                "✓ 支持　△ DFS（可能需雷达检测）　✕ 不支持",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MatrixHeader()
            HorizontalDivider()
            ChannelGroup.entries.forEach { group ->
                MatrixRow(group, device)
            }
        }
    }
}

@Composable
private fun MatrixHeader() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "频段 / 信道",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1.8f),
        )
        SwitchRegion.entries.forEach { region ->
            Text(
                region.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MatrixRow(group: ChannelGroup, device: SwitchDevice) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            group.tableLabel,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1.8f),
        )
        SwitchRegion.entries.forEach { region ->
            val level = SwitchCompatibility.level(group, device, region)
            val color = when (level) {
                SupportLevel.Supported -> MaterialTheme.colorScheme.primary
                SupportLevel.Dfs -> MaterialTheme.colorScheme.tertiary
                SupportLevel.Unsupported -> MaterialTheme.colorScheme.onSurfaceVariant
                SupportLevel.Unknown -> MaterialTheme.colorScheme.outline
            }
            Text(
                level.symbol,
                style = MaterialTheme.typography.labelLarge,
                color = color,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CompatibilityInfoDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("兼容性数据说明") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "任天堂只公开频段与无线标准（Switch 2：2.4/5 GHz、802.11ax；上代 Switch：2.4/5 GHz、802.11ac），没有发布按地区/型号划分的逐信道白名单。矩阵是“官方频段资料 + 地区信道规划 + 公开实机反馈”的归纳，不是官方列表。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("已核对资料", style = MaterialTheme.typography.labelLarge)
                SourceBlock(
                    title = "Compatible Wireless Modes and Wireless Security Types（Switch 2 与上代 Switch 的频段/标准）",
                    url = "en-americas-support.nintendo.com/app/answers/detail/a_id/498/p/1095",
                )
                SourceBlock(
                    title = "Nintendo Switch 2 Important Information（EU）：2.4 GHz 2412–2472 MHz；5 GHz 5180–5250、5250–5320、5500–5700 MHz",
                    url = "nintendo.com/eu/media/downloads/support_1/nintendoswitch2/NSwitch2_ImportantInformation_EUR.pdf",
                )
                SourceBlock(
                    title = "无线连接支持（日本）：说明支持规格与故障排查，可用信道由无线接入点决定",
                    url = "support.nintendo.com/jp/switch2/play/use/internet/wireless/index.html",
                )
                SourceBlock(
                    title = "Wireless Regulatory Info for U.S.A. and Canada：5150–5350 MHz 限室内使用",
                    url = "en-americas-support.nintendo.com/app/answers/detail/a_id/22269/p/1095",
                )
                Text(
                    "矩阵口径：美/澳版 36–64、100–144、149–165；日版与欧/英版 36–64、100–140；港/台/韩/新按公开反馈保守归为 36–64、100–140，149–165 一般搜不到。2.4 GHz 全版本支持；6 GHz 全版本不支持。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "上代 Switch（含 OLED/Lite）非美/澳版通常只暴露 36–48；美/澳版与 Switch 2 相同，可用到 149–165。DFS 信道可能等待雷达检测，路由器地区设置与固件版本也会改变结果，请以实机搜索为准。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("知道了") }
        },
    )
}

@Composable
private fun SourceBlock(title: String, url: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("• $title", style = MaterialTheme.typography.bodySmall)
        Text(
            url,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

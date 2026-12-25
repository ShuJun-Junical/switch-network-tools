package com.switch2.networktools.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.switch2.networktools.model.BenchResult
import com.switch2.networktools.model.BenchStatus
import com.switch2.networktools.model.DnsRecommendation
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun DnsBenchScreen(
    state: BenchUiState,
    viewModel: MainViewModel,
    modifier: Modifier = Modifier,
) {
    var showDnsDialog by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val current = state.results.firstOrNull {
        it.status == BenchStatus.Resolving || it.status == BenchStatus.Downloading
    }
    val finishedCount = state.results.count { it.finished }
    val progress = if (state.servers.isEmpty()) {
        0f
    } else {
        (finishedCount.toFloat() / state.servers.size).coerceIn(0f, 1f)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.vpnActive) {
            item(key = "vpn") { VpnWarningCard() }
        }

        item(key = "config") {
            BenchmarkConfigCard(
                state = state,
                viewModel = viewModel,
                onManageDns = { showDnsDialog = true },
            )
        }

        if (state.endpoint != null || state.atum != null) {
            item(key = "preflight") { PreflightCard(state) }
        }

        state.recommendation?.let { recommendation ->
            item(key = "recommendation") {
                RecommendationCard(recommendation) { text -> copyDnsText(context, text) }
            }
        }

        if (state.isRunning) {
            item(key = "progress") {
                ProgressCard(
                    progress = progress,
                    finished = finishedCount,
                    total = state.servers.size,
                    current = current,
                )
            }
        }

        state.error?.let { error ->
            item(key = "error") { ErrorCard(error) }
        }

        if (state.results.isNotEmpty()) {
            item(key = "results_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "测速结果",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${state.results.count { it.successful }} / ${state.results.size} 成功",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(state.results, key = { it.server.ip }) { result ->
                ResultCard(result)
            }
        }
    }

    if (showDnsDialog) {
        CustomDnsDialog(state, viewModel, onDismiss = { showDnsDialog = false })
    }
}

@Composable
private fun VpnWarningCard() {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Warning, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Text(
                "VPN 已开启，关闭后再测速以获得真实直连速度。",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BenchmarkConfigCard(
    state: BenchUiState,
    viewModel: MainViewModel,
    onManageDns: () -> Unit,
) {
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("测速设置", style = MaterialTheme.typography.titleMedium)

            Text(
                "每个 DNS 限时 ${state.timeoutSeconds} 秒",
                style = MaterialTheme.typography.labelLarge,
            )
            Slider(
                value = state.timeoutSeconds.toFloat(),
                onValueChange = { viewModel.setTimeout(it.roundToInt()) },
                valueRange = 3f..15f,
                steps = 11,
                enabled = !state.isRunning,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "相同 IP 复用结果",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = state.dedupeEnabled,
                    onCheckedChange = viewModel::setDedupeEnabled,
                    enabled = !state.isRunning,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onManageDns,
                    enabled = !state.isRunning,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("自定义 DNS（${state.customServers.size}）")
                }
                Button(
                    onClick = {
                        if (state.isRunning) {
                            viewModel.stopBenchmark()
                        } else {
                            viewModel.startBenchmark()
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (state.isRunning) Icons.Default.Close else Icons.Default.PlayArrow,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when {
                            state.isRunning -> "停止"
                            state.results.isNotEmpty() -> "重新测速"
                            else -> "开始测速"
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PreflightCard(state: BenchUiState) {
    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("网络预检", style = MaterialTheme.typography.titleMedium)
            val endpoint = state.endpoint
            if (endpoint != null) {
                StatRow(
                    label = "下载端点",
                    value = if (endpoint.usedFallback) "备用端点" else "p01 主端点",
                    valueColor = if (endpoint.usedFallback) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        null
                    },
                )
            }

            val atum = state.atum
            when {
                atum != null -> {
                    if (atum.tlsMs == null) {
                        StatRow(
                            label = "游戏域名 TLS",
                            value = atum.error ?: "探测失败",
                            valueColor = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        val details = buildString {
                            append("${atum.tlsMs} ms")
                            atum.dnsMs?.let { append(" · DNS $it ms") }
                        }
                        StatRow(label = "游戏域名 TLS", value = details)
                    }
                }
                endpoint != null && state.isRunning -> {
                    StatRow(label = "游戏域名 TLS", value = "检测中…")
                }
            }
        }
    }
}

@Composable
private fun StatRow(
    label: String,
    value: String,
    valueColor: Color? = null,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.38f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor ?: MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.62f),
        )
    }
}

@Composable
private fun ProgressCard(
    progress: Float,
    finished: Int,
    total: Int,
    current: BenchResult?,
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
                    "测速中",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text("$finished / $total", style = MaterialTheme.typography.labelLarge)
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                current?.let { "${it.server.name} · ${it.server.ip}" } ?: "准备中…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RecommendationCard(
    recommendation: DnsRecommendation,
    onCopy: (String) -> Unit,
) {
    val primary = recommendation.primary
    val secondary = recommendation.secondary
    val copyText = buildString {
        append("首选 DNS：${primary.server.ip}")
        if (secondary != null) append("\n备用 DNS：${secondary.server.ip}")
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Switch 2 推荐 DNS", style = MaterialTheme.typography.titleMedium)
            RecommendationRow("首选", primary)
            if (secondary != null) {
                RecommendationRow("备用", secondary)
            }
            FilledTonalButton(
                onClick = { onCopy(copyText) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("复制 DNS")
            }
        }
    }
}

@Composable
private fun RecommendationRow(label: String, result: BenchResult) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Column(modifier = Modifier.weight(1f)) {
            Text(result.server.name, style = MaterialTheme.typography.titleSmall)
            Text(
                "${result.server.ip} · ${formatMbps(result.downloadMbps)} Mbps",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun ErrorCard(error: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Text(
            error,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun ResultCard(result: BenchResult) {
    val statusText = when (result.status) {
        BenchStatus.Pending -> "待测"
        BenchStatus.Resolving -> "解析中"
        BenchStatus.Downloading -> "下载中"
        BenchStatus.Done -> "完成"
        BenchStatus.Reused -> "复用"
        BenchStatus.Failed -> "失败"
        BenchStatus.Cancelled -> "已取消"
    }
    val statusColor = when (result.status) {
        BenchStatus.Done, BenchStatus.Reused -> MaterialTheme.colorScheme.primary
        BenchStatus.Failed -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val server = result.server

    Card {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.titleMedium)
                    val tags = buildString {
                        append(server.ip)
                        when {
                            server.isDefault -> append(" · 本机默认")
                            server.isCustom -> append(" · 自定义")
                        }
                    }
                    Text(
                        tags,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelLarge,
                    color = statusColor,
                )
            }

            when (result.status) {
                BenchStatus.Done, BenchStatus.Reused -> {
                    Text(
                        "${formatMbps(result.downloadMbps)} Mbps · ${formatMBps(result.downloadMBps)} MB/s",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "TTFB ${result.ttfbMs ?: 0} ms · DNS ${result.resolveMs ?: 0} ms",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        buildString {
                            append("解析 ${result.resolvedIp}")
                            result.reusedFrom?.let { append(" · 复用自 $it") }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                BenchStatus.Failed -> {
                    if (result.resolvedIp != null) {
                        Text(
                            "解析 ${result.resolvedIp} · DNS ${result.resolveMs ?: 0} ms",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        "原因：${result.error ?: "未知错误"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                BenchStatus.Downloading -> Text(
                    "已解析 ${result.resolvedIp} · DNS ${result.resolveMs ?: 0} ms，下载中…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                BenchStatus.Pending,
                BenchStatus.Resolving,
                BenchStatus.Cancelled,
                -> Unit
            }
        }
    }
}

@Composable
private fun CustomDnsDialog(
    state: BenchUiState,
    viewModel: MainViewModel,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var ip by rememberSaveable { mutableStateOf("") }
    var feedback by rememberSaveable { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义 DNS") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = ip,
                    onValueChange = {
                        ip = it
                        feedback = null
                    },
                    label = { Text("IPv4 地址") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        feedback = null
                    },
                    label = { Text("名称（可选）") },
                    singleLine = true,
                )
                feedback?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (state.customServers.isNotEmpty()) {
                    HorizontalDivider()
                    Text("已保存", style = MaterialTheme.typography.labelLarge)
                    state.customServers.forEach { server ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(server.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    server.ip,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { viewModel.removeCustomDns(server.ip) }) {
                                Text("删除")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val error = viewModel.addCustomDns(name, ip)
                    if (error == null) {
                        name = ""
                        ip = ""
                        feedback = null
                    } else {
                        feedback = error
                    }
                },
            ) {
                Text("添加")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

private fun copyDnsText(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("Switch 2 DNS", text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, "已复制 DNS 地址", Toast.LENGTH_SHORT).show()
    }
}

private fun formatMbps(value: Double): String = String.format(Locale.US, "%.1f", value)

private fun formatMBps(value: Double): String =
    String.format(Locale.US, if (value < 10.0) "%.2f" else "%.1f", value)

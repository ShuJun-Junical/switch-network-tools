package com.switch2.networktools.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.switch2.networktools.data.DnsPresets
import com.switch2.networktools.data.DnsResolution
import com.switch2.networktools.data.SpeedTester
import com.switch2.networktools.data.WifiInspector
import com.switch2.networktools.model.AtumProbe
import com.switch2.networktools.model.BenchRanking
import com.switch2.networktools.model.BenchResult
import com.switch2.networktools.model.BenchStatus
import com.switch2.networktools.model.DnsRecommendation
import com.switch2.networktools.model.DnsServer
import com.switch2.networktools.model.EndpointInfo
import com.switch2.networktools.model.ScannedWifi
import com.switch2.networktools.model.SwitchDevice
import com.switch2.networktools.model.SwitchVariant
import com.switch2.networktools.model.WifiStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BenchUiState(
    val servers: List<DnsServer> = emptyList(),
    val customServers: List<DnsServer> = emptyList(),
    val results: List<BenchResult> = emptyList(),
    val isRunning: Boolean = false,
    val timeoutSeconds: Int = 6,
    val dedupeEnabled: Boolean = true,
    val endpoint: EndpointInfo? = null,
    val atum: AtumProbe? = null,
    val recommendation: DnsRecommendation? = null,
    val error: String? = null,
    val vpnActive: Boolean = false,
)

data class WifiUiState(
    val status: WifiStatus = WifiStatus(),
    val device: SwitchDevice = SwitchDevice.Switch2,
    val variant: SwitchVariant = SwitchVariant.Jp,
    val scanned: List<ScannedWifi> = emptyList(),
    val isScanning: Boolean = false,
    val hasScanned: Boolean = false,
    val scanMessage: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.applicationContext
    private val wifiInspector = WifiInspector(app)
    private val speedTester = SpeedTester()
    private val prefs = app.getSharedPreferences("ui_preferences", Context.MODE_PRIVATE)
    private val connectivityManager = app.getSystemService(ConnectivityManager::class.java)

    private val _bench = MutableStateFlow(BenchUiState())
    val bench: StateFlow<BenchUiState> = _bench.asStateFlow()

    private val _wifi = MutableStateFlow(
        WifiUiState(device = loadDevice(), variant = loadVariant()),
    )
    val wifi: StateFlow<WifiUiState> = _wifi.asStateFlow()

    private var benchJob: Job? = null
    private var scanJob: Job? = null

    private val isBenching: Boolean
        get() = benchJob?.isActive == true

    /**
     * Network callbacks fire far faster than a snapshot read is useful. Requests are conflated
     * here so a burst of onCapabilitiesChanged cannot queue coroutines or let an older read
     * overwrite a newer one.
     */
    private val refreshRequests = MutableSharedFlow<Unit>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshNetwork()
        override fun onLost(network: Network) = refreshNetwork()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
            refreshNetwork()

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
            refreshNetwork()
    }

    init {
        _bench.update { it.copy(customServers = DnsPresets.loadCustom(app)) }
        runCatching { connectivityManager.registerDefaultNetworkCallback(networkCallback) }
        viewModelScope.launch {
            refreshRequests.collectLatest { readNetwork() }
        }
        refreshNetwork()
    }

    /** Coalesced request to re-read the current connection; safe to call from UI or callbacks. */
    fun refreshNetwork() {
        refreshRequests.tryEmit(Unit)
    }

    private suspend fun readNetwork() {
        val status = withContext(Dispatchers.IO) { wifiInspector.readCurrentStatus() }
        _wifi.update { it.copy(status = status) }
        _bench.update { it.syncedWith(status) }
    }

    /**
     * The DNS list is derived from the phone's current DNS. Results are only dropped when that
     * list actually changed, so merely opening another tab never clears a finished benchmark.
     */
    private fun BenchUiState.syncedWith(status: WifiStatus): BenchUiState {
        if (isRunning) return copy(vpnActive = status.vpnActive)
        val servers = DnsPresets.withCurrentDefaults(status.dnsServers, customServers)
        if (servers == this.servers) return copy(vpnActive = status.vpnActive)
        return copy(
            servers = servers,
            vpnActive = status.vpnActive,
            results = emptyList(),
            endpoint = null,
            atum = null,
            recommendation = null,
            error = null,
        )
    }

    fun setTimeout(seconds: Int) {
        if (isBenching) return
        _bench.update { it.copy(timeoutSeconds = seconds.coerceIn(3, 15)) }
    }

    fun setDedupeEnabled(enabled: Boolean) {
        if (isBenching) return
        _bench.update { it.copy(dedupeEnabled = enabled) }
    }

    fun startBenchmark() {
        if (isBenching) return
        val snapshot = _bench.value
        if (snapshot.servers.isEmpty()) return
        val servers = snapshot.servers
        val timeoutMs = snapshot.timeoutSeconds * 1_000
        val dedupe = snapshot.dedupeEnabled

        _bench.update {
            it.copy(
                results = servers.map { server -> BenchResult(server) },
                isRunning = true,
                endpoint = null,
                atum = null,
                recommendation = null,
                error = null,
            )
        }

        benchJob = viewModelScope.launch {
            try {
                val endpoint = withContext(Dispatchers.IO) { speedTester.preflight() }
                _bench.update { it.copy(endpoint = endpoint) }
                _bench.update { it.copy(atum = probeAtumSafely()) }

                val reuseCache = mutableMapOf<String, BenchResult>()
                for (server in servers) {
                    ensureActive()
                    benchServer(server, endpoint, timeoutMs, dedupe, reuseCache)
                }
                ensureActive()
                finishBench(_bench.value.results)
            } catch (ce: CancellationException) {
                finishBench(_bench.value.results)
                throw ce
            } catch (e: Exception) {
                finishBench(_bench.value.results, e.message ?: "测速失败")
            } finally {
                _bench.update { if (it.isRunning) it.copy(isRunning = false) else it }
            }
        }
    }

    fun stopBenchmark() {
        val job = benchJob ?: return
        if (!job.isActive) return
        speedTester.cancelActive()
        job.cancel()
    }

    /** One DNS server, end to end. Split out of the loop so the orchestration stays flat. */
    private suspend fun benchServer(
        server: DnsServer,
        endpoint: EndpointInfo,
        timeoutMs: Int,
        dedupe: Boolean,
        reuseCache: MutableMap<String, BenchResult>,
    ) {
        updateResult(server.ip) { it.copy(status = BenchStatus.Resolving) }

        val resolution = resolveSafely(server.ip, endpoint.host)
        val resolvedIp = resolution.ip
        if (resolvedIp == null) {
            updateResult(server.ip) {
                it.copy(
                    status = BenchStatus.Failed,
                    resolveMs = resolution.elapsedMs,
                    error = resolution.error ?: "DNS 解析失败",
                )
            }
            return
        }

        val reusable = if (dedupe) reuseCache[resolvedIp] else null
        if (reusable != null) {
            updateResult(server.ip) {
                it.copy(
                    status = BenchStatus.Reused,
                    resolvedIp = resolvedIp,
                    resolveMs = resolution.elapsedMs,
                    ttfbMs = reusable.ttfbMs,
                    downloadMbps = reusable.downloadMbps,
                    reusedFrom = reusable.server.name,
                )
            }
            return
        }

        updateResult(server.ip) {
            it.copy(
                status = BenchStatus.Downloading,
                resolvedIp = resolvedIp,
                resolveMs = resolution.elapsedMs,
            )
        }
        try {
            val sample = withContext(Dispatchers.IO) {
                speedTester.download(
                    url = endpoint.url,
                    host = endpoint.host,
                    ip = resolvedIp,
                    durationMs = timeoutMs,
                )
            }
            val done = BenchResult(
                server = server,
                status = BenchStatus.Done,
                resolvedIp = resolvedIp,
                resolveMs = resolution.elapsedMs,
                ttfbMs = sample.ttfbMs,
                downloadMbps = sample.megabitsPerSecond,
            )
            updateResult(server.ip) { done }
            if (dedupe) reuseCache[resolvedIp] = done
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            updateResult(server.ip) {
                it.copy(status = BenchStatus.Failed, error = e.message ?: "下载失败")
            }
        }
    }

    private suspend fun resolveSafely(serverIp: String, host: String): DnsResolution =
        try {
            withContext(Dispatchers.IO) { speedTester.resolve(serverIp, host) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            DnsResolution(null, 0L, e.message ?: "DNS 解析失败")
        }

    /** ATUM is informational: its failure must never abort the DNS benchmark. */
    private suspend fun probeAtumSafely(): AtumProbe =
        try {
            withContext(Dispatchers.IO) { speedTester.probeAtum() }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AtumProbe(host = SpeedTester.ATUM_HOST, error = e.message ?: "ATUM 探测失败")
        }

    /** Single exit path: drop untouched nodes, mark aborted ones, rank and recommend. */
    private fun finishBench(results: List<BenchResult>, error: String? = null) {
        val attempted = BenchRanking.markCancelled(results.filter { it.status != BenchStatus.Pending })
        val ranked = BenchRanking.ranked(attempted)
        _bench.update {
            it.copy(
                results = ranked,
                recommendation = BenchRanking.recommendation(ranked),
                error = error ?: it.error,
                isRunning = false,
            )
        }
    }

    fun addCustomDns(name: String, ip: String): String? {
        if (isBenching) return "测速进行中，请先停止"
        val cleanIp = ip.trim()
        if (!DnsPresets.isValidIpv4(cleanIp)) return "请输入有效的 IPv4 地址"
        if (_bench.value.servers.any { it.ip == cleanIp }) return "该地址已在 DNS 列表中"

        val cleanName = name.trim().ifBlank { "自定义 DNS" }
        if ('|' in cleanName || '\n' in cleanName || '\r' in cleanName) {
            return "名称不能包含 | 或换行"
        }
        if (cleanName.length > 32) return "名称最多 32 个字符"

        applyCustom(
            _bench.value.customServers + DnsServer(
                name = cleanName,
                ip = cleanIp,
                group = "自定义",
                isCustom = true,
            ),
        )
        return null
    }

    fun removeCustomDns(ip: String) {
        if (isBenching) return
        applyCustom(_bench.value.customServers.filterNot { it.ip == ip })
    }

    fun setSwitchVariant(variant: SwitchVariant) {
        _wifi.update { it.copy(variant = variant) }
        prefs.edit().putString(KEY_VARIANT, variant.name).apply()
    }

    fun setSwitchDevice(device: SwitchDevice) {
        _wifi.update { it.copy(device = device) }
        prefs.edit().putString(KEY_DEVICE, device.name).apply()
    }

    fun isLocationEnabled(): Boolean = wifiInspector.isLocationEnabled()

    fun scanSurroundingWifi() {
        if (scanJob?.isActive == true) return
        if (!wifiInspector.isLocationEnabled()) {
            _wifi.update { it.copy(scanMessage = "请先开启系统定位。") }
            return
        }

        scanJob = viewModelScope.launch {
            _wifi.update { it.copy(isScanning = true, scanMessage = null) }
            try {
                val outcome = wifiInspector.scan()
                val message = when {
                    !outcome.started -> "扫描太频繁，请稍后再试。"
                    outcome.timedOut -> "扫描超时，请重试。"
                    !outcome.updated -> "未获取到新结果，请稍后重试。"
                    outcome.networks.isEmpty() -> "未发现 Wi-Fi。"
                    else -> null
                }
                _wifi.update {
                    it.copy(
                        scanned = outcome.networks,
                        isScanning = false,
                        hasScanned = true,
                        scanMessage = message,
                    )
                }
                // Location may have just been granted during this scan; re-read so the
                // "connected" marker can match the associated BSSID.
                refreshNetwork()
            } catch (ce: CancellationException) {
                _wifi.update { it.copy(isScanning = false) }
                throw ce
            } catch (e: Exception) {
                _wifi.update {
                    it.copy(isScanning = false, scanMessage = e.message ?: "扫描失败")
                }
            }
        }
    }

    override fun onCleared() {
        benchJob?.cancel()
        scanJob?.cancel()
        speedTester.cancelActive()
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        super.onCleared()
    }

    private fun applyCustom(custom: List<DnsServer>) {
        if (isBenching) return
        DnsPresets.saveCustom(app, custom)
        val servers = DnsPresets.withCurrentDefaults(_wifi.value.status.dnsServers, custom)
        _bench.update {
            it.copy(
                customServers = custom,
                servers = servers,
                results = emptyList(),
                endpoint = null,
                atum = null,
                recommendation = null,
                error = null,
            )
        }
    }

    private fun loadVariant(): SwitchVariant {
        val saved = prefs.getString(KEY_VARIANT, null)
        return SwitchVariant.entries.firstOrNull { it.name == saved } ?: SwitchVariant.Jp
    }

    private fun loadDevice(): SwitchDevice {
        val saved = prefs.getString(KEY_DEVICE, null)
        return SwitchDevice.entries.firstOrNull { it.name == saved } ?: SwitchDevice.Switch2
    }

    private fun updateResult(ip: String, transform: (BenchResult) -> BenchResult) {
        _bench.update { state ->
            state.copy(
                results = state.results.map { result ->
                    if (result.server.ip == ip) transform(result) else result
                },
            )
        }
    }

    private companion object {
        const val KEY_VARIANT = "switch_variant"
        const val KEY_DEVICE = "switch_device"
    }
}

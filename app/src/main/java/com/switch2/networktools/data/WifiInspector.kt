package com.switch2.networktools.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.switch2.networktools.model.ScannedWifi
import com.switch2.networktools.model.WifiChannels
import com.switch2.networktools.model.WifiStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class WifiScanOutcome(
    val networks: List<ScannedWifi>,
    val started: Boolean,
    val updated: Boolean,
    val timedOut: Boolean,
)

/**
 * Android boundary for Wi-Fi: reads the current connection and performs one manual scan.
 * All channel/SSID math lives in [WifiChannels]; this class only touches the platform.
 */
@Suppress("DEPRECATION")
class WifiInspector(context: Context) {
    companion object {
        const val SCAN_TIMEOUT_MS = 10_000L
        private const val PLACEHOLDER_BSSID = "02:00:00:00:00:00"
    }

    private val appContext = context.applicationContext
    private val connectivityManager = appContext.getSystemService(ConnectivityManager::class.java)
    private val wifiManager = appContext.getSystemService(WifiManager::class.java)
    private val locationManager = appContext.getSystemService(LocationManager::class.java)

    @SuppressLint("MissingPermission")
    fun readCurrentStatus(): WifiStatus {
        val activeNetwork = runCatching { connectivityManager.activeNetwork }.getOrNull()
        val activeCaps = activeNetwork.let { capsOf(it) }
        val vpnActive = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true

        val wifiNetwork = findWifiNetwork(activeNetwork, activeCaps)
        val wifiCaps = capsOf(wifiNetwork)
        val wifiInfo = readWifiInfo(wifiCaps)
        val dnsServers = readDnsServers(wifiNetwork, activeNetwork)

        if (wifiInfo == null) {
            return WifiStatus(
                connected = wifiNetwork != null,
                vpnActive = vpnActive,
                dnsServers = dnsServers,
            )
        }

        val frequency = wifiInfo.frequency.takeIf { it in 2400..7125 }
        return WifiStatus(
            connected = wifiNetwork != null || frequency != null,
            bssid = readBssid(wifiInfo),
            band = WifiChannels.bandOf(frequency),
            channel = frequency?.let { WifiChannels.frequencyToChannel(it) },
            frequencyMhz = frequency,
            wifiGeneration = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WifiChannels.wifiGeneration(wifiInfo.wifiStandard)
            } else {
                null
            },
            linkSpeedMbps = wifiInfo.linkSpeed.takeIf { it > 0 },
            rssiDbm = wifiInfo.rssi.takeIf { it in -120..0 },
            dnsServers = dnsServers,
            vpnActive = vpnActive,
        )
    }

    fun isLocationEnabled(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            locationManager.isLocationEnabled
        } else {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }.getOrDefault(false)

    /**
     * One manual scan: startScan() is called exactly once, then we wait for the system's
     * SCAN_RESULTS_AVAILABLE_ACTION broadcast (or time out). No polling loop is used.
     */
    suspend fun scan(): WifiScanOutcome = withContext(Dispatchers.Main.immediate) {
        val gate = CompletableDeferred<Boolean>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val updated = intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false
                gate.complete(updated)
            }
        }
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        val registered = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(receiver, filter)
            }
            true
        } catch (_: Exception) {
            false
        }
        if (!registered) return@withContext notStarted()

        try {
            val started = try {
                wifiManager.startScan()
            } catch (_: SecurityException) {
                false
            }
            if (!started) return@withContext notStarted()

            val updated = withTimeoutOrNull(SCAN_TIMEOUT_MS) { gate.await() }
            WifiScanOutcome(
                networks = readScanResults(),
                started = true,
                updated = updated == true,
                timedOut = updated == null,
            )
        } finally {
            runCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    @SuppressLint("MissingPermission")
    fun readScanResults(): List<ScannedWifi> {
        val results = try {
            wifiManager.scanResults
        } catch (_: Exception) {
            return emptyList()
        }
        return results.map { result ->
            val frequency = result.frequency
            ScannedWifi(
                ssid = result.SSID?.takeIf { it.isNotBlank() } ?: WifiChannels.HIDDEN_SSID,
                bssid = result.BSSID ?: "",
                band = WifiChannels.bandOf(frequency),
                channel = WifiChannels.frequencyToChannel(frequency),
                frequencyMhz = frequency,
                channelWidthLabel = WifiChannels.channelWidthLabel(result.channelWidth),
                rssiDbm = result.level,
                wifiGeneration = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WifiChannels.wifiGeneration(result.wifiStandard)
                } else {
                    null
                },
            )
        }.sortedByDescending { it.rssiDbm }
    }

    private fun notStarted() = WifiScanOutcome(
        networks = readScanResults(),
        started = false,
        updated = false,
        timedOut = false,
    )

    private fun capsOf(network: Network?): NetworkCapabilities? = network?.let {
        runCatching { connectivityManager.getNetworkCapabilities(it) }.getOrNull()
    }

    private fun linkOf(network: Network?): LinkProperties? = network?.let {
        runCatching { connectivityManager.getLinkProperties(it) }.getOrNull()
    }

    private fun findWifiNetwork(
        activeNetwork: Network?,
        activeCaps: NetworkCapabilities?,
    ): Network? = if (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
        activeNetwork
    } else {
        runCatching {
            connectivityManager.allNetworks.firstOrNull {
                capsOf(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
        }.getOrNull()
    }

    /** Prefers the modern transportInfo; falls back to WifiManager on API < 29. */
    private fun readWifiInfo(wifiCaps: NetworkCapabilities?): WifiInfo? {
        val transportInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { wifiCaps?.transportInfo as? WifiInfo }.getOrNull()
        } else {
            null
        }
        return transportInfo ?: runCatching { wifiManager.connectionInfo }.getOrNull()
    }

    /** Wi-Fi DNS when associated, otherwise the active network's DNS (e.g. VPN). */
    private fun readDnsServers(wifiNetwork: Network?, activeNetwork: Network?): List<String> {
        val wifiDns = linkOf(wifiNetwork)?.dnsServers.orEmpty()
        val activeDns = linkOf(activeNetwork)?.dnsServers.orEmpty()
        return (wifiDns.ifEmpty { activeDns })
            .mapNotNull { it.hostAddress?.substringBefore('%') }
            .distinct()
    }

    /** transportInfo may redact BSSID even with location granted, so also ask WifiManager. */
    private fun readBssid(info: WifiInfo): String? {
        val granted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        val managerBssid = runCatching { wifiManager.connectionInfo?.bssid }.getOrNull()
        return listOfNotNull(info.bssid, managerBssid)
            .firstOrNull { it.isNotBlank() && it != PLACEHOLDER_BSSID }
    }
}

package com.switch2.networktools.model

enum class WifiBand(val label: String) {
    Band24("2.4 GHz"),
    Band5("5 GHz"),
    Band6("6 GHz"),
    Unknown("未知"),
}

data class WifiStatus(
    val connected: Boolean = false,
    val bssid: String? = null,
    val band: WifiBand = WifiBand.Unknown,
    val channel: Int? = null,
    val frequencyMhz: Int? = null,
    val wifiGeneration: String? = null,
    val linkSpeedMbps: Int? = null,
    val rssiDbm: Int? = null,
    val dnsServers: List<String> = emptyList(),
    val vpnActive: Boolean = false,
)

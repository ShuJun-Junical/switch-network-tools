package com.switch2.networktools.model

import android.net.wifi.ScanResult

/**
 * Pure Wi-Fi channel/SSID math. Kept out of [com.switch2.networktools.data.WifiInspector] so the
 * rules stay unit-testable without an Android wrapper. ScanResult members used here are
 * compile-time int constants, so no platform class is loaded at runtime.
 */
object WifiChannels {
    val COMMON_5G_CHANNELS = listOf(36, 40, 44, 48)

    /** Placeholder SSID for scan results that hide their name. */
    const val HIDDEN_SSID = "（隐藏网络）"

    fun bandOf(frequencyMhz: Int?): WifiBand {
        val frequency = frequencyMhz ?: return WifiBand.Unknown
        return when (frequency) {
            in 2400..2500 -> WifiBand.Band24
            in 5150..5895 -> WifiBand.Band5
            in 5925..7125 -> WifiBand.Band6
            else -> WifiBand.Unknown
        }
    }

    /**
     * Band edges live only in [bandOf], so the two functions cannot disagree. Non-centre
     * frequencies (e.g. 5925 MHz, which is a band edge rather than a channel) map to a
     * non-positive number and are rejected instead of leaking "-5".
     */
    fun frequencyToChannel(frequencyMhz: Int): Int? {
        val channel = when (bandOf(frequencyMhz)) {
            WifiBand.Band24 -> if (frequencyMhz == 2484) 14 else (frequencyMhz - 2407) / 5
            WifiBand.Band5 -> (frequencyMhz - 5000) / 5
            WifiBand.Band6 -> (frequencyMhz - 5950) / 5
            WifiBand.Unknown -> return null
        }
        return channel.takeIf { it > 0 }
    }

    fun wifiGeneration(wifiStandard: Int): String? = when (wifiStandard) {
        ScanResult.WIFI_STANDARD_11N -> "Wi-Fi 4"
        ScanResult.WIFI_STANDARD_11AC -> "Wi-Fi 5"
        ScanResult.WIFI_STANDARD_11AX -> "Wi-Fi 6"
        ScanResult.WIFI_STANDARD_11BE -> "Wi-Fi 7"
        ScanResult.WIFI_STANDARD_LEGACY -> "Wi-Fi 3 或更早"
        else -> null
    }

    fun channelWidthLabel(width: Int): String = when (width) {
        ScanResult.CHANNEL_WIDTH_20MHZ -> "20 MHz"
        ScanResult.CHANNEL_WIDTH_40MHZ -> "40 MHz"
        ScanResult.CHANNEL_WIDTH_80MHZ -> "80 MHz"
        ScanResult.CHANNEL_WIDTH_160MHZ -> "160 MHz"
        ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> "80+80 MHz"
        5 -> "320 MHz"
        else -> "未知"
    }

    fun commonChannelCounts(networks: List<ScannedWifi>): Map<Int, Int> =
        COMMON_5G_CHANNELS.associateWith { channel ->
            networks.count { it.band == WifiBand.Band5 && it.channel == channel }
        }

    fun recommendedChannel(counts: Map<Int, Int>): Int? =
        COMMON_5G_CHANNELS.minByOrNull { counts[it] ?: 0 }

    /**
     * A multi-band SSID is several BSSes; group them so one card shows every band of the same
     * network. Hidden networks have no usable SSID, so each BSS stays separate.
     */
    fun groupBySsid(networks: List<ScannedWifi>): List<WifiSsidGroup> =
        networks.groupBy { wifi ->
            if (wifi.ssid == HIDDEN_SSID) "hidden:${wifi.bssid}" else "ssid:${wifi.ssid}"
        }.map { (_, list) ->
            val sorted = list.sortedWith(compareBy({ it.band.ordinal }, { it.channel ?: 0 }))
            WifiSsidGroup(ssid = sorted.first().ssid, networks = sorted)
        }.sortedByDescending { it.bestRssi }
}

data class WifiSsidGroup(
    val ssid: String,
    val networks: List<ScannedWifi>,
) {
    val bestRssi: Int
        get() = networks.maxOf { it.rssiDbm }
}

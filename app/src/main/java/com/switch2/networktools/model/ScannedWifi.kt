package com.switch2.networktools.model

data class ScannedWifi(
    val ssid: String,
    val bssid: String,
    val band: WifiBand,
    val channel: Int?,
    val frequencyMhz: Int,
    val channelWidthLabel: String,
    val rssiDbm: Int,
    val wifiGeneration: String?,
)

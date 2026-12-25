package com.switch2.networktools.model

data class DnsServer(
    val name: String,
    val ip: String,
    val group: String,
    val isDefault: Boolean = false,
    val isCustom: Boolean = false,
)

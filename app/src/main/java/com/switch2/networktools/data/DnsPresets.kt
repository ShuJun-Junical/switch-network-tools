package com.switch2.networktools.data

import android.content.Context
import com.switch2.networktools.model.DnsServer

object DnsPresets {
    private const val PREFS_NAME = "dns_preferences"
    private const val KEY_CUSTOM = "custom_dns"

    /** 23 mainstream DNS servers plus the phone's current Wi-Fi DNS and user additions at runtime. */
    val builtIn: List<DnsServer> = listOf(
        DnsServer("阿里 DNS", "223.5.5.5", "国内"),
        DnsServer("阿里 DNS", "223.6.6.6", "国内"),
        DnsServer("腾讯 DNSPod", "119.29.29.29", "国内"),
        DnsServer("114 DNS", "114.114.114.114", "国内"),
        DnsServer("百度 DNS", "180.76.76.76", "国内"),
        DnsServer("火山 DNS", "180.184.1.1", "国内"),
        DnsServer("中科大 USTC", "202.141.162.123", "国内"),
        DnsServer("韩国 KT", "168.126.63.1", "日韩港澳台"),
        DnsServer("韩国 KT", "168.126.63.2", "日韩港澳台"),
        DnsServer("韩国 SK", "210.220.163.82", "日韩港澳台"),
        DnsServer("韩国 LG U+", "164.124.101.2", "日韩港澳台"),
        DnsServer("台湾 HiNet", "168.95.1.1", "日韩港澳台"),
        DnsServer("台湾 HiNet", "168.95.192.1", "日韩港澳台"),
        DnsServer("香港宽频 HKBN", "203.80.96.10", "日韩港澳台"),
        DnsServer("香港 PCCW", "202.45.84.58", "日韩港澳台"),
        DnsServer("日本 IIJ", "103.2.57.5", "日韩港澳台"),
        DnsServer("Google", "8.8.8.8", "国际"),
        DnsServer("Google", "8.8.4.4", "国际"),
        DnsServer("Cloudflare", "1.1.1.1", "国际"),
        DnsServer("Cloudflare", "1.0.0.1", "国际"),
        DnsServer("Quad9", "9.9.9.9", "国际"),
        DnsServer("OpenDNS", "208.67.222.222", "国际"),
        DnsServer("AdGuard DNS", "94.140.14.14", "国际"),
    )

    fun loadCustom(context: Context): List<DnsServer> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM, null)
            ?: return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val parts = line.split('|', limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val ip = parts[0].trim()
            if (!isValidIpv4(ip)) return@mapNotNull null
            val name = parts[1].trim().ifBlank { "自定义 DNS" }.take(32)
            DnsServer(name, ip, "自定义", isCustom = true)
        }.distinctBy { it.ip }.toList()
    }

    fun saveCustom(context: Context, servers: List<DnsServer>) {
        val encoded = servers.joinToString("\n") { "${it.ip}|${it.name}" }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM, encoded)
            .apply()
    }

    /**
     * Puts the phone's current DNS servers first (marked as the control group), de-duplicates
     * them against built-ins/custom entries, then keeps the rest of the user's list in order.
     */
    fun withCurrentDefaults(currentDns: List<String>, custom: List<DnsServer>): List<DnsServer> {
        val base = builtIn + custom
        val defaultIps = linkedSetOf<String>()
        val defaults = currentDns.mapNotNull { raw ->
            val ip = raw.trim()
            if (!isValidIpv4(ip) || !defaultIps.add(ip)) return@mapNotNull null
            val match = base.firstOrNull { it.ip == ip }
            if (match != null) {
                match.copy(
                    group = "当前网络",
                    isDefault = true,
                )
            } else {
                DnsServer(
                    name = if (defaultIps.size == 1) "本机 DNS" else "本机备用 DNS ${defaultIps.size}",
                    ip = ip,
                    group = "当前网络",
                    isDefault = true,
                )
            }
        }
        return defaults + base.filterNot { it.ip in defaultIps }
    }

    fun isValidIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() &&
                part.length <= 3 &&
                part.all { it in '0'..'9' } &&
                part.toInt() in 0..255
        }
    }
}

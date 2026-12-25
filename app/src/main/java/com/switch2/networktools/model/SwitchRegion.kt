package com.switch2.networktools.model

enum class SwitchRegion(val label: String) {
    UsAu("美/澳"),
    Japan("日"),
    EuropeUk("欧/英"),
    Asia("港台韩新"),
}

enum class SwitchDevice(val label: String) {
    Switch2("Switch 2"),
    Switch1("Switch（上代）"),
}

enum class SwitchVariant(val label: String, val region: SwitchRegion) {
    Us("美版", SwitchRegion.UsAu),
    Au("澳版", SwitchRegion.UsAu),
    Jp("日版", SwitchRegion.Japan),
    Eu("欧版 / 英版", SwitchRegion.EuropeUk),
    Hk("港版", SwitchRegion.Asia),
    Tw("台版", SwitchRegion.Asia),
    Kr("韩版", SwitchRegion.Asia),
    Sg("新加坡版", SwitchRegion.Asia),
}

enum class ChannelGroup(val tableLabel: String) {
    Band24("2.4 GHz"),
    Band5Low("5G 36–48"),
    Band5DfsLow("5G 52–64"),
    Band5DfsMid("5G 100–140"),
    Band5Dfs144("5G 144"),
    Band5High("5G 149–165"),
    Band6("6 GHz"),
}

enum class SupportLevel(val symbol: String) {
    Supported("✓"),
    Dfs("△"),
    Unsupported("✕"),
    Unknown("?"),
}

data class Compatibility(
    val level: SupportLevel,
    val title: String,
    val detail: String,
)

/**
 * Device + region channel matrix. Nintendo publishes radio bands, not a per-model channel
 * whitelist. Switch 2 US/AU, JP and EU rows follow published radio-band/regulatory ranges; the
 * Asia rows (HK/TW/KR/SG) are a conservative summary of public reports. Switch 1 rows follow the
 * widely reported firmware region behavior (non-US/AU consoles only expose 36–48).
 */
object SwitchCompatibility {
    private val defaultSet = setOf(
        ChannelGroup.Band24,
        ChannelGroup.Band5Low,
        ChannelGroup.Band5DfsLow,
        ChannelGroup.Band5DfsMid,
    )

    private val switch2ByRegion: Map<SwitchRegion, Set<ChannelGroup>> = mapOf(
        SwitchRegion.UsAu to defaultSet + setOf(ChannelGroup.Band5Dfs144, ChannelGroup.Band5High),
        SwitchRegion.Japan to defaultSet,
        SwitchRegion.EuropeUk to defaultSet,
        SwitchRegion.Asia to defaultSet,
    )

    private val switch1ByRegion: Map<SwitchRegion, Set<ChannelGroup>> = mapOf(
        SwitchRegion.UsAu to defaultSet + setOf(ChannelGroup.Band5Dfs144, ChannelGroup.Band5High),
        SwitchRegion.Japan to setOf(ChannelGroup.Band24, ChannelGroup.Band5Low),
        SwitchRegion.EuropeUk to setOf(ChannelGroup.Band24, ChannelGroup.Band5Low),
        SwitchRegion.Asia to setOf(ChannelGroup.Band24, ChannelGroup.Band5Low),
    )

    private val dfsGroups = setOf(
        ChannelGroup.Band5DfsLow,
        ChannelGroup.Band5DfsMid,
        ChannelGroup.Band5Dfs144,
    )

    fun channelGroup(band: WifiBand, channel: Int?): ChannelGroup? {
        if (band == WifiBand.Unknown) return null
        return when (band) {
            WifiBand.Band24 -> ChannelGroup.Band24
            WifiBand.Band6 -> ChannelGroup.Band6
            WifiBand.Band5 -> {
                val ch = channel ?: return null
                when (ch) {
                    in 36..48 -> ChannelGroup.Band5Low
                    in 52..64 -> ChannelGroup.Band5DfsLow
                    in 100..140 -> ChannelGroup.Band5DfsMid
                    144 -> ChannelGroup.Band5Dfs144
                    in 149..165 -> ChannelGroup.Band5High
                    else -> null
                }
            }
            WifiBand.Unknown -> null
        }
    }

    fun level(group: ChannelGroup, device: SwitchDevice, region: SwitchRegion): SupportLevel {
        if (group == ChannelGroup.Band6) return SupportLevel.Unsupported
        val supported = when (device) {
            SwitchDevice.Switch2 -> switch2ByRegion
            SwitchDevice.Switch1 -> switch1ByRegion
        }.getValue(region)
        if (group !in supported) return SupportLevel.Unsupported
        return if (group in dfsGroups) SupportLevel.Dfs else SupportLevel.Supported
    }

    fun compatibility(
        band: WifiBand,
        channel: Int?,
        device: SwitchDevice,
        variant: SwitchVariant,
    ): Compatibility {
        val group = channelGroup(band, channel)
            ?: return Compatibility(
                SupportLevel.Unknown,
                "无法判断",
                "请以实机搜索结果为准。",
            )

        val region = variant.region
        val level = level(group, device, region)
        val switch1 = device == SwitchDevice.Switch1
        return when (group) {
            ChannelGroup.Band24 -> Compatibility(
                SupportLevel.Supported,
                "全版本兼容",
                "速度较慢、干扰较多。",
            )

            ChannelGroup.Band5Low -> Compatibility(
                SupportLevel.Supported,
                "全版本通用（推荐）",
                "",
            )

            ChannelGroup.Band5DfsLow -> Compatibility(
                level,
                if (level == SupportLevel.Dfs) "支持 · DFS 信道" else "该版本通常不支持",
                if (level == SupportLevel.Dfs) "可能需要等待雷达检测。" else "建议改用 36–48。",
            )

            ChannelGroup.Band5DfsMid -> Compatibility(
                level,
                if (level == SupportLevel.Dfs) "支持 · DFS 信道" else "该版本通常不支持",
                if (level == SupportLevel.Dfs) "可能需要等待雷达检测。" else "建议改用 36–48。",
            )

            ChannelGroup.Band5Dfs144 -> if (region == SwitchRegion.UsAu) {
                Compatibility(
                    SupportLevel.Dfs,
                    "美/澳版可用 · DFS",
                    "可能需要等待雷达检测。",
                )
            } else {
                Compatibility(
                    SupportLevel.Unsupported,
                    "该版本不支持 144",
                    if (switch1) "上代 Switch 一般只支持 36–48。" else "建议改用 36–48。",
                )
            }

            ChannelGroup.Band5High -> if (region == SwitchRegion.UsAu) {
                Compatibility(
                    SupportLevel.Supported,
                    "美/澳版可用",
                    "",
                )
            } else {
                Compatibility(
                    SupportLevel.Unsupported,
                    if (switch1) "上代 Switch 通常不支持" else "该版本通常不支持",
                    if (switch1) "上代 Switch 一般只支持 36–48。" else "建议改用 36–48。",
                )
            }

            ChannelGroup.Band6 -> Compatibility(
                SupportLevel.Unsupported,
                "不支持 6 GHz",
                "请改用 2.4 或 5 GHz。",
            )
        }
    }
}

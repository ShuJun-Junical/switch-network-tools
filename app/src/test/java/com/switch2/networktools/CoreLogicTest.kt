package com.switch2.networktools

import com.switch2.networktools.data.DnsPacket
import com.switch2.networktools.data.DnsPresets
import com.switch2.networktools.model.WifiChannels
import com.switch2.networktools.model.ChannelGroup
import com.switch2.networktools.model.BenchRanking
import com.switch2.networktools.model.BenchResult
import com.switch2.networktools.model.BenchStatus
import com.switch2.networktools.model.DnsServer
import com.switch2.networktools.model.ScannedWifi
import com.switch2.networktools.model.SupportLevel
import com.switch2.networktools.model.SwitchCompatibility
import com.switch2.networktools.model.SwitchDevice
import com.switch2.networktools.model.SwitchRegion
import com.switch2.networktools.model.SwitchVariant
import com.switch2.networktools.model.WifiBand
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {
    @Test
    fun dnsQueryHasRfc1035HeaderAndAQuestion() {
        val query = DnsPacket.buildQuery(0x1234, "example.com")
        assertEquals(0x12, query[0].toInt() and 0xff)
        assertEquals(0x34, query[1].toInt() and 0xff)
        assertEquals(0x0100, u16(query, 2))
        assertEquals(1, u16(query, 4))
        assertEquals(0, u16(query, 6))
        assertEquals(7, query[12].toInt())
        assertEquals("example", String(query, 13, 7, Charsets.US_ASCII))
        assertEquals(0, query[query.size - 5].toInt())
        assertEquals(1, u16(query, query.size - 4))
        assertEquals(1, u16(query, query.size - 2))
    }

    @Test
    fun dnsResponseParsesFirstIPv4AAnswer() {
        val response = fakeResponse(0x1234, "example.com", "203.0.113.42")
        val parsed = DnsPacket.parseResponse(response)
        assertEquals("203.0.113.42", parsed.ip)
        assertNull(parsed.error)
    }

    @Test
    fun dnsResponseReportsNxDomain() {
        val response = fakeResponse(0x1234, "example.com", "203.0.113.42", rcode = 3, answerCount = 0)
        val parsed = DnsPacket.parseResponse(response)
        assertNull(parsed.ip)
        assertTrue(parsed.error.orEmpty().contains("NXDOMAIN"))
    }

    @Test
    fun dnsPresetsContainTheRequestedTwentyThreeServers() {
        assertEquals(23, DnsPresets.builtIn.size)
        assertTrue(DnsPresets.builtIn.all { DnsPresets.isValidIpv4(it.ip) })
        assertEquals(23, DnsPresets.builtIn.map { it.ip }.distinct().size)
        assertTrue(DnsPresets.builtIn.any { it.ip == "180.184.1.1" && it.name == "火山 DNS" })
        assertTrue(DnsPresets.builtIn.any { it.ip == "202.141.162.123" })
        assertTrue(DnsPresets.builtIn.any { it.ip == "202.45.84.58" })
        assertTrue(DnsPresets.builtIn.any { it.ip == "210.220.163.82" })
    }

    @Test
    fun currentDnsIsPlacedFirstAndDeduplicated() {
        val servers = DnsPresets.withCurrentDefaults(
            currentDns = listOf("192.168.1.1", "223.5.5.5", "223.5.5.5", "2001:db8::1"),
            custom = emptyList(),
        )
        assertEquals("192.168.1.1", servers.first().ip)
        assertTrue(servers.first().isDefault)
        assertEquals("阿里 DNS", servers[1].name)
        assertTrue(servers[1].isDefault)
        assertEquals("223.5.5.5", servers[1].ip)
        assertEquals(servers.size, servers.map { it.ip }.distinct().size)
        assertEquals("223.6.6.6", servers[2].ip)
    }

    @Test
    fun ipv4ValidationRejectsBadInput() {
        assertTrue(DnsPresets.isValidIpv4("1.1.1.1"))
        assertTrue(DnsPresets.isValidIpv4("255.255.255.255"))
        assertFalse(DnsPresets.isValidIpv4("256.1.1.1"))
        assertFalse(DnsPresets.isValidIpv4("1.1.1"))
        assertFalse(DnsPresets.isValidIpv4("1.1.1.a"))
        assertFalse(DnsPresets.isValidIpv4("2001:db8::1"))
    }

    @Test
    fun switchCompatibilityChangesWithConsoleRegion() {
        val jp = SwitchVariant.Jp
        val us = SwitchVariant.Us
        val eu = SwitchVariant.Eu
        fun level(band: WifiBand, channel: Int, variant: SwitchVariant) =
            SwitchCompatibility.compatibility(band, channel, SwitchDevice.Switch2, variant).level
        assertEquals(SupportLevel.Supported, level(WifiBand.Band5, 36, jp))
        assertEquals(SupportLevel.Dfs, level(WifiBand.Band5, 60, jp))
        assertEquals(SupportLevel.Supported, level(WifiBand.Band5, 149, us))
        assertEquals(SupportLevel.Unsupported, level(WifiBand.Band5, 149, jp))
        assertEquals(SupportLevel.Unsupported, level(WifiBand.Band5, 149, eu))
        assertEquals(SupportLevel.Dfs, level(WifiBand.Band5, 144, us))
        assertEquals(SupportLevel.Unsupported, level(WifiBand.Band5, 144, jp))
        assertEquals(SupportLevel.Supported, level(WifiBand.Band24, 6, jp))
        assertEquals(SupportLevel.Unsupported, level(WifiBand.Band6, 37, us))
    }

    @Test
    fun channelMatrixMatchesPublishedBandSummary() {
        fun level(group: ChannelGroup, region: SwitchRegion) =
            SwitchCompatibility.level(group, SwitchDevice.Switch2, region)
        assertEquals(SupportLevel.Unsupported, level(ChannelGroup.Band6, SwitchRegion.UsAu))
        assertEquals(SupportLevel.Supported, level(ChannelGroup.Band5High, SwitchRegion.UsAu))
        assertEquals(SupportLevel.Unsupported, level(ChannelGroup.Band5High, SwitchRegion.Japan))
        assertEquals(SupportLevel.Dfs, level(ChannelGroup.Band5DfsMid, SwitchRegion.EuropeUk))
        assertEquals(SupportLevel.Dfs, level(ChannelGroup.Band5DfsMid, SwitchRegion.Asia))
        assertEquals(SupportLevel.Unsupported, level(ChannelGroup.Band5Dfs144, SwitchRegion.Asia))
    }

    @Test
    fun switch1IsStricterOutsideUsAndAustralia() {
        fun level(channel: Int, variant: SwitchVariant) = SwitchCompatibility.compatibility(
            WifiBand.Band5,
            channel,
            SwitchDevice.Switch1,
            variant,
        ).level
        assertEquals(SupportLevel.Supported, level(36, SwitchVariant.Jp))
        assertEquals(SupportLevel.Unsupported, level(60, SwitchVariant.Jp))
        assertEquals(SupportLevel.Unsupported, level(120, SwitchVariant.Eu))
        assertEquals(SupportLevel.Unsupported, level(149, SwitchVariant.Hk))
        assertEquals(SupportLevel.Dfs, level(120, SwitchVariant.Us))
        assertEquals(SupportLevel.Supported, level(149, SwitchVariant.Us))
    }

    @Test
    fun singaporeVariantMatchesTheAsiaChannelPlan() {
        assertEquals(SwitchRegion.Asia, SwitchVariant.Sg.region)
        fun level(channel: Int) = SwitchCompatibility.compatibility(
            WifiBand.Band5,
            channel,
            SwitchDevice.Switch2,
            SwitchVariant.Sg,
        ).level
        assertEquals(SupportLevel.Supported, level(44))
        assertEquals(SupportLevel.Dfs, level(100))
        assertEquals(SupportLevel.Unsupported, level(157))
    }

    @Test
    fun channelNumbersCover24And5GhzAnd6Ghz() {
        assertEquals(1, WifiChannels.frequencyToChannel(2412))
        assertEquals(6, WifiChannels.frequencyToChannel(2437))
        assertEquals(14, WifiChannels.frequencyToChannel(2484))
        assertEquals(36, WifiChannels.frequencyToChannel(5180))
        assertEquals(149, WifiChannels.frequencyToChannel(5745))
        assertEquals(1, WifiChannels.frequencyToChannel(5955))
        assertEquals(5, WifiChannels.frequencyToChannel(5975))
        assertEquals(WifiBand.Band5, WifiChannels.bandOf(5745))
        assertEquals(WifiBand.Band6, WifiChannels.bandOf(5955))
    }

    @Test
    fun nonCentreFrequenciesNeverProduceNegativeChannels() {
        // 5925 is the 6 GHz band edge, not a channel centre: previous code returned -5 here.
        assertNull(WifiChannels.frequencyToChannel(5925))
        assertNull(WifiChannels.frequencyToChannel(5945))
        assertEquals(WifiBand.Band6, WifiChannels.bandOf(5925))
        // Band and channel must agree on where 5 GHz ends and 6 GHz begins.
        assertEquals(WifiBand.Band5, WifiChannels.bandOf(5895))
        assertEquals(WifiBand.Band6, WifiChannels.bandOf(5925))
        assertNull(WifiChannels.frequencyToChannel(2400))
        assertNull(WifiChannels.frequencyToChannel(4900))
    }

    @Test
    fun commonChannelCountsPickTheLeastUsedChannel() {
        val networks = listOf(
            scanned(36, 5180, -60),
            scanned(36, 5180, -70),
            scanned(40, 5200, -65),
            scanned(48, 5240, -63),
            scanned(149, 5745, -50),
            scanned(6, 2437, -55, WifiBand.Band24),
        )
        val counts = WifiChannels.commonChannelCounts(networks)
        assertEquals(mapOf(36 to 2, 40 to 1, 44 to 0, 48 to 1), counts)
        assertEquals(44, WifiChannels.recommendedChannel(counts))
    }

    @Test
    fun multiBandSsidIsGroupedIntoOneCard() {
        val networks = listOf(
            scanned(36, 5180, -55, ssid = "Home"),
            scanned(6, 2437, -60, band = WifiBand.Band24, ssid = "Home"),
            scanned(149, 5745, -70, ssid = "Neighbour"),
        )
        val groups = WifiChannels.groupBySsid(networks)
        assertEquals(2, groups.size)
        assertEquals("Home", groups.first().ssid)
        assertEquals(-55, groups.first().bestRssi)
        assertEquals(
            listOf(WifiBand.Band24, WifiBand.Band5),
            groups.first().networks.map { it.band },
        )
        assertEquals("Neighbour", groups[1].ssid)
    }

    @Test
    fun hiddenNetworksAreNotGroupedTogether() {
        val hiddenA = scanned(6, 2437, -50, band = WifiBand.Band24, ssid = WifiChannels.HIDDEN_SSID)
            .copy(bssid = "00:11:22:33:44:55")
        val hiddenB = scanned(11, 2462, -70, band = WifiBand.Band24, ssid = WifiChannels.HIDDEN_SSID)
            .copy(bssid = "66:77:88:99:aa:bb")
        val groups = WifiChannels.groupBySsid(listOf(hiddenA, hiddenB))
        assertEquals(2, groups.size)
    }

    private fun scanned(
        channel: Int,
        frequency: Int,
        rssi: Int,
        band: WifiBand = WifiBand.Band5,
        ssid: String = "test",
    ) = ScannedWifi(
        ssid = ssid,
        bssid = "00:11:22:33:44:55",
        band = band,
        channel = channel,
        frequencyMhz = frequency,
        channelWidthLabel = "80 MHz",
        rssiDbm = rssi,
        wifiGeneration = "Wi-Fi 6",
    )

    private fun fakeResponse(
        id: Int,
        domain: String,
        ip: String,
        rcode: Int = 0,
        answerCount: Int = 1,
    ): ByteArray {
        val query = DnsPacket.buildQuery(id, domain)
        val out = ByteArrayOutputStream()
        fun u16(value: Int) {
            out.write((value ushr 8) and 0xff)
            out.write(value and 0xff)
        }

        u16(id)
        u16(0x8180 or rcode)
        u16(1) // QDCOUNT
        u16(answerCount)
        u16(0)
        u16(0)
        // Copy the question section (everything after the 12-byte DNS header).
        out.write(query, 12, query.size - 12)
        if (answerCount > 0) {
            u16(0xc00c) // compressed name pointer to the question name
            u16(1) // TYPE A
            u16(1) // CLASS IN
            out.write(byteArrayOf(0, 0, 0, 60)) // TTL
            u16(4)
            ip.split('.').forEach { part -> out.write(part.toInt()) }
        }
        return out.toByteArray()
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)

    // ---- benchmark ranking / recommendation (pure rules, previously untested) ----

    private fun result(
        ip: String,
        mbps: Double,
        status: BenchStatus = BenchStatus.Done,
        name: String = ip,
    ) = BenchResult(
        server = DnsServer(name, ip, "test"),
        status = status,
        downloadMbps = mbps,
    )

    @Test
    fun rankedPutsFastestFirstAndFailedEntriesLast() {
        val ranked = BenchRanking.ranked(
            listOf(
                result("1.1.1.1", 10.0),
                result("9.9.9.9", 0.0, BenchStatus.Failed),
                result("8.8.8.8", 40.0),
                result("4.4.4.4", 0.0, BenchStatus.Cancelled),
            ),
        )
        assertEquals(
            listOf("8.8.8.8", "1.1.1.1", "9.9.9.9", "4.4.4.4"),
            ranked.map { it.server.ip },
        )
    }

    @Test
    fun markCancelledLeavesFinishedNodesUntouched() {
        val marked = BenchRanking.markCancelled(
            listOf(
                result("1.1.1.1", 10.0),
                result("2.2.2.2", 0.0, BenchStatus.Pending),
                result("3.3.3.3", 0.0, BenchStatus.Downloading),
                result("4.4.4.4", 0.0, BenchStatus.Failed),
            ),
        )
        assertEquals(BenchStatus.Done, marked[0].status)
        assertEquals(BenchStatus.Cancelled, marked[1].status)
        assertEquals(BenchStatus.Cancelled, marked[2].status)
        assertEquals(BenchStatus.Failed, marked[3].status)
    }

    @Test
    fun recommendationSkipsTheSameSubnetForTheBackup() {
        val recommendation = BenchRanking.recommendation(
            listOf(
                result("223.5.5.5", 50.0),
                result("223.5.5.6", 40.0),
                result("8.8.8.8", 30.0),
            ),
        )!!
        assertEquals("223.5.5.5", recommendation.primary.server.ip)
        assertEquals("8.8.8.8", recommendation.secondary?.server?.ip)
    }

    @Test
    fun recommendationKeepsADifferentSubnetEvenWhenSlowerButAdjacent() {
        // 223.5.5.5 and 223.6.6.6 are different /24s, so both stay eligible.
        val recommendation = BenchRanking.recommendation(
            listOf(result("223.5.5.5", 50.0), result("223.6.6.6", 40.0)),
        )!!
        assertEquals("223.6.6.6", recommendation.secondary?.server?.ip)
    }

    @Test
    fun recommendationIsNullWhenNothingSucceeded() {
        assertNull(BenchRanking.recommendation(listOf(result("1.1.1.1", 0.0, BenchStatus.Failed))))
    }

    @Test
    fun megabytesPerSecondIsDerivedFromMegabits() {
        assertEquals(5.0, result("1.1.1.1", 40.0).downloadMBps, 0.0001)
    }
}

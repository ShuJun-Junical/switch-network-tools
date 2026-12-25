package com.switch2.networktools.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlin.random.Random

data class DnsResolution(
    val ip: String?,
    val elapsedMs: Long,
    val error: String? = null,
)

internal data class ParsedDns(
    val ip: String?,
    val error: String?,
)

/**
 * Minimal RFC 1035 UDP DNS client for A records. Only the phone's configured resolver path is
 * used for the UDP query itself; no heavy DNS library is involved.
 */
class DnsResolver {
    @Volatile
    private var activeSocket: DatagramSocket? = null

    fun cancel() {
        val socket = activeSocket
        activeSocket = null
        runCatching { socket?.close() }
    }

    fun lookup(serverIp: String, domain: String, timeoutMs: Int = 3_000): DnsResolution {
        val started = System.nanoTime()
        fun elapsedMs(): Long = (System.nanoTime() - started) / 1_000_000L
        fun failure(message: String): DnsResolution = DnsResolution(null, elapsedMs(), message)

        val id = Random.nextInt(0, 0x10000)
        val query = try {
            DnsPacket.buildQuery(id, domain)
        } catch (_: IllegalArgumentException) {
            return failure("域名格式无效")
        }
        val serverAddress = try {
            InetAddress.getByName(serverIp)
        } catch (_: Exception) {
            return failure("DNS 地址无效")
        }
        val socket = try {
            DatagramSocket()
        } catch (_: SocketException) {
            return failure("无法创建 UDP 套接字")
        }
        activeSocket = socket
        try {
            socket.connect(InetSocketAddress(serverAddress, 53))
            val deadline = started + timeoutMs * 1_000_000L
            repeat(2) { attempt ->
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) return failure("DNS 解析超时")

                socket.send(DatagramPacket(query, query.size))
                val waitUntil = if (attempt == 0) {
                    minOf(deadline, System.nanoTime() + remaining / 2)
                } else {
                    deadline
                }

                while (true) {
                    val left = waitUntil - System.nanoTime()
                    if (left <= 0) break
                    socket.soTimeout = maxOf(1L, (left + 999_999L) / 1_000_000L).toInt()
                    val buffer = ByteArray(512)
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        break
                    }
                    if (packet.length < 12) continue
                    val responseId = ((packet.data[0].toInt() and 0xff) shl 8) or
                        (packet.data[1].toInt() and 0xff)
                    if (responseId != id) continue

                    val parsed = DnsPacket.parseResponse(packet.data.copyOf(packet.length))
                    return if (parsed.ip != null) {
                        DnsResolution(parsed.ip, elapsedMs())
                    } else {
                        DnsResolution(null, elapsedMs(), parsed.error ?: "DNS 未返回 A 记录")
                    }
                }
            }
            return failure("DNS 解析超时")
        } catch (_: SocketException) {
            return failure(if (activeSocket !== socket) "解析已取消" else "网络不可用")
        } catch (e: IOException) {
            return failure("DNS 查询失败：${e.message ?: "I/O 错误"}")
        } finally {
            if (activeSocket === socket) activeSocket = null
            runCatching { socket.close() }
        }
    }
}

internal object DnsPacket {
    fun buildQuery(id: Int, domain: String): ByteArray {
        val labels = domain.trim().trimEnd('.').split('.').filter { it.isNotEmpty() }
        require(labels.isNotEmpty()) { "Domain is empty" }
        require(labels.sumOf { it.length + 1 } + 1 <= 255) { "Domain is too long" }
        require(labels.all { label -> label.length in 1..63 && label.all { it.code in 1..127 } }) {
            "Invalid domain label"
        }

        val out = ByteArrayOutputStream(32 + domain.length)
        fun u16(value: Int) {
            out.write((value ushr 8) and 0xff)
            out.write(value and 0xff)
        }

        u16(id)
        u16(0x0100) // standard query, recursion desired
        u16(1) // QDCOUNT
        u16(0) // ANCOUNT
        u16(0) // NSCOUNT
        u16(0) // ARCOUNT
        for (label in labels) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0)
        u16(1) // TYPE A
        u16(1) // CLASS IN
        return out.toByteArray()
    }

    fun parseResponse(data: ByteArray): ParsedDns {
        if (data.size < 12) return ParsedDns(null, "DNS 响应过短")
        val flags = u16(data, 2)
        if ((flags and 0x8000) == 0) return ParsedDns(null, "不是 DNS 响应")
        if ((flags and 0x0200) != 0) return ParsedDns(null, "DNS 响应被截断")

        val rcode = flags and 0x000f
        if (rcode != 0) {
            val message = when (rcode) {
                2 -> "DNS 服务器失败（SERVFAIL）"
                3 -> "域名不存在（NXDOMAIN）"
                5 -> "DNS 服务器拒绝（REFUSED）"
                else -> "DNS 错误码 $rcode"
            }
            return ParsedDns(null, message)
        }

        val questionCount = u16(data, 4)
        val answerCount = u16(data, 6)
        var pos = 12
        repeat(questionCount) {
            pos = skipName(data, pos) ?: return ParsedDns(null, "DNS 问题区损坏")
            if (pos + 4 > data.size) return ParsedDns(null, "DNS 响应过短")
            pos += 4
        }

        repeat(answerCount) {
            pos = skipName(data, pos) ?: return ParsedDns(null, "DNS 应答区损坏")
            if (pos + 10 > data.size) return ParsedDns(null, "DNS 响应过短")
            val type = u16(data, pos)
            val klass = u16(data, pos + 2)
            val rdLength = u16(data, pos + 8)
            if (pos + 10 + rdLength > data.size) return ParsedDns(null, "DNS 响应过短")
            if (type == 1 && klass == 1 && rdLength == 4) {
                val ip = "${data[pos + 10].toInt() and 0xff}." +
                    "${data[pos + 11].toInt() and 0xff}." +
                    "${data[pos + 12].toInt() and 0xff}." +
                    "${data[pos + 13].toInt() and 0xff}"
                return ParsedDns(ip, null)
            }
            pos += 10 + rdLength
        }
        return ParsedDns(null, "DNS 未返回 A 记录")
    }

    private fun u16(data: ByteArray, pos: Int): Int {
        return ((data[pos].toInt() and 0xff) shl 8) or (data[pos + 1].toInt() and 0xff)
    }

    /**
     * Skips a DNS name without following pointers (we only need to advance over it).
     * Returns the offset immediately after the name, or null if malformed.
     */
    private fun skipName(data: ByteArray, start: Int): Int? {
        var pos = start
        var labels = 0
        while (pos < data.size) {
            if (++labels > 128) return null
            val length = data[pos].toInt() and 0xff
            when {
                length == 0 -> return pos + 1
                length and 0xc0 == 0xc0 -> return if (pos + 1 < data.size) pos + 2 else null
                length and 0xc0 != 0 -> return null
                else -> {
                    pos += 1 + length
                    if (pos > data.size) return null
                }
            }
        }
        return null
    }
}

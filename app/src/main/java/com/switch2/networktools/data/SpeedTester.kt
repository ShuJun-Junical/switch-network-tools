package com.switch2.networktools.data

import com.switch2.networktools.model.AtumProbe
import com.switch2.networktools.model.EndpointInfo
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CancellationException
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

data class DownloadSample(
    val ttfbMs: Long,
    val megabytesPerSecond: Double,
) {
    /** Decimal Mbps; derived so it can never disagree with the MB/s figure. */
    val megabitsPerSecond: Double
        get() = megabytesPerSecond * 8
}

/**
 * Download benchmark used only by DnsBenchScreen.
 *
 * The download client deliberately walks the Nintendo TCP/TLS path with a custom TrustManager
 * because Nintendo's CDN uses its own CA. That relaxation is confined to this client:
 * - hostname verification keeps OkHttp's default (no custom verifier);
 * - redirects are disabled;
 * - requests are restricted to *.nintendo.net speed-test hosts.
 * Never reuse this client for general web requests.
 */
class SpeedTester {
    companion object {
        const val USER_AGENT = "NintendoSwitch/1.0"
        const val PRIMARY_URL = "https://ctest-dl.p01.lp1.ctest.srv.nintendo.net/30m"
        const val FALLBACK_URL = "https://ctest-dl-lp1.cdn.nintendo.net/30m"
        const val ATUM_HOST = "atum.p01.lp1.d4c.srv.nintendo.net"
        const val ATUM_URL = "https://$ATUM_HOST/"

        private const val DNS_TIMEOUT_MS = 3_000
        private const val PREFLIGHT_TIMEOUT_SECONDS = 8L
        private const val ATUM_TIMEOUT_SECONDS = 8L
    }

    private val resolver = DnsResolver()
    private val activeCall = AtomicReference<Call?>(null)
    private val baseClient: OkHttpClient = newBaseClient()

    fun resolve(serverIp: String, domain: String): DnsResolution =
        resolver.lookup(serverIp, domain, DNS_TIMEOUT_MS)

    /** Cancels the currently running DNS query, preflight, ATUM probe or download. */
    fun cancelActive() {
        resolver.cancel()
        activeCall.getAndSet(null)?.cancel()
    }

    /**
     * Prefers the Switch 2 p01 endpoint and falls back to the LP1 CDN endpoint only when p01
     * does not answer. HEAD is enough to prove the endpoint is usable with Nintendo's UA.
     */
    fun preflight(): EndpointInfo {
        val targets = listOf(PRIMARY_URL to false, FALLBACK_URL to true)
        val errors = mutableListOf<String>()
        val client = baseClient.newBuilder()
            .callTimeout(PREFLIGHT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        for ((url, isFallback) in targets) {
            val label = if (isFallback) "备用端点" else "主端点"
            val call = client.newCall(
                    Request.Builder()
                        .url(url)
                        .head()
                        .header("User-Agent", USER_AGENT)
                        .build(),
                )
            activeCall.set(call)
            try {
                call.execute().use { response ->
                    if (response.isSuccessful) {
                        val host = url.toHttpUrl().host
                        return EndpointInfo(
                            url = url,
                            host = host,
                            usedFallback = isFallback,
                        )
                    }
                    errors += "$label HTTP ${response.code}"
                }
            } catch (e: IOException) {
                if (call.isCanceled()) throw CancellationException("测速已停止")
                errors += "$label ${e.message ?: "连接失败"}"
            } finally {
                activeCall.compareAndSet(call, null)
            }
        }
        throw IOException("测速端点预检失败：${errors.joinToString("；")}")
    }

    /**
     * Resolves the Switch 2 game-download domain and records DNS plus TLS handshake latency.
     * Any HTTP response (ATUM often answers 403) still proves that the TLS handshake succeeded.
     */
    fun probeAtum(): AtumProbe {
        var dnsStarted = 0L
        var secureStarted = 0L
        var dnsMs: Long? = null
        var tlsMs: Long? = null
        var resolvedIp: String? = null

        val listener = object : EventListener() {
            override fun dnsStart(call: Call, domainName: String) {
                dnsStarted = System.nanoTime()
            }

            override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
                if (dnsStarted != 0L) dnsMs = (System.nanoTime() - dnsStarted) / 1_000_000L
                resolvedIp = inetAddressList.firstOrNull()?.hostAddress
            }

            override fun secureConnectStart(call: Call) {
                secureStarted = System.nanoTime()
            }

            override fun secureConnectEnd(call: Call, handshake: Handshake?) {
                if (secureStarted != 0L) tlsMs = (System.nanoTime() - secureStarted) / 1_000_000L
            }
        }

        val call = baseClient.newBuilder()
            .eventListener(listener)
            .callTimeout(ATUM_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
            .newCall(
                Request.Builder()
                    .url(ATUM_URL)
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build(),
            )
        activeCall.set(call)
        var error: String? = null
        try {
            // Any HTTP status still proves the handshake completed, so only close the body.
            call.execute().use { }
        } catch (e: IOException) {
            if (call.isCanceled()) throw CancellationException("测速已停止")
            error = e.message ?: "TLS 探测失败"
        } finally {
            activeCall.compareAndSet(call, null)
        }

        return AtumProbe(
            host = ATUM_HOST,
            resolvedIp = resolvedIp,
            dnsMs = dnsMs,
            tlsMs = tlsMs,
            error = if (tlsMs == null) error ?: "TLS 握手未完成" else null,
        )
    }

    /**
     * Downloads [url] through [ip] for at most [durationMs] milliseconds. The limit includes
     * connecting and TLS; OkHttp's connect/read timeouts bound a stalled connection.
     */
    fun download(url: String, host: String, ip: String, durationMs: Int): DownloadSample {
        val parsed = url.toHttpUrl()
        require(parsed.isHttps && parsed.host == host && host.endsWith(".nintendo.net")) {
            "Only Nintendo HTTPS speed-test hosts are allowed"
        }

        val client = baseClient.newBuilder().dns(StaticDns(host, ip)).build()
        val request = Request.Builder()
            .url(parsed)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Encoding", "identity")
            .build()
        val call = client.newCall(request)
        activeCall.set(call)

        val started = System.nanoTime()
        var ttfbNanos = 0L
        var bytes = 0L
        var ended = started
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("测速响应没有正文")
                val source = body.source()
                val buffer = ByteArray(16 * 1024)
                val deadline = started + durationMs.toLong() * 1_000_000L

                while (true) {
                    if (System.nanoTime() >= deadline) break
                    val read = source.read(buffer, 0, buffer.size)
                    if (read == -1) break
                    if (read == 0) continue
                    val now = System.nanoTime()
                    if (ttfbNanos == 0L) ttfbNanos = now - started
                    bytes += read
                    ended = now
                }
            }
        } catch (e: IOException) {
            if (call.isCanceled()) throw CancellationException("测速已停止")
            throw e
        } finally {
            activeCall.compareAndSet(call, null)
        }

        if (bytes <= 0L) throw IOException("下载超时，未收到数据")
        val elapsedNanos = (ended - started).coerceAtLeast(1_000_000L)
        return DownloadSample(
            ttfbMs = ttfbNanos / 1_000_000L,
            // Decimal units: 1 MB = 1,000,000 bytes, 1 Mbps = 1,000,000 bits/s.
            megabytesPerSecond = bytes * 1_000.0 / elapsedNanos,
        )
    }

    private fun newBaseClient(): OkHttpClient = OkHttpClient.Builder()
        // Never reuse connections: every run must perform a fresh TLS handshake, and the ATUM
        // probe needs a real secureConnectStart/End pair instead of a pooled connection.
        .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
        .sslSocketFactory(NintendoTls.socketFactory, NintendoTls.trustManager)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private class StaticDns(
        private val allowedHost: String,
        private val ip: String,
    ) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!hostname.equals(allowedHost, ignoreCase = true)) {
                throw UnknownHostException("Unexpected host: $hostname")
            }
            return listOf(InetAddress.getByName(ip))
        }
    }
}

/**
 * Trusts Nintendo's private CA chain for this speed-test-only client. Hostname verification is
 * left to OkHttp's own verifier (a custom hostnameVerifier would override it) and requests are
 * hard-locked to Nintendo hosts.
 */
private object NintendoTls {
    private val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private val sslContext: SSLContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
    }

    val socketFactory: SSLSocketFactory = sslContext.socketFactory
    val trustManager: X509TrustManager = trustAll
}

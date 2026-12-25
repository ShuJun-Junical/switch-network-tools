package com.switch2.networktools.model

enum class BenchStatus {
    Pending,
    Resolving,
    Downloading,
    Done,
    Reused,
    Failed,
    Cancelled,
}

data class BenchResult(
    val server: DnsServer,
    val status: BenchStatus = BenchStatus.Pending,
    val resolvedIp: String? = null,
    val resolveMs: Long? = null,
    val ttfbMs: Long? = null,
    val downloadMbps: Double = 0.0,
    val error: String? = null,
    val reusedFrom: String? = null,
) {
    /** Derived so the two units can never disagree. */
    val downloadMBps: Double
        get() = downloadMbps / 8.0

    val finished: Boolean
        get() = status == BenchStatus.Done ||
            status == BenchStatus.Reused ||
            status == BenchStatus.Failed ||
            status == BenchStatus.Cancelled

    val successful: Boolean
        get() = status == BenchStatus.Done || status == BenchStatus.Reused
}

data class EndpointInfo(
    val url: String,
    val host: String,
    val usedFallback: Boolean,
)

data class AtumProbe(
    val host: String,
    val resolvedIp: String? = null,
    val dnsMs: Long? = null,
    val tlsMs: Long? = null,
    val error: String? = null,
)

data class DnsRecommendation(
    val primary: BenchResult,
    val secondary: BenchResult?,
)

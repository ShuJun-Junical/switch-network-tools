package com.switch2.networktools.model

/** Pure ordering/recommendation rules for benchmark results. */
object BenchRanking {
    /** Fastest first; failed/cancelled entries sink to the bottom. */
    fun ranked(results: List<BenchResult>): List<BenchResult> =
        results.sortedByDescending { if (it.successful) it.downloadMbps else -1.0 }

    fun markCancelled(results: List<BenchResult>): List<BenchResult> =
        results.map { if (it.finished) it else it.copy(status = BenchStatus.Cancelled) }

    /**
     * Fastest working DNS plus the fastest one from a different /24, so the pair is not two
     * addresses behind the same operator path.
     */
    fun recommendation(results: List<BenchResult>): DnsRecommendation? {
        val successes = results.filter { it.successful }.sortedByDescending { it.downloadMbps }
        val primary = successes.firstOrNull() ?: return null
        val primarySubnet = primary.server.ip.substringBeforeLast('.')
        val secondary = successes.firstOrNull {
            it.server.ip.substringBeforeLast('.') != primarySubnet
        }
        return DnsRecommendation(primary, secondary)
    }
}

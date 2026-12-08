package za.co.wifipilot.ai

/**
 * Bounded, local-only Wi-Fi history. Samples contain radio quality and network
 * validation state only; SSID, BSSID, IP addresses and portal text are excluded.
 */
internal object WifiLinkHistory {
    const val MAX_SAMPLES = 288 // 24 hours at the five-minute sampling interval.
    const val MAX_AGE_MS = 24L * 60L * 60L * 1_000L
    // Permit small wall-clock rollback, but reject corrupt timestamps far in the future.
    const val MAX_FUTURE_SKEW_MS = 5L * 60L * 1_000L

    enum class Trend { IMPROVING, STABLE, DEGRADING, INSUFFICIENT_DATA }

    data class Sample(
        val timestampMs: Long,
        val rssiDbm: Int,
        val state: SmartConnectivityPolicy.WifiState
    )

    data class Summary(
        val score: Int,
        val trend: Trend,
        val sampleCount: Int,
        val weakSignalPercent: Int,
        val unvalidatedPercent: Int
    )

    fun decode(encoded: String?): List<Sample> {
        if (encoded.isNullOrBlank()) return emptyList()
        return encoded.split(';').mapNotNull { item ->
            val fields = item.split(',')
            if (fields.size != 3) return@mapNotNull null
            val timestamp = fields[0].toLongOrNull() ?: return@mapNotNull null
            val rssi = fields[1].toIntOrNull() ?: return@mapNotNull null
            val state = runCatching { SmartConnectivityPolicy.WifiState.valueOf(fields[2]) }.getOrNull()
                ?: return@mapNotNull null
            if (timestamp <= 0L || rssi !in -127..0) return@mapNotNull null
            Sample(timestamp, rssi, state)
        }.sortedBy { it.timestampMs }.takeLast(MAX_SAMPLES)
    }

    fun encode(samples: List<Sample>): String =
        samples.sortedBy { it.timestampMs }.takeLast(MAX_SAMPLES).joinToString(";") {
            "${it.timestampMs},${it.rssiDbm},${it.state.name}"
        }

    /**
     * Retains a true rolling 24-hour window as well as the hard sample cap.
     * The newest observed timestamp is the anchor so a small wall-clock
     * rollback cannot accidentally purge otherwise recent history.
     */
    fun append(samples: List<Sample>, sample: Sample): List<Sample> {
        // A damaged preference value or a large device-clock jump must not let
        // one future-dated sample move the rolling-window anchor forward and
        // evict every legitimate sample. Small clock rollback remains tolerated.
        val plausibleSamples = samples.filter {
            it.timestampMs <= sample.timestampMs + MAX_FUTURE_SKEW_MS
        }
        val combined = plausibleSamples.filterNot { it.timestampMs == sample.timestampMs } + sample
        val newestObserved = combined.maxOfOrNull { it.timestampMs } ?: sample.timestampMs
        val cutoff = (newestObserved - MAX_AGE_MS).coerceAtLeast(0L)
        return combined.asSequence()
            .filter { it.timestampMs >= cutoff }
            .sortedBy { it.timestampMs }
            .toList()
            .takeLast(MAX_SAMPLES)
    }

    fun analyse(samples: List<Sample>): Summary? {
        if (samples.isEmpty()) return null
        val ordered = samples.sortedBy { it.timestampMs }.takeLast(MAX_SAMPLES)
        val scores = ordered.map(::sampleScore)
        val average = scores.average().toInt().coerceIn(0, 100)
        // Unknown RSSI (-127) is not evidence of either a weak or a strong
        // signal. Exclude it from the weak-signal denominator and use a neutral
        // signal contribution in the composite score.
        val measurableConnected = ordered.filter {
            it.state != SmartConnectivityPolicy.WifiState.DISCONNECTED &&
                it.rssiDbm in -100..-1
        }
        val weakPercent = if (measurableConnected.isEmpty()) 0 else
            measurableConnected.count { it.rssiDbm in -100..-80 } * 100 / measurableConnected.size
        val unvalidatedPercent = ordered.count {
            it.state != SmartConnectivityPolicy.WifiState.INTERNET_OK
        } * 100 / ordered.size

        val trend = if (scores.size < 4) {
            Trend.INSUFFICIENT_DATA
        } else {
            val midpoint = scores.size / 2
            val olderAverage = scores.take(midpoint).average()
            val recentAverage = scores.drop(midpoint).average()
            when {
                recentAverage - olderAverage >= 8.0 -> Trend.IMPROVING
                olderAverage - recentAverage >= 8.0 -> Trend.DEGRADING
                else -> Trend.STABLE
            }
        }
        return Summary(average, trend, ordered.size, weakPercent, unvalidatedPercent)
    }

    private fun sampleScore(sample: Sample): Int {
        if (sample.state == SmartConnectivityPolicy.WifiState.DISCONNECTED) return 0
        val signalScore = if (sample.rssiDbm in -100..-1) {
            ((sample.rssiDbm + 90) * 100 / 40).coerceIn(0, 100)
        } else {
            50 // Neutral: missing telemetry must not masquerade as zero signal.
        }
        val validationScore = if (sample.state == SmartConnectivityPolicy.WifiState.INTERNET_OK) 100 else 0
        return (signalScore * 65 + validationScore * 35) / 100
    }
}

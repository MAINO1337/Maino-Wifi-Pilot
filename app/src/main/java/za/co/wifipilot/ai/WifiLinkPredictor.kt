package za.co.wifipilot.ai

/** Short-horizon deterioration indicator; heuristic, not a guaranteed forecast. */
internal object WifiLinkPredictor {
    enum class Risk { INSUFFICIENT_DATA, LOW, WATCH, HIGH, CRITICAL }
    data class Assessment(val risk: Risk, val reason: String)

    fun assess(samples: List<WifiLinkHistory.Sample>): Assessment {
        val recent = samples.sortedBy { it.timestampMs }.takeLast(6)
        if (recent.size < 3) return Assessment(Risk.INSUFFICIENT_DATA, "Need at least 3 recent samples")
        val connected = recent.filter {
            it.state != SmartConnectivityPolicy.WifiState.DISCONNECTED && it.rssiDbm in -100..-1
        }
        val validSignal = connected.size >= 3
        val decline = if (validSignal) connected.first().rssiDbm - connected.last().rssiDbm else 0
        val failurePercent = recent.count {
            it.state != SmartConnectivityPolicy.WifiState.INTERNET_OK
        } * 100 / recent.size
        val severePercent = recent.count {
            it.state == SmartConnectivityPolicy.WifiState.DISCONNECTED ||
                it.state == SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL
        } * 100 / recent.size
        val weakNow = recent.last().rssiDbm in -100..-80
        val risk = when {
            severePercent >= 50 || (validSignal && decline >= 18 && weakNow) -> Risk.CRITICAL
            failurePercent >= 50 || (validSignal && decline >= 12) || weakNow -> Risk.HIGH
            (validSignal && decline >= 6) || failurePercent >= 25 -> Risk.WATCH
            else -> Risk.LOW
        }
        val reason = when (risk) {
            Risk.CRITICAL -> "Repeated outages or rapid signal deterioration detected"
            Risk.HIGH -> "Link is unstable or signal quality is declining"
            Risk.WATCH -> "Early deterioration detected; monitor the next samples"
            Risk.LOW -> "Recent samples show no strong deterioration"
            Risk.INSUFFICIENT_DATA -> "Collecting link samples"
        }
        return Assessment(risk, reason)
    }
}

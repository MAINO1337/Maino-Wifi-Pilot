package za.co.wifipilot.ai

/** RSSI-only link quality estimate. Internet validation remains Android's job. */
internal object WifiSignalPolicy {
    fun classify(rssiDbm: Int): String = when {
        rssiDbm !in -100..-1 -> "UNKNOWN"
        rssiDbm <= -80 -> "WEAK"
        rssiDbm <= -70 -> "FAIR"
        rssiDbm <= -60 -> "GOOD"
        else -> "EXCELLENT"
    }
}

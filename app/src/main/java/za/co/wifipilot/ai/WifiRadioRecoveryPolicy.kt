package za.co.wifipilot.ai

/**
 * Prevents disruptive radio cycling when current link evidence points to a
 * fault that a phone-side Wi-Fi toggle is unlikely to repair.
 */
internal object WifiRadioRecoveryPolicy {
    fun shouldAttemptForFault(fault: WifiLinkFaultClassifier.Fault?): Boolean = when (fault) {
        null -> true // Preserve existing fallback when no fresh diagnosis exists.
        WifiLinkFaultClassifier.Fault.DHCP_NO_USABLE_ADDRESS -> true
        WifiLinkFaultClassifier.Fault.NOT_WIFI,
        WifiLinkFaultClassifier.Fault.CAPTIVE_PORTAL,
        WifiLinkFaultClassifier.Fault.INTERNET_VALIDATED,
        WifiLinkFaultClassifier.Fault.DNS_SERVERS_MISSING,
        WifiLinkFaultClassifier.Fault.DNS_RESOLUTION_FAILED,
        WifiLinkFaultClassifier.Fault.DEFAULT_ROUTE_MISSING,
        WifiLinkFaultClassifier.Fault.INTERNET_CAPABILITY_MISSING,
        WifiLinkFaultClassifier.Fault.UPSTREAM_OR_DNS_UNREACHABLE -> false
    }
}

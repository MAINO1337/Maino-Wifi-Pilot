package za.co.wifipilot.ai

/**
 * Conservative Wi-Fi link-layer diagnosis. These labels describe evidence
 * available from Android's LinkProperties and NetworkCapabilities; they do
 * not claim to identify a router-side fault with certainty.
 */
internal object WifiLinkFaultClassifier {
    enum class Fault {
        NOT_WIFI,
        CAPTIVE_PORTAL,
        INTERNET_VALIDATED,
        DHCP_NO_USABLE_ADDRESS,
        DNS_SERVERS_MISSING,
        DNS_RESOLUTION_FAILED,
        DEFAULT_ROUTE_MISSING,
        INTERNET_CAPABILITY_MISSING,
        UPSTREAM_OR_DNS_UNREACHABLE
    }

    fun classify(
        hasWifiTransport: Boolean,
        hasInternetCapability: Boolean,
        isValidated: Boolean,
        isCaptivePortal: Boolean,
        hasUsableIpAddress: Boolean,
        hasDnsServers: Boolean,
        hasDefaultRoute: Boolean,
        dnsResolutionSucceeded: Boolean? = null
    ): Fault = when {
        !hasWifiTransport -> Fault.NOT_WIFI
        isCaptivePortal -> Fault.CAPTIVE_PORTAL
        isValidated -> Fault.INTERNET_VALIDATED
        !hasUsableIpAddress -> Fault.DHCP_NO_USABLE_ADDRESS
        !hasDnsServers -> Fault.DNS_SERVERS_MISSING
        !hasDefaultRoute -> Fault.DEFAULT_ROUTE_MISSING
        dnsResolutionSucceeded == false -> Fault.DNS_RESOLUTION_FAILED
        !hasInternetCapability -> Fault.INTERNET_CAPABILITY_MISSING
        else -> Fault.UPSTREAM_OR_DNS_UNREACHABLE
    }
}

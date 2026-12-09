package za.co.wifipilot.ai

/**
 * Deterministic, advisory recovery planner. It never changes Wi-Fi settings,
 * disconnects networks, launches portals, or toggles radios. It classifies
 * observable failure and recommends the least disruptive next step.
 */
internal object AdaptiveRecoveryEngine {
    enum class Severity { INFO, NOTICE, WARNING, CRITICAL }
    enum class Action {
        OBSERVE,
        WAIT_FOR_VALIDATION,
        OPEN_CAPTIVE_PORTAL_SIGN_IN,
        CHECK_WIFI_SETTINGS,
        CHECK_DHCP_CONFIGURATION,
        CHECK_DNS_CONFIGURATION,
        CHECK_DNS_RESOLUTION,
        CHECK_ROUTER_ROUTING,
        IMPROVE_ACCESS_POINT_PROXIMITY,
        CHECK_ROUTER_OR_UPSTREAM,
        COOLDOWN,
        REVIEW_REPEATED_FAILURE
    }

    data class Input(
        val state: SmartConnectivityPolicy.WifiState,
        val rssiDbm: Int,
        val consecutiveUnvalidatedSamples: Int,
        val lastRecoveryAttemptElapsedMs: Long?,
        val nowElapsedMs: Long,
        val linkFault: WifiLinkFaultClassifier.Fault? = null
    )

    data class Assessment(
        val action: Action,
        val severity: Severity,
        val reason: String,
        val failureStreak: Int,
        val cooldownRemainingMs: Long
    )

    const val RECOVERY_COOLDOWN_MS = 60_000L
    const val REPEATED_FAILURE_THRESHOLD = 3
    const val CRITICAL_FAILURE_THRESHOLD = 6

    fun assess(input: Input): Assessment {
        val streak = input.consecutiveUnvalidatedSamples.coerceAtLeast(0)
        val elapsedSinceAttempt = input.lastRecoveryAttemptElapsedMs?.let {
            (input.nowElapsedMs - it).coerceAtLeast(0L)
        }
        val cooldownRemaining = if (elapsedSinceAttempt != null && elapsedSinceAttempt < RECOVERY_COOLDOWN_MS) {
            RECOVERY_COOLDOWN_MS - elapsedSinceAttempt
        } else 0L

        if (input.state == SmartConnectivityPolicy.WifiState.INTERNET_OK) {
            return Assessment(Action.OBSERVE, Severity.INFO,
                "Internet validation is healthy; no recovery action is needed.", 0, 0L)
        }

        if (cooldownRemaining > 0L) {
            return Assessment(Action.COOLDOWN, Severity.NOTICE,
                "A recent recovery attempt is still inside its cooldown; avoid repeating an ineffective action.",
                streak, cooldownRemaining)
        }

        val faultPlan = input.linkFault?.let { fault ->
            when (fault) {
                WifiLinkFaultClassifier.Fault.NOT_WIFI -> Action.CHECK_WIFI_SETTINGS to
                    "Android does not report this active network as Wi-Fi; inspect the selected network."
                WifiLinkFaultClassifier.Fault.CAPTIVE_PORTAL -> Action.OPEN_CAPTIVE_PORTAL_SIGN_IN to
                    "A captive portal is reported; complete the network sign-in instead of resetting the Wi-Fi radio."
                WifiLinkFaultClassifier.Fault.INTERNET_VALIDATED -> Action.OBSERVE to
                    "Android validates internet access; no recovery action is needed."
                WifiLinkFaultClassifier.Fault.DHCP_NO_USABLE_ADDRESS -> Action.CHECK_DHCP_CONFIGURATION to
                    "No usable Wi-Fi IP address is present; check DHCP lease assignment and address configuration."
                WifiLinkFaultClassifier.Fault.DNS_SERVERS_MISSING -> Action.CHECK_DNS_CONFIGURATION to
                    "The Wi-Fi link has no advertised DNS servers; inspect router DHCP/DNS configuration."
                WifiLinkFaultClassifier.Fault.DNS_RESOLUTION_FAILED -> Action.CHECK_DNS_RESOLUTION to
                    "Repeated Wi-Fi-bound DNS lookups failed despite configured DNS servers and a default route; investigate resolver reachability or filtering."
                WifiLinkFaultClassifier.Fault.DEFAULT_ROUTE_MISSING -> Action.CHECK_ROUTER_ROUTING to
                    "The Wi-Fi link has no default route; inspect gateway and router route advertisement."
                WifiLinkFaultClassifier.Fault.INTERNET_CAPABILITY_MISSING -> Action.CHECK_WIFI_SETTINGS to
                    "Android reports no internet capability for this Wi-Fi network; inspect network configuration."
                WifiLinkFaultClassifier.Fault.UPSTREAM_OR_DNS_UNREACHABLE -> Action.CHECK_ROUTER_OR_UPSTREAM to
                    "Local IP, DNS and route data exist, but internet is not validated; test router, DNS reachability and upstream service."
            }
        }
        if (faultPlan != null && faultPlan.first != Action.OBSERVE) {
            val (action, reason) = faultPlan
            val severity = when (action) {
                Action.OPEN_CAPTIVE_PORTAL_SIGN_IN, Action.CHECK_DHCP_CONFIGURATION,
                Action.CHECK_DNS_CONFIGURATION, Action.CHECK_DNS_RESOLUTION,
                Action.CHECK_ROUTER_ROUTING -> Severity.WARNING
                else -> Severity.NOTICE
            }
            return Assessment(action, severity, reason, streak, 0L)
        }

        if (streak >= CRITICAL_FAILURE_THRESHOLD) {
            return Assessment(Action.REVIEW_REPEATED_FAILURE, Severity.CRITICAL,
                "Repeated connectivity failures persist; inspect the access point, upstream connection and device settings.",
                streak, 0L)
        }

        if (streak >= REPEATED_FAILURE_THRESHOLD) {
            return Assessment(Action.REVIEW_REPEATED_FAILURE, Severity.WARNING,
                "Connectivity has failed repeatedly; gather diagnostics before attempting another recovery.",
                streak, 0L)
        }

        return when (input.state) {
            SmartConnectivityPolicy.WifiState.INTERNET_OK ->
                Assessment(Action.OBSERVE, Severity.INFO, "Internet validation is healthy.", 0, 0L)
            SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL ->
                Assessment(Action.OPEN_CAPTIVE_PORTAL_SIGN_IN, Severity.WARNING,
                    "The network requires captive-portal sign-in; open Android's sign-in notification or Wi-Fi details.",
                    streak, 0L)
            SmartConnectivityPolicy.WifiState.DISCONNECTED ->
                Assessment(Action.CHECK_WIFI_SETTINGS, Severity.WARNING,
                    "Wi-Fi is disconnected; check that Wi-Fi is enabled and the intended network is in range.",
                    streak, 0L)
            SmartConnectivityPolicy.WifiState.NO_INTERNET -> {
                when {
                    input.rssiDbm == -127 || input.rssiDbm !in -126..-1 ->
                        Assessment(Action.WAIT_FOR_VALIDATION, Severity.NOTICE,
                            "Signal telemetry is unavailable; wait for a fresh reading before diagnosing signal strength.",
                            streak, 0L)
                    input.rssiDbm <= -80 ->
                        Assessment(Action.IMPROVE_ACCESS_POINT_PROXIMITY, Severity.WARNING,
                            "Wi-Fi signal is weak; move closer to the access point before changing network settings.",
                            streak, 0L)
                    else ->
                        Assessment(Action.CHECK_ROUTER_OR_UPSTREAM, Severity.NOTICE,
                            "Wi-Fi is associated but internet is not validated; check the router or upstream connection.",
                            streak, 0L)
                }
            }
        }
    }
}

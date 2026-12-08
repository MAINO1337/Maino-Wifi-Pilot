package za.co.wifipilot.ai

/**
 * Wi-Fi-first keep-alive and recovery policy.
 * The caller binds probes to Wi-Fi Networks; this policy never switches radios,
 * changes saved networks, or routes traffic through cellular.
 */
internal object WifiStabilizerEngine {
    enum class ProbeOutcome { INTERNET_OK, CAPTIVE_PORTAL, INDETERMINATE }
    enum class RecoveryAction {
        KEEP_MONITORING, OPEN_CAPTIVE_PORTAL, WAIT_FOR_ANDROID_RECONNECT,
        CHECK_SIGNAL_OR_ACCESS_POINT, CHECK_ROUTER_OR_UPSTREAM
    }
    data class Assessment(
        val action: RecoveryAction,
        val failureStreak: Int,
        val reason: String,
        val shouldResetFailureStreak: Boolean
    )

    const val HEALTHY_INTERVAL_MS = 60_000L
    const val DEGRADED_INTERVAL_MS = 25_000L
    const val FAILURE_ESCALATION_THRESHOLD = 3
    const val RADIO_RECOVERY_FAILURE_THRESHOLD = 4
    const val RADIO_RECOVERY_MIN_RSSI_DBM = -75
    const val RADIO_RECOVERY_COOLDOWN_MS = 5 * 60_000L
    const val RADIO_RECOVERY_WINDOW_MS = 30 * 60_000L
    const val RADIO_RECOVERY_MAX_ATTEMPTS_PER_WINDOW = 2
    const val WEAK_SIGNAL_DBM = -80

    fun shouldAttemptRadioRecovery(
        enabled: Boolean,
        state: SmartConnectivityPolicy.WifiState,
        rssiDbm: Int,
        failureStreak: Int,
        shizukuBridgeReady: Boolean,
        lastAttemptElapsedMs: Long?,
        nowElapsedMs: Long,
        attemptsInWindow: Int = 0
    ): Boolean {
        if (attemptsInWindow >= RADIO_RECOVERY_MAX_ATTEMPTS_PER_WINDOW) return false
        if (!enabled || !shizukuBridgeReady ||
            state != SmartConnectivityPolicy.WifiState.NO_INTERNET ||
            rssiDbm !in RADIO_RECOVERY_MIN_RSSI_DBM..-1 ||
            failureStreak < RADIO_RECOVERY_FAILURE_THRESHOLD) return false
        // elapsedRealtime resets at reboot; a persisted timestamp from the previous boot
        // is therefore in the future and must not lock recovery out until the old uptime.
        if (lastAttemptElapsedMs == null || lastAttemptElapsedMs > nowElapsedMs) return true
        return nowElapsedMs - lastAttemptElapsedMs >= RADIO_RECOVERY_COOLDOWN_MS
    }

    fun intervalFor(state: SmartConnectivityPolicy.WifiState): Long = when (state) {
        SmartConnectivityPolicy.WifiState.INTERNET_OK -> HEALTHY_INTERVAL_MS
        SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL,
        SmartConnectivityPolicy.WifiState.NO_INTERNET -> DEGRADED_INTERVAL_MS
        SmartConnectivityPolicy.WifiState.DISCONNECTED -> 0L
    }

    fun assess(state: SmartConnectivityPolicy.WifiState, rssiDbm: Int, failureStreak: Int): Assessment {
        val streak = failureStreak.coerceAtLeast(0)
        if (state == SmartConnectivityPolicy.WifiState.INTERNET_OK) {
            return Assessment(RecoveryAction.KEEP_MONITORING, 0,
                "Wi-Fi internet is validated. Keep the link under observation.", true)
        }
        if (state == SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL) {
            return Assessment(RecoveryAction.OPEN_CAPTIVE_PORTAL, streak,
                "A sign-in portal was detected. Complete the portal instead of resetting Wi-Fi.", false)
        }
        if (state == SmartConnectivityPolicy.WifiState.DISCONNECTED) {
            return Assessment(RecoveryAction.WAIT_FOR_ANDROID_RECONNECT, streak,
                "Wi-Fi is disconnected. Android will attempt saved-network reconnection; check Wi-Fi is enabled and in range.", false)
        }
        if (rssiDbm == -127 || rssiDbm !in -126..-1) {
            return Assessment(RecoveryAction.KEEP_MONITORING, streak,
                "Signal telemetry is unavailable. Wait for a fresh radio reading before taking action.", false)
        }
        if (rssiDbm <= WEAK_SIGNAL_DBM) {
            return Assessment(RecoveryAction.CHECK_SIGNAL_OR_ACCESS_POINT, streak,
                "Signal is weak. Improve access-point proximity; repeated radio resets will not fix coverage.", false)
        }
        if (streak >= FAILURE_ESCALATION_THRESHOLD) {
            return Assessment(RecoveryAction.CHECK_ROUTER_OR_UPSTREAM, streak,
                "Several Wi-Fi-bound probes failed with usable signal. Check router, DNS or upstream service; no disruptive reset was issued.", false)
        }
        return Assessment(RecoveryAction.KEEP_MONITORING, streak,
            "Wi-Fi is associated but internet is not validated. Recheck before escalating.", false)
    }
}

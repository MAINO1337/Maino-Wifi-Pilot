package za.co.wifipilot.ai

/**
 * Debounces transient Wi-Fi loss without pretending the radio is still
 * associated. Mobile data is held in its current state for a short grace
 * interval, then enabled if validated Wi-Fi has not returned.
 */
internal class SmartLinkGuard(private val gracePeriodMs: Long = 15_000L) {
    enum class Action { DISABLE_MOBILE_DATA, WAIT, ENABLE_MOBILE_DATA, KEEP_CURRENT }

    private var fallbackDeadlineMs: Long? = null
    @Volatile var mobileDataFallbackDue: Boolean = false
        private set

    init {
        require(gracePeriodMs >= 0L) { "Grace period cannot be negative" }
    }

    fun update(state: SmartConnectivityPolicy.WifiState, nowMs: Long): Action {
        if (state == SmartConnectivityPolicy.WifiState.INTERNET_OK) {
            fallbackDeadlineMs = null
            mobileDataFallbackDue = false
            return Action.DISABLE_MOBILE_DATA
        }

        if (mobileDataFallbackDue) return Action.KEEP_CURRENT

        if (fallbackDeadlineMs == null) {
            fallbackDeadlineMs = if (nowMs > Long.MAX_VALUE - gracePeriodMs) Long.MAX_VALUE else nowMs + gracePeriodMs
        }

        if (nowMs >= (fallbackDeadlineMs ?: Long.MAX_VALUE)) {
            fallbackDeadlineMs = null
            mobileDataFallbackDue = true
            return Action.ENABLE_MOBILE_DATA
        }
        return Action.WAIT
    }

    fun remainingMs(nowMs: Long): Long =
        (fallbackDeadlineMs?.minus(nowMs) ?: 0L).coerceAtLeast(0L)
}

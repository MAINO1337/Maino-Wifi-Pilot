package za.co.wifipilot.ai

/** Bounds repeated captive-portal launches while allowing stale pending attempts to expire. */
internal object PortalInterventionGate {
    fun shouldOpen(
        autoOpenEnabled: Boolean,
        interventionPending: Boolean,
        lastAttemptElapsedMs: Long,
        nowElapsedMs: Long,
        cooldownMs: Long
    ): Boolean {
        if (!autoOpenEnabled || cooldownMs < 0L) return false
        val elapsed = if (lastAttemptElapsedMs >= 0L && nowElapsedMs >= lastAttemptElapsedMs) {
            nowElapsedMs - lastAttemptElapsedMs
        } else {
            Long.MAX_VALUE
        }
        if (interventionPending && elapsed < cooldownMs) return false
        return elapsed >= cooldownMs
    }
}

package za.co.wifipilot.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalInterventionGateTest {
    @Test fun disabledAutoOpenNeverLaunches() {
        assertFalse(PortalInterventionGate.shouldOpen(false, false, -1L, 10_000L, 120_000L))
    }
    @Test fun firstPortalDetectionCanLaunch() {
        assertTrue(PortalInterventionGate.shouldOpen(true, false, -1L, 10_000L, 120_000L))
    }
    @Test fun recentPendingAttemptIsSuppressed() {
        assertFalse(PortalInterventionGate.shouldOpen(true, true, 10_000L, 20_000L, 120_000L))
    }
    @Test fun expiredPendingAttemptCanRetry() {
        assertTrue(PortalInterventionGate.shouldOpen(true, true, 10_000L, 130_000L, 120_000L))
    }
    @Test fun recentAttemptIsSuppressedAfterPendingFlagClears() {
        assertFalse(PortalInterventionGate.shouldOpen(true, false, 10_000L, 20_000L, 120_000L))
    }
    @Test fun elapsedRealtimeResetDoesNotLeavePortalPermanentlyBlocked() {
        assertTrue(PortalInterventionGate.shouldOpen(true, true, 900_000L, 500L, 120_000L))
    }
}

package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartLinkGuardTest {
    private val guard = SmartLinkGuard(15_000L)

    @Test fun briefLossWaitsWithoutChangingMobileData() {
        assertEquals(SmartLinkGuard.Action.WAIT, guard.update(SmartConnectivityPolicy.WifiState.DISCONNECTED, 1_000L))
        assertEquals(15_000L, guard.remainingMs(1_000L))
        assertEquals(SmartLinkGuard.Action.WAIT, guard.update(SmartConnectivityPolicy.WifiState.NO_INTERNET, 5_000L))
        assertFalse(guard.mobileDataFallbackDue)
    }

    @Test fun recoveryWithinGraceCancelsFallbackAndDisablesData() {
        assertEquals(SmartLinkGuard.Action.WAIT, guard.update(SmartConnectivityPolicy.WifiState.DISCONNECTED, 0L))
        assertEquals(SmartLinkGuard.Action.DISABLE_MOBILE_DATA, guard.update(SmartConnectivityPolicy.WifiState.INTERNET_OK, 4_000L))
        assertEquals(0L, guard.remainingMs(4_000L))
        assertFalse(guard.mobileDataFallbackDue)
    }

    @Test fun persistentLossEnablesDataAfterFifteenSeconds() {
        assertEquals(SmartLinkGuard.Action.WAIT, guard.update(SmartConnectivityPolicy.WifiState.NO_INTERNET, 100L))
        assertEquals(SmartLinkGuard.Action.ENABLE_MOBILE_DATA, guard.update(SmartConnectivityPolicy.WifiState.DISCONNECTED, 15_100L))
        assertTrue(guard.mobileDataFallbackDue)
        assertEquals(SmartLinkGuard.Action.KEEP_CURRENT, guard.update(SmartConnectivityPolicy.WifiState.NO_INTERNET, 25_000L))
    }

    @Test fun validatedWifiImmediatelyResetsAnExpiredFallback() {
        guard.update(SmartConnectivityPolicy.WifiState.DISCONNECTED, 0L)
        guard.update(SmartConnectivityPolicy.WifiState.DISCONNECTED, 15_000L)
        assertTrue(guard.mobileDataFallbackDue)
        assertEquals(SmartLinkGuard.Action.DISABLE_MOBILE_DATA, guard.update(SmartConnectivityPolicy.WifiState.INTERNET_OK, 15_001L))
        assertFalse(guard.mobileDataFallbackDue)
    }

    @Test fun deadlineSaturatesInsteadOfOverflowingNearLongMaximum() {
        val nearMaximum = SmartLinkGuard(15L)
        assertEquals(
            SmartLinkGuard.Action.WAIT,
            nearMaximum.update(
                SmartConnectivityPolicy.WifiState.DISCONNECTED,
                Long.MAX_VALUE - 5L
            )
        )
        assertEquals(
            SmartLinkGuard.Action.ENABLE_MOBILE_DATA,
            nearMaximum.update(
                SmartConnectivityPolicy.WifiState.DISCONNECTED,
                Long.MAX_VALUE
            )
        )
    }

    @Test fun zeroGracePeriodFallsBackImmediately() {
        val immediate = SmartLinkGuard(0L)
        assertEquals(SmartLinkGuard.Action.ENABLE_MOBILE_DATA, immediate.update(SmartConnectivityPolicy.WifiState.DISCONNECTED, 0L))
    }
}

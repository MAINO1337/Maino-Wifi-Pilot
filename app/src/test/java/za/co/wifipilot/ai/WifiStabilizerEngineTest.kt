package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiStabilizerEngineTest {
    @Test fun healthyWifiUsesBatteryConsciousKeepAliveInterval() {
        assertEquals(60_000L, WifiStabilizerEngine.intervalFor(SmartConnectivityPolicy.WifiState.INTERNET_OK))
    }
    @Test fun degradedWifiIsRecheckedMoreFrequently() {
        assertEquals(25_000L, WifiStabilizerEngine.intervalFor(SmartConnectivityPolicy.WifiState.NO_INTERNET))
        assertEquals(25_000L, WifiStabilizerEngine.intervalFor(SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL))
    }
    @Test fun disconnectedWifiDoesNotGenerateKeepAliveTraffic() {
        assertEquals(0L, WifiStabilizerEngine.intervalFor(SmartConnectivityPolicy.WifiState.DISCONNECTED))
    }
    @Test fun captivePortalIsNeverTreatedAsRadioFailure() {
        val result = WifiStabilizerEngine.assess(SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL, -55, 5)
        assertEquals(WifiStabilizerEngine.RecoveryAction.OPEN_CAPTIVE_PORTAL, result.action)
    }
    @Test fun weakSignalDoesNotTriggerRepeatedResetAdvice() {
        val result = WifiStabilizerEngine.assess(SmartConnectivityPolicy.WifiState.NO_INTERNET, -84, 8)
        assertEquals(WifiStabilizerEngine.RecoveryAction.CHECK_SIGNAL_OR_ACCESS_POINT, result.action)
    }
    @Test fun repeatedFailuresWithUsableSignalEscalateToRouterDiagnostics() {
        val result = WifiStabilizerEngine.assess(SmartConnectivityPolicy.WifiState.NO_INTERNET, -62, 3)
        assertEquals(WifiStabilizerEngine.RecoveryAction.CHECK_ROUTER_OR_UPSTREAM, result.action)
        assertTrue(result.reason.contains("DNS"))
    }
    @Test fun validatedWifiClearsFailureStreak() {
        val result = WifiStabilizerEngine.assess(SmartConnectivityPolicy.WifiState.INTERNET_OK, -55, 9)
        assertTrue(result.shouldResetFailureStreak)
        assertEquals(0, result.failureStreak)
    }
    @Test fun radioRecoveryRequiresFourFailuresAndStrongSignal() {
        assertTrue(WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.NO_INTERNET, -60, 4, true, null, 100_000L))
    }
    @Test fun radioRecoveryIsDisabledWithoutOptIn() {
        assertEquals(false, WifiStabilizerEngine.shouldAttemptRadioRecovery(false, SmartConnectivityPolicy.WifiState.NO_INTERNET, -60, 4, true, null, 100_000L))
    }
    @Test fun radioRecoveryRequiresShizukuBridge() {
        assertEquals(false, WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.NO_INTERNET, -60, 4, false, null, 100_000L))
    }
    @Test fun radioRecoveryNeverRunsForCaptivePortal() {
        assertEquals(false, WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL, -60, 9, true, null, 100_000L))
    }
    @Test fun radioRecoveryNeverRunsOnWeakSignal() {
        assertEquals(false, WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.NO_INTERNET, -82, 9, true, null, 100_000L))
    }
    @Test fun radioRecoveryHonoursFiveMinuteCooldown() {
        assertEquals(false, WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.NO_INTERNET, -60, 9, true, 100_000L, 399_999L))
        assertTrue(WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.NO_INTERNET, -60, 9, true, 100_000L, 400_000L))
    }
    @Test fun radioRecoveryRejectsInvalidSignalTelemetry() {
        assertEquals(false, WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.NO_INTERNET, -127, 9, true, null, 100_000L))
    }
    @Test fun radioRecoveryIgnoresFutureElapsedTimestampAfterReboot() {
        assertTrue(WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.NO_INTERNET, -60, 4, true, 900_000L, 100_000L))
    }
    @Test fun radioRecoveryCircuitBreakerAllowsFirstAttempt() {
        assertTrue(WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.NO_INTERNET, -60, 4, true, null, 100_000L, 0))
    }
    @Test fun radioRecoveryCircuitBreakerAllowsSecondAttempt() {
        assertTrue(WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.NO_INTERNET, -60, 4, true, 100_000L, 400_000L, 1))
    }
    @Test fun radioRecoveryCircuitBreakerBlocksThirdAttemptInWindow() {
        assertEquals(false, WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.NO_INTERNET, -60, 9, true, 400_000L, 800_000L, 2))
    }
    @Test fun radioRecoveryNeverRunsWhenWifiIsDisconnected() {
        assertEquals(false, WifiStabilizerEngine.shouldAttemptRadioRecovery(true, SmartConnectivityPolicy.WifiState.DISCONNECTED, -60, 9, true, null, 100_000L))
    }
}

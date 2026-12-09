package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class WifiLinkPredictorTest {
    private fun sample(minute: Int, rssi: Int, state: SmartConnectivityPolicy.WifiState =
        SmartConnectivityPolicy.WifiState.INTERNET_OK) =
        WifiLinkHistory.Sample(minute * 60_000L, rssi, state)

    @Test fun insufficientSamplesDoNotInventPrediction() {
        assertEquals(WifiLinkPredictor.Risk.INSUFFICIENT_DATA,
            WifiLinkPredictor.assess(listOf(sample(1, -55), sample(2, -57))).risk)
    }
    @Test fun stableHealthyLinkHasLowRisk() {
        assertEquals(WifiLinkPredictor.Risk.LOW,
            WifiLinkPredictor.assess((1..6).map { sample(it, -55) }).risk)
    }
    @Test fun gradualSignalDeclineTriggersWatch() {
        assertEquals(WifiLinkPredictor.Risk.WATCH,
            WifiLinkPredictor.assess(listOf(sample(1, -55), sample(2, -58), sample(3, -62))).risk)
    }
    @Test fun rapidSignalDeclineTriggersHighRisk() {
        assertEquals(WifiLinkPredictor.Risk.HIGH,
            WifiLinkPredictor.assess(listOf(sample(1, -50), sample(2, -57), sample(3, -63))).risk)
    }
    @Test fun rapidDeclineIntoWeakSignalTriggersCriticalRisk() {
        assertEquals(WifiLinkPredictor.Risk.CRITICAL,
            WifiLinkPredictor.assess(listOf(sample(1, -60), sample(2, -70), sample(3, -82))).risk)
    }
    @Test fun repeatedDisconnectionsTriggerCriticalRisk() {
        val values = listOf(sample(1, -60),
            sample(2, -60, SmartConnectivityPolicy.WifiState.DISCONNECTED),
            sample(3, -60, SmartConnectivityPolicy.WifiState.DISCONNECTED))
        assertEquals(WifiLinkPredictor.Risk.CRITICAL, WifiLinkPredictor.assess(values).risk)
    }
    @Test fun unknownRssiDoesNotCountAsSignalDecline() {
        val values = listOf(sample(1, -127), sample(2, -127), sample(3, -127))
        assertEquals(WifiLinkPredictor.Risk.LOW, WifiLinkPredictor.assess(values).risk)
    }
}

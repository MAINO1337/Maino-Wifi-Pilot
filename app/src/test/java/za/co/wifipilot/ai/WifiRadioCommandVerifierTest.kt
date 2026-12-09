package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiRadioCommandVerifierTest {
    @Test fun parsesEnabledState() {
        assertEquals(WifiRadioCommandVerifier.RadioState.ENABLED,
            WifiRadioCommandVerifier.parseState("Wifi is enabled\nWifi is connected"))
    }
    @Test fun parsesDisabledState() {
        assertEquals(WifiRadioCommandVerifier.RadioState.DISABLED,
            WifiRadioCommandVerifier.parseState("Wifi is disabled"))
    }
    @Test fun unknownOutputIsNotAssumedEnabled() {
        assertEquals(WifiRadioCommandVerifier.RadioState.UNKNOWN,
            WifiRadioCommandVerifier.parseState("status unavailable"))
    }
    @Test fun permissionDenialIsNotAccepted() {
        assertFalse(WifiRadioCommandVerifier.commandAccepted("Permission Denial: not allowed"))
    }
    @Test fun nonzeroExitIsNotAccepted() {
        assertFalse(WifiRadioCommandVerifier.commandAccepted("exit=1 unsupported command"))
    }
    @Test fun postRecoveryScanRequiresVerifiedCycleAndEnabledReadback() {
        assertTrue(WifiRadioCommandVerifier.shouldRequestPostRecoveryScan(
            "wifi_radio_cycle=VERIFIED", "Wifi is enabled"))
    }
    @Test fun postRecoveryScanStopsAfterUnverifiedCycle() {
        assertFalse(WifiRadioCommandVerifier.shouldRequestPostRecoveryScan(
            "wifi_radio_cycle=NOT_CONFIRMED", "Wifi is enabled"))
    }
    @Test fun postRecoveryScanStopsWhenWifiIsNotEnabled() {
        assertFalse(WifiRadioCommandVerifier.shouldRequestPostRecoveryScan(
            "wifi_radio_cycle=VERIFIED", "Wifi is disabled"))
    }
    @Test fun postRecoveryScanStopsOnUnknownWifiState() {
        assertFalse(WifiRadioCommandVerifier.shouldRequestPostRecoveryScan(
            "wifi_radio_cycle=VERIFIED", "status unavailable"))
    }
    @Test fun verifiedCycleRequiresBothReadbacks() {
        assertTrue(WifiRadioCommandVerifier.isCycleVerified("", "Wifi is disabled", "", "Wifi is enabled"))
    }
    @Test fun missingDisabledReadbackCannotPass() {
        assertFalse(WifiRadioCommandVerifier.isCycleVerified("", "TIMEOUT", "", "Wifi is enabled"))
    }
    @Test fun missingEnabledReadbackCannotPass() {
        assertFalse(WifiRadioCommandVerifier.isCycleVerified("", "Wifi is disabled", "", "TIMEOUT"))
    }
    @Test fun failedDisableCommandCannotPass() {
        assertFalse(WifiRadioCommandVerifier.isCycleVerified("ERROR: denied", "Wifi is disabled", "", "Wifi is enabled"))
    }
    @Test fun failedEnableCommandCannotPass() {
        assertFalse(WifiRadioCommandVerifier.isCycleVerified("", "Wifi is disabled", "exit=1 denied", "Wifi is enabled"))
    }
}

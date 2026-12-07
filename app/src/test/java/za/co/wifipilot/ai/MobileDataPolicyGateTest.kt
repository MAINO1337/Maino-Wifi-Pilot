package za.co.wifipilot.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileDataPolicyGateTest {
    @Test fun staleDisableIsRejectedAfterWifiLoss() {
        assertFalse(
            MobileDataPolicyGate.shouldExecute(
                requestedWifiValidated = true,
                currentWifiState = SmartConnectivityPolicy.WifiState.DISCONNECTED,
                fallbackDue = false
            )
        )
    }

    @Test fun disableIsAllowedOnlyForValidatedWifi() {
        assertTrue(
            MobileDataPolicyGate.shouldExecute(
                requestedWifiValidated = true,
                currentWifiState = SmartConnectivityPolicy.WifiState.INTERNET_OK,
                fallbackDue = false
            )
        )
    }

    @Test fun enableIsRejectedDuringGracePeriod() {
        assertFalse(
            MobileDataPolicyGate.shouldExecute(
                requestedWifiValidated = false,
                currentWifiState = SmartConnectivityPolicy.WifiState.NO_INTERNET,
                fallbackDue = false
            )
        )
    }

    @Test fun enableIsAllowedAfterGraceExpires() {
        assertTrue(
            MobileDataPolicyGate.shouldExecute(
                requestedWifiValidated = false,
                currentWifiState = SmartConnectivityPolicy.WifiState.DISCONNECTED,
                fallbackDue = true
            )
        )
    }

    @Test fun staleEnableIsRejectedIfWifiRecovers() {
        assertFalse(
            MobileDataPolicyGate.shouldExecute(
                requestedWifiValidated = false,
                currentWifiState = SmartConnectivityPolicy.WifiState.INTERNET_OK,
                fallbackDue = true
            )
        )
    }

    @Test fun enableIsAllowedForCaptivePortalAfterGraceExpires() {
        assertTrue(
            MobileDataPolicyGate.shouldExecute(
                requestedWifiValidated = false,
                currentWifiState = SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL,
                fallbackDue = true
            )
        )
    }

    @Test fun enableIsAllowedForNoInternetWifiAfterGraceExpires() {
        assertTrue(
            MobileDataPolicyGate.shouldExecute(
                requestedWifiValidated = false,
                currentWifiState = SmartConnectivityPolicy.WifiState.NO_INTERNET,
                fallbackDue = true
            )
        )
    }

    @Test fun enableIsAllowedWhenWifiIsDisconnectedAfterGraceExpires() {
        assertTrue(
            MobileDataPolicyGate.shouldExecute(
                requestedWifiValidated = false,
                currentWifiState = SmartConnectivityPolicy.WifiState.DISCONNECTED,
                fallbackDue = true
            )
        )
    }

    @Test fun disableIsRejectedForCaptivePortal() {
        assertFalse(
            MobileDataPolicyGate.shouldExecute(
                requestedWifiValidated = true,
                currentWifiState = SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL,
                fallbackDue = false
            )
        )
    }

    @Test fun completedEnableResultIsRejectedIfWifiRecoversDuringCommand() {
        assertFalse(
            MobileDataPolicyGate.shouldAcceptResult(
                requestedWifiValidated = false,
                currentWifiState = SmartConnectivityPolicy.WifiState.INTERNET_OK,
                fallbackDue = true
            )
        )
    }

    @Test fun completedDisableResultIsRejectedIfWifiIsLostDuringCommand() {
        assertFalse(
            MobileDataPolicyGate.shouldAcceptResult(
                requestedWifiValidated = true,
                currentWifiState = SmartConnectivityPolicy.WifiState.DISCONNECTED,
                fallbackDue = false
            )
        )
    }

    @Test fun completedResultIsAcceptedOnlyWhileItsPolicyRemainsCurrent() {
        assertTrue(
            MobileDataPolicyGate.shouldAcceptResult(
                requestedWifiValidated = false,
                currentWifiState = SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL,
                fallbackDue = true
            )
        )
    }
}

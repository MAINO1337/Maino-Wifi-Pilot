package za.co.wifipilot.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiRadioRecoveryPolicyTest {
    @Test fun missingDhcpAddressMayAttemptOneControlledReassociation() {
        assertTrue(WifiRadioRecoveryPolicy.shouldAttemptForFault(
            WifiLinkFaultClassifier.Fault.DHCP_NO_USABLE_ADDRESS))
    }

    @Test fun unknownDiagnosisPreservesExistingFallbackBehaviour() {
        assertTrue(WifiRadioRecoveryPolicy.shouldAttemptForFault(null))
    }

    @Test fun captivePortalNeverTriggersRadioCycle() {
        assertFalse(WifiRadioRecoveryPolicy.shouldAttemptForFault(
            WifiLinkFaultClassifier.Fault.CAPTIVE_PORTAL))
    }

    @Test fun dnsConfigurationFaultNeverTriggersRadioCycle() {
        assertFalse(WifiRadioRecoveryPolicy.shouldAttemptForFault(
            WifiLinkFaultClassifier.Fault.DNS_SERVERS_MISSING))
    }

    @Test fun missingDefaultRouteNeverTriggersRadioCycle() {
        assertFalse(WifiRadioRecoveryPolicy.shouldAttemptForFault(
            WifiLinkFaultClassifier.Fault.DEFAULT_ROUTE_MISSING))
    }

    @Test fun upstreamFailureNeverTriggersRadioCycle() {
        assertFalse(WifiRadioRecoveryPolicy.shouldAttemptForFault(
            WifiLinkFaultClassifier.Fault.UPSTREAM_OR_DNS_UNREACHABLE))
    }

    @Test fun validatedInternetNeverTriggersRadioCycle() {
        assertFalse(WifiRadioRecoveryPolicy.shouldAttemptForFault(
            WifiLinkFaultClassifier.Fault.INTERNET_VALIDATED))
    }

    @Test fun nonWifiTransportNeverTriggersRadioCycle() {
        assertFalse(WifiRadioRecoveryPolicy.shouldAttemptForFault(
            WifiLinkFaultClassifier.Fault.NOT_WIFI))
    }

    @Test fun missingInternetCapabilityNeverTriggersRadioCycle() {
        assertFalse(WifiRadioRecoveryPolicy.shouldAttemptForFault(
            WifiLinkFaultClassifier.Fault.INTERNET_CAPABILITY_MISSING))
    }
    @Test fun confirmedDnsResolutionFailureNeverTriggersRadioCycle() {
        assertFalse(WifiRadioRecoveryPolicy.shouldAttemptForFault(
            WifiLinkFaultClassifier.Fault.DNS_RESOLUTION_FAILED))
    }
}


package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class WifiLinkFaultClassifierTest {
    private fun classify(
        wifi: Boolean = true,
        internet: Boolean = true,
        validated: Boolean = false,
        portal: Boolean = false,
        ip: Boolean = true,
        dns: Boolean = true,
        route: Boolean = true
    ) = WifiLinkFaultClassifier.classify(wifi, internet, validated, portal, ip, dns, route)

    @Test fun nonWifiTransportIsRejected() {
        assertEquals(WifiLinkFaultClassifier.Fault.NOT_WIFI, classify(wifi = false))
    }

    @Test fun captivePortalTakesPriorityOverMissingValidation() {
        assertEquals(WifiLinkFaultClassifier.Fault.CAPTIVE_PORTAL, classify(portal = true))
    }

    @Test fun validatedInternetIsHealthy() {
        assertEquals(WifiLinkFaultClassifier.Fault.INTERNET_VALIDATED, classify(validated = true))
    }

    @Test fun missingUsableAddressSuggestsDhcpOrIpConfiguration() {
        assertEquals(WifiLinkFaultClassifier.Fault.DHCP_NO_USABLE_ADDRESS, classify(ip = false))
    }

    @Test fun missingDnsServersIsDistinct() {
        assertEquals(WifiLinkFaultClassifier.Fault.DNS_SERVERS_MISSING, classify(dns = false))
    }

    @Test fun missingDefaultRouteIsDistinct() {
        assertEquals(WifiLinkFaultClassifier.Fault.DEFAULT_ROUTE_MISSING, classify(route = false))
    }

    @Test fun missingInternetCapabilityIsDistinct() {
        assertEquals(WifiLinkFaultClassifier.Fault.INTERNET_CAPABILITY_MISSING, classify(internet = false))
    }

    @Test fun completeLocalConfigurationWithoutValidationIsUpstreamOrDnsFailure() {
        assertEquals(WifiLinkFaultClassifier.Fault.UPSTREAM_OR_DNS_UNREACHABLE, classify())
    }

    @Test fun validatedStateWinsOverIncompleteCachedLinkDetails() {
        assertEquals(WifiLinkFaultClassifier.Fault.INTERNET_VALIDATED,
            classify(validated = true, ip = false, dns = false, route = false))
    }
    @Test fun repeatedDnsResolutionFailureIsClassifiedSeparately() {
        assertEquals(WifiLinkFaultClassifier.Fault.DNS_RESOLUTION_FAILED,
            WifiLinkFaultClassifier.classify(true, true, false, false, true, true, true,
                dnsResolutionSucceeded = false))
    }

    @Test fun failedDnsDoesNotOverrideMissingDefaultRoute() {
        assertEquals(WifiLinkFaultClassifier.Fault.DEFAULT_ROUTE_MISSING,
            WifiLinkFaultClassifier.classify(true, true, false, false, true, true, false,
                dnsResolutionSucceeded = false))
    }

    @Test fun successfulDnsDoesNotPretendInternetIsValidated() {
        assertEquals(WifiLinkFaultClassifier.Fault.UPSTREAM_OR_DNS_UNREACHABLE,
            WifiLinkFaultClassifier.classify(true, true, false, false, true, true, true,
                dnsResolutionSucceeded = true))
    }
}


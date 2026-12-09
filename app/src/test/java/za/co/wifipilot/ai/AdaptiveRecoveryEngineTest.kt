package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveRecoveryEngineTest {
    private fun input(
        state: SmartConnectivityPolicy.WifiState = SmartConnectivityPolicy.WifiState.NO_INTERNET,
        rssi: Int = -60,
        streak: Int = 0,
        lastAttempt: Long? = null,
        now: Long = 100_000L
    ) = AdaptiveRecoveryEngine.Input(state, rssi, streak, lastAttempt, now)

    @Test fun validatedInternetAlwaysObserves() {
        val result = AdaptiveRecoveryEngine.assess(input(SmartConnectivityPolicy.WifiState.INTERNET_OK, streak = 8))
        assertEquals(AdaptiveRecoveryEngine.Action.OBSERVE, result.action)
        assertEquals(AdaptiveRecoveryEngine.Severity.INFO, result.severity)
        assertEquals(0, result.failureStreak)
    }

    @Test fun captivePortalRequestsUserSignIn() {
        assertEquals(AdaptiveRecoveryEngine.Action.OPEN_CAPTIVE_PORTAL_SIGN_IN,
            AdaptiveRecoveryEngine.assess(input(SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL)).action)
    }

    @Test fun disconnectedRequestsWifiSettingsCheck() {
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_WIFI_SETTINGS,
            AdaptiveRecoveryEngine.assess(input(SmartConnectivityPolicy.WifiState.DISCONNECTED)).action)
    }

    @Test fun weakSignalSuggestsMovingCloser() {
        assertEquals(AdaptiveRecoveryEngine.Action.IMPROVE_ACCESS_POINT_PROXIMITY,
            AdaptiveRecoveryEngine.assess(input(rssi = -80)).action)
    }

    @Test fun veryWeakSignalSuggestsMovingCloser() {
        assertEquals(AdaptiveRecoveryEngine.Action.IMPROVE_ACCESS_POINT_PROXIMITY,
            AdaptiveRecoveryEngine.assess(input(rssi = -100)).action)
    }

    @Test fun strongSignalSuggestsCheckingRouter() {
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_ROUTER_OR_UPSTREAM,
            AdaptiveRecoveryEngine.assess(input(rssi = -50)).action)
    }

    @Test fun unknownSignalDoesNotPretendSignalIsWeakOrStrong() {
        assertEquals(AdaptiveRecoveryEngine.Action.WAIT_FOR_VALIDATION,
            AdaptiveRecoveryEngine.assess(input(rssi = -127)).action)
    }

    @Test fun invalidPositiveRssiWaitsForTelemetry() {
        assertEquals(AdaptiveRecoveryEngine.Action.WAIT_FOR_VALIDATION,
            AdaptiveRecoveryEngine.assess(input(rssi = 5)).action)
    }

    @Test fun invalidZeroRssiWaitsForTelemetry() {
        assertEquals(AdaptiveRecoveryEngine.Action.WAIT_FOR_VALIDATION,
            AdaptiveRecoveryEngine.assess(input(rssi = 0)).action)
    }

    @Test fun validWeakSignalStillSuggestsMovingCloser() {
        assertEquals(AdaptiveRecoveryEngine.Action.IMPROVE_ACCESS_POINT_PROXIMITY,
            AdaptiveRecoveryEngine.assess(input(rssi = -90)).action)
    }

    @Test fun validStrongSignalStillSuggestsCheckingRouter() {
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_ROUTER_OR_UPSTREAM,
            AdaptiveRecoveryEngine.assess(input(rssi = -65)).action)
    }

    @Test fun signalBoundaryMinus79UsesRouterAdvice() {
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_ROUTER_OR_UPSTREAM,
            AdaptiveRecoveryEngine.assess(input(rssi = -79)).action)
    }

    @Test fun signalBoundaryMinus80UsesProximityAdvice() {
        assertEquals(AdaptiveRecoveryEngine.Action.IMPROVE_ACCESS_POINT_PROXIMITY,
            AdaptiveRecoveryEngine.assess(input(rssi = -80)).action)
    }

    @Test fun oneFailureDoesNotEscalate() {
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_ROUTER_OR_UPSTREAM,
            AdaptiveRecoveryEngine.assess(input(streak = 1)).action)
    }

    @Test fun twoFailuresDoNotEscalate() {
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_ROUTER_OR_UPSTREAM,
            AdaptiveRecoveryEngine.assess(input(streak = 2)).action)
    }

    @Test fun threeFailuresEscalateToReview() {
        val result = AdaptiveRecoveryEngine.assess(input(streak = 3))
        assertEquals(AdaptiveRecoveryEngine.Action.REVIEW_REPEATED_FAILURE, result.action)
        assertEquals(AdaptiveRecoveryEngine.Severity.WARNING, result.severity)
    }

    @Test fun fourFailuresRemainEscalated() {
        assertEquals(AdaptiveRecoveryEngine.Action.REVIEW_REPEATED_FAILURE,
            AdaptiveRecoveryEngine.assess(input(streak = 4)).action)
    }

    @Test fun fiveFailuresRemainEscalated() {
        assertEquals(AdaptiveRecoveryEngine.Action.REVIEW_REPEATED_FAILURE,
            AdaptiveRecoveryEngine.assess(input(streak = 5)).action)
    }

    @Test fun sixFailuresBecomeCritical() {
        assertEquals(AdaptiveRecoveryEngine.Severity.CRITICAL,
            AdaptiveRecoveryEngine.assess(input(streak = 6)).severity)
    }

    @Test fun largeFailureStreakIsPreserved() {
        assertEquals(99, AdaptiveRecoveryEngine.assess(input(streak = 99)).failureStreak)
    }

    @Test fun negativeFailureStreakIsClamped() {
        assertEquals(0, AdaptiveRecoveryEngine.assess(input(streak = -4)).failureStreak)
    }

    @Test fun cooldownStartsImmediatelyAfterAttempt() {
        val result = AdaptiveRecoveryEngine.assess(input(lastAttempt = 100_000L))
        assertEquals(AdaptiveRecoveryEngine.Action.COOLDOWN, result.action)
        assertEquals(AdaptiveRecoveryEngine.RECOVERY_COOLDOWN_MS, result.cooldownRemainingMs)
    }

    @Test fun cooldownDoesNotRepeatRecoveryRecommendation() {
        assertEquals(AdaptiveRecoveryEngine.Action.COOLDOWN,
            AdaptiveRecoveryEngine.assess(input(streak = 4, lastAttempt = 90_000L)).action)
    }

    @Test fun cooldownExpiresAtSixtySeconds() {
        val result = AdaptiveRecoveryEngine.assess(input(lastAttempt = 40_000L, now = 100_000L))
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_ROUTER_OR_UPSTREAM, result.action)
        assertEquals(0L, result.cooldownRemainingMs)
    }

    @Test fun cooldownRemainingIsCalculatedPrecisely() {
        assertEquals(15_000L, AdaptiveRecoveryEngine.assess(
            input(lastAttempt = 55_000L, now = 100_000L)).cooldownRemainingMs)
    }

    @Test fun futureAttemptTimestampIsHandledConservatively() {
        assertEquals(AdaptiveRecoveryEngine.Action.COOLDOWN,
            AdaptiveRecoveryEngine.assess(input(lastAttempt = 110_000L, now = 100_000L)).action)
    }

    @Test fun noPreviousAttemptHasNoCooldown() {
        assertEquals(0L, AdaptiveRecoveryEngine.assess(input()).cooldownRemainingMs)
    }

    @Test fun healthyStateOverridesCooldown() {
        assertEquals(AdaptiveRecoveryEngine.Action.OBSERVE,
            AdaptiveRecoveryEngine.assess(input(SmartConnectivityPolicy.WifiState.INTERNET_OK,
                lastAttempt = 99_000L)).action)
    }

    @Test fun portalStateUsesWarningSeverity() {
        assertEquals(AdaptiveRecoveryEngine.Severity.WARNING,
            AdaptiveRecoveryEngine.assess(input(SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL)).severity)
    }

    @Test fun disconnectedStateUsesWarningSeverity() {
        assertEquals(AdaptiveRecoveryEngine.Severity.WARNING,
            AdaptiveRecoveryEngine.assess(input(SmartConnectivityPolicy.WifiState.DISCONNECTED)).severity)
    }

    @Test fun noInternetWithGoodSignalUsesNoticeSeverity() {
        assertEquals(AdaptiveRecoveryEngine.Severity.NOTICE,
            AdaptiveRecoveryEngine.assess(input(rssi = -55)).severity)
    }

    @Test fun repeatedFailureThresholdIsInclusive() {
        assertEquals(AdaptiveRecoveryEngine.Action.REVIEW_REPEATED_FAILURE,
            AdaptiveRecoveryEngine.assess(input(streak = AdaptiveRecoveryEngine.REPEATED_FAILURE_THRESHOLD)).action)
    }

    @Test fun criticalThresholdIsInclusive() {
        assertEquals(AdaptiveRecoveryEngine.Severity.CRITICAL,
            AdaptiveRecoveryEngine.assess(input(streak = AdaptiveRecoveryEngine.CRITICAL_FAILURE_THRESHOLD)).severity)
    }

    @Test fun recoveryCooldownConstantIsOneMinute() {
        assertEquals(60_000L, AdaptiveRecoveryEngine.RECOVERY_COOLDOWN_MS)
    }

    @Test fun assessmentAlwaysProvidesNonBlankReason() {
        SmartConnectivityPolicy.WifiState.values().forEach { state ->
            assertTrue(AdaptiveRecoveryEngine.assess(input(state)).reason.isNotBlank())
        }
    }

    @Test fun plannerIsDeterministicForSameInput() {
        val value = input(streak = 3, lastAttempt = 10_000L)
        assertEquals(AdaptiveRecoveryEngine.assess(value), AdaptiveRecoveryEngine.assess(value))
    }

    @Test fun dhcpFaultGetsDhcpSpecificAdviceEvenAfterRepeatedFailures() {
        val result = AdaptiveRecoveryEngine.assess(input(streak = 8).copy(
            linkFault = WifiLinkFaultClassifier.Fault.DHCP_NO_USABLE_ADDRESS))
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_DHCP_CONFIGURATION, result.action)
        assertTrue(result.reason.contains("DHCP"))
    }

    @Test fun missingDnsGetsDnsSpecificAdvice() {
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_DNS_CONFIGURATION,
            AdaptiveRecoveryEngine.assess(input().copy(
                linkFault = WifiLinkFaultClassifier.Fault.DNS_SERVERS_MISSING)).action)
    }

    @Test fun missingDefaultRouteGetsRoutingAdvice() {
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_ROUTER_ROUTING,
            AdaptiveRecoveryEngine.assess(input().copy(
                linkFault = WifiLinkFaultClassifier.Fault.DEFAULT_ROUTE_MISSING)).action)
    }

    @Test fun captivePortalAdviceOverridesGenericRepeatedFailureEscalation() {
        assertEquals(AdaptiveRecoveryEngine.Action.OPEN_CAPTIVE_PORTAL_SIGN_IN,
            AdaptiveRecoveryEngine.assess(input(streak = 9).copy(
                linkFault = WifiLinkFaultClassifier.Fault.CAPTIVE_PORTAL)).action)
    }

    @Test fun upstreamFaultDoesNotRecommendWifiRadioReset() {
        val result = AdaptiveRecoveryEngine.assess(input(streak = 5).copy(
            linkFault = WifiLinkFaultClassifier.Fault.UPSTREAM_OR_DNS_UNREACHABLE))
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_ROUTER_OR_UPSTREAM, result.action)
    }

    @Test fun healthyValidatedStateOverridesStaleFaultEvidence() {
        assertEquals(AdaptiveRecoveryEngine.Action.OBSERVE,
            AdaptiveRecoveryEngine.assess(input(SmartConnectivityPolicy.WifiState.INTERNET_OK).copy(
                linkFault = WifiLinkFaultClassifier.Fault.DHCP_NO_USABLE_ADDRESS)).action)
    }

    @Test fun recentRecoveryCooldownOverridesFaultAdvice() {
        assertEquals(AdaptiveRecoveryEngine.Action.COOLDOWN,
            AdaptiveRecoveryEngine.assess(input(lastAttempt = 99_000L).copy(
                linkFault = WifiLinkFaultClassifier.Fault.DNS_SERVERS_MISSING)).action)
    }
    @Test fun confirmedDnsResolutionFailureGetsSpecificAdvice() {
        assertEquals(AdaptiveRecoveryEngine.Action.CHECK_DNS_RESOLUTION,
            AdaptiveRecoveryEngine.assess(input().copy(
                linkFault = WifiLinkFaultClassifier.Fault.DNS_RESOLUTION_FAILED)).action)
    }
}


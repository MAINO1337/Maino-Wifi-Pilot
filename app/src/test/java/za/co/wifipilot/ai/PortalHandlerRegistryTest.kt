package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalHandlerRegistryTest {
    @Test fun capitalSessionExpiredPageIsClassified() {
        val match = PortalTextDetector.findHandler("Session Ended - Your session has expired. CONTINUE")
        assertNotNull(match)
        assertEquals("capital_guest_flow", match!!.handlerId)
        assertEquals(PortalPageState.SESSION_EXPIRED, match.state)
    }

    @Test fun visitorChoiceIsRecognisedWithApostropheVariants() {
        assertEquals(PortalPageState.VISITOR_SELECTION,
            PortalTextDetector.classify("I'm just visiting"))
        assertEquals(PortalPageState.VISITOR_SELECTION,
            PortalTextDetector.classify("I am just visiting"))
    }

    @Test fun termsPageRequiresAnActionMarker() {
        assertEquals(PortalPageState.TERMS_ACCEPTANCE,
            PortalTextDetector.classify("Terms and Conditions • Privacy Policy • CONTINUE"))
        assertEquals(PortalPageState.NOT_PORTAL,
            PortalTextDetector.classify("Our terms and conditions are available here"))
    }

    @Test fun countdownPageIsRecognised() {
        assertEquals(PortalPageState.COUNTDOWN_OR_CONNECTING,
            PortalTextDetector.classify("Connecting - Redirecting you in 5 seconds. Continue"))
    }

    @Test fun completionPageDoesNotTriggerAnotherReplay() {
        assertEquals(PortalPageState.PORTAL_COMPLETE,
            PortalTextDetector.classify("Connected Successfully - Happy browsing"))
        assertFalse(PortalTextDetector.isLikelyPortal("Connected Successfully - Happy browsing"))
    }

    @Test fun genericAndroidSignInPromptUsesFallbackHandler() {
        val match = PortalTextDetector.findHandler("Sign in to network")
        assertNotNull(match)
        assertEquals("generic_captive_portal", match!!.handlerId)
        assertEquals(PortalPageState.LOGIN_REQUIRED, match.state)
        assertTrue(PortalTextDetector.isLikelyPortal("Sign in to network"))
    }

    @Test fun unrelatedPageAndBareContinueAreNotPortals() {
        assertEquals(PortalPageState.NOT_PORTAL, PortalTextDetector.classify("Continue"))
        assertFalse(PortalTextDetector.isLikelyPortal("Hotel guest information and opening hours"))
    }
}

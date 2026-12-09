package za.co.wifipilot.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalTextDetectorTest {
    @Test fun detectsAndroidSignInPrompt() {
        assertTrue(PortalTextDetector.isLikelyPortal("Sign in to network"))
    }

    @Test fun detectsCaptivePortalPhraseCaseInsensitively() {
        assertTrue(PortalTextDetector.isLikelyPortal("CAPTIVE PORTAL"))
    }

    @Test fun detectsCommonVisitorTermsPage() {
        assertTrue(PortalTextDetector.isLikelyPortal("I accept the Terms and Conditions"))
    }

    @Test fun classifiesCapitalSessionExpiryAndVisitorSelection() {
        assertTrue(PortalTextDetector.isLikelyPortal("Your session has expired. Continue"))
        assertTrue(PortalTextDetector.isLikelyPortal("I'm just visiting"))
    }

    @Test fun completedPortalPageDoesNotTriggerReplay() {
        assertFalse(PortalTextDetector.isLikelyPortal("Connected Successfully"))
    }

    @Test fun detectsWorkGuestPortalVisitorFlow() {
        assertTrue(PortalTextDetector.isLikelyPortal("I'm just visiting  Continue"))
    }

    @Test fun detectsVisitorAccessAndSignInRequiredVariants() {
        assertTrue(PortalTextDetector.isLikelyPortal("Visitor access — sign in required"))
        assertTrue(PortalTextDetector.isLikelyPortal("You must sign in to connect to the internet"))
    }

    @Test fun doesNotTreatContinueAloneAsPortal() {
        assertFalse(PortalTextDetector.isLikelyPortal("Continue"))
    }

    @Test fun ignoresOrdinaryWebPageText() {
        assertFalse(PortalTextDetector.isLikelyPortal("Welcome to the hotel guest information page"))
    }

    @Test fun ignoresEmptyText() {
        assertFalse(PortalTextDetector.isLikelyPortal(""))
    }
}

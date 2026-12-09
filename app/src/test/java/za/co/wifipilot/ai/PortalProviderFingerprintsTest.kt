package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalProviderFingerprintsTest {
    @Test fun identifiesUnifiGuestSessionFromUrl() {
        val match = PortalTextDetector.identifyProvider(
            "https://guest.example.net/guest/s/abc123/"
        )
        assertEquals("unifi", match?.providerId)
        assertTrue(match!!.confidence >= 45)
    }

    @Test fun identifiesArubaCloudGuestFromProviderHostAndLoginPath() {
        val match = PortalTextDetector.identifyProvider(
            "https://example.cloudguest.central.arubanetworks.com/portal/example/login?capture=abc"
        )
        assertEquals("aruba", match?.providerId)
    }

    @Test fun identifiesArubaFromHtmlFingerprint() {
        val match = PortalTextDetector.identifyProvider(
            "https://guest.example.net/login",
            "<html><script>var portal_login_page_config = {};</script></html>"
        )
        assertEquals("aruba", match?.providerId)
    }

    @Test fun identifiesCiscoWebAuthenticationPath() {
        val match = PortalTextDetector.identifyProvider(
            "https://wifi.example.net/webauth/login"
        )
        assertEquals("cisco", match?.providerId)
    }

    @Test fun identifiesFortinetAuthenticationPath() {
        val match = PortalTextDetector.identifyProvider(
            "https://wifi.example.net/fgtauth"
        )
        assertEquals("fortinet", match?.providerId)
    }

    @Test fun identifiesWifiDogPageMarker() {
        val match = PortalTextDetector.identifyProvider(
            "https://wifi.example.net/login",
            "<html><body>WiFiDog captive portal</body></html>"
        )
        assertEquals("wifidog_or_chilli", match?.providerId)
    }

    @Test fun ignoresOrdinaryWebsiteAndMalformedUrls() {
        assertNull(PortalTextDetector.identifyProvider("https://example.com/news"))
        assertNull(PortalTextDetector.identifyProvider("not a url"))
    }

    @Test fun providerFingerprintClassifiesPortalButDoesNotClaimSuccess() {
        assertEquals(
            PortalPageState.LOGIN_REQUIRED,
            PortalTextDetector.classifyHtml(
                "<html><body>Continue</body></html>",
                "https://guest.example.net/guest/s/session/"
            )
        )
    }
}

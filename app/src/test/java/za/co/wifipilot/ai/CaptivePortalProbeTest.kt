package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptivePortalProbeTest {
    @Test fun clean204IsNotPortal() {
        assertEquals(CaptivePortalProbe.Result.INTERNET_PROBE_OK,
            CaptivePortalProbe.classifyResponse(204, null))
    }

    @Test fun redirectIsPortal() {
        assertEquals(CaptivePortalProbe.Result.CAPTIVE_PORTAL,
            CaptivePortalProbe.classifyResponse(302, "http://guest.example/login"))
    }

    @Test fun intercepted200IsPortal() {
        assertEquals(CaptivePortalProbe.Result.CAPTIVE_PORTAL,
            CaptivePortalProbe.classifyResponse(200, null))
    }

    @Test fun transportFailureStatusIsInconclusive() {
        assertEquals(CaptivePortalProbe.Result.INDETERMINATE,
            CaptivePortalProbe.classifyResponse(503, null))
    }
}

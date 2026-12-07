package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class WifiSignalPolicyTest {
    @Test fun classifiesWeakSignal() {
        assertEquals("WEAK", WifiSignalPolicy.classify(-85))
        assertEquals("WEAK", WifiSignalPolicy.classify(-80))
    }

    @Test fun classifiesFairSignal() {
        assertEquals("FAIR", WifiSignalPolicy.classify(-79))
        assertEquals("FAIR", WifiSignalPolicy.classify(-70))
    }

    @Test fun classifiesGoodSignal() {
        assertEquals("GOOD", WifiSignalPolicy.classify(-69))
        assertEquals("GOOD", WifiSignalPolicy.classify(-60))
    }

    @Test fun classifiesExcellentSignal() {
        assertEquals("EXCELLENT", WifiSignalPolicy.classify(-59))
        assertEquals("EXCELLENT", WifiSignalPolicy.classify(-35))
    }

    @Test fun rejectsUnknownRssi() {
        assertEquals("UNKNOWN", WifiSignalPolicy.classify(-127))
        assertEquals("UNKNOWN", WifiSignalPolicy.classify(0))
    }
}

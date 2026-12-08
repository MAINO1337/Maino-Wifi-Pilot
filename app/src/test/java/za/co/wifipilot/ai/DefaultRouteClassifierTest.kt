package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class DefaultRouteClassifierTest {
    @Test fun wifiDefaultRouteIsIdentified() {
        assertEquals(DefaultRouteClassifier.Route.WIFI, DefaultRouteClassifier.classify(true, false))
    }

    @Test fun cellularDefaultRouteIsIdentified() {
        assertEquals(DefaultRouteClassifier.Route.CELLULAR, DefaultRouteClassifier.classify(false, true))
    }

    @Test fun multiTransportDefaultRouteIsNotMislabelledAsWifiOnly() {
        assertEquals(DefaultRouteClassifier.Route.MULTI_TRANSPORT, DefaultRouteClassifier.classify(true, true))
    }

    @Test fun nonWifiNonCellularDefaultRouteIsOther() {
        assertEquals(DefaultRouteClassifier.Route.OTHER, DefaultRouteClassifier.classify(false, false))
    }

    @Test fun unavailableCapabilitiesAreUnknown() {
        assertEquals(DefaultRouteClassifier.Route.UNKNOWN, DefaultRouteClassifier.classify(null, null))
    }
}

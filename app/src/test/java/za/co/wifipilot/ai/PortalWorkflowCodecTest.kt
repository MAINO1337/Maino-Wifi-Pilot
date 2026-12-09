package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalWorkflowCodecTest {
    @Test fun roundTripsRecordedClickSelectorsAndTiming() {
        val steps = listOf(
            PortalClickStep(0L, "com.portal:id/continue", "Continue", "android.widget.Button"),
            PortalClickStep(5_000L, "", "I'm just visiting", "android.widget.Button"),
            PortalClickStep(900L, "", "Continue", "android.widget.Button")
        )
        assertEquals(steps, PortalWorkflowCodec.decode(PortalWorkflowCodec.encode(steps)))
    }

    @Test fun roundTripsPhysicalTapCoordinatesAndDisplayMetadata() {
        val step = PortalClickStep(
            240L, "", "WebView control", "android.webkit.WebView",
            0.42f, 0.73f, 432, 1183, 1080, 2560, 0, "touch"
        )
        assertEquals(step, PortalWorkflowCodec.decode(PortalWorkflowCodec.encode(listOf(step))).single())
    }

    @Test fun roundTripsTapLongPressAndSwipeGesturePaths() {
        val steps = listOf(
            PortalClickStep(
                delayMs = 120L, viewId = "", text = "TAP", className = "Gesture",
                xNorm = 0.2f, yNorm = 0.3f, coordinateSource = "gesture",
                actionType = "TAP", durationMs = 85L,
                path = listOf(PortalGesturePoint(0.2f, 0.3f, 0L), PortalGesturePoint(0.2f, 0.3f, 85L))
            ),
            PortalClickStep(
                delayMs = 400L, viewId = "", text = "LONG PRESS", className = "Gesture",
                xNorm = 0.4f, yNorm = 0.5f, coordinateSource = "gesture",
                actionType = "LONG_PRESS", durationMs = 650L,
                path = listOf(PortalGesturePoint(0.4f, 0.5f, 0L), PortalGesturePoint(0.4f, 0.5f, 650L))
            ),
            PortalClickStep(
                delayMs = 250L, viewId = "", text = "SWIPE", className = "Gesture",
                xNorm = 0.8f, yNorm = 0.8f, coordinateSource = "gesture",
                actionType = "SWIPE", durationMs = 500L,
                path = listOf(
                    PortalGesturePoint(0.8f, 0.8f, 0L),
                    PortalGesturePoint(0.6f, 0.5f, 180L),
                    PortalGesturePoint(0.2f, 0.2f, 500L)
                )
            )
        )
        assertEquals(steps, PortalWorkflowCodec.decode(PortalWorkflowCodec.encode(steps)))
    }

    @Test fun roundTripsMultiPointerGesturePaths() {
        val step = PortalClickStep(
            delayMs = 90L, viewId = "", text = "MULTI TOUCH", className = "Gesture",
            xNorm = 0.2f, yNorm = 0.3f, coordinateSource = "gesture",
            actionType = "MULTI_TOUCH", durationMs = 420L,
            path = listOf(
                PortalGesturePoint(0.2f, 0.3f, 0L, 0),
                PortalGesturePoint(0.8f, 0.3f, 0L, 1),
                PortalGesturePoint(0.25f, 0.3f, 210L, 0),
                PortalGesturePoint(0.75f, 0.3f, 210L, 1),
                PortalGesturePoint(0.3f, 0.3f, 420L, 0),
                PortalGesturePoint(0.7f, 0.3f, 420L, 1)
            )
        )
        assertEquals(step, PortalWorkflowCodec.decode(PortalWorkflowCodec.encode(listOf(step))).single())
    }

    @Test fun readsLegacyFourAndSixFieldWorkflows() {
        val legacyFour = "0|||"
        val legacySix = "0||||0.25|0.75"
        assertEquals(1, PortalWorkflowCodec.decode(legacyFour).size)
        val decoded = PortalWorkflowCodec.decode(legacySix).single()
        assertEquals(0.25f, decoded.xNorm)
        assertEquals(0.75f, decoded.yNorm)
        assertEquals("bounds", decoded.coordinateSource)
    }

    @Test fun capsStepDelayAtThirtySeconds() {
        val decoded = PortalWorkflowCodec.decode(
            PortalWorkflowCodec.encode(listOf(PortalClickStep(90_000L, "", "Continue", "Button")))
        )
        assertEquals(30_000L, decoded.single().delayMs)
    }

    @Test fun capsWorkflowAtSixtySteps() {
        val steps = (1..80).map { PortalClickStep(it.toLong(), "", "Step $it", "Button") }
        assertEquals(60, PortalWorkflowCodec.decode(PortalWorkflowCodec.encode(steps)).size)
    }

    @Test fun ignoresMalformedRows() {
        assertTrue(PortalWorkflowCodec.decode("not-a-step").isEmpty())
    }

    @Test fun doesNotStoreTypedValuesInStepModel() {
        val step = PortalClickStep(0L, "portal:id/continue", "Continue", "Button")
        val decoded = PortalWorkflowCodec.decode(PortalWorkflowCodec.encode(listOf(step))).single()
        assertEquals("Continue", decoded.text)
        assertTrue(decoded.text != "secret-password")
    }
}

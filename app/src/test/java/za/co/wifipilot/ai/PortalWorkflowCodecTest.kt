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

    @Test fun capsStepDelayAtThirtySeconds() {
        val decoded = PortalWorkflowCodec.decode(
            PortalWorkflowCodec.encode(listOf(PortalClickStep(90_000L, "", "Continue", "Button")))
        )
        assertEquals(30_000L, decoded.single().delayMs)
    }

    @Test fun capsWorkflowAtTwelveSteps() {
        val steps = (1..20).map { PortalClickStep(it.toLong(), "", "Step $it", "Button") }
        assertEquals(12, PortalWorkflowCodec.decode(PortalWorkflowCodec.encode(steps)).size)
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

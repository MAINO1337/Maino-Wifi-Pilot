package za.co.wifipilot.ai

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse

@RunWith(AndroidJUnit4::class)
class MainActivitySmokeTest {
    @Test fun mainActivityLaunchesOnAndroid() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertNotNull(activity.findViewById(android.R.id.content))
                assertNotNull(activity.title)
            }
        }
    }

    @Test fun mainSettingsAreOrderedAndDeadShortcutsAreAbsent() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val labels = mutableListOf<String>()
                fun collect(view: View) {
                    if (view is TextView) {
                        val value = view.text?.toString()?.trim().orEmpty()
                        if (value.isNotBlank()) labels.add(value)
                    }
                    if (view is ViewGroup) {
                        for (index in 0 until view.childCount) collect(view.getChildAt(index))
                    }
                }
                collect(activity.findViewById(android.R.id.content))
                val ordered = listOf(
                    "LIVE NETWORK CONTROL",
                    "WI-FI LINK GUARD",
                    "ENABLE WI-FI STABILISER",
                    "SYSTEM TELEMETRY",
                    "PORTAL WORKSPACE",
                    "OPEN PORTAL WORKSPACE",
                    "ENABLE AUTOMATIC REPLAY",
                    "AUTOMATIC PORTAL INTERVENTION",
                    "SYSTEM AUTHORISATION",
                    "SHIZUKU COMMAND CENTRE",
                    "PRIVILEGED TERMINAL",
                    "INJECT ALL WI-FI WORKAROUNDS",
                    "SMART MOBILE DATA"
                )
                val positions = ordered.map { labels.indexOf(it) }
                assertTrue("Every primary control must be present: $positions", positions.all { it >= 0 })
                assertTrue("Controls must follow execution order: $positions", positions.zipWithNext().all { it.first < it.second })
                assertFalse("Home page must not expose the portal simulator shortcut; it belongs inside the portal workspace menu", labels.any { it.contains("RUN PORTAL SIMULATOR", ignoreCase = true) })
                assertFalse("Home page must not expose Stop Recording / Save", labels.any { it.contains("STOP RECORDING", ignoreCase = true) })
                assertFalse(labels.any { it.contains("HONOR / Android background settings") })
                assertFalse(labels.any { it.contains("Open Android Internet controls") })
                assertFalse(labels.any { it.contains("Turn mobile data ON now") || it.contains("Turn mobile data OFF now") })
                assertTrue("Automatic portal intervention control must be visible",
                    labels.any { it == "ENABLE AUTOMATIC PORTAL INTERVENTION" ||
                        it == "DISABLE AUTOMATIC PORTAL INTERVENTION" || it == "AUTHORISE PORTAL ALERTS" })
                assertTrue("Wi-Fi stabiliser must be the primary control",
                    labels.any { it == "ENABLE WI-FI STABILISER" || it == "DISABLE WI-FI STABILISER" })
                assertTrue("Mobile-data fallback must remain optional",
                    labels.any { it == "SMART MOBILE DATA" })
                assertFalse(labels.any { it.equals("Emergency stop", ignoreCase = true) })
            }
        }
    }

    @Test fun linkIntelligenceStatusUsesReadableLineBreaks() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val labels = mutableListOf<String>()
                fun collect(view: View) {
                    if (view is TextView) labels.add(view.text?.toString().orEmpty())
                    if (view is ViewGroup) {
                        for (index in 0 until view.childCount) collect(view.getChildAt(index))
                    }
                }
                collect(activity.findViewById(android.R.id.content))
                val status = labels.firstOrNull { it.startsWith("LIVE LINK INTELLIGENCE") }
                    ?: throw AssertionError("Link intelligence status is missing")
                assertTrue("Status must use actual line breaks", status.contains("\n"))
                assertFalse("Status must not show escaped newline characters", status.contains("\\n"))
                assertTrue("Adaptive recovery guidance must be visible", status.contains("ADAPTIVE RECOVERY"))
                assertTrue("Recovery next-step guidance must be visible", status.contains("Next step:"))
            }
        }
    }
}

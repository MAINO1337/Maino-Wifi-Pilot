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

    @Test fun terminalControlsAreOrderedAndPortalToolsRemainAccessible() {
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
                    "WIFI TERMINAL  [MAINFRAME CONSOLE]",
                    "01  // NETWORK OPERATIONS",
                    "START / STOP NETWORK MONITOR",
                    "ENABLE / DISABLE WI-FI STABILISER",
                    "02  // CAPTIVE PORTAL SYSTEM",
                    "OPEN PORTAL RECORDER / WORKSPACE",
                    "ENABLE AUTOMATIC REPLAY",
                    "DISABLE AUTOMATIC PORTAL OPEN",
                    "03  // PRIVILEGED SYSTEM BRIDGE",
                    "AUTHORISE / CONNECT SHIZUKU",
                    "04  // COMMAND CONSOLE",
                    "EXECUTE APPROVED COMMAND",
                    "INJECT ALL WI-FI WORKAROUNDS",
                    "05  // CONNECTIVITY FALLBACK",
                    "ENABLE / DISABLE SMART MOBILE DATA",
                    "06  // DEVICE ACCESS & TESTING",
                    "OPTIMISE BACKGROUND EXECUTION",
                    "RUN CAPTIVE PORTAL SIMULATOR"
                )
                val positions = ordered.map { labels.indexOf(it) }
                assertTrue("Every terminal control must be present: $positions", positions.all { it >= 0 })
                assertTrue("Terminal controls must follow execution order: $positions",
                    positions.zipWithNext().all { it.first < it.second })
                assertFalse("The home page must not expose a duplicate Stop Recording / Save control",
                    labels.any { it.contains("STOP RECORDING", ignoreCase = true) })
                assertFalse(labels.any { it.contains("HONOR / Android background settings") })
                assertFalse(labels.any { it.contains("Open Android Internet controls") })
                assertFalse(labels.any { it.contains("Turn mobile data ON now") || it.contains("Turn mobile data OFF now") })
                assertTrue("Portal intervention control must be visible",
                    labels.any { it == "ENABLE AUTOMATIC PORTAL OPEN" || it == "DISABLE AUTOMATIC PORTAL OPEN" })
                assertTrue("Wi-Fi stabiliser must remain directly accessible",
                    labels.any { it == "ENABLE / DISABLE WI-FI STABILISER" })
                assertTrue("Mobile-data fallback must remain optional",
                    labels.any { it == "ENABLE / DISABLE SMART MOBILE DATA" })
            }
        }
    }

    @Test fun liveTerminalShowsReadableDeviceState() {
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
                val terminal = labels.firstOrNull { it.startsWith("MAINO // NETWORK CONTROL KERNEL") }
                    ?: throw AssertionError("Live terminal output is missing")
                assertTrue("Terminal output must use actual line breaks", terminal.contains("\n"))
                assertFalse("Terminal output must not show escaped newline characters", terminal.contains("\\n"))
                assertTrue("Wi-Fi link state must be visible", terminal.contains("WIFI.LINK"))
                assertTrue("Portal state must be visible", terminal.contains("PORTAL.AUTO-OPEN"))
                assertTrue("Recovery policy must be visible", terminal.contains("RECOVERY.POLICY"))
                assertTrue("Mobile-data state must be visible", terminal.contains("MOBILE.DATA"))
            }
        }
    }
}

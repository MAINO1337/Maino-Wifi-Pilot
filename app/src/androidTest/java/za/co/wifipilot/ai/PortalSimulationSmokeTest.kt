package za.co.wifipilot.ai

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.os.SystemClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PortalSimulationSmokeTest {
    private fun findButton(root: View, label: String): Button? {
        if (root is Button && root.text?.toString() == label) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) findButton(root.getChildAt(i), label)?.let { return it }
        }
        return null
    }

    private fun click(activity: PortalSimulationActivity, label: String) {
        val button = findButton(activity.window.decorView, label)
            ?: throw AssertionError("Expected accessible button: $label")
        assertTrue("Button must be enabled: $label", button.isEnabled)
        button.performClick()
    }

    @Test fun actualFiveStagePortalSequenceCanBeCompleted() {
        ActivityScenario.launch(PortalSimulationActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val labels = mutableListOf<String>()
                fun collect(view: View) {
                    if (view is TextView) labels.add(view.text?.toString().orEmpty())
                    if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
                }
                collect(activity.window.decorView)
                assertTrue(labels.any { it.contains("MAINOWIFI PORTAL SIMULATOR") })
                assertTrue(labels.any { it == "Session Ended" })
                click(activity, "CONTINUE")
                click(activity, "I'm just visiting")
                assertTrue(findButton(activity.window.decorView, "CONTINUE") != null)
                click(activity, "CONTINUE")
            }
            SystemClock.sleep(5_500L)
            scenario.onActivity { activity ->
                assertTrue(findButton(activity.window.decorView, "CONTINUE") != null)
                click(activity, "CONTINUE")
                val labels = mutableListOf<String>()
                fun collect(view: View) {
                    if (view is TextView) labels.add(view.text?.toString().orEmpty())
                    if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i))
                }
                collect(activity.window.decorView)
                assertTrue(labels.any { it == "Simulation Complete" })
                assertTrue(labels.any { it.startsWith("Steps advanced:") })
            }
        }
    }
}
package za.co.wifipilot.ai

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertNotNull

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
}

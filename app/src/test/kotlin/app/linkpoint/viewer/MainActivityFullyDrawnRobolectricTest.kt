package app.linkpoint.viewer

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MainActivityFullyDrawnRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun reportFullyDrawnOnceIsIdempotentAndSafeAfterLaunch() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            scenario.onActivity { activity ->
                activity.reportFullyDrawnOnce()
                activity.reportFullyDrawnOnce()
            }
        }
    }
}

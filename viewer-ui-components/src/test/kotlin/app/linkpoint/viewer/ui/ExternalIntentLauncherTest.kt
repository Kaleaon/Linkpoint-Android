package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExternalIntentLauncherTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class InterceptingContext(
        base: Context,
        private val onStartActivity: (Intent?) -> Unit,
    ) : ContextWrapper(base) {
        override fun startActivity(intent: Intent?) {
            onStartActivity(intent)
        }

        override fun startActivity(intent: Intent?, options: Bundle?) {
            onStartActivity(intent)
        }
    }

    private class FakeActivityResultLauncher(
        private val onLaunch: (Intent) -> Unit,
    ) : ActivityResultLauncher<Intent>() {
        override fun launch(input: Intent, options: ActivityOptionsCompat?) {
            onLaunch(input)
        }

        override fun unregister() = Unit

        override val contract: ActivityResultContract<Intent, *> = ActivityResultContracts.StartActivityForResult()
    }

    @Test
    fun launchExternalIntentSafelyHandlesSuccessFailureAndCancellation() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(Intent.ACTION_VIEW)

        var started = false
        val okContext = InterceptingContext(app) { started = true }
        assertTrue(okContext.launchExternalIntentSafely(intent).isSuccess)
        assertTrue(started)

        val failingContext = InterceptingContext(app) {
            throw ActivityNotFoundException("No handler")
        }
        val failure = failingContext.launchExternalIntentSafely(intent)
        assertTrue(failure.isFailure)
        assertTrue(failure.exceptionOrNull() is ActivityNotFoundException)

        val cancellingContext = InterceptingContext(app) {
            throw CancellationException("cancelled")
        }
        try {
            val _ = cancellingContext.launchExternalIntentSafely(intent)
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected
        }
    }

    @Test
    fun launchSafelyHandlesSuccessFailureAndCancellation() {
        val intent = Intent(Intent.ACTION_VIEW)

        var launched = false
        val okLauncher = FakeActivityResultLauncher { launched = true }
        assertTrue(okLauncher.launchSafely(intent).isSuccess)
        assertTrue(launched)

        val failingLauncher = FakeActivityResultLauncher {
            throw ActivityNotFoundException("No ringtone picker")
        }
        val failure = failingLauncher.launchSafely(intent)
        assertTrue(failure.isFailure)
        assertTrue(failure.exceptionOrNull() is ActivityNotFoundException)

        val cancellingLauncher = FakeActivityResultLauncher {
            throw CancellationException("cancelled")
        }
        try {
            val _ = cancellingLauncher.launchSafely(intent)
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            // Expected
        }
    }
}

package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Integration and lifecycle contract tests verifying that foreground transitions propagate
 * through [ViewerHost] / [ViewerHostRuntime.onAppForegroundChanged] to [ViewerSession], and
 * that [ViewerHost] injects [SystemClock.elapsedRealtime] as [ViewerSession]'s monotonic clock.
 */
class ForegroundLifecycleWiringTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0))
    }

    @Test
    fun bindForegroundLifecyclePropagatesAppInForegroundToViewerSession() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val appInForeground = MutableStateFlow(true)
        val session = ViewerSession(stubHttp, scope)
        val binding = bindForegroundLifecycle(scope, appInForeground, session)
        try {
            assertTrue(session.inForeground.value)

            appInForeground.value = false
            assertFalse(session.inForeground.value)

            appInForeground.value = true
            assertTrue(session.inForeground.value)
        } finally {
            binding.cancel()
            scope.cancel()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class ViewerHostForegroundLifecycleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Suppress("UNCHECKED_CAST")
    private fun readSessionMonotonicClock(session: ViewerSession): () -> Long {
        val field = session.javaClass.getDeclaredField("monotonicClock").apply { isAccessible = true }
        return checkNotNull(field.get(session)) as () -> Long
    }

    @Test
    fun viewerHostForegroundTransitionsPropagateToSessionAndInjectElapsedRealtimeClock() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("foreground_lifecycle_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD))
        try {
            // Activity start/stop drive appInForeground and ViewerHostRuntime.onAppForegroundChanged.
            host.onActivityStarted()
            assertTrue("onActivityStarted must mark appInForeground true", host.appInForeground.value)
            assertTrue("onActivityStarted must propagate foreground true to session", host.session.inForeground.value)

            host.onActivityStopped()
            assertFalse("onActivityStopped must mark appInForeground false", host.appInForeground.value)
            assertFalse("onActivityStopped must propagate foreground false to session", host.session.inForeground.value)

            // Re-entering foreground propagates back to ViewerSession.
            host.onActivityStarted()
            assertTrue("second onActivityStarted must forward foreground true to session", host.session.inForeground.value)
            host.onActivityStopped()
            assertFalse("second onActivityStopped must forward foreground false to session", host.session.inForeground.value)

            // ViewerHost injects SystemClock::elapsedRealtime as ViewerSession's monotonic clock.
            val clock = readSessionMonotonicClock(host.session)
            val before = SystemClock.elapsedRealtime()
            val sample = clock()
            val after = SystemClock.elapsedRealtime()
            assertTrue(
                "ViewerSession monotonicClock ($sample) must track SystemClock.elapsedRealtime() [$before..$after]",
                sample in before..after,
            )
        } finally {
            host.close()
        }
    }
}

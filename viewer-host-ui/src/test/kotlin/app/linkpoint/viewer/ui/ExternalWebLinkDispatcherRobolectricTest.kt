package app.linkpoint.viewer.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.PreferredBrowserBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExternalWebLinkDispatcherRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun inAppAllLaunchesCustomTabIntentWithSessionExtra() {
        val launched = mutableListOf<Intent>()
        val result = ExternalWebLinkDispatcher.openUri(
            context = context,
            uri = "https://example.com/page".toUri(),
            behavior = PreferredBrowserBehavior.IN_APP_ALL,
            startActivity = { launched.add(it) },
        )

        assertTrue(result.isSuccess)
        assertEquals(1, launched.size)
        val intent = launched.single()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("https://example.com/page", intent.dataString)
        assertTrue(intent.hasExtra(ExternalWebLinkDispatcher.CUSTOM_TABS_EXTRA_SESSION))
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun systemBrowserLaunchesPlainActionViewIntentWithoutCustomTabsExtra() {
        val launched = mutableListOf<Intent>()
        val result = ExternalWebLinkDispatcher.openUri(
            context = context,
            uri = "https://maps.secondlife.com/secondlife/Ahern/128/128/24".toUri(),
            behavior = PreferredBrowserBehavior.SYSTEM_BROWSER,
            startActivity = { launched.add(it) },
        )

        assertTrue(result.isSuccess)
        assertEquals(1, launched.size)
        val intent = launched.single()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertFalse(intent.hasExtra(ExternalWebLinkDispatcher.CUSTOM_TABS_EXTRA_SESSION))
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun inAppSecondLifeOnlyRoutesSlLinksToCustomTabAndExternalLinksToSystemBrowser() {
        val launched = mutableListOf<Intent>()
        val slResult = ExternalWebLinkDispatcher.openUri(
            context = context,
            uri = "https://my.secondlife.com/resident".toUri(),
            behavior = PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY,
            startActivity = { launched.add(it) },
        )
        val externalResult = ExternalWebLinkDispatcher.openUri(
            context = context,
            uri = "https://example.org/blog".toUri(),
            behavior = PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY,
            startActivity = { launched.add(it) },
        )

        assertTrue(slResult.isSuccess)
        assertTrue(externalResult.isSuccess)
        assertEquals(2, launched.size)
        assertTrue(launched[0].hasExtra(ExternalWebLinkDispatcher.CUSTOM_TABS_EXTRA_SESSION))
        assertFalse(launched[1].hasExtra(ExternalWebLinkDispatcher.CUSTOM_TABS_EXTRA_SESSION))
    }

    @Test
    fun customTabFailureFallsBackToStandardActionViewIntent() {
        val launched = mutableListOf<Intent>()
        val result = ExternalWebLinkDispatcher.openUri(
            context = context,
            uri = "https://example.com/fallback".toUri(),
            behavior = PreferredBrowserBehavior.IN_APP_ALL,
            startActivity = { intent ->
                launched.add(intent)
                if (intent.hasExtra(ExternalWebLinkDispatcher.CUSTOM_TABS_EXTRA_SESSION)) {
                    throw ActivityNotFoundException("No Custom Tabs provider")
                }
            },
        )

        assertTrue(result.isSuccess)
        assertEquals(2, launched.size)
        assertTrue(launched[0].hasExtra(ExternalWebLinkDispatcher.CUSTOM_TABS_EXTRA_SESSION))
        assertFalse(launched[1].hasExtra(ExternalWebLinkDispatcher.CUSTOM_TABS_EXTRA_SESSION))
    }

    @Test
    fun returnsFailureWhenNoBrowserCanHandleIntent() {
        val result = ExternalWebLinkDispatcher.openUri(
            context = context,
            uri = "https://example.com/no-browser".toUri(),
            behavior = PreferredBrowserBehavior.IN_APP_ALL,
            startActivity = { throw ActivityNotFoundException("No browser installed") },
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is ActivityNotFoundException)

        val secResult = ExternalWebLinkDispatcher.openUri(
            context = context,
            uri = "https://example.com/sec".toUri(),
            behavior = PreferredBrowserBehavior.SYSTEM_BROWSER,
            startActivity = { throw SecurityException("Blocked") },
        )
        assertTrue(secResult.isFailure)
        assertTrue(secResult.exceptionOrNull() is SecurityException)
    }

    @Test
    fun rejectsNonHttpSchemesBeforeLaunching() {
        val launched = mutableListOf<Intent>()
        for (raw in listOf("javascript:alert(1)", "file:///etc/passwd", "secondlife://Ahern/128/128/24")) {
            val result = ExternalWebLinkDispatcher.openUri(
                context = context,
                uri = raw.toUri(),
                behavior = PreferredBrowserBehavior.IN_APP_ALL,
                startActivity = { launched.add(it) },
            )
            assertTrue("Expected failure for $raw", result.isFailure)
        }
        assertTrue(launched.isEmpty())
    }
}

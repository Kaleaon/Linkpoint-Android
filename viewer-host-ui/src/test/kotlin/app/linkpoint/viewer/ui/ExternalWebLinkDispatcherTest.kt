package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.data.PreferredBrowserBehavior
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ExternalWebLinkDispatcherTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun matchesOfficialSecondLifeAndLindenLabDomainsAndSubdomains() {
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("secondlife.com"))
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("maps.secondlife.com"))
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("MY.SECONDLIFE.COM."))
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("lindenlab.com"))
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("login.agni.lindenlab.com"))
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("secondlifegrid.net"))
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("slurl.com"))
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("www.slurl.com"))
    }

    @Test
    fun rejectsLookalikeAndUnrelatedDomains() {
        assertFalse(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("evilsecondlife.com"))
        assertFalse(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("secondlife.com.evil.org"))
        assertFalse(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("example.com"))
        assertFalse(ExternalWebLinkDispatcher.isSecondLifeOrGridHost(""))
        assertFalse(ExternalWebLinkDispatcher.isSecondLifeOrGridHost(null))
    }

    @Test
    fun matchesActiveOpenSimGridHostAndBaseDomain() {
        val activeGridHost = "login.osgrid.org"
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("login.osgrid.org", activeGridHost))
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("osgrid.org", activeGridHost))
        assertTrue(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("www.osgrid.org", activeGridHost))
        assertFalse(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("notosgrid.org", activeGridHost))
        assertFalse(ExternalWebLinkDispatcher.isSecondLifeOrGridHost("example.com", activeGridHost))
    }

    @Test
    fun resolvesLaunchModeForAllPreferredBrowserBehaviors() {
        assertEquals(
            WebLinkLaunchMode.IN_APP_CUSTOM_TAB,
            ExternalWebLinkDispatcher.resolveLaunchMode(
                behavior = PreferredBrowserBehavior.IN_APP_ALL,
                uriHost = "example.com",
            ),
        )
        assertEquals(
            WebLinkLaunchMode.IN_APP_CUSTOM_TAB,
            ExternalWebLinkDispatcher.resolveLaunchMode(
                behavior = PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY,
                uriHost = "maps.secondlife.com",
            ),
        )
        assertEquals(
            WebLinkLaunchMode.IN_APP_CUSTOM_TAB,
            ExternalWebLinkDispatcher.resolveLaunchMode(
                behavior = PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY,
                uriHost = "www.osgrid.org",
                activeGridHost = "login.osgrid.org",
            ),
        )
        assertEquals(
            WebLinkLaunchMode.EXTERNAL_BROWSER,
            ExternalWebLinkDispatcher.resolveLaunchMode(
                behavior = PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY,
                uriHost = "example.com",
                activeGridHost = "login.osgrid.org",
            ),
        )
        assertEquals(
            WebLinkLaunchMode.EXTERNAL_BROWSER,
            ExternalWebLinkDispatcher.resolveLaunchMode(
                behavior = PreferredBrowserBehavior.SYSTEM_BROWSER,
                uriHost = "secondlife.com",
            ),
        )
    }

    @Test
    fun extractsHostFromGridLoginOrSplashUrl() {
        val gridWithLogin = Grid(
            key = "osgrid",
            label = "OSGrid",
            loginUrl = "http://login.osgrid.org:8002/",
            splashUrl = "https://www.osgrid.org/splash",
        )
        assertEquals("login.osgrid.org", ExternalWebLinkDispatcher.extractGridHost(gridWithLogin))

        val gridSplashOnly = Grid(
            key = "custom",
            label = "Custom",
            loginUrl = "",
            splashUrl = "https://grid.example.org/welcome",
        )
        assertEquals("grid.example.org", ExternalWebLinkDispatcher.extractGridHost(gridSplashOnly))
        assertNull(ExternalWebLinkDispatcher.extractGridHost(null))
        assertNull(ExternalWebLinkDispatcher.extractHost("   "))
    }
}

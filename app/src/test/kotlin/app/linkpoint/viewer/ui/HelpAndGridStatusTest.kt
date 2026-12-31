package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridLiveInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [SystemInfoFormatter], [resolveGridStatusPageUrl], and UI/navigation contracts
 * for [HelpAndGridStatusScreen] and the Diagnostics Copy System Info button.
 */
class HelpAndGridStatusTest {

    private fun loadPackage(moduleDir: String, packageName: String, symbolName: String? = null): String = try {
        KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName, symbolName = symbolName)
    } catch (e: IllegalStateException) {
        // Symbol may have moved to a sibling module in the modularity extraction.
        if (symbolName == null) throw e
        KotlinPackageSourceLookup.readSymbolSourceAcrossModules(packageName, symbolName)
    }

    @Test
    fun systemInfoFormatterFormatsConnectedSessionWithoutPii() {
        val snapshot = SystemInfoSnapshot(
            viewerChannel = "Linkpoint",
            versionName = "1.4.0",
            versionCode = 140,
            gridLabel = "Second Life (Main Grid - Agni)",
            connectionState = "CONNECTED",
            regionName = "Ahern",
            regionHandle = 1099511628032L,
            circuitRemote = "216.82.51.14:13001",
            capabilityCount = 42,
            androidRelease = "15",
            androidSdkInt = 35,
        )

        val formatted = SystemInfoFormatter.format(snapshot)
        assertEquals(
            listOf(
                "Viewer: Linkpoint 1.4.0 (140)",
                "Grid: Second Life (Main Grid - Agni)",
                "Connection: CONNECTED",
                "Region: Ahern (1099511628032)",
                "Circuit: 216.82.51.14:13001",
                "Capabilities: 42",
                "Android: 15 (API 35)",
            ).joinToString("\n"),
            formatted,
        )
        assertFalse("System info must not include password fields", formatted.contains("password", ignoreCase = true))
        assertFalse("System info must not include token fields", formatted.contains("token", ignoreCase = true))
        assertFalse("System info must not include session_id fields", formatted.contains("session_id", ignoreCase = true))
        assertFalse("System info must not include android_id/device_id fields", formatted.contains("device_id", ignoreCase = true))
    }

    @Test
    fun systemInfoFormatterUsesEmDashForUnknownDisconnectedFields() {
        val snapshot = SystemInfoSnapshot(
            viewerChannel = "Linkpoint",
            versionName = "1.4.0",
            versionCode = 140,
            gridLabel = "On-device Local Region",
            connectionState = "DISCONNECTED",
            regionName = null,
            regionHandle = null,
            circuitRemote = null,
            capabilityCount = -3,
            androidRelease = "",
            androidSdkInt = 34,
        )

        val formatted = SystemInfoFormatter.format(snapshot)
        assertTrue(formatted.contains("Region: — (—)"))
        assertTrue(formatted.contains("Circuit: —"))
        assertTrue(formatted.contains("Capabilities: 0"))
        assertTrue(formatted.contains("Android: — (API 34)"))
    }

    @Test
    fun resolveGridStatusPageUrlExtractsHttpsOriginAndRejectsUnsafeUrls() {
        assertEquals(
            "https://status.secondlifegrid.net",
            resolveGridStatusPageUrl("https://status.secondlifegrid.net/api/v2/summary.json"),
        )
        assertEquals(
            "https://status.example.org:8443",
            resolveGridStatusPageUrl("https://status.example.org:8443/api/v2/summary.json"),
        )
        assertEquals("", resolveGridStatusPageUrl(""))
        assertEquals("", resolveGridStatusPageUrl("http://status.secondlifegrid.net/api/v2/summary.json"))
        assertEquals("", resolveGridStatusPageUrl("https://user:pass@status.secondlifegrid.net/api/v2/summary.json"))
        assertEquals("", resolveGridStatusPageUrl("javascript:alert(1)"))
    }

    @Test
    fun helpAndGridStatusLinksEnforceHttpsOrLoopbackForAccountAndHelpUrls() {
        val cleartextGrid = Grid(
            key = "custom-cleartext-help",
            label = "Cleartext Grid",
            loginUrl = "http://cleartext.example.org:8002/",
            termsUrl = "http://cleartext.example.org/terms",
            registerUrl = "http://cleartext.example.org/register",
            passwordUrl = "http://cleartext.example.org/password",
            helpUrl = "http://cleartext.example.org/help",
            splashUrl = "http://cleartext.example.org/welcome",
            destinationsUrl = "http://cleartext.example.org/destinations",
        )
        val cleartextLinks = resolveHelpAndGridStatusLinks(grid = cleartextGrid)
        assertEquals("", cleartextLinks.termsUrl)
        assertEquals("", cleartextLinks.registerUrl)
        assertEquals("", cleartextLinks.passwordUrl)
        assertEquals("", cleartextLinks.helpUrl)
        assertEquals("http://cleartext.example.org/welcome", cleartextLinks.splashUrl)
        assertEquals("http://cleartext.example.org/destinations", cleartextLinks.destinationsUrl)

        val userInfoGrid = Grid(
            key = "custom-userinfo-help",
            label = "UserInfo Grid",
            loginUrl = "https://userinfo.example.org:8002/",
            termsUrl = "https://user:pass@userinfo.example.org/terms",
            registerUrl = "https://user:pass@userinfo.example.org/register",
            passwordUrl = "http://user:pass@127.0.0.1:9000/password",
            helpUrl = "https://user@userinfo.example.org/help",
        )
        val userInfoLinks = resolveHelpAndGridStatusLinks(grid = userInfoGrid)
        assertEquals("", userInfoLinks.termsUrl)
        assertEquals("", userInfoLinks.registerUrl)
        assertEquals("", userInfoLinks.passwordUrl)
        assertEquals("", userInfoLinks.helpUrl)

        val httpsAndLoopbackGrid = Grid(
            key = "custom-loopback-help",
            label = "Loopback Grid",
            loginUrl = "http://127.0.0.1:9000/",
            termsUrl = "http://127.0.0.1:9000/terms",
            registerUrl = "http://localhost:9000/register",
            passwordUrl = "https://accounts.example.org/password",
            helpUrl = "https://help.example.org/support",
        )
        val unsafeLiveInfo = GridLiveInfo(
            gridName = "Loopback Grid",
            helpUrl = "http://remote-cleartext.example.org/help",
            registerUrl = "https://user:pass@remote.example.org/register",
            passwordUrl = "http://remote-cleartext.example.org/password",
        )
        val fallbackLinks = resolveHelpAndGridStatusLinks(grid = httpsAndLoopbackGrid, liveInfo = unsafeLiveInfo)
        assertEquals("http://127.0.0.1:9000/terms", fallbackLinks.termsUrl)
        assertEquals("http://localhost:9000/register", fallbackLinks.registerUrl)
        assertEquals("https://accounts.example.org/password", fallbackLinks.passwordUrl)
        assertEquals("https://help.example.org/support", fallbackLinks.helpUrl)
    }

    @Test
    fun gridSplashEndpointLinksEnforceHttpsOrLoopbackForAccountAndHelpUrls() {
        val cleartextGrid = Grid(
            key = "custom-cleartext-splash",
            label = "Cleartext Grid",
            loginUrl = "http://cleartext.example.org:8002/",
            registerUrl = "http://cleartext.example.org/register",
            passwordUrl = "http://cleartext.example.org/password",
            helpUrl = "http://cleartext.example.org/help",
            splashUrl = "http://cleartext.example.org/welcome",
            destinationsUrl = "http://cleartext.example.org/destinations",
        )
        val cleartextEndpoints = resolveGridSplashEndpointLinks(grid = cleartextGrid)
        assertEquals("", cleartextEndpoints.registerUrl)
        assertEquals("", cleartextEndpoints.passwordUrl)
        assertEquals("", cleartextEndpoints.helpUrl)
        assertEquals("http://cleartext.example.org/welcome", cleartextEndpoints.splashUrl)
        assertEquals("http://cleartext.example.org/destinations", cleartextEndpoints.destinationsUrl)

        val userInfoLiveInfo = GridLiveInfo(
            gridName = "Loopback Grid",
            helpUrl = "https://user:pass@userinfo.example.org/help",
            registerUrl = "http://user:pass@127.0.0.1:9000/register",
            passwordUrl = "http://remote.example.org/password",
        )
        val loopbackGrid = Grid(
            key = "custom-loopback-splash",
            label = "Loopback Grid",
            loginUrl = "http://127.0.0.1:9000/",
            registerUrl = "http://127.0.0.1:9000/register",
            passwordUrl = "http://localhost:9000/password",
            helpUrl = "https://help.example.org/support",
        )
        val safeEndpoints = resolveGridSplashEndpointLinks(grid = loopbackGrid, info = userInfoLiveInfo)
        assertEquals("http://127.0.0.1:9000/register", safeEndpoints.registerUrl)
        assertEquals("http://localhost:9000/password", safeEndpoints.passwordUrl)
        assertEquals("https://help.example.org/support", safeEndpoints.helpUrl)
    }

    @Test
    fun helpAndSplashLinksPreserveCleartextOpenSimUrlsWhenAllowCleartextCapsEnabled() {
        val openSimGrid = Grid(
            key = "custom-opensim-http",
            label = "OpenSim HTTP",
            loginUrl = "http://opensim.example.org:8002/",
            termsUrl = "http://opensim.example.org/terms",
            registerUrl = "http://opensim.example.org/register",
            passwordUrl = "http://opensim.example.org/password",
            helpUrl = "http://opensim.example.org/help",
            splashUrl = "http://opensim.example.org/welcome",
            destinationsUrl = "http://opensim.example.org/destinations",
            allowCleartextCaps = true,
        )
        val liveInfo = GridLiveInfo(
            gridName = "OpenSim HTTP",
            helpUrl = "http://live.opensim.example.org/help",
            registerUrl = "http://live.opensim.example.org/register",
            passwordUrl = "http://live.opensim.example.org/password",
        )

        val helpLinks = resolveHelpAndGridStatusLinks(grid = openSimGrid, liveInfo = liveInfo)
        assertEquals("http://opensim.example.org/terms", helpLinks.termsUrl)
        assertEquals("http://live.opensim.example.org/help", helpLinks.helpUrl)
        assertEquals("http://live.opensim.example.org/register", helpLinks.registerUrl)
        assertEquals("http://live.opensim.example.org/password", helpLinks.passwordUrl)

        val splashLinks = resolveGridSplashEndpointLinks(grid = openSimGrid, info = liveInfo)
        assertEquals("http://live.opensim.example.org/help", splashLinks.helpUrl)
        assertEquals("http://live.opensim.example.org/register", splashLinks.registerUrl)
        assertEquals("http://live.opensim.example.org/password", splashLinks.passwordUrl)

        val userInfoLive = GridLiveInfo(
            gridName = "OpenSim HTTP",
            helpUrl = "http://user:pass@live.opensim.example.org/help",
        )
        val fallbackHelp = resolveHelpAndGridStatusLinks(grid = openSimGrid, liveInfo = userInfoLive)
        assertEquals("http://opensim.example.org/help", fallbackHelp.helpUrl)
    }

    @Test
    fun helpAndGridStatusRouteSharedDetailsAndDiagnosticsCopyButtonAreWired() {
        val moreSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val helpSrc = loadPackage("app", "app.linkpoint.viewer.ui", symbolName = "HelpAndGridStatusScreen")
        val bugSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(
            "MoreScreen must declare HELP_GRID_STATUS under VIEWER_SYSTEM",
            moreSrc.contains("HELP_GRID_STATUS(") && moreSrc.contains("MoreScreen.HELP_GRID_STATUS -> HelpAndGridStatusScreen("),
        )
        assertTrue(
            "HelpAndGridStatusScreen must reuse shared GridInfoDetails and rememberGridLiveInfoState",
            helpSrc.contains("GridInfoDetails(") && helpSrc.contains("rememberGridLiveInfoState("),
        )
        assertFalse(
            "HelpAndGridStatusScreen must never mount login-only SlurlWebView",
            helpSrc.contains("SlurlWebView"),
        )
        assertTrue(
            "HelpAndGridStatusScreen must announce copy confirmation via ThemedInlineStatusBanner (PRIMARY defaults to Polite)",
            helpSrc.contains("help_system_info_copied_notice") && helpSrc.contains("ThemedInlineStatusBanner("),
        )
        assertTrue(
            "HelpAndGridStatusScreen must expose Copy System Info and Open Diagnostics buttons",
            helpSrc.contains("help_copy_system_info_btn") && helpSrc.contains("help_open_diagnostics_btn"),
        )
        assertTrue(
            "BugReportUi session_diagnostics must expose diagnostics_copy_system_info_btn using SystemInfoFormatter",
            bugSrc.contains("diagnostics_copy_system_info_btn") && bugSrc.contains("SystemInfoFormatter.format("),
        )
    }
}

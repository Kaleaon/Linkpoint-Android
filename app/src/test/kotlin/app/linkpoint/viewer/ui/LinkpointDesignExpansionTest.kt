package app.linkpoint.viewer.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract & guardrail tests for the linkpoint-design D219/D220 expansion:
 * - Pip-Boy console shell with optional CRT scanline toggle
 * - Stargate Command 7-chevron shell
 * - Liquid Glass translucent capsule shell
 * - Material Design 3 Expressive shell
 * - Appearance Studio live preview card, curated combos, and CRT switch
 * - World HUD, Radar sweep, Login screen, and More hub adaptation
 */
class LinkpointDesignExpansionTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun designPackShellsExposeAllFourNewShellsAndCrtOverlayWithoutHardcodedHex() {
        val shells = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/DesignPackShells.kt")
        assertTrue("Must define CrtScanlineOverlay", shells.contains("fun CrtScanlineOverlay("))
        assertTrue("Must expose pipboy_crt_scanline_overlay testTag", shells.contains("pipboy_crt_scanline_overlay"))
        assertTrue("Must define PipBoyConsoleShell", shells.contains("fun PipBoyConsoleShell("))
        assertTrue("Must expose shell_pipboy_root testTag", shells.contains("shell_pipboy_root"))
        assertTrue("Must expose shell_pipboy_telemetry_bar testTag", shells.contains("shell_pipboy_telemetry_bar"))
        assertTrue("Must define StargateCommandShell", shells.contains("fun StargateCommandShell("))
        assertTrue("Must expose shell_stargate_root testTag", shells.contains("shell_stargate_root"))
        assertTrue("Must define LiquidGlassShell", shells.contains("fun LiquidGlassShell("))
        assertTrue("Must expose shell_liquid_glass_root testTag", shells.contains("shell_liquid_glass_root"))
        assertTrue("Must define M3ExpressiveShell", shells.contains("fun M3ExpressiveShell("))
        assertTrue("Must expose shell_m3_expressive_root testTag", shells.contains("shell_m3_expressive_root"))
        assertFalse(
            "DesignPackShells must not hardcode raw hex Color(0x...) literals",
            Regex("""Color\(\s*0x[0-9A-Fa-f]+""").containsMatchIn(shells),
        )
        assertFalse(
            "DesignPackShells must not use CircularProgressIndicator",
            shells.contains("CircularProgressIndicator"),
        )
    }

    @Test
    fun rootAndHostWireCrtPreferenceAndRouteAllFourNewNavChromes() {
        val prefs = readAppSource("src/main/kotlin/app/linkpoint/viewer/data/Prefs.kt")
        assertTrue("Prefs must persist crtEffectsEnabled", prefs.contains("var crtEffectsEnabled: Boolean"))

        val host = readAppSource("src/main/kotlin/app/linkpoint/viewer/ViewerHost.kt")
        assertTrue("ViewerHost must expose crtEffectsEnabled StateFlow", host.contains("val crtEffectsEnabled = MutableStateFlow("))
        assertTrue("ViewerHost must expose setCrtEffectsEnabled", host.contains("fun setCrtEffectsEnabled("))

        val theme = readAppSource("src/main/kotlin/app/linkpoint/viewer/theme/Theme.kt")
        assertTrue("Theme must provide LocalCrtEffectsEnabled", theme.contains("val LocalCrtEffectsEnabled"))

        val root = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt")
        assertTrue("Root must collect host.crtEffectsEnabled", root.contains("host.crtEffectsEnabled.collectAsState()"))
        assertTrue("Root must route NavChrome.PIP_BOY", root.contains("NavChrome.PIP_BOY -> PipBoyConsoleShell("))
        assertTrue("Root must route NavChrome.STARGATE_COMMAND", root.contains("NavChrome.STARGATE_COMMAND -> StargateCommandShell("))
        assertTrue("Root must route NavChrome.LIQUID_GLASS", root.contains("NavChrome.LIQUID_GLASS -> LiquidGlassShell("))
        assertTrue("Root must route NavChrome.M3_EXPRESSIVE", root.contains("NavChrome.M3_EXPRESSIVE -> M3ExpressiveShell("))
    }

    @Test
    fun appearanceStudioIncludesLivePreviewFeaturedCombosAndCrtSwitch() {
        val picker = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/AppearancePicker.kt")
        assertTrue("Must expose appearance_live_preview_card", picker.contains("appearance_live_preview_card"))
        assertTrue("Must expose appearance_featured_combos", picker.contains("appearance_featured_combos"))
        assertTrue("Must expose appearance_crt_scanlines_switch", picker.contains("appearance_crt_scanlines_switch"))
        assertTrue("Must render miniature CrtScanlineOverlay inside preview", picker.contains("CrtScanlineOverlay("))
        assertTrue("Must draw wireframe preview for PIP_BOY", picker.contains("NavChrome.PIP_BOY ->"))
        assertTrue("Must draw wireframe preview for STARGATE_COMMAND", picker.contains("NavChrome.STARGATE_COMMAND ->"))
        assertTrue("Must draw wireframe preview for LIQUID_GLASS", picker.contains("NavChrome.LIQUID_GLASS ->"))
        assertTrue("Must draw wireframe preview for M3_EXPRESSIVE", picker.contains("NavChrome.M3_EXPRESSIVE ->"))
    }

    @Test
    fun radarLoginMoreAndWorldHudAdaptToAllFourNewDesignPacks() {
        val radar = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/PeopleScreens.kt")
        assertTrue("RadarScreen must style PIP_BOY scope", radar.contains("NavChrome.PIP_BOY"))
        assertTrue("RadarScreen must style STARGATE_COMMAND scope", radar.contains("NavChrome.STARGATE_COMMAND"))
        assertTrue("RadarScreen must style LIQUID_GLASS scope", radar.contains("NavChrome.LIQUID_GLASS"))
        assertTrue("RadarScreen must style M3_EXPRESSIVE scope", radar.contains("NavChrome.M3_EXPRESSIVE"))

        val login = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/LoginScreen.kt")
        assertTrue("LoginScreen must adapt header for PIP_BOY", login.contains("login_header_pipboy"))
        assertTrue("LoginScreen must adapt header for STARGATE_COMMAND", login.contains("login_header_stargate"))
        assertTrue("LoginScreen must adapt header for LIQUID_GLASS", login.contains("login_header_liquid_glass"))
        assertTrue("LoginScreen must adapt header for M3_EXPRESSIVE", login.contains("login_header_m3_expressive"))
        assertTrue("LoginScreen must apply CrtScanlineOverlay for Pip-Boy", login.contains("CrtScanlineOverlay(enabled = crtEnabled)"))

        val more = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/MoreScreens.kt")
        assertTrue("MoreScreen must adapt cards for PIP_BOY", more.contains("NavChrome.PIP_BOY"))
        assertTrue("MoreScreen must adapt cards for STARGATE_COMMAND", more.contains("NavChrome.STARGATE_COMMAND"))
        assertTrue("MoreScreen must adapt cards for LIQUID_GLASS", more.contains("NavChrome.LIQUID_GLASS"))
        assertTrue("MoreScreen must adapt cards for M3_EXPRESSIVE", more.contains("NavChrome.M3_EXPRESSIVE"))

        val chrome = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedToolChrome.kt")
        assertTrue("ThemedToolChrome must adapt for PIP_BOY", chrome.contains("NavChrome.PIP_BOY"))
        assertTrue("ThemedToolChrome must adapt for STARGATE_COMMAND", chrome.contains("NavChrome.STARGATE_COMMAND"))
        assertTrue("ThemedToolChrome must adapt for LIQUID_GLASS", chrome.contains("NavChrome.LIQUID_GLASS"))
        assertTrue("ThemedToolChrome must adapt for M3_EXPRESSIVE", chrome.contains("NavChrome.M3_EXPRESSIVE"))
    }
}

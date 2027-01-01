package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorldMinimapRadarChromeTacticalStrokeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveMinimapRadarChromeTokensPropagatesHighContrastAndTacticalCrosshairStroke() {
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.CYBERPUNK

        val standardCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val standardExtra = buildLinkpointExtraColors(palette, pack, standardCs, highContrast = false)
        val standardTokens = resolveMinimapRadarChromeTokens(
            navChrome = NavChrome.CYBERPUNK,
            colorScheme = standardCs,
            extra = standardExtra,
            highContrast = false,
        )
        assertFalse(standardTokens.highContrast)
        assertEquals(
            resolveTacticalStrokeTokens(highContrast = false).radarCrosshair,
            standardTokens.cyberpunkCrosshairStrokeWidth,
        )

        val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
        val hcTokens = resolveMinimapRadarChromeTokens(
            navChrome = NavChrome.CYBERPUNK,
            colorScheme = hcCs,
            extra = hcExtra,
            highContrast = true,
        )
        assertTrue(hcTokens.highContrast)
        assertEquals(
            resolveTacticalStrokeTokens(highContrast = true).radarCrosshair,
            hcTokens.cyberpunkCrosshairStrokeWidth,
        )
    }
}

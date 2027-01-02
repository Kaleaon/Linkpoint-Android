package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadarCrosshairStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertNull(standardTokens.dualToneCrosshairColors)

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
        assertNull(hcTokens.dualToneCrosshairColors)
    }

    @Test
    fun dualToneCrosshairStylesMeetStandardAndHighContrastFloorsOverBlackAndWhite() {
        val targetStyles = setOf(
            RadarCrosshairStyle.TOP_PIVOT_PRIMARY,
            RadarCrosshairStyle.ART_DECO,
            RadarCrosshairStyle.STANDARD_OUTLINE,
        )
        val representativePacks = LayoutPacks.ALL.groupBy {
            LookResolver.radarChromeProfileFor(it.navChrome).crosshairStyle
        }

        for (style in targetStyles) {
            val pack = requireNotNull(representativePacks[style]?.firstOrNull()) {
                "Expected at least one LayoutPack for crosshair style $style"
            }
            for (highContrast in listOf(false, true)) {
                val minRatio = ColorContrast.chromeFloor(highContrast)
                for (palette in Palettes.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val tokens = resolveMinimapRadarChromeTokens(
                        navChrome = pack.navChrome,
                        colorScheme = cs,
                        extra = extra,
                        highContrast = highContrast,
                    )
                    val pair = requireNotNull(tokens.dualToneCrosshairColors) {
                        "Expected dualToneCrosshairColors for $style (${palette.key})"
                    }
                    assertEquals(
                        resolveTacticalStrokeTokens(highContrast).radarCrosshair,
                        tokens.crosshairStrokeWidth,
                    )
                    for ((backdropName, backdrop) in listOf("black" to ColorContrast.BLACK, "white" to ColorContrast.WHITE)) {
                        val haloComp = ColorContrast.compositeOver(pair.halo, backdrop)
                        val strokeComp = ColorContrast.compositeOver(pair.stroke, haloComp)
                        val fgVsHalo = ColorContrast.contrastRatio(strokeComp, haloComp)
                        val bestVsBackdrop = maxOf(
                            ColorContrast.contrastRatio(strokeComp, backdrop),
                            ColorContrast.contrastRatio(haloComp, backdrop),
                        )
                        assertTrue(
                            "$style ${palette.key} ($backdropName, hc=$highContrast): fg vs halo ($fgVsHalo) < $minRatio",
                            fgVsHalo >= minRatio - 0.05,
                        )
                        assertTrue(
                            "$style ${palette.key} ($backdropName, hc=$highContrast): pair vs $backdropName ($bestVsBackdrop) < $minRatio",
                            bestVsBackdrop >= minRatio - 0.05,
                        )
                    }
                }
            }
        }

        // Non-targeted crosshair styles retain their dedicated color paths.
        val palette = Palettes.ALL.first()
        for (unchangedStyle in listOf(
            RadarCrosshairStyle.STARGATE_RETICLE,
            RadarCrosshairStyle.CYBERPUNK,
            RadarCrosshairStyle.PIP_BOY_DELEGATED,
        )) {
            val pack = requireNotNull(representativePacks[unchangedStyle]?.firstOrNull())
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val tokens = resolveMinimapRadarChromeTokens(
                navChrome = pack.navChrome,
                colorScheme = cs,
                extra = extra,
            )
            assertNull("Expected null dualToneCrosshairColors for $unchangedStyle", tokens.dualToneCrosshairColors)
            if (unchangedStyle == RadarCrosshairStyle.STARGATE_RETICLE) {
                assertNotNull(tokens.stargateReticleColors)
            }
        }
    }
}

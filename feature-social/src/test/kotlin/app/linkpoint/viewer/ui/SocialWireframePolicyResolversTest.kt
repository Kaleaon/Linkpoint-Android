package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SocialWireframePolicyResolversTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun radarDistanceChipAndMinimapTokensHonorWireframeChromePolicy() {
        val palette = Palettes.byKey("ink")
        val wireframePacks = listOf(
            LayoutPacks.BRUTALIST,
            LayoutPacks.TERMINAL,
            LayoutPacks.PIP_BOY,
        )

        for (pack in wireframePacks) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp)

            val whisperChip = resolveRadarDistanceChipColors(
                distanceBand = RadarDistanceBand.WHISPER,
                parentSurface = look.cardContrastSurface,
                colorScheme = cs,
                linkpointColors = lp,
                look = look,
            )
            assertEquals("Pack ${pack.key} radar chip must be opaque", 1f, whisperChip.containerColor.alpha, 1e-4f)

            val outOfRangeChip = resolveRadarDistanceChipColors(
                distanceBand = RadarDistanceBand.OUT_OF_RANGE,
                parentSurface = look.cardContrastSurface,
                colorScheme = cs,
                linkpointColors = lp,
                look = look,
            )
            val expectedInactiveBorder = ColorContrast.ensureMinContrastAgainstBoth(
                fg = look.wireframeInactiveBorderColor(cs),
                bg1 = look.cardContrastSurface,
                bg2 = cs.surfaceContainerLow,
                minRatio = look.chromeFloor,
            )
            assertEquals(
                "Pack ${pack.key} out-of-range radar chip must use wireframeInactiveBorderColor",
                expectedInactiveBorder,
                outOfRangeChip.borderColor,
            )

            val minimapTokens = resolveMinimapRadarChromeTokens(
                look = look,
                colorScheme = cs,
                extra = lp,
            )
            assertEquals(
                "Pack ${pack.key} minimap subtlePrimaryTint must be opaque",
                1f,
                minimapTokens.subtlePrimaryTint.alpha,
                1e-4f,
            )
        }

        val stdCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = false)
        val stdLp = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
        val stdLook = LookResolver.resolve(LayoutPacks.DEFAULT, stdCs, stdLp)
        val stdChip = resolveRadarDistanceChipColors(
            distanceBand = RadarDistanceBand.WHISPER,
            parentSurface = stdLook.cardContrastSurface,
            colorScheme = stdCs,
            linkpointColors = stdLp,
            look = stdLook,
        )
        assertTrue("Standard radar chip must stay translucent", stdChip.containerColor.alpha < 1f)
        val stdMinimap = resolveMinimapRadarChromeTokens(
            look = stdLook,
            colorScheme = stdCs,
            extra = stdLp,
        )
        assertTrue("Standard minimap subtlePrimaryTint must stay translucent", stdMinimap.subtlePrimaryTint.alpha < 1f)
    }
}

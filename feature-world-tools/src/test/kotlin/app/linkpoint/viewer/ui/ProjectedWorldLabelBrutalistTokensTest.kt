package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.StrokeCap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests verifying opaque Brutalist overlay tokens for projected 3D world labels
 * (render metadata borders, spatial pin anchor stems/caps/shadow rings, and sharp frame border
 * alpha clamping with fade-out scaling) while preserving non-Brutalist translucent defaults.
 */
class ProjectedWorldLabelBrutalistTokensTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun brutalistProjectedWorldLabelTokensEnforceOpaqueBordersCrispStemsAndZeroAnchorShadows() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, cs)
        val look = LookResolver.resolve(LayoutPacks.BRUTALIST, cs, extra)
        val frameStyle = resolveProjectedWorldLabelFrameStyle(
            layout = LayoutPacks.BRUTALIST,
            look = look,
            colorScheme = cs,
            extraColors = extra,
            glassEnabled = true,
        )

        assertEquals(HudOverlayCornerStyle.SHARP, frameStyle.cornerStyle)
        assertEquals(1f, resolveProjectedMetadataBorderAlpha(look), 0.0001f)
        assertEquals(1f, resolveProjectedSpatialPinStemAlpha(look, isSelected = true), 0.0001f)
        assertEquals(1f, resolveProjectedSpatialPinStemAlpha(look, isSelected = false), 0.0001f)
        assertEquals(StrokeCap.Butt, resolveProjectedSpatialPinStemCap(look))
        assertFalse(shouldDrawProjectedSpatialPinShadowRing(look))

        val clamped = resolveSharpProjectedLabelBorderColor(
            frameStyle = frameStyle,
            borderColor = cs.primary.copy(alpha = 0.85f),
            alphaScale = 1f,
        )
        assertEquals(1f, clamped.alpha, 0.0001f)

        val faded = resolveSharpProjectedLabelBorderColor(
            frameStyle = frameStyle,
            borderColor = cs.primary.copy(alpha = 0.4f),
            alphaScale = 0.4f,
        )
        assertEquals(0.4f, faded.alpha, 0.005f)

        val clampedDuringFade = resolveSharpProjectedLabelBorderColor(
            frameStyle = frameStyle,
            borderColor = cs.primary.copy(alpha = 0.2f),
            alphaScale = 0.5f,
        )
        assertEquals(0.5f, clampedDuringFade.alpha, 0.005f)
    }

    @Test
    fun nonBrutalistProjectedWorldLabelTokensPreserveTranslucentDefaultsAndAnchorShadows() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.CYBERPUNK,
        )) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra)

            assertEquals(
                "${pack.key}: render metadata border alpha should remain 0.85f",
                0.85f,
                resolveProjectedMetadataBorderAlpha(look),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: selected spatial pin stem alpha should remain 0.95f",
                0.95f,
                resolveProjectedSpatialPinStemAlpha(look, isSelected = true),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: unselected spatial pin stem alpha should remain 0.72f",
                0.72f,
                resolveProjectedSpatialPinStemAlpha(look, isSelected = false),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: spatial pin stem cap should remain StrokeCap.Round",
                StrokeCap.Round,
                resolveProjectedSpatialPinStemCap(look),
            )
            assertTrue(
                "${pack.key}: spatial pin anchor shadow ring should remain enabled",
                shouldDrawProjectedSpatialPinShadowRing(look),
            )
        }
    }
}

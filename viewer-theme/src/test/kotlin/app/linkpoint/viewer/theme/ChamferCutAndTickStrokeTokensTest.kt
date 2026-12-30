package app.linkpoint.viewer.theme

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChamferCutAndTickStrokeTokensTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val density = Density(1f)
    private val sampleSize = Size(100f, 100f)

    @Test
    fun cyberpunkChamferCutSizesMatchCanonicalRoleContract() {
        assertEquals(8.dp, resolveChamferCutSize(LayoutPacks.CYBERPUNK, ChamferSurfaceRole.CARD))
        assertEquals(8.dp, resolveChamferCutSize(LayoutPacks.CYBERPUNK, ChamferSurfaceRole.TILE))
        assertEquals(8.dp, resolveChamferCutSize(LayoutPacks.CYBERPUNK, ChamferSurfaceRole.FEED))
        assertEquals(8.dp, resolveChamferCutSize(LayoutPacks.CYBERPUNK, ChamferSurfaceRole.PANEL))
        assertEquals(4.dp, resolveChamferCutSize(LayoutPacks.CYBERPUNK, ChamferSurfaceRole.BADGE))
    }

    @Test
    fun stargateChamferCutSizesPreserveSymmetricGeometry() {
        assertEquals(6.dp, resolveChamferCutSize(LayoutPacks.STARGATE, ChamferSurfaceRole.CARD))
        assertEquals(5.dp, resolveChamferCutSize(LayoutPacks.STARGATE, ChamferSurfaceRole.TILE))
        assertEquals(6.dp, resolveChamferCutSize(LayoutPacks.STARGATE, ChamferSurfaceRole.FEED))
        assertEquals(8.dp, resolveChamferCutSize(LayoutPacks.STARGATE, ChamferSurfaceRole.PANEL))
        assertEquals(4.dp, resolveChamferCutSize(LayoutPacks.STARGATE, ChamferSurfaceRole.BADGE))
    }

    @Test
    fun resolvedClipShapesShareSingleSourceOfTruthWithChamferCutSizeResolver() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            val roleShapes = listOf(
                ChamferSurfaceRole.CARD to look.cardShape,
                ChamferSurfaceRole.TILE to look.tileShape,
                ChamferSurfaceRole.FEED to look.feedShape,
                ChamferSurfaceRole.PANEL to look.panelShape,
                ChamferSurfaceRole.BADGE to look.badgeShape,
            )
            for ((role, shape) in roleShapes) {
                assertTrue(
                    "Expected CutCornerShape for ${pack.key} $role",
                    shape is CutCornerShape,
                )
                val cutShape = shape as CutCornerShape
                val expectedPx = with(density) { resolveChamferCutSize(pack, role).toPx() }
                assertEquals(
                    "topEnd cut mismatch for ${pack.key} $role",
                    expectedPx,
                    cutShape.topEnd.toPx(sampleSize, density),
                    0.001f,
                )
                assertEquals(
                    "bottomStart cut mismatch for ${pack.key} $role",
                    expectedPx,
                    cutShape.bottomStart.toPx(sampleSize, density),
                    0.001f,
                )
                if (pack.key == LayoutPacks.CYBERPUNK.key) {
                    assertEquals(0f, cutShape.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, cutShape.bottomEnd.toPx(sampleSize, density), 0.001f)
                } else {
                    assertEquals(expectedPx, cutShape.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals(expectedPx, cutShape.bottomEnd.toPx(sampleSize, density), 0.001f)
                }
            }
        }
    }

    @Test
    fun cornerTickStrokeWidthPreservesBaseWidthsInStandardModeAndClampsToTwoDpInHighContrast() {
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)

        val standardLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra, highContrast = false)
        assertEquals(1.dp, standardLook.cornerTickStrokeWidth(baseWidth = 1.dp))
        assertEquals(1.5.dp, standardLook.cornerTickStrokeWidth(baseWidth = 1.5.dp))
        assertEquals(2.dp, standardLook.cornerTickStrokeWidth(baseWidth = 2.dp))
        assertEquals(2.dp, standardLook.cornerTickStrokeWidth(baseWidth = 1.dp, highContrast = true))
        assertEquals(2.dp, standardLook.cornerTickStrokeWidth(baseWidth = 1.5.dp, highContrast = true))

        val highContrastLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra, highContrast = true)
        assertEquals(2.dp, highContrastLook.controlBorderWidth)
        assertEquals(2.dp, highContrastLook.cornerTickStrokeWidth(baseWidth = 1.dp))
        assertEquals(2.dp, highContrastLook.cornerTickStrokeWidth(baseWidth = 1.5.dp))
        assertEquals(2.5.dp, highContrastLook.cornerTickStrokeWidth(baseWidth = 2.5.dp))
    }

    @Test
    fun cyberpunkCornerTokensRemainZeroDp() {
        assertEquals(0.dp, LayoutPacks.CYBERPUNK.cornerSmall)
        assertEquals(0.dp, LayoutPacks.CYBERPUNK.cornerMedium)
        assertEquals(0.dp, LayoutPacks.CYBERPUNK.cornerLarge)
    }
}

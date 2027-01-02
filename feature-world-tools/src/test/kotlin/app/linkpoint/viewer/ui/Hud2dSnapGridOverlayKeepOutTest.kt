package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure JVM tests for [resolveHud2dKeepOutBands] and keep-out band contrast tokens in
 * [resolveHud2dSnapGridContrastColors].
 */
class Hud2dSnapGridOverlayKeepOutTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun keepOutBandsCollapseToNullWhenNoSideRailsAreActive() {
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = 412f,
            viewportHeightDp = 915f,
            layoutSettings = HudOverlayLayoutSettings.DEFAULT,
        )
        val bands = resolveHud2dKeepOutBands(
            viewportWidthDp = 412f,
            viewportHeightDp = 915f,
            safeAreaDp = safeArea,
        )
        assertNull(bands.leftBandDp)
        assertNull(bands.rightBandDp)
    }

    @Test
    fun keepOutBandsMatchReservedRailClearancesAndNeverOverlapRailInsetSafeArea() {
        val vpW = 412f
        val vpH = 915f
        val startClearance = 88f
        val endClearance = 92f
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            layoutSettings = HudOverlayLayoutSettings.DEFAULT,
            sideToolbarStartClearanceDp = startClearance,
            sideToolbarEndClearanceDp = endClearance,
        )
        val bands = resolveHud2dKeepOutBands(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            safeAreaDp = safeArea,
            sideToolbarStartClearanceDp = startClearance,
            sideToolbarEndClearanceDp = endClearance,
        )
        val leftBand = requireNotNull(bands.leftBandDp)
        val rightBand = requireNotNull(bands.rightBandDp)

        assertEquals(0f, leftBand.left, 0.01f)
        assertEquals(startClearance, leftBand.right, 0.01f)
        assertEquals(safeArea.top, leftBand.top, 0.01f)
        assertEquals(safeArea.bottom, leftBand.bottom, 0.01f)
        assertFalse("Left keep-out band must not overlap rail-inset safe area", leftBand.overlaps(safeArea))

        assertEquals(vpW - endClearance, rightBand.left, 0.01f)
        assertEquals(vpW, rightBand.right, 0.01f)
        assertEquals(safeArea.top, rightBand.top, 0.01f)
        assertEquals(safeArea.bottom, rightBand.bottom, 0.01f)
        assertFalse("Right keep-out band must not overlap rail-inset safe area", rightBand.overlaps(safeArea))
    }

    @Test
    fun keepOutBandsMirrorStartAndEndClearancesInRtl() {
        val vpW = 412f
        val vpH = 915f
        val startClearance = 88f
        val endClearance = 64f
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            layoutSettings = HudOverlayLayoutSettings.DEFAULT,
            sideToolbarStartClearanceDp = startClearance,
            sideToolbarEndClearanceDp = endClearance,
            isRtl = true,
        )
        val bands = resolveHud2dKeepOutBands(
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            safeAreaDp = safeArea,
            sideToolbarStartClearanceDp = startClearance,
            sideToolbarEndClearanceDp = endClearance,
            isRtl = true,
        )
        val physicalLeftBand = requireNotNull(bands.leftBandDp)
        val physicalRightBand = requireNotNull(bands.rightBandDp)

        assertEquals(0f, physicalLeftBand.left, 0.01f)
        assertEquals(endClearance, physicalLeftBand.right, 0.01f)
        assertFalse("RTL physical left band must not overlap safe area", physicalLeftBand.overlaps(safeArea))

        assertEquals(vpW - startClearance, physicalRightBand.left, 0.01f)
        assertEquals(vpW, physicalRightBand.right, 0.01f)
        assertFalse("RTL physical right band must not overlap safe area", physicalRightBand.overlaps(safeArea))
    }

    @Test
    fun keepOutBandContrastTokensRespectStandardAndHighContrastFloors() {
        val layout = LayoutPacks.CYBERPUNK
        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val standard = resolveHud2dSnapGridContrastColors(scheme, extra, highContrast = false)
            val highContrast = resolveHud2dSnapGridContrastColors(scheme, extra, highContrast = true)

            assertNotNull(standard.keepOutBandFill)
            assertTrue(
                "${palette.key}: high-contrast keep-out fill must be at least as opaque as standard",
                highContrast.keepOutBandFill.alpha >= standard.keepOutBandFill.alpha,
            )

            val stdRatio = ColorContrast.contrastRatio(standard.keepOutBandBorder, standard.keepOutBandBorderHalo)
            val hcRatio = ColorContrast.contrastRatio(highContrast.keepOutBandBorder, highContrast.keepOutBandBorderHalo)
            assertTrue(
                "${palette.key}: standard keep-out border/halo contrast ($stdRatio) must meet WCAG chrome floor",
                stdRatio >= ColorContrast.chromeFloor(highContrast = false) - 0.05f,
            )
            assertTrue(
                "${palette.key}: high-contrast keep-out border/halo contrast ($hcRatio) must meet high-contrast floor",
                hcRatio >= ColorContrast.chromeFloor(highContrast = true) - 0.05f,
            )
        }
    }

    @Test
    fun deflectedGhostAndSnapContrastTokensMeetStandardAndHighContrastFloorsOverBlackAndWhite() {
        val layout = LayoutPacks.CYBERPUNK
        for (highContrast in listOf(false, true)) {
            val minRatio = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val scheme = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, scheme, highContrast = highContrast)
                val colors = resolveHud2dSnapGridContrastColors(scheme, extra, highContrast = highContrast)

                val pairs = listOf(
                    "deflectedRawGhost" to (colors.deflectedRawGhost to colors.deflectedRawGhostHalo),
                    "deflectedSnap" to (colors.deflectedSnap to colors.deflectedSnapHalo),
                )
                for ((name, pair) in pairs) {
                    val (stroke, halo) = pair
                    for ((backdropName, backdrop) in listOf("black" to ColorContrast.BLACK, "white" to ColorContrast.WHITE)) {
                        val haloComp = ColorContrast.compositeOver(halo, backdrop)
                        val strokeComp = ColorContrast.compositeOver(stroke, haloComp)
                        val fgVsHalo = ColorContrast.contrastRatio(strokeComp, haloComp)
                        val bestVsBackdrop = maxOf(
                            ColorContrast.contrastRatio(strokeComp, backdrop),
                            ColorContrast.contrastRatio(haloComp, backdrop),
                        )
                        assertTrue(
                            "${palette.key} $name ($backdropName, hc=$highContrast): fg vs halo ($fgVsHalo) < $minRatio",
                            fgVsHalo >= minRatio - 0.05,
                        )
                        assertTrue(
                            "${palette.key} $name ($backdropName, hc=$highContrast): pair vs $backdropName ($bestVsBackdrop) < $minRatio",
                            bestVsBackdrop >= minRatio - 0.05,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun editBannerAlphaRemainsOpaqueInWireframeChromeAndDimsInStandardChrome() {
        assertEquals(
            "Wireframe chrome must keep edit banner opaque during drag overlap",
            1f,
            resolveHud2dEditBannerAlpha(dimmedForDragOverlap = true, usesWireframeChrome = true),
            0f,
        )
        assertEquals(
            "Standard chrome must dim edit banner during drag overlap",
            HUD_2D_EDIT_BANNER_DRAG_OVERLAP_ALPHA,
            resolveHud2dEditBannerAlpha(dimmedForDragOverlap = true, usesWireframeChrome = false),
            0f,
        )
        assertEquals(
            "Non-overlapping drag must keep edit banner opaque in standard chrome",
            1f,
            resolveHud2dEditBannerAlpha(dimmedForDragOverlap = false, usesWireframeChrome = false),
            0f,
        )
        assertEquals(
            "Non-overlapping drag must keep edit banner opaque in wireframe chrome",
            1f,
            resolveHud2dEditBannerAlpha(dimmedForDragOverlap = false, usesWireframeChrome = true),
            0f,
        )
    }
}

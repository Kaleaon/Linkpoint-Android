package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Behavioral unit tests verifying short phone-landscape docked tool host placement
 * (`640x360dp` -> [DockedToolHostPlacement.BOTTOM_SHEET] with zero trailing reserve and `160.dp`
 * compact height floor) while preserving tablet and desktop trailing side drawer behavior.
 */
class CompactLandscapeDockedToolHostLayoutTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun shortLandscapePhone640x360SelectsBottomSheetWithZeroTrailingReserve() {
        val standard = computeDockedToolHostLayout(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            hudTopClearance = 186.dp,
        )
        assertEquals(DockedToolHostPlacement.BOTTOM_SHEET, standard.placement)
        assertEquals(0.dp, standard.trailingReservedWidthDp)
        assertTrue(standard.isShortViewport)
        assertEquals(HUD_DOCKED_BOTTOM_SHEET_MAX_WIDTH, standard.widthDp)
        assertEquals(
            DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, 360.dp),
            standard.maxHeightDp,
        )

        val creative = computeDockedToolHostLayout(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertEquals(DockedToolHostPlacement.BOTTOM_SHEET, creative.placement)
        assertEquals(0.dp, creative.trailingReservedWidthDp)
        assertTrue(creative.isShortViewport)
    }

    @Test
    fun shortViewportExpandedFullWidthUses160DpCompactFloorInsteadOf240Dp() {
        val landscapeTallTop = computeDockedToolHostLayout(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            hudTopClearance = 210.dp,
            expandedFullWidth = true,
        )
        assertEquals(DockedToolHostPlacement.BOTTOM_SHEET, landscapeTallTop.placement)
        assertEquals(0.dp, landscapeTallTop.trailingReservedWidthDp)
        assertEquals(
            DockedViewportDetentMath.MIN_COMPACT_LANDSCAPE_EXPANDED_HEIGHT_DP.dp,
            landscapeTallTop.maxHeightDp,
        )

        val landscapeModerateTop = computeDockedToolHostLayout(
            viewportWidthDp = 640.dp,
            viewportHeightDp = 360.dp,
            hudTopClearance = 186.dp,
            expandedFullWidth = true,
        )
        assertEquals(162.dp, landscapeModerateTop.maxHeightDp)

        val narrowShort = computeDockedToolHostLayout(
            viewportWidthDp = 520.dp,
            viewportHeightDp = 360.dp,
            hudTopClearance = 210.dp,
            expandedFullWidth = true,
        )
        assertEquals(DockedToolHostPlacement.BOTTOM_SHEET, narrowShort.placement)
        assertEquals(160.dp, narrowShort.maxHeightDp)
    }

    @Test
    fun tabletDesktopAnd720DpLandscapePreserveTrailingSideDrawerAndCreativeStudioScaling() {
        val landscape720 = computeDockedToolHostLayout(
            viewportWidthDp = 720.dp,
            viewportHeightDp = 360.dp,
            hudTopClearance = 186.dp,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, landscape720.placement)
        assertTrue(landscape720.isShortViewport)
        assertEquals(HUD_DOCKED_SIDE_DRAWER_WIDTH, landscape720.widthDp)

        val tablet600x480 = computeDockedToolHostLayout(
            viewportWidthDp = 600.dp,
            viewportHeightDp = 480.dp,
            hudTopClearance = 66.dp,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, tablet600x480.placement)
        assertFalse(tablet600x480.isShortViewport)
        assertEquals(HUD_DOCKED_SIDE_DRAWER_WIDTH, tablet600x480.widthDp)

        val desktopCreative = computeDockedToolHostLayout(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = 66.dp,
            widthTier = DockedToolHostWidthTier.CREATIVE_STUDIO,
        )
        assertEquals(DockedToolHostPlacement.TRAILING_SIDE_DRAWER, desktopCreative.placement)
        assertTrue(desktopCreative.widthDp in 640.dp..720.dp)
    }
}

package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPacks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM contract tests verifying [resolveAdaptiveSheetSpec] and [resolveAdaptiveDialogSpec]
 * across phone, foldable, mid-tablet (600..839dp), wide-tablet (840..1023dp), and desktop
 * (>= 1024dp) viewports, including viewport scrim clearance, foldable `safePaneWidthDp`
 * clamping, and Press editorial reading measure invariants.
 */
class CreativeStudioOverlayArchetypeContractTest {

    @Test
    fun creativeStudioSheetSplitsAt840dpWithClearanceAcrossTabletsAndDesktop() {
        // Phone (< 600.dp) -> BOTTOM_SHEET single column
        val phone = resolveAdaptiveSheetSpec(412.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO)
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, phone.presentation)
        assertEquals(Dp.Unspecified, phone.maxWidth)
        assertFalse(phone.twoColumn)

        // Mid-tablet (600..839.dp) -> single-column CENTERED_MODAL capped at min(640.dp, 85% viewport)
        val midCases = listOf(
            600.dp to 510.dp,
            720.dp to 612.dp,
            760.dp to 640.dp,
            839.dp to 640.dp,
        )
        for ((viewportWidth, expectedWidth) in midCases) {
            val spec = resolveAdaptiveSheetSpec(viewportWidth, AdaptiveSheetArchetype.CREATIVE_STUDIO)
            assertEquals("Expected CENTERED_MODAL at $viewportWidth", AdaptiveSheetPresentation.CENTERED_MODAL, spec.presentation)
            assertEquals("Expected $expectedWidth maxWidth at $viewportWidth", expectedWidth, spec.maxWidth)
            assertFalse("Expected twoColumn=false below 840dp at $viewportWidth", spec.twoColumn)
            val marginRatio = (viewportWidth.value - spec.maxWidth.value) / viewportWidth.value
            assertTrue(
                "Expected >= 15% total viewport margin at $viewportWidth, got $marginRatio",
                marginRatio >= 0.15f - 0.001f,
            )
        }

        // Wide tablet (840..1023.dp) -> two-column TRAILING_SIDE_SHEET capped at min(680.dp, 75% viewport)
        val wideCases = listOf(
            840.dp to 630.dp,
            900.dp to 675.dp,
            920.dp to 680.dp,
            1023.dp to 680.dp,
        )
        for ((viewportWidth, expectedWidth) in wideCases) {
            val spec = resolveAdaptiveSheetSpec(viewportWidth, AdaptiveSheetArchetype.CREATIVE_STUDIO)
            assertEquals("Expected TRAILING_SIDE_SHEET at $viewportWidth", AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, spec.presentation)
            assertEquals("Expected $expectedWidth maxWidth at $viewportWidth", expectedWidth, spec.maxWidth)
            assertTrue("Expected twoColumn=true at $viewportWidth", spec.twoColumn)
            val leadingClearanceRatio = (viewportWidth.value - spec.maxWidth.value) / viewportWidth.value
            assertTrue(
                "Expected >= 25% leading viewport clearance at $viewportWidth, got $leadingClearanceRatio",
                leadingClearanceRatio >= 0.25f - 0.001f,
            )
        }

        // Desktop / large tablet (>= 1024.dp) -> two-column CENTERED_MODAL at 860.dp
        for (viewportWidth in listOf(1024.dp, 1280.dp)) {
            val spec = resolveAdaptiveSheetSpec(viewportWidth, AdaptiveSheetArchetype.CREATIVE_STUDIO)
            assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, spec.presentation)
            assertEquals(860.dp, spec.maxWidth)
            assertTrue(spec.twoColumn)
        }
    }

    @Test
    fun creativeStudioSheetPreservesCompactHeightFoldableClampingAndPeerArchetypes() {
        // Compact height (< 480.dp) stays BOTTOM_SHEET single-column across all widths
        for (viewportWidth in listOf(600.dp, 720.dp, 840.dp, 1024.dp)) {
            val compact = resolveAdaptiveSheetSpec(
                windowWidthDp = viewportWidth,
                archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                windowHeightDp = 412.dp,
            )
            assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, compact.presentation)
            assertEquals(Dp.Unspecified, compact.maxWidth)
            assertFalse(compact.twoColumn)
        }

        // Separating foldable safePaneWidthDp clamps width and disables twoColumn when < 600.dp
        val foldable840 = resolveAdaptiveSheetSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            safePaneWidthDp = 410.dp,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, foldable840.presentation)
        assertEquals(410.dp, foldable840.maxWidth)
        assertFalse(foldable840.twoColumn)

        val foldable1024 = resolveAdaptiveSheetSpec(
            windowWidthDp = 1024.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            safePaneWidthDp = 504.dp,
        )
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, foldable1024.presentation)
        assertEquals(504.dp, foldable1024.maxWidth)
        assertFalse(foldable1024.twoColumn)

        // Press reading measure (520.dp) clamps CONTENT_READER at 1024dp without clamping CREATIVE_STUDIO
        val pressMeasure = LayoutPacks.PRESS.look.measure
        assertEquals(520.dp, pressMeasure)
        assertEquals(
            520.dp,
            resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.CONTENT_READER, lookMeasure = pressMeasure).maxWidth,
        )
        assertEquals(
            630.dp,
            resolveAdaptiveSheetSpec(840.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO, lookMeasure = pressMeasure).maxWidth,
        )
        assertEquals(
            860.dp,
            resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO, lookMeasure = pressMeasure).maxWidth,
        )

        // WORLD_HUD_DRAWER remains 340dp on tablets and 360dp on desktop
        assertEquals(340.dp, resolveAdaptiveSheetSpec(840.dp, AdaptiveSheetArchetype.WORLD_HUD_DRAWER).maxWidth)
        assertEquals(360.dp, resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.WORLD_HUD_DRAWER).maxWidth)
    }

    @Test
    fun safePaneHeightBelowCompactThresholdFallsBackToBottomSheetAcrossArchetypes() {
        val archetypes = listOf(
            AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
            AdaptiveSheetArchetype.CONTENT_READER,
            AdaptiveSheetArchetype.CREATIVE_STUDIO,
        )
        for (archetype in archetypes) {
            for ((windowWidth, windowHeight) in listOf(600.dp to 720.dp, 720.dp to 840.dp, 1024.dp to 840.dp)) {
                val tabletop = resolveAdaptiveSheetSpec(
                    windowWidthDp = windowWidth,
                    archetype = archetype,
                    windowHeightDp = windowHeight,
                    safePaneWidthDp = windowWidth,
                    safePaneHeightDp = 340.dp,
                )
                assertEquals(
                    "Expected BOTTOM_SHEET for $archetype at ${windowWidth}x$windowHeight with 340dp safe pane",
                    AdaptiveSheetPresentation.BOTTOM_SHEET,
                    tabletop.presentation,
                )
                assertEquals(Dp.Unspecified, tabletop.maxWidth)
                assertFalse(tabletop.twoColumn)
            }
        }

        // Tall safe pane height (>= 480.dp) preserves adaptive presentation and BOOK width clamping
        val tallStudio = resolveAdaptiveSheetSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            windowHeightDp = 960.dp,
            safePaneWidthDp = 410.dp,
            safePaneHeightDp = 480.dp,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tallStudio.presentation)
        assertEquals(410.dp, tallStudio.maxWidth)
        assertFalse(tallStudio.twoColumn)

        // Unspecified or non-positive safePaneHeightDp falls back to windowHeightDp
        val zeroSafeHeight = resolveAdaptiveSheetSpec(
            windowWidthDp = 720.dp,
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            windowHeightDp = 840.dp,
            safePaneHeightDp = 0.dp,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, zeroSafeHeight.presentation)
        assertEquals(480.dp, zeroSafeHeight.maxWidth)
    }
}

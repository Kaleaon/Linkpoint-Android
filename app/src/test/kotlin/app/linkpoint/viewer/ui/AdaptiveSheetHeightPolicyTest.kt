package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure JVM unit tests for [resolveAdaptiveSheetBodyHeightPolicy] and
 * [resolveAdaptiveSheetListSizingMode] across all [AdaptiveSheetPresentation] values and
 * unified-scroll fallback states.
 */
class AdaptiveSheetHeightPolicyTest {

    @Test
    fun trailingSideSheetFillsMaxHeightWhenUnifiedScrollIsInactive() {
        val policy = resolveAdaptiveSheetBodyHeightPolicy(
            presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
            unifiedScroll = false,
            windowHeight = 1280.dp,
            maxHeight = 620.dp,
        )

        assertEquals(AdaptiveSheetBodyHeightMode.FILL_MAX_HEIGHT, policy.mode)
        assertEquals(Dp.Unspecified, policy.effectiveMaxHeight)
        assertEquals(
            AdaptiveSheetListSizingMode.FILL_WEIGHT,
            resolveAdaptiveSheetListSizingMode(
                presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                unifiedScroll = false,
            ),
        )
    }

    @Test
    fun centeredModalOmitsViewportBoundedClampWhenUnifiedScrollIsInactive() {
        val policy = resolveAdaptiveSheetBodyHeightPolicy(
            presentation = AdaptiveSheetPresentation.CENTERED_MODAL,
            unifiedScroll = false,
            windowHeight = 800.dp,
            maxHeight = 600.dp,
        )

        assertEquals(AdaptiveSheetBodyHeightMode.UNBOUNDED_MODAL, policy.mode)
        assertEquals(Dp.Unspecified, policy.effectiveMaxHeight)
        assertEquals(
            AdaptiveSheetListSizingMode.WRAP_WEIGHT,
            resolveAdaptiveSheetListSizingMode(
                presentation = AdaptiveSheetPresentation.CENTERED_MODAL,
                unifiedScroll = false,
            ),
        )
    }

    @Test
    fun bottomSheetClampsToViewportFractionMaxHeightAnd240dpFloor() {
        val standardPhone = resolveAdaptiveSheetBodyHeightPolicy(
            presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
            unifiedScroll = false,
            windowHeight = 640.dp,
            maxHeight = 620.dp,
            maxViewportHeightFraction = 0.85f,
        )
        assertEquals(AdaptiveSheetBodyHeightMode.BOUNDED_BOTTOM_SHEET, standardPhone.mode)
        assertEquals(544.dp, standardPhone.effectiveMaxHeight)

        val tallPhoneCappedAtMaxHeight = resolveAdaptiveSheetBodyHeightPolicy(
            presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
            unifiedScroll = false,
            windowHeight = 1000.dp,
            maxHeight = 620.dp,
            maxViewportHeightFraction = 0.85f,
        )
        assertEquals(AdaptiveSheetBodyHeightMode.BOUNDED_BOTTOM_SHEET, tallPhoneCappedAtMaxHeight.mode)
        assertEquals(620.dp, tallPhoneCappedAtMaxHeight.effectiveMaxHeight)

        val shortLandscapeFloor = resolveAdaptiveSheetBodyHeightPolicy(
            presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
            unifiedScroll = false,
            windowHeight = 250.dp,
            maxHeight = 620.dp,
            maxViewportHeightFraction = 0.85f,
        )
        assertEquals(AdaptiveSheetBodyHeightMode.BOUNDED_BOTTOM_SHEET, shortLandscapeFloor.mode)
        assertEquals(240.dp, shortLandscapeFloor.effectiveMaxHeight)

        val unknownWindowHeightFallback = resolveAdaptiveSheetBodyHeightPolicy(
            presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
            unifiedScroll = false,
            windowHeight = 0.dp,
            maxHeight = 760.dp,
        )
        assertEquals(AdaptiveSheetBodyHeightMode.BOUNDED_BOTTOM_SHEET, unknownWindowHeightFallback.mode)
        assertEquals(760.dp, unknownWindowHeightFallback.effectiveMaxHeight)

        assertEquals(
            AdaptiveSheetListSizingMode.BOUNDED_HEIGHT_CAP,
            resolveAdaptiveSheetListSizingMode(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                unifiedScroll = false,
            ),
        )
    }

    @Test
    fun unifiedScrollAlwaysFallsBackToBoundedHeightAcrossAllPresentations() {
        for (presentation in AdaptiveSheetPresentation.entries) {
            val policy = resolveAdaptiveSheetBodyHeightPolicy(
                presentation = presentation,
                unifiedScroll = true,
                windowHeight = 360.dp,
                maxHeight = 620.dp,
                maxViewportHeightFraction = 0.85f,
            )
            assertEquals(
                "Expected BOUNDED_BOTTOM_SHEET under unifiedScroll for $presentation",
                AdaptiveSheetBodyHeightMode.BOUNDED_BOTTOM_SHEET,
                policy.mode,
            )
            assertEquals(306.dp, policy.effectiveMaxHeight)
            assertEquals(
                "Expected BOUNDED_HEIGHT_CAP under unifiedScroll for $presentation",
                AdaptiveSheetListSizingMode.BOUNDED_HEIGHT_CAP,
                resolveAdaptiveSheetListSizingMode(
                    presentation = presentation,
                    unifiedScroll = true,
                ),
            )
        }
    }

    @Test
    fun dialogListSizingModeUsesWrapWeightWhenUnifiedScrollInactiveAndSafeFallbackWhenActive() {
        assertEquals(
            AdaptiveDialogListSizingMode.WRAP_WEIGHT,
            resolveAdaptiveDialogListSizingMode(unifiedScroll = false),
        )
        assertEquals(
            AdaptiveDialogListSizingMode.UNIFIED_SCROLL_SAFE,
            resolveAdaptiveDialogListSizingMode(unifiedScroll = true),
        )
    }

    @Test
    fun adaptiveViewportMaxHeightScalesAcrossCompactPortraitTabletAndFallback() {
        val compactLandscape = resolveAdaptiveViewportMaxHeight(
            windowHeight = 360.dp,
            viewportFraction = 0.50f,
            minHeight = 140.dp,
            maxHeight = 560.dp,
        )
        assertEquals(180.dp, compactLandscape)

        val shortLandscapeFloor = resolveAdaptiveViewportMaxHeight(
            windowHeight = 240.dp,
            viewportFraction = 0.45f,
            minHeight = 140.dp,
            maxHeight = 560.dp,
        )
        assertEquals(140.dp, shortLandscapeFloor)

        val tinyViewportNeverExceedsWindowHeight = resolveAdaptiveViewportMaxHeight(
            windowHeight = 110.dp,
            viewportFraction = 0.55f,
            minHeight = 140.dp,
            maxHeight = 560.dp,
        )
        assertEquals(110.dp, tinyViewportNeverExceedsWindowHeight)

        val portraitPhone = resolveAdaptiveViewportMaxHeight(
            windowHeight = 891.dp,
            viewportFraction = 0.50f,
            minHeight = 140.dp,
            maxHeight = 560.dp,
        )
        assertEquals(445.5.dp, portraitPhone)

        val tabletExpanded = resolveAdaptiveViewportMaxHeight(
            windowHeight = 800.dp,
            viewportFraction = 0.65f,
            minHeight = 140.dp,
            maxHeight = 560.dp,
        )
        assertEquals(520.dp, tabletExpanded)

        val tallTabletCappedAtMaxHeight = resolveAdaptiveViewportMaxHeight(
            windowHeight = 1200.dp,
            viewportFraction = 0.65f,
            minHeight = 140.dp,
            maxHeight = 560.dp,
        )
        assertEquals(560.dp, tallTabletCappedAtMaxHeight)

        val zeroHeightFallback = resolveAdaptiveViewportMaxHeight(
            windowHeight = 0.dp,
            minHeight = 140.dp,
            maxHeight = 560.dp,
            fallbackMaxHeight = 320.dp,
        )
        assertEquals(320.dp, zeroHeightFallback)

        val unspecifiedHeightFallback = resolveAdaptiveViewportMaxHeight(
            windowHeight = Dp.Unspecified,
            minHeight = 140.dp,
            maxHeight = 560.dp,
            fallbackMaxHeight = 420.dp,
        )
        assertEquals(420.dp, unspecifiedHeightFallback)
    }

    @Test
    fun adaptiveSheetFillHeightExpandsToFullHeightOnCompactViewportOrVisibleIme() {
        // Landscape 640x360dp (< COMPACT_HEIGHT_MIN_DP = 480dp): always expands to 1.0f.
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeight = 360.dp,
                isImeVisible = false,
            ),
        )
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.88f,
                windowHeight = 479.dp,
                isImeVisible = false,
            ),
        )

        // Portrait phone with IME visible: expands to 1.0f so post-IME height is not shrunk.
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeight = 891.dp,
                isImeVisible = true,
            ),
        )
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.88f,
                windowHeight = 891.dp,
                isImeVisible = true,
            ),
        )
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeight = 0.dp,
                isImeVisible = true,
            ),
        )
    }

    @Test
    fun adaptiveSheetFillHeightPreservesPortraitFractionsAndTabletPresentationsWhenImeClosed() {
        // Standard portrait phone (>= 600dp) with IME closed preserves caller fractions.
        assertEquals(
            0.72f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeight = 891.dp,
                isImeVisible = false,
            ),
        )
        assertEquals(
            0.88f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.88f,
                windowHeight = 891.dp,
                isImeVisible = false,
            ),
        )
        assertEquals(
            0.72f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeight = Dp.Unspecified,
                isImeVisible = false,
            ),
        )

        // Mid-compact portrait phone (480dp..599dp, e.g. 320x533dp flip phone) keeps the 0.92f floor.
        assertEquals(
            COMPACT_HEIGHT_SHEET_FRACTION,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeight = 533.dp,
                isImeVisible = false,
            ),
        )

        // Tablet side-sheet and centered-modal always fill 1.0f.
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeight = 1280.dp,
                isImeVisible = false,
            ),
        )
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.CENTERED_MODAL,
                bottomSheetFraction = 0.88f,
                windowHeight = 800.dp,
                isImeVisible = false,
            ),
        )
    }
}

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
    fun adaptiveSheetFillHeightPreservesBottomSheetFractionOnPortraitPhoneWithoutIme() {
        assertEquals(
            0.72f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeightDp = 915.dp,
                isImeVisible = false,
            ),
            0.0001f,
        )
        assertEquals(
            0.88f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.88f,
                windowHeightDp = 800.dp,
                isImeVisible = false,
            ),
            0.0001f,
        )
    }

    @Test
    fun adaptiveSheetFillHeightExpandsToFullHeightOnCompactLandscapePhone() {
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeightDp = 360.dp,
                isImeVisible = false,
            ),
            0.0001f,
        )
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.88f,
                windowHeightDp = 479.dp,
                isImeVisible = false,
            ),
            0.0001f,
        )
    }

    @Test
    fun adaptiveSheetFillHeightExpandsToFullHeightWhenImeIsVisibleEvenOnTallPortrait() {
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeightDp = 915.dp,
                isImeVisible = true,
            ),
            0.0001f,
        )
        assertEquals(
            1f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.88f,
                windowHeightDp = 360.dp,
                isImeVisible = true,
            ),
            0.0001f,
        )
    }

    @Test
    fun adaptiveSheetFillHeightPreservesFractionAtThresholdAndUnspecifiedHeightsWithoutIme() {
        assertEquals(
            0.72f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.72f,
                windowHeightDp = 480.dp,
                isImeVisible = false,
            ),
            0.0001f,
        )
        assertEquals(
            0.88f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.88f,
                windowHeightDp = 0.dp,
                isImeVisible = false,
            ),
            0.0001f,
        )
        assertEquals(
            0.88f,
            resolveAdaptiveSheetFillHeightFraction(
                presentation = AdaptiveSheetPresentation.BOTTOM_SHEET,
                bottomSheetFraction = 0.88f,
                windowHeightDp = Dp.Unspecified,
                isImeVisible = false,
            ),
            0.0001f,
        )
    }

    @Test
    fun adaptiveSheetFillHeightAlwaysReturnsFullHeightForSideSheetAndCenteredModal() {
        for (presentation in listOf(
            AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
            AdaptiveSheetPresentation.CENTERED_MODAL,
        )) {
            assertEquals(
                1f,
                resolveAdaptiveSheetFillHeightFraction(
                    presentation = presentation,
                    bottomSheetFraction = 0.72f,
                    windowHeightDp = 1280.dp,
                    isImeVisible = false,
                ),
                0.0001f,
            )
            assertEquals(
                1f,
                resolveAdaptiveSheetFillHeightFraction(
                    presentation = presentation,
                    bottomSheetFraction = 0.72f,
                    windowHeightDp = 360.dp,
                    isImeVisible = true,
                ),
                0.0001f,
            )
        }
    }
}

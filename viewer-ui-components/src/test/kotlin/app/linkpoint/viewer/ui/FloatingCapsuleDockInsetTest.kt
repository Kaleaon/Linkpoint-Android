package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FloatingCapsuleDockInsetTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveFloatingCapsuleDockHorizontalInset_matchesPolished58dpClearanceAcrossDensities() {
        val compactTokens = LookResolver.densityTokensFor(DensityProfile.COMPACT)
        val standardTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val comfortableTokens = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        val compactInset = resolveFloatingCapsuleDockHorizontalInset(
            dockBarHeight = 58.dp,
            tabVerticalPadding = compactTokens.microSpacing,
            dockVerticalPadding = compactTokens.microSpacing,
            labelLineHeight = 16.dp,
            minHorizontalPadding = compactTokens.microSpacing,
            iconSize = 20.dp,
            iconLabelSpacing = 2.dp,
        )
        assertEquals(19.dp, compactInset)

        val standardInset = resolveFloatingCapsuleDockHorizontalInset(
            dockBarHeight = 58.dp,
            tabVerticalPadding = standardTokens.microSpacing,
            dockVerticalPadding = standardTokens.microSpacing,
            labelLineHeight = 16.dp,
            minHorizontalPadding = standardTokens.microSpacing,
            iconSize = 20.dp,
            iconLabelSpacing = 2.dp,
        )
        assertEquals(15.dp, standardInset)

        val comfortableInset = resolveFloatingCapsuleDockHorizontalInset(
            dockBarHeight = 58.dp,
            tabVerticalPadding = comfortableTokens.microSpacing,
            dockVerticalPadding = comfortableTokens.microSpacing,
            labelLineHeight = 16.dp,
            minHorizontalPadding = comfortableTokens.microSpacing,
            iconSize = 20.dp,
            iconLabelSpacing = 2.dp,
        )
        assertTrue(
            "Comfortable inset ($comfortableInset) must meet >= 12.dp minimum at 58.dp dock height",
            comfortableInset >= 12.dp,
        )
        assertEquals(
            LookResolver.resolveCapsuleEndcapHorizontalInset(
                barHeight = 62.dp,
                verticalPadding = comfortableTokens.microSpacing,
            ),
            comfortableInset,
        )
    }

    @Test
    fun resolveFloatingCapsuleDockHorizontalInset_scalesUpWithFontScaleAndMeasuredHeight() {
        val standardTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val inset1x = resolveFloatingCapsuleDockHorizontalInset(
            dockBarHeight = 58.dp,
            tabVerticalPadding = standardTokens.microSpacing,
            dockVerticalPadding = standardTokens.microSpacing,
            labelLineHeight = 16.dp,
            minHorizontalPadding = standardTokens.microSpacing,
            iconSize = 20.dp,
            iconLabelSpacing = 2.dp,
        )
        val inset15x = resolveFloatingCapsuleDockHorizontalInset(
            dockBarHeight = 58.dp,
            tabVerticalPadding = standardTokens.microSpacing,
            dockVerticalPadding = standardTokens.microSpacing,
            labelLineHeight = 24.dp,
            minHorizontalPadding = standardTokens.microSpacing,
            iconSize = 20.dp,
            iconLabelSpacing = 2.dp,
        )
        val inset2x = resolveFloatingCapsuleDockHorizontalInset(
            dockBarHeight = 58.dp,
            tabVerticalPadding = standardTokens.microSpacing,
            dockVerticalPadding = standardTokens.microSpacing,
            labelLineHeight = 32.dp,
            minHorizontalPadding = standardTokens.microSpacing,
            iconSize = 20.dp,
            iconLabelSpacing = 2.dp,
        )
        val insetMeasuredTaller = resolveFloatingCapsuleDockHorizontalInset(
            dockBarHeight = 58.dp,
            tabVerticalPadding = standardTokens.microSpacing,
            dockVerticalPadding = standardTokens.microSpacing,
            labelLineHeight = 16.dp,
            minHorizontalPadding = standardTokens.microSpacing,
            measuredDockHeight = 76.dp,
            iconSize = 20.dp,
            iconLabelSpacing = 2.dp,
        )

        assertTrue("1.5x inset ($inset15x) should exceed 1.0x inset ($inset1x)", inset15x > inset1x)
        assertTrue("2.0x inset ($inset2x) should exceed 1.5x inset ($inset15x)", inset2x > inset15x)
        assertEquals(
            LookResolver.resolveCapsuleEndcapHorizontalInset(
                barHeight = 76.dp,
                verticalPadding = standardTokens.microSpacing,
            ),
            insetMeasuredTaller,
        )
    }

    @Test
    fun shouldPreferNonScrollFloatingDock_deductsResolvedCapsuleEndcapInsets() {
        val standardTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val polishedInset = resolveFloatingCapsuleDockHorizontalInset(
            dockBarHeight = 58.dp,
            tabVerticalPadding = standardTokens.microSpacing,
            dockVerticalPadding = standardTokens.microSpacing,
            labelLineHeight = 16.dp,
            minHorizontalPadding = standardTokens.microSpacing,
            iconSize = 20.dp,
            iconLabelSpacing = 2.dp,
        )
        val polishedPadding = PaddingValues(
            horizontal = polishedInset,
            vertical = standardTokens.microSpacing,
        )

        // 360dp phone -> 336dp inner dock - 30dp capsule insets - 20dp gaps = 286dp / 6 = 47.67dp (< 48dp).
        assertFalse(
            "Polished 360dp dock must switch to scrollable when capsule insets narrow equal slots below 48dp",
            shouldPreferNonScrollFloatingDock(
                bookDockWidthDp = null,
                dockAvailableWidthDp = 336.dp,
                contentPadding = polishedPadding,
                layoutDirection = LayoutDirection.Ltr,
                interTabSpacing = standardTokens.microArrangement.spacing,
                itemCount = 6,
                minTouchTarget = standardTokens.minTouchTarget,
            ),
        )

        // 390dp phone -> 366dp inner dock - 30dp capsule insets - 20dp gaps = 316dp / 6 = 52.67dp (>= 48dp).
        assertTrue(
            "Polished 390dp dock can stay non-scrollable when capsule insets still leave >= 48dp equal slots",
            shouldPreferNonScrollFloatingDock(
                bookDockWidthDp = null,
                dockAvailableWidthDp = 366.dp,
                contentPadding = polishedPadding,
                layoutDirection = LayoutDirection.Ltr,
                interTabSpacing = standardTokens.microArrangement.spacing,
                itemCount = 6,
                minTouchTarget = standardTokens.minTouchTarget,
            ),
        )
    }

    @Test
    fun hasMeasuredAdaptiveNavBarOverflow_handlesBoundaryStates() {
        assertFalse(hasMeasuredAdaptiveNavBarOverflow(isScrollable = false, maxScrollValue = 48))
        assertFalse(hasMeasuredAdaptiveNavBarOverflow(isScrollable = true, maxScrollValue = 0))
        assertFalse(hasMeasuredAdaptiveNavBarOverflow(isScrollable = true, maxScrollValue = -1))
        assertFalse(hasMeasuredAdaptiveNavBarOverflow(isScrollable = true, maxScrollValue = Int.MAX_VALUE))
        assertTrue(hasMeasuredAdaptiveNavBarOverflow(isScrollable = true, maxScrollValue = 1))
        assertTrue(hasMeasuredAdaptiveNavBarOverflow(isScrollable = true, maxScrollValue = Int.MAX_VALUE - 1))
    }

    @Test
    fun resolveAdaptiveNavBarScrollContentPadding_deductsInsetOnlyWhenOverflowActive() {
        val capsulePadding = PaddingValues(horizontal = 15.dp, vertical = 6.dp)

        // Inactive overflow preserves full capsule endcap padding.
        val inactive = resolveAdaptiveNavBarScrollContentPadding(
            contentPadding = capsulePadding,
            layoutDirection = LayoutDirection.Ltr,
            hasMeasuredOverflow = false,
            overflowChevronInset = 15.dp,
        )
        assertEquals(capsulePadding, inactive)

        // Non-capsule bars with 0.dp or negative chevron inset preserve contentPadding unchanged.
        val nonCapsule = resolveAdaptiveNavBarScrollContentPadding(
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            layoutDirection = LayoutDirection.Ltr,
            hasMeasuredOverflow = true,
            overflowChevronInset = 0.dp,
        )
        assertEquals(8.dp, nonCapsule.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(8.dp, nonCapsule.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(4.dp, nonCapsule.calculateTopPadding())
        assertEquals(4.dp, nonCapsule.calculateBottomPadding())

        // Active overflow with matching capsule endcap inset deducts horizontal inset to 0.dp while preserving vertical padding.
        val activeMatching = resolveAdaptiveNavBarScrollContentPadding(
            contentPadding = capsulePadding,
            layoutDirection = LayoutDirection.Ltr,
            hasMeasuredOverflow = true,
            overflowChevronInset = 15.dp,
        )
        assertEquals(0.dp, activeMatching.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, activeMatching.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(6.dp, activeMatching.calculateTopPadding())
        assertEquals(6.dp, activeMatching.calculateBottomPadding())

        // Asymmetric padding with larger horizontal padding retains only the remainder above inset, and clamps smaller side at 0.dp in RTL too.
        val asymmetric = PaddingValues(start = 20.dp, top = 4.dp, end = 10.dp, bottom = 8.dp)
        val activeRtl = resolveAdaptiveNavBarScrollContentPadding(
            contentPadding = asymmetric,
            layoutDirection = LayoutDirection.Rtl,
            hasMeasuredOverflow = true,
            overflowChevronInset = 15.dp,
        )
        assertEquals(5.dp, activeRtl.calculateStartPadding(LayoutDirection.Rtl))
        assertEquals(0.dp, activeRtl.calculateEndPadding(LayoutDirection.Rtl))
        assertEquals(4.dp, activeRtl.calculateTopPadding())
        assertEquals(8.dp, activeRtl.calculateBottomPadding())
    }
}

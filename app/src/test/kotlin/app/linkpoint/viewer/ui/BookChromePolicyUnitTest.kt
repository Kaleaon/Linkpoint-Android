package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.ui.components.shouldScrollSegmentedSubViewBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for shared foldable book-posture floating-chrome safe-area and
 * leading-pane canopy width resolvers in [ShellChromePrimitives.kt].
 */
class BookChromePolicyUnitTest {

    @Test
    fun coveredSafeAreaSides_flatFloatingTopAndBottom_consumesTopAndBottom() {
        val sides = resolveFloatingChromeCoveredSafeAreaSides(
            hasTopOverlayInset = true,
            hasBottomOverlayInset = true,
            hasStartOverlayInset = false,
            topCoversLeadingPaneOnly = false,
            bottomCoversLeadingPaneOnly = false,
        )
        assertEquals(WindowInsetsSides.Top + WindowInsetsSides.Bottom, sides)
    }

    @Test
    fun coveredSafeAreaSides_bookLeadingPaneTopAndBottom_excludesTopAndBottom() {
        val sides = resolveFloatingChromeCoveredSafeAreaSides(
            hasTopOverlayInset = true,
            hasBottomOverlayInset = true,
            hasStartOverlayInset = false,
            topCoversLeadingPaneOnly = true,
            bottomCoversLeadingPaneOnly = true,
        )
        assertNull(sides)
    }

    @Test
    fun coveredSafeAreaSides_wideRailFlat_consumesTopAndStart() {
        val sides = resolveFloatingChromeCoveredSafeAreaSides(
            hasTopOverlayInset = true,
            hasBottomOverlayInset = false,
            hasStartOverlayInset = true,
            topCoversLeadingPaneOnly = false,
            bottomCoversLeadingPaneOnly = false,
        )
        assertEquals(WindowInsetsSides.Top + WindowInsetsSides.Start, sides)
    }

    @Test
    fun coveredSafeAreaSides_wideRailBookLeadingCanopy_consumesStartOnly() {
        val sides = resolveFloatingChromeCoveredSafeAreaSides(
            hasTopOverlayInset = true,
            hasBottomOverlayInset = false,
            hasStartOverlayInset = true,
            topCoversLeadingPaneOnly = true,
            bottomCoversLeadingPaneOnly = false,
        )
        assertEquals(WindowInsetsSides.Start, sides)
    }

    @Test
    fun coveredSafeAreaSides_bottomOnlyDock_flatConsumesBottomAndBookExcludesBottom() {
        assertEquals(
            WindowInsetsSides.Bottom,
            resolveFloatingChromeCoveredSafeAreaSides(
                hasBottomOverlayInset = true,
                bottomCoversLeadingPaneOnly = false,
            ),
        )
        assertNull(
            resolveFloatingChromeCoveredSafeAreaSides(
                hasBottomOverlayInset = true,
                bottomCoversLeadingPaneOnly = true,
            ),
        )
    }

    @Test
    fun coveredSafeAreaSides_noActiveInsets_returnsNull() {
        assertNull(
            resolveFloatingChromeCoveredSafeAreaSides(
                hasTopOverlayInset = false,
                hasBottomOverlayInset = false,
                hasStartOverlayInset = false,
                topCoversLeadingPaneOnly = false,
                bottomCoversLeadingPaneOnly = false,
            ),
        )
    }

    @Test
    fun bookLeadingPaneCanopyMaxWidth_nullBookWidth_returnsNull() {
        assertNull(
            resolveBookLeadingPaneCanopyMaxWidth(
                bookLeadingPaneWidthDp = null,
                useStartRail = false,
                startRailWidthDp = 84.dp,
            ),
        )
        assertNull(
            resolveBookLeadingPaneCanopyMaxWidth(
                bookLeadingPaneWidthDp = null,
                useStartRail = true,
                startRailWidthDp = 84.dp,
            ),
        )
    }

    @Test
    fun bookLeadingPaneCanopyMaxWidth_compactBookWithoutRail_returnsLeadingPaneWidth() {
        assertEquals(
            352.dp,
            resolveBookLeadingPaneCanopyMaxWidth(
                bookLeadingPaneWidthDp = 352.dp,
                useStartRail = false,
                startRailWidthDp = 84.dp,
            ),
        )
    }

    @Test
    fun bookLeadingPaneCanopyMaxWidth_wideBookWithStartRail_subtractsStartRailAndPadding() {
        assertEquals(
            328.dp,
            resolveBookLeadingPaneCanopyMaxWidth(
                bookLeadingPaneWidthDp = 412.dp,
                useStartRail = true,
                startRailWidthDp = 84.dp,
            ),
        )
        assertEquals(
            312.dp,
            resolveBookLeadingPaneCanopyMaxWidth(
                bookLeadingPaneWidthDp = 412.dp,
                useStartRail = true,
                startRailWidthDp = 84.dp,
                horizontalPadding = 16.dp,
            ),
        )
    }

    @Test
    fun bookLeadingPaneCanopyMaxWidth_clampsNegativeRemainingWidthToZero() {
        assertEquals(
            0.dp,
            resolveBookLeadingPaneCanopyMaxWidth(
                bookLeadingPaneWidthDp = 64.dp,
                useStartRail = true,
                startRailWidthDp = 84.dp,
                horizontalPadding = 16.dp,
            ),
        )
    }

    @Test
    fun bookLeadingTopBarSafeAreaSides_withStartRail_appliesTopOnlyAndOmitsStartAndEnd() {
        assertEquals(
            WindowInsetsSides.Top,
            resolveBookLeadingTopBarSafeAreaSides(useStartRail = true),
        )
    }

    @Test
    fun bookLeadingTopBarSafeAreaSides_withoutStartRail_appliesTopAndStartAndOmitsEnd() {
        assertEquals(
            WindowInsetsSides.Top + WindowInsetsSides.Start,
            resolveBookLeadingTopBarSafeAreaSides(useStartRail = false),
        )
    }

    @Test
    fun orbitalWideCanopyMaxWidth_bookPostureCollapsedOrOpen_clampsToLeadingPane() {
        assertEquals(
            316.dp,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.NONE,
                viewportWidthDp = 840.dp,
                startInset = 80.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = false,
                bookLeadingPaneWidthDp = 412.dp,
            ),
        )
        assertEquals(
            316.dp,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.BOOK,
                viewportWidthDp = 840.dp,
                startInset = 80.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
                bookLeadingPaneWidthDp = 412.dp,
            ),
        )
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.NONE,
                viewportWidthDp = 1200.dp,
                startInset = 80.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = false,
                bookLeadingPaneWidthDp = 580.dp,
            ),
        )
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.NONE,
                viewportWidthDp = 840.dp,
                startInset = 80.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = false,
                bookLeadingPaneWidthDp = null,
            ),
        )
    }

    @Test
    fun resolveHorizontalSplitLeadingPaneWidthDp_bookHingeTakesPrecedenceEvenWhenClosed() {
        assertEquals(
            412.dp,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.NONE,
                isSplitCockpitOpen = false,
                containerWidthDp = 840.dp,
                bookLeadingPaneWidthDp = 412.dp,
            ),
        )
        assertEquals(
            412.dp,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.BOOK,
                isSplitCockpitOpen = true,
                containerWidthDp = 840.dp,
                bookLeadingPaneWidthDp = 412.dp,
                dividerWidthDp = 1.dp,
            ),
        )
    }

    @Test
    fun resolveHorizontalSplitLeadingPaneWidthDp_wideHorizontalUsesBoundedSecondaryWidth() {
        // 840dp clamps 36% (302.4dp) up to 320dp secondary -> 520dp leading.
        assertEquals(
            520f,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 840.dp,
            )!!.value,
            0.01f,
        )
        // 1024dp uses 36% (368.64dp) secondary -> 655.36dp leading.
        assertEquals(
            (1024f * 0.64f),
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 1024.dp,
            )!!.value,
            0.01f,
        )
        assertEquals(
            (1023f * 0.64f),
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 1024.dp,
                dividerWidthDp = 1.dp,
            )!!.value,
            0.01f,
        )
        // 1280dp (1279dp after 1dp divider) caps secondary at 420dp -> 859dp leading.
        assertEquals(
            1279f - ADAPTIVE_SPLIT_MAX_PANE_WIDTH_DP,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 1280.dp,
                dividerWidthDp = 1.dp,
            )!!.value,
            0.01f,
        )
        // 1440dp (1439dp after 1dp divider) caps secondary at 420dp -> 1019dp leading.
        assertEquals(
            1439f - ADAPTIVE_SPLIT_MAX_PANE_WIDTH_DP,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 1440.dp,
                dividerWidthDp = 1.dp,
            )!!.value,
            0.01f,
        )
    }

    @Test
    fun resolveHorizontalSplitLeadingPaneWidthDp_bookFallbackUsesHalfWidthWhenNoHinge() {
        assertEquals(
            420.dp,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.BOOK,
                isSplitCockpitOpen = true,
                containerWidthDp = 840.dp,
                bookLeadingPaneWidthDp = null,
            ),
        )
    }

    @Test
    fun resolveWideHorizontalPostRailLeadingPaneWidthDp_computesBoundedWidthAndGuardsEdgeCases() {
        // 1280dp with 1dp divider and 84dp start inset -> 1195dp unobstructed -> secondary caps at 420dp -> leading = 859dp.
        assertEquals(
            1280f - 1f - ADAPTIVE_SPLIT_MAX_PANE_WIDTH_DP,
            resolveWideHorizontalPostRailLeadingPaneWidthDp(
                containerWidthDp = 1280f,
                dividerWidthDp = 1f,
                floatingStartInsetDp = 84f,
            ),
            0.001f,
        )
        // 1280dp with 108dp start inset (no divider) -> 1172dp unobstructed -> secondary caps at 420dp -> leading = 860dp.
        assertEquals(
            860f,
            resolveWideHorizontalPostRailLeadingPaneWidthDp(
                containerWidthDp = 1280f,
                dividerWidthDp = 0f,
                floatingStartInsetDp = 108f,
            ),
            0.001f,
        )
        // Zero inset matches uncompensated (W - D) - 420dp at 1280dp.
        assertEquals(
            1279f - ADAPTIVE_SPLIT_MAX_PANE_WIDTH_DP,
            resolveWideHorizontalPostRailLeadingPaneWidthDp(
                containerWidthDp = 1280f,
                dividerWidthDp = 1f,
                floatingStartInsetDp = 0f,
            ),
            0.001f,
        )
        // Negative, out-of-range, or non-finite start inset falls back to uncompensated bounded width.
        for (badInset in listOf(-12f, 1279f, 1400f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(
                "Expected uncompensated bounded fallback for inset=$badInset",
                1279f - ADAPTIVE_SPLIT_MAX_PANE_WIDTH_DP,
                resolveWideHorizontalPostRailLeadingPaneWidthDp(
                    containerWidthDp = 1280f,
                    dividerWidthDp = 1f,
                    floatingStartInsetDp = badInset,
                ),
                0.001f,
            )
        }
        // Non-finite or non-positive container widths and dividers >= container width return 0f.
        for (badWidth in listOf(0f, -100f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(
                0f,
                resolveWideHorizontalPostRailLeadingPaneWidthDp(
                    containerWidthDp = badWidth,
                    dividerWidthDp = 1f,
                    floatingStartInsetDp = 84f,
                ),
                0.001f,
            )
        }
        assertEquals(
            0f,
            resolveWideHorizontalPostRailLeadingPaneWidthDp(
                containerWidthDp = 100f,
                dividerWidthDp = 120f,
                floatingStartInsetDp = 20f,
            ),
            0.001f,
        )
        // Non-finite or negative divider is coerced to 0f.
        assertEquals(
            1280f - ADAPTIVE_SPLIT_MAX_PANE_WIDTH_DP,
            resolveWideHorizontalPostRailLeadingPaneWidthDp(
                containerWidthDp = 1280f,
                dividerWidthDp = Float.NaN,
                floatingStartInsetDp = 84f,
            ),
            0.001f,
        )
    }

    @Test
    fun resolveHorizontalSplitLeadingPaneWidthDp_wideHorizontalCompensatesFloatingStartInsetAndGuardsEdgeCases() {
        for (insetDp in listOf(84f, 120f, 156f)) {
            val expected = resolveWideHorizontalSplitGeometry(
                containerWidthDp = 1280f,
                floatingStartInsetDp = insetDp,
                dividerWidthDp = 1f,
            ).primaryWidthDp
            val actual = resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 1280.dp,
                dividerWidthDp = 1.dp,
                floatingStartInsetDp = insetDp.dp,
            )
            assertEquals(expected, actual!!.value, 0.01f)
        }

        // Inset exceeding available width or non-finite falls back safely to uncompensated bounded width.
        for (badInset in listOf(0.dp, (-16).dp, 1279.dp, 1400.dp, Float.NaN.dp, Float.POSITIVE_INFINITY.dp)) {
            val actual = resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 1280.dp,
                dividerWidthDp = 1.dp,
                floatingStartInsetDp = badInset,
            )
            assertEquals(1279f - ADAPTIVE_SPLIT_MAX_PANE_WIDTH_DP, actual!!.value, 0.01f)
        }

        // BOOK hinge override ignores floatingStartInsetDp and returns hinge width unchanged.
        assertEquals(
            412.dp,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.BOOK,
                isSplitCockpitOpen = true,
                containerWidthDp = 840.dp,
                bookLeadingPaneWidthDp = 412.dp,
                dividerWidthDp = 1.dp,
                floatingStartInsetDp = 84.dp,
            ),
        )

        // BOOK fallback without hinge stays at 50% regardless of floatingStartInsetDp.
        assertEquals(
            420.dp,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.BOOK,
                isSplitCockpitOpen = true,
                containerWidthDp = 840.dp,
                bookLeadingPaneWidthDp = null,
                floatingStartInsetDp = 84.dp,
            ),
        )
    }

    @Test
    fun resolveHorizontalSplitLeadingPaneWidthDp_closedOrNonHorizontalModesReturnNull() {
        assertNull(
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = false,
                containerWidthDp = 1024.dp,
            ),
        )
        for (mode in listOf(
            SplitCockpitMode.NONE,
            SplitCockpitMode.TABLETOP,
            SplitCockpitMode.PORTRAIT_STACKED,
            SplitCockpitMode.DESKTOP_FLOATERS,
        )) {
            assertNull(
                "Expected null for $mode",
                resolveHorizontalSplitLeadingPaneWidthDp(
                    splitMode = mode,
                    isSplitCockpitOpen = true,
                    containerWidthDp = 1280.dp,
                ),
            )
        }
        assertNull(
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = null,
            ),
        )
        assertNull(
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 0.dp,
            ),
        )
    }

    @Test
    fun segmentedSubViewBar_clampedBookWidthExceedingBudget_enablesHorizontalScroll() {
        assertTrue(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 380.dp,
                fontScale = 1.0f,
                panelWidthDp = 380.dp,
                contentWidthBudgetDp = 420.dp,
            ),
        )
        assertFalse(
            shouldScrollSegmentedSubViewBar(
                entryCount = 3,
                explicitScrollable = false,
                segStyle = SegStyle.FILL,
                windowWidthDp = 380.dp,
                fontScale = 1.0f,
                panelWidthDp = 380.dp,
                contentWidthBudgetDp = 300.dp,
            ),
        )
    }
}

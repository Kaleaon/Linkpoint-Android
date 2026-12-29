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
    fun resolveHorizontalSplitLeadingPaneWidthDp_wideHorizontalUses56PercentOfContainerMinusDivider() {
        assertEquals(
            (1024f * SPLIT_COCKPIT_WORLD_WEIGHT).dp,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 1024.dp,
            ),
        )
        assertEquals(
            (1023f * SPLIT_COCKPIT_WORLD_WEIGHT).dp,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 1024.dp,
                dividerWidthDp = 1.dp,
            ),
        )
        assertEquals(
            (1279f * SPLIT_COCKPIT_WORLD_WEIGHT).dp,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 1280.dp,
                dividerWidthDp = 1.dp,
            ),
        )
        assertEquals(
            (1439f * SPLIT_COCKPIT_WORLD_WEIGHT).dp,
            resolveHorizontalSplitLeadingPaneWidthDp(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                isSplitCockpitOpen = true,
                containerWidthDp = 1440.dp,
                dividerWidthDp = 1.dp,
            ),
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

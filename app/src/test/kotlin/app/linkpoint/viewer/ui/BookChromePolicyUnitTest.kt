package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}

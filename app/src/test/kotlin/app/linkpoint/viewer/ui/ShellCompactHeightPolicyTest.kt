package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin unit tests verifying [resolveShellCompactHeightPolicy] across portrait,
 * narrow compact, narrow landscape (`640x360dp`), wide landscape (`800x360dp`), and
 * tablet (`1024x768dp`) viewport classes.
 */
class ShellCompactHeightPolicyTest {

    @Test
    fun portraitPhone360x800_keepsBottomBarAndFullHeader() {
        val policy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 360.dp,
        )

        assertFalse(policy.isCompactHeight)
        assertFalse(policy.useStartRail)
        assertFalse(policy.hideBottomBar)
        assertFalse(policy.collapseHeaderToSingleLine)
        assertFalse(policy.mergeHeaderIntoRail)
    }

    @Test
    fun narrowCompactHeightBelowRailThreshold_collapsesHeaderWithoutSwitchingToRail() {
        for (width in listOf(480.dp, 559.dp)) {
            val policy = resolveShellCompactHeightPolicy(
                isWide = false,
                isCompactHeight = true,
                windowWidthDp = width,
            )

            assertTrue("Expected isCompactHeight for width=$width", policy.isCompactHeight)
            assertFalse("Expected bottom bar retained below 560dp for width=$width", policy.useStartRail)
            assertFalse("Expected bottom bar visible below 560dp for width=$width", policy.hideBottomBar)
            assertTrue("Expected single-line header for width=$width", policy.collapseHeaderToSingleLine)
            assertFalse("Expected top bar not merged for width=$width", policy.mergeHeaderIntoRail)
        }
    }

    @Test
    fun narrowLandscapePhone640x360_switchesToStartRailSuppressesBottomBarAndCollapsesHeader() {
        for (width in listOf(SHELL_COMPACT_HEIGHT_RAIL_MIN_WIDTH, 640.dp)) {
            val policy = resolveShellCompactHeightPolicy(
                isWide = false,
                isCompactHeight = true,
                windowWidthDp = width,
            )

            assertEquals(
                ShellCompactHeightPolicy(
                    isCompactHeight = true,
                    useStartRail = true,
                    hideBottomBar = true,
                    collapseHeaderToSingleLine = true,
                    mergeHeaderIntoRail = false,
                ),
                policy,
            )
        }
    }

    @Test
    fun wideLandscapePhone800x360_mergesHeaderIntoRailAndOmitsTopBar() {
        val policy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = true,
            windowWidthDp = 800.dp,
        )

        assertEquals(
            ShellCompactHeightPolicy(
                isCompactHeight = true,
                useStartRail = true,
                hideBottomBar = true,
                collapseHeaderToSingleLine = false,
                mergeHeaderIntoRail = true,
            ),
            policy,
        )
    }

    @Test
    fun tablet1024x768_keepsStandardWideRailAndFullHeader() {
        val policy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = false,
            windowWidthDp = 1024.dp,
        )

        assertEquals(
            ShellCompactHeightPolicy(
                isCompactHeight = false,
                useStartRail = true,
                hideBottomBar = true,
                collapseHeaderToSingleLine = false,
                mergeHeaderIntoRail = false,
            ),
            policy,
        )
    }

    @Test
    fun keypadActive_keepsBottomTabsAcrossCompactLandscapeAndWideViewports() {
        val narrowLandscape = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 640.dp,
            keypadActive = true,
        )
        assertEquals(
            ShellCompactHeightPolicy(
                isCompactHeight = true,
                useStartRail = false,
                hideBottomBar = false,
                collapseHeaderToSingleLine = true,
                mergeHeaderIntoRail = false,
            ),
            narrowLandscape,
        )

        val wideLandscape = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = true,
            windowWidthDp = 800.dp,
            keypadActive = true,
        )
        assertEquals(
            ShellCompactHeightPolicy(
                isCompactHeight = true,
                useStartRail = false,
                hideBottomBar = false,
                collapseHeaderToSingleLine = true,
                mergeHeaderIntoRail = false,
            ),
            wideLandscape,
        )

        val tablet = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = false,
            windowWidthDp = 1024.dp,
            keypadActive = true,
        )
        assertEquals(
            ShellCompactHeightPolicy(
                isCompactHeight = false,
                useStartRail = false,
                hideBottomBar = false,
                collapseHeaderToSingleLine = false,
                mergeHeaderIntoRail = false,
            ),
            tablet,
        )
    }

    @Test
    fun winampTitlebarHelper_unifiesOnIsCompactHeightFlag() {
        assertFalse(shouldShowWinampTitlebar(isWide = false, isCompactHeight = false, selectedDestination = NavDestination.CHAT))
        assertFalse(shouldShowWinampTitlebar(isWide = true, isCompactHeight = true, selectedDestination = NavDestination.CHAT))
        assertFalse(shouldShowWinampTitlebar(isWide = true, isCompactHeight = false, selectedDestination = NavDestination.WORLD))
        assertTrue(shouldShowWinampTitlebar(isWide = true, isCompactHeight = false, selectedDestination = NavDestination.CHAT))
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.NavChrome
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

    @Test
    fun shouldCollectShellTelemetry_disablesPortraitAndNarrowCompactExceptWinamp() {
        val portraitPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 360.dp,
        )
        assertFalse(shouldCollectShellTelemetry(NavChrome.CYBERPUNK, portraitPolicy))
        assertFalse(shouldCollectShellTelemetry(NavChrome.BOTTOM_DOCK, portraitPolicy))
        assertFalse(shouldCollectShellTelemetry(NavChrome.M3_EXPRESSIVE, portraitPolicy))
        assertTrue(shouldCollectShellTelemetry(NavChrome.WINAMP_CLASSIC, portraitPolicy))

        for (width in listOf(480.dp, 559.dp)) {
            val narrowCompactPolicy = resolveShellCompactHeightPolicy(
                isWide = false,
                isCompactHeight = true,
                windowWidthDp = width,
            )
            assertFalse(
                "Expected Cyberpunk telemetry disabled below 560dp for width=$width",
                shouldCollectShellTelemetry(NavChrome.CYBERPUNK, narrowCompactPolicy),
            )
            assertFalse(
                "Expected non-telemetry shell disabled below 560dp for width=$width",
                shouldCollectShellTelemetry(NavChrome.LEFT_RAIL, narrowCompactPolicy),
            )
        }
    }

    @Test
    fun shouldCollectShellTelemetry_enablesCompactLandscapeCyberpunkRailWithoutWastingOtherShells() {
        for (width in listOf(SHELL_COMPACT_HEIGHT_RAIL_MIN_WIDTH, 640.dp, 719.dp)) {
            val policy = resolveShellCompactHeightPolicy(
                isWide = false,
                isCompactHeight = true,
                windowWidthDp = width,
            )
            assertTrue("Expected start rail at width=$width", policy.useStartRail)
            assertTrue(
                "Expected Cyberpunk telemetry enabled at compact landscape width=$width",
                shouldCollectShellTelemetry(NavChrome.CYBERPUNK, policy),
            )
            assertTrue(
                "Expected Winamp telemetry enabled at compact landscape width=$width",
                shouldCollectShellTelemetry(NavChrome.WINAMP_CLASSIC, policy),
            )
            for (nonTelemetryChrome in listOf(
                NavChrome.BOTTOM_DOCK,
                NavChrome.M3_EXPRESSIVE,
                NavChrome.LEFT_RAIL,
                NavChrome.ORBITAL_HUD,
                NavChrome.PIP_BOY,
            )) {
                assertFalse(
                    "Expected $nonTelemetryChrome telemetry disabled at compact landscape width=$width",
                    shouldCollectShellTelemetry(nonTelemetryChrome, policy),
                )
            }
        }
    }

    @Test
    fun shouldCollectShellTelemetry_enablesCompactHeightBookPostureCyberpunkRailBelow840dp() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 390, top = 0, right = 410, bottom = 500),
            isSeparating = true,
        )
        for (widthDp in listOf(560, 720, 839)) {
            val isWide = shouldUseWideNavChrome(availWidthDp = widthDp.toFloat(), posture = bookPosture)
            assertFalse("Expected book posture below 840dp to keep isWide=false at ${widthDp}dp", isWide)

            val policy = resolveShellCompactHeightPolicy(
                isWide = isWide,
                isCompactHeight = true,
                windowWidthDp = widthDp.dp,
            )
            assertTrue("Expected compact book posture start rail at ${widthDp}dp", policy.useStartRail)
            assertTrue(
                "Expected Cyberpunk telemetry enabled in compact book posture at ${widthDp}dp",
                shouldCollectShellTelemetry(NavChrome.CYBERPUNK, policy),
            )
            assertFalse(
                "Expected unrelated shell telemetry disabled in compact book posture at ${widthDp}dp",
                shouldCollectShellTelemetry(NavChrome.BOTTOM_DOCK, policy),
            )
        }
    }

    @Test
    fun shouldCollectShellTelemetry_handlesWideLandscapeTabletAndDesktopFloaters() {
        val wideLandscapePolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = true,
            windowWidthDp = 800.dp,
        )
        assertTrue(shouldCollectShellTelemetry(NavChrome.CYBERPUNK, wideLandscapePolicy))
        assertTrue(shouldCollectShellTelemetry(NavChrome.WINAMP_CLASSIC, wideLandscapePolicy))
        assertFalse(shouldCollectShellTelemetry(NavChrome.BOTTOM_DOCK, wideLandscapePolicy))

        val tabletPolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = false,
            windowWidthDp = 1024.dp,
        )
        assertTrue(shouldCollectShellTelemetry(NavChrome.CYBERPUNK, tabletPolicy))
        assertTrue(shouldCollectShellTelemetry(NavChrome.WINAMP_CLASSIC, tabletPolicy))
        assertFalse(shouldCollectShellTelemetry(NavChrome.BOTTOM_DOCK, tabletPolicy))
        assertFalse(shouldCollectShellTelemetry(NavChrome.M3_EXPRESSIVE, tabletPolicy))

        for (chrome in listOf(
            NavChrome.BOTTOM_DOCK,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.FRUTIGER_AERO,
            NavChrome.CYBERPUNK,
            NavChrome.WINAMP_CLASSIC,
        )) {
            assertTrue(
                "Expected desktop floaters mode to enable telemetry for $chrome",
                shouldCollectShellTelemetry(
                    navChrome = chrome,
                    compactPolicy = tabletPolicy,
                    desktopModeEnabled = true,
                ),
            )
        }
    }

    @Test
    fun shouldCollectShellTelemetry_disablesAllTelemetryWhenKeypadActive() {
        val compactLandscapeKeypad = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 640.dp,
            keypadActive = true,
        )
        assertFalse(compactLandscapeKeypad.useStartRail)
        assertFalse(
            shouldCollectShellTelemetry(
                navChrome = NavChrome.CYBERPUNK,
                compactPolicy = compactLandscapeKeypad,
                desktopModeEnabled = false,
                keypadActive = true,
            ),
        )
        assertFalse(
            shouldCollectShellTelemetry(
                navChrome = NavChrome.WINAMP_CLASSIC,
                compactPolicy = compactLandscapeKeypad,
                desktopModeEnabled = false,
                keypadActive = true,
            ),
        )

        val wideKeypad = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = false,
            windowWidthDp = 1024.dp,
            keypadActive = true,
        )
        assertFalse(
            shouldCollectShellTelemetry(
                navChrome = NavChrome.CYBERPUNK,
                compactPolicy = wideKeypad,
                desktopModeEnabled = true,
                keypadActive = true,
            ),
        )
    }
}

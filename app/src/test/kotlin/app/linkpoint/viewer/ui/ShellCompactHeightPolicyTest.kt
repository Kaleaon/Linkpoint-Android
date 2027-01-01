package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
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
    fun shouldCollectShellTelemetry_enablesCyberpunkAndWinampOnPortraitAndNarrowCompact() {
        val portraitPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 360.dp,
        )
        assertTrue(shouldCollectShellTelemetry(NavChrome.CYBERPUNK, portraitPolicy))
        assertFalse(shouldCollectShellTelemetry(NavChrome.BOTTOM_DOCK, portraitPolicy))
        assertFalse(shouldCollectShellTelemetry(NavChrome.M3_EXPRESSIVE, portraitPolicy))
        assertTrue(shouldCollectShellTelemetry(NavChrome.WINAMP_CLASSIC, portraitPolicy))

        for (width in listOf(480.dp, 559.dp)) {
            val narrowCompactPolicy = resolveShellCompactHeightPolicy(
                isWide = false,
                isCompactHeight = true,
                windowWidthDp = width,
            )
            assertTrue(
                "Expected Cyberpunk telemetry enabled below 560dp for width=$width",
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
    fun shouldCollectShellTelemetry_suppressesCompactHeightBookPostureCyberpunkRailBelow840dp() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 332, top = 0, right = 341, bottom = 500),
            isSeparating = true,
        )
        for (widthDp in listOf(560, 673, 720, 839)) {
            val isWide = shouldUseWideNavChrome(availWidthDp = widthDp.toFloat(), posture = bookPosture)
            assertFalse("Expected book posture below 840dp to keep isWide=false at ${widthDp}dp", isWide)

            val policy = resolveShellCompactHeightPolicy(
                isWide = isWide,
                isCompactHeight = true,
                windowWidthDp = widthDp.dp,
                posture = bookPosture,
            )
            assertEquals(
                "Expected compact narrow book posture at ${widthDp}dp to suppress start rail and keep bottom bar",
                ShellCompactHeightPolicy(
                    isCompactHeight = true,
                    useStartRail = false,
                    hideBottomBar = false,
                    collapseHeaderToSingleLine = true,
                    mergeHeaderIntoRail = false,
                ),
                policy,
            )
            assertTrue(
                "Expected Cyberpunk telemetry enabled in compact narrow book posture at ${widthDp}dp",
                shouldCollectShellTelemetry(NavChrome.CYBERPUNK, policy),
            )
            assertTrue(
                "Expected Winamp telemetry still enabled in compact narrow book posture at ${widthDp}dp",
                shouldCollectShellTelemetry(NavChrome.WINAMP_CLASSIC, policy),
            )
            assertFalse(
                "Expected unrelated shell telemetry disabled in compact narrow book posture at ${widthDp}dp",
                shouldCollectShellTelemetry(NavChrome.BOTTOM_DOCK, policy),
            )

            // Defensive: even if a caller passes isWide = true below 840dp in BOOK posture, start rail stays suppressed.
            val defensivePolicy = resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = true,
                windowWidthDp = widthDp.dp,
                posture = bookPosture,
            )
            assertFalse(
                "Expected narrow BOOK posture to suppress start rail even when isWide=true at ${widthDp}dp",
                defensivePolicy.useStartRail,
            )
            assertFalse(defensivePolicy.hideBottomBar)
            assertFalse(defensivePolicy.mergeHeaderIntoRail)
            assertTrue(defensivePolicy.collapseHeaderToSingleLine)
        }

        // At 840dp (BOOK_WIDE_NAV_CHROME_MIN_WIDTH_DP) and wider, BOOK posture allows start rails and Cyberpunk telemetry.
        val wideBookIsWide = shouldUseWideNavChrome(
            availWidthDp = BOOK_WIDE_NAV_CHROME_MIN_WIDTH_DP,
            posture = bookPosture,
        )
        assertTrue("Expected book posture at 840dp to enable isWide=true", wideBookIsWide)
        val wideCompactBookPolicy = resolveShellCompactHeightPolicy(
            isWide = wideBookIsWide,
            isCompactHeight = true,
            windowWidthDp = BOOK_WIDE_NAV_CHROME_MIN_WIDTH_DP.dp,
            posture = bookPosture,
        )
        assertEquals(
            ShellCompactHeightPolicy(
                isCompactHeight = true,
                useStartRail = true,
                hideBottomBar = true,
                collapseHeaderToSingleLine = false,
                mergeHeaderIntoRail = true,
            ),
            wideCompactBookPolicy,
        )
        assertTrue(
            "Expected Cyberpunk telemetry enabled on 840dp compact BOOK posture",
            shouldCollectShellTelemetry(NavChrome.CYBERPUNK, wideCompactBookPolicy),
        )

        // Non-separating BOOK posture (isBook == false) retains flat compact-landscape start rail at >= 560dp.
        val nonSeparatingBook = bookPosture.copy(isSeparating = false)
        val nonSeparatingPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 640.dp,
            posture = nonSeparatingBook,
        )
        assertTrue("Expected non-separating BOOK at 640dp compact height to allow start rail", nonSeparatingPolicy.useStartRail)
    }

    @Test
    fun resolveShellCompactHeightPolicy_suppressesStartRailInTabletopPostureAcrossAllNavChromes() {
        for (widthDp in listOf(720, 760, 840)) {
            for (occlusion in listOf(
                androidx.window.layout.FoldingFeature.OcclusionType.FULL,
                androidx.window.layout.FoldingFeature.OcclusionType.NONE,
            )) {
                val tabletopPosture = WindowPostureState(
                    kind = DevicePostureKind.TABLETOP,
                    hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = widthDp, bottom = 410),
                    isSeparating = true,
                    occlusionType = occlusion,
                    foldState = androidx.window.layout.FoldingFeature.State.HALF_OPENED,
                )
                val isWide = shouldUseWideNavChrome(availWidthDp = widthDp.toFloat(), posture = tabletopPosture)
                assertFalse("Expected tabletop posture at ${widthDp}dp to suppress wide rail (isWide=false)", isWide)

                for (isCompactHeight in listOf(false, true)) {
                    val policy = resolveShellCompactHeightPolicy(
                        isWide = isWide,
                        isCompactHeight = isCompactHeight,
                        windowWidthDp = widthDp.dp,
                        posture = tabletopPosture,
                    )
                    assertFalse(
                        "Expected TABLETOP ($occlusion, compactHeight=$isCompactHeight) to suppress start rail at ${widthDp}dp",
                        policy.useStartRail,
                    )
                    assertFalse(
                        "Expected TABLETOP ($occlusion, compactHeight=$isCompactHeight) to keep bottom bar visible at ${widthDp}dp",
                        policy.hideBottomBar,
                    )
                    assertFalse(
                        "Expected TABLETOP ($occlusion, compactHeight=$isCompactHeight) to disable mergeHeaderIntoRail at ${widthDp}dp",
                        policy.mergeHeaderIntoRail,
                    )
                    assertEquals(
                        "Expected TABLETOP ($occlusion) collapseHeaderToSingleLine to match isCompactHeight at ${widthDp}dp",
                        isCompactHeight,
                        policy.collapseHeaderToSingleLine,
                    )
                    for (chrome in NavChrome.entries) {
                        val expectedTelemetry = chrome == NavChrome.WINAMP_CLASSIC || chrome == NavChrome.CYBERPUNK
                        assertEquals(
                            "Expected telemetry=$expectedTelemetry for $chrome in TABLETOP at ${widthDp}dp",
                            expectedTelemetry,
                            shouldCollectShellTelemetry(chrome, policy),
                        )
                    }
                }
            }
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

    @Test
    fun pipBoySubViewDockingPredicates_alignAcrossPortraitLandscapeBookSplitTabletAndKeypad() {
        val portraitPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 360.dp,
        )
        assertFalse(portraitPolicy.useStartRail)
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = portraitPolicy.useStartRail))
        assertTrue(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = portraitPolicy.useStartRail))
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = portraitPolicy.useStartRail))
        assertFalse(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = portraitPolicy.useStartRail))
        assertTrue(shouldDockPeopleHubParentTabsAtBottom(NavChrome.PIP_BOY, useStartRail = portraitPolicy.useStartRail))
        assertTrue(shouldDockInventoryThumbTabsAtBottom(useStartRail = portraitPolicy.useStartRail))

        // Narrow landscape (640x360dp): start rail active, bottom sub-view docking disabled everywhere.
        val narrowLandscapePolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 640.dp,
        )
        assertTrue(narrowLandscapePolicy.useStartRail)
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = narrowLandscapePolicy.useStartRail))
        assertFalse(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = narrowLandscapePolicy.useStartRail))
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = narrowLandscapePolicy.useStartRail))
        assertFalse(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = narrowLandscapePolicy.useStartRail))
        assertFalse(shouldDockPeopleHubParentTabsAtBottom(NavChrome.PIP_BOY, useStartRail = narrowLandscapePolicy.useStartRail))
        assertFalse(shouldDockInventoryThumbTabsAtBottom(useStartRail = narrowLandscapePolicy.useStartRail))

        // Wide landscape (800x360dp): start rail + merged header active, bottom sub-view docking disabled.
        val wideLandscapePolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = true,
            windowWidthDp = 800.dp,
        )
        assertTrue(wideLandscapePolicy.useStartRail)
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = wideLandscapePolicy.useStartRail))
        assertFalse(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = wideLandscapePolicy.useStartRail))
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = wideLandscapePolicy.useStartRail))
        assertFalse(shouldDockPeopleHubParentTabsAtBottom(NavChrome.PIP_BOY, useStartRail = wideLandscapePolicy.useStartRail))
        assertFalse(shouldDockInventoryThumbTabsAtBottom(useStartRail = wideLandscapePolicy.useStartRail))

        // Book-posture split pane (760x720dp): outer shell has useStartRail = false, but inSplitPane = true docks all sub-views at top.
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 370, top = 0, right = 390, bottom = 720),
            isSeparating = true,
        )
        val bookIsWide = shouldUseWideNavChrome(availWidthDp = 760f, posture = bookPosture)
        assertFalse(bookIsWide)
        val bookPolicy = resolveShellCompactHeightPolicy(
            isWide = bookIsWide,
            isCompactHeight = false,
            windowWidthDp = 760.dp,
        )
        assertFalse(bookPolicy.useStartRail)
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = bookPolicy.useStartRail, inSplitPane = true))
        assertFalse(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = bookPolicy.useStartRail, inSplitPane = true))
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = bookPolicy.useStartRail, inSplitPane = true))
        assertFalse(shouldDockPeopleHubParentTabsAtBottom(NavChrome.PIP_BOY, useStartRail = bookPolicy.useStartRail, inSplitPane = true))
        assertFalse(shouldDockInventoryThumbTabsAtBottom(useStartRail = bookPolicy.useStartRail, inSplitPane = true))

        // Tabletop-posture split pane (720dp, 760dp, 840dp): outer shell suppresses start rail so it clears the horizontal hinge.
        for (tabletopWidthDp in listOf(720, 760, 840)) {
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = tabletopWidthDp, bottom = 410),
                isSeparating = true,
            )
            val tabletopIsWide = shouldUseWideNavChrome(availWidthDp = tabletopWidthDp.toFloat(), posture = tabletopPosture)
            assertFalse(tabletopIsWide)
            val tabletopPolicy = resolveShellCompactHeightPolicy(
                isWide = tabletopIsWide,
                isCompactHeight = false,
                windowWidthDp = tabletopWidthDp.dp,
                posture = tabletopPosture,
            )
            assertFalse("Expected tabletop posture at ${tabletopWidthDp}dp to suppress start rail", tabletopPolicy.useStartRail)
            assertFalse(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = tabletopPolicy.useStartRail, inSplitPane = true))
            assertFalse(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = tabletopPolicy.useStartRail, inSplitPane = true))
            assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = tabletopPolicy.useStartRail, inSplitPane = true))
            assertFalse(shouldDockPeopleHubParentTabsAtBottom(NavChrome.PIP_BOY, useStartRail = tabletopPolicy.useStartRail, inSplitPane = true))
            assertFalse(shouldDockInventoryThumbTabsAtBottom(useStartRail = tabletopPolicy.useStartRail, inSplitPane = true))
        }

        // Tablet (1024x768dp): start rail active, bottom sub-view docking disabled.
        val tabletPolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = false,
            windowWidthDp = 1024.dp,
        )
        assertTrue(tabletPolicy.useStartRail)
        assertFalse(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = tabletPolicy.useStartRail))
        assertFalse(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = tabletPolicy.useStartRail))
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_INVENTORY, useStartRail = tabletPolicy.useStartRail))
        assertFalse(shouldDockPeopleHubParentTabsAtBottom(NavChrome.PIP_BOY, useStartRail = tabletPolicy.useStartRail))
        assertFalse(shouldDockInventoryThumbTabsAtBottom(useStartRail = tabletPolicy.useStartRail))

        // Keypad flip-phone mode: start rail suppressed, bottom sub-view docking preserved.
        val keypadPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 640.dp,
            keypadActive = true,
        )
        assertFalse(keypadPolicy.useStartRail)
        assertTrue(shouldSuppressTopSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = keypadPolicy.useStartRail))
        assertTrue(shouldDockBottomSubViewBar(NavChrome.PIP_BOY, app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT, useStartRail = keypadPolicy.useStartRail))
        assertTrue(shouldDockPeopleHubParentTabsAtBottom(NavChrome.PIP_BOY, useStartRail = keypadPolicy.useStartRail))
        assertTrue(shouldDockInventoryThumbTabsAtBottom(useStartRail = keypadPolicy.useStartRail))
    }

    @Test
    fun tabletopPosture_suppressesStartRailKeepsBottomBarAndCollapsesCompactHeader() {
        for (occlusion in listOf(FoldingFeature.OcclusionType.NONE, FoldingFeature.OcclusionType.FULL)) {
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 840, bottom = 410),
                isSeparating = true,
                occlusionType = occlusion,
                foldState = FoldingFeature.State.HALF_OPENED,
            )

            // Wide normal-height tabletop (both isWide=false from shouldUseWideNavChrome and defensive isWide=true).
            for (width in listOf(720.dp, 840.dp, 1024.dp)) {
                for (isWide in listOf(false, true)) {
                    val policy = resolveShellCompactHeightPolicy(
                        isWide = isWide,
                        isCompactHeight = false,
                        windowWidthDp = width,
                        posture = tabletopPosture,
                    )
                    assertEquals(
                        "Wide tabletop ($occlusion, width=$width, isWide=$isWide)",
                        ShellCompactHeightPolicy(
                            isCompactHeight = false,
                            useStartRail = false,
                            hideBottomBar = false,
                            collapseHeaderToSingleLine = false,
                            mergeHeaderIntoRail = false,
                        ),
                        policy,
                    )
                    assertTrue(
                        "Cyberpunk telemetry must stay on in wide tabletop ($occlusion)",
                        shouldCollectShellTelemetry(NavChrome.CYBERPUNK, policy),
                    )
                }
            }

            // Compact-height tabletop (>= 560dp wide, < 560dp tall): suppresses rail, keeps bottom bar, collapses header.
            for (width in listOf(SHELL_COMPACT_HEIGHT_RAIL_MIN_WIDTH, 640.dp, 800.dp)) {
                for (isWide in listOf(false, true)) {
                    val policy = resolveShellCompactHeightPolicy(
                        isWide = isWide,
                        isCompactHeight = true,
                        windowWidthDp = width,
                        posture = tabletopPosture,
                    )
                    assertEquals(
                        "Compact-height tabletop ($occlusion, width=$width, isWide=$isWide)",
                        ShellCompactHeightPolicy(
                            isCompactHeight = true,
                            useStartRail = false,
                            hideBottomBar = false,
                            collapseHeaderToSingleLine = true,
                            mergeHeaderIntoRail = false,
                        ),
                        policy,
                    )
                    assertTrue(
                        "Cyberpunk telemetry must stay on in compact tabletop ($occlusion)",
                        shouldCollectShellTelemetry(NavChrome.CYBERPUNK, policy),
                    )
                    assertTrue(
                        "Pip-Boy top sub-view bar suppression must align with useStartRail=false in tabletop",
                        shouldSuppressTopSubViewBar(
                            NavChrome.PIP_BOY,
                            app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_CHAT,
                            useStartRail = policy.useStartRail,
                        ),
                    )
                }
            }
        }

        // Non-separating tabletop and BOOK postures keep existing start-rail behavior.
        val nonSeparatingTabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 840, bottom = 410),
            isSeparating = false,
            occlusionType = FoldingFeature.OcclusionType.NONE,
            foldState = FoldingFeature.State.FLAT,
        )
        assertTrue(
            resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = 840.dp,
                posture = nonSeparatingTabletop,
            ).useStartRail,
        )
        assertTrue(
            resolveShellCompactHeightPolicy(
                isWide = false,
                isCompactHeight = true,
                windowWidthDp = 640.dp,
                posture = nonSeparatingTabletop,
            ).useStartRail,
        )

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 410, top = 0, right = 430, bottom = 900),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        assertTrue(
            resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = 840.dp,
                posture = bookPosture,
            ).useStartRail,
        )
    }

    @Test
    fun shouldCollapseShellHeader_respectsFontScaleBreakpointCompactHeightAndUltraCompactWidth() {
        val portraitPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 360.dp,
        )
        val compactLandscapePolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 640.dp,
        )
        val mergedLandscapePolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = true,
            windowWidthDp = 800.dp,
        )

        // Below 1.5x breakpoint on standard portrait phone: keep full two-line header.
        for (fontScale in listOf(1.0f, 1.3f, 1.49f)) {
            assertFalse(
                "Expected full header at fontScale=$fontScale on portrait phone",
                shouldCollapseShellHeader(
                    compactPolicy = portraitPolicy,
                    fontScale = fontScale,
                    isUltraCompactWidth = false,
                ),
            )
            assertTrue(
                "Expected collapsed header at fontScale=$fontScale when compactPolicy requests collapse",
                shouldCollapseShellHeader(
                    compactPolicy = compactLandscapePolicy,
                    fontScale = fontScale,
                    isUltraCompactWidth = false,
                ),
            )
            assertTrue(
                "Expected collapsed header at fontScale=$fontScale when ultra-compact width is active",
                shouldCollapseShellHeader(
                    compactPolicy = portraitPolicy,
                    fontScale = fontScale,
                    isUltraCompactWidth = true,
                ),
            )
        }

        // At and above 1.5x breakpoint: collapse header regardless of compact height or width.
        for (fontScale in listOf(COMPACT_FONT_SCALE_BREAKPOINT, 1.5f, 2.0f)) {
            assertTrue(
                "Expected collapsed header at fontScale=$fontScale on portrait phone",
                shouldCollapseShellHeader(
                    compactPolicy = portraitPolicy,
                    fontScale = fontScale,
                    isUltraCompactWidth = false,
                ),
            )
            assertTrue(
                "Expected collapsed header at fontScale=$fontScale on compact landscape",
                shouldCollapseShellHeader(
                    compactPolicy = compactLandscapePolicy,
                    fontScale = fontScale,
                    isUltraCompactWidth = false,
                ),
            )
            assertTrue(
                "Expected collapsed header at fontScale=$fontScale on ultra-compact width",
                shouldCollapseShellHeader(
                    compactPolicy = portraitPolicy,
                    fontScale = fontScale,
                    isUltraCompactWidth = true,
                ),
            )
        }

        // Wide merged-header landscape has collapseHeaderToSingleLine = false; font scale still triggers collapse.
        assertFalse(
            shouldCollapseShellHeader(
                compactPolicy = mergedLandscapePolicy,
                fontScale = 1.0f,
                isUltraCompactWidth = false,
            ),
        )
        assertTrue(
            shouldCollapseShellHeader(
                compactPolicy = mergedLandscapePolicy,
                fontScale = 1.5f,
                isUltraCompactWidth = false,
            ),
        )
    }

    @Test
    fun shouldUseFloatingBookCompactRail_matchesOnlyCompactHeightNarrowBookFloatingChromesWithoutKeypad() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 376, top = 0, right = 384, bottom = 460),
            isSeparating = true,
        )
        val narrowCompactBookPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 760.dp,
            posture = bookPosture,
        )
        assertFalse(narrowCompactBookPolicy.useStartRail)

        val promotedChromes = setOf(NavChrome.LIQUID_GLASS, NavChrome.ORBITAL_HUD)
        for (chrome in promotedChromes) {
            assertTrue(
                "Expected $chrome compact-height narrow book foldable to enable book compact rail",
                shouldUseFloatingBookCompactRail(
                    effectiveNavChrome = chrome,
                    keypadActive = false,
                    hasBookLeadingPane = true,
                    isCompactHeight = true,
                    compactPolicy = narrowCompactBookPolicy,
                ),
            )
        }

        // All other nav chromes stay on the shared compactPolicy (no book compact rail override).
        for (chrome in NavChrome.entries.filterNot { it in promotedChromes }) {
            assertFalse(
                "Expected $chrome to keep book compact rail disabled",
                shouldUseFloatingBookCompactRail(
                    effectiveNavChrome = chrome,
                    keypadActive = false,
                    hasBookLeadingPane = true,
                    isCompactHeight = true,
                    compactPolicy = narrowCompactBookPolicy,
                ),
            )
        }

        // Keypad mode forces compact bar even if caller passes a floating chrome or mapped COMPACT_DOCK.
        for (chrome in promotedChromes) {
            assertFalse(
                shouldUseFloatingBookCompactRail(
                    effectiveNavChrome = chrome,
                    keypadActive = true,
                    hasBookLeadingPane = true,
                    isCompactHeight = true,
                    compactPolicy = narrowCompactBookPolicy,
                ),
            )
            assertFalse(
                shouldUseFloatingBookCompactRail(
                    effectiveNavChrome = resolveEffectiveNavChrome(chrome, keypadActive = true),
                    keypadActive = true,
                    hasBookLeadingPane = true,
                    isCompactHeight = true,
                    compactPolicy = narrowCompactBookPolicy,
                ),
            )
        }

        // Flat / tabletop (no book leading pane) returns false.
        for (chrome in promotedChromes) {
            assertFalse(
                shouldUseFloatingBookCompactRail(
                    effectiveNavChrome = chrome,
                    keypadActive = false,
                    hasBookLeadingPane = false,
                    isCompactHeight = true,
                    compactPolicy = narrowCompactBookPolicy,
                ),
            )
        }

        // Non-compact-height narrow book foldable returns false.
        val nonCompactBookPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 760.dp,
            posture = bookPosture,
        )
        for (chrome in promotedChromes) {
            assertFalse(
                shouldUseFloatingBookCompactRail(
                    effectiveNavChrome = chrome,
                    keypadActive = false,
                    hasBookLeadingPane = true,
                    isCompactHeight = false,
                    compactPolicy = nonCompactBookPolicy,
                ),
            )
        }

        // Wide book foldable (>= 840dp) already has compactPolicy.useStartRail == true.
        val wideCompactBookPolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = true,
            windowWidthDp = 960.dp,
            posture = bookPosture,
        )
        assertTrue(wideCompactBookPolicy.useStartRail)
        for (chrome in promotedChromes) {
            assertFalse(
                shouldUseFloatingBookCompactRail(
                    effectiveNavChrome = chrome,
                    keypadActive = false,
                    hasBookLeadingPane = true,
                    isCompactHeight = true,
                    compactPolicy = wideCompactBookPolicy,
                ),
            )
        }
    }

    @Test
    fun resolveEffectiveShellCompactHeightPolicy_promotesFloatingBookCompactRailAndPreservesStandardShells() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 376, top = 0, right = 384, bottom = 460),
            isSeparating = true,
        )
        val narrowCompactBookPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = true,
            windowWidthDp = 760.dp,
            posture = bookPosture,
        )
        assertFalse(narrowCompactBookPolicy.useStartRail)
        assertFalse(narrowCompactBookPolicy.hideBottomBar)
        assertTrue(narrowCompactBookPolicy.collapseHeaderToSingleLine)
        assertFalse(narrowCompactBookPolicy.mergeHeaderIntoRail)

        val promotedChromes = setOf(NavChrome.LIQUID_GLASS, NavChrome.ORBITAL_HUD)
        for (chrome in promotedChromes) {
            val effective = resolveEffectiveShellCompactHeightPolicy(
                effectiveNavChrome = chrome,
                keypadActive = false,
                hasBookLeadingPane = true,
                isCompactHeight = true,
                compactPolicy = narrowCompactBookPolicy,
            )
            assertTrue("Expected $chrome to promote useStartRail", effective.useStartRail)
            assertTrue("Expected $chrome to promote hideBottomBar", effective.hideBottomBar)
            assertTrue("Expected $chrome to keep isCompactHeight", effective.isCompactHeight)
            assertTrue("Expected $chrome to keep collapseHeaderToSingleLine", effective.collapseHeaderToSingleLine)
            assertFalse("Expected $chrome to keep mergeHeaderIntoRail = false", effective.mergeHeaderIntoRail)
        }

        // All other 15 navigation shells keep their compact-height book policy unchanged.
        for (chrome in NavChrome.entries.filterNot { it in promotedChromes }) {
            val effective = resolveEffectiveShellCompactHeightPolicy(
                effectiveNavChrome = chrome,
                keypadActive = false,
                hasBookLeadingPane = true,
                isCompactHeight = true,
                compactPolicy = narrowCompactBookPolicy,
            )
            assertEquals("Expected $chrome to preserve compactPolicy unchanged", narrowCompactBookPolicy, effective)
        }

        // Keypad mode, flat/tabletop (no book leading pane), non-compact height, and wide book keep compactPolicy unchanged.
        val wideCompactBookPolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = true,
            windowWidthDp = 960.dp,
            posture = bookPosture,
        )
        val nonCompactBookPolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 760.dp,
            posture = bookPosture,
        )
        for (chrome in promotedChromes) {
            assertEquals(
                narrowCompactBookPolicy,
                resolveEffectiveShellCompactHeightPolicy(
                    effectiveNavChrome = chrome,
                    keypadActive = true,
                    hasBookLeadingPane = true,
                    isCompactHeight = true,
                    compactPolicy = narrowCompactBookPolicy,
                ),
            )
            assertEquals(
                narrowCompactBookPolicy,
                resolveEffectiveShellCompactHeightPolicy(
                    effectiveNavChrome = chrome,
                    keypadActive = false,
                    hasBookLeadingPane = false,
                    isCompactHeight = true,
                    compactPolicy = narrowCompactBookPolicy,
                ),
            )
            assertEquals(
                nonCompactBookPolicy,
                resolveEffectiveShellCompactHeightPolicy(
                    effectiveNavChrome = chrome,
                    keypadActive = false,
                    hasBookLeadingPane = true,
                    isCompactHeight = false,
                    compactPolicy = nonCompactBookPolicy,
                ),
            )
            assertEquals(
                wideCompactBookPolicy,
                resolveEffectiveShellCompactHeightPolicy(
                    effectiveNavChrome = chrome,
                    keypadActive = false,
                    hasBookLeadingPane = true,
                    isCompactHeight = true,
                    compactPolicy = wideCompactBookPolicy,
                ),
            )
        }
    }
}

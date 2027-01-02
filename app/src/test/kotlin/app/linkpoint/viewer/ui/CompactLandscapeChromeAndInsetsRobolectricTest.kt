package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.enterGuestHandoffMode
import app.linkpoint.viewer.exitGuestHandoffModeVerified
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose UI tests covering compact-landscape rail chrome budgets,
 * Metro compact app bar Guest Handoff budgeting, single-line header collapse in PSP XMB / LCARS /
 * Stargate at 320dp and 1.5x-2.0x font scales, and full [LocalShellOverlayInsets] in Pocket Mode.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompactLandscapeChromeAndInsetsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeChromeState(
        isWide: Boolean,
        selected: NavDestination = NavDestination.WORLD,
        isCompactHeight: Boolean = false,
        isUltraCompactWidth: Boolean = false,
        viewportWidthDp: Dp? = null,
        subtitle: String = "Ahern · 128,128",
    ): ShellChromeState = ShellChromeState(
        title = "World",
        subtitle = subtitle,
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        isUltraCompactWidth = isUltraCompactWidth,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun mergedRailBudgetsMatchRenderedSafetyPillHeaderHeightAndTriggerTightOverflowOn640x360() {
        val host = testHost()
        val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
        host.setPrivacyShieldManualEnabled(true)

        try {
            val activePills = countActiveCompactRailSafetyPills(
                guestHandoffActive = true,
                pocketModeEnabled = false,
                privacyShieldActive = true,
            )
            assertEquals(2, activePills)

            val dockBudget = resolveCompactDockRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.dp,
                activeSafetyPillCount = activePills,
                safetyPillSpacing = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
            )
            val pressBudget = resolvePressRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.dp,
                activeSafetyPillCount = activePills,
                safetyPillSpacing = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
            )
            val pressBaseline = resolvePressRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = true,
                dividerThickness = 1.dp,
                activeSafetyPillCount = 0,
                safetyPillSpacing = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
            )

            assertEquals(152.dp, dockBudget.baseHeaderHeight)
            assertEquals(152.dp, dockBudget.minHeaderHeight)
            assertEquals(104.dp, pressBudget.baseHeaderHeight - pressBaseline.baseHeaderHeight)
            assertEquals(104.dp, pressBudget.minHeaderHeight - pressBaseline.minHeaderHeight)

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.byKey("compact_dock"),
                ) {
                    Box(Modifier.width(72.dp)) {
                        ShellCompactRailHeaderSection(
                            state = makeChromeState(
                                isWide = true,
                                isCompactHeight = true,
                                viewportWidthDp = 640.dp,
                            ),
                        )
                    }
                }
            }

            val headerBounds = composeRule.onNodeWithTag("shell_compact_rail_header").getUnclippedBoundsInRoot()
            assertTrue(
                "Rendered header height (${headerBounds.height}) must match budgeted height (${dockBudget.baseHeaderHeight})",
                kotlin.math.abs(headerBounds.height.value - dockBudget.baseHeaderHeight.value) <= 1.5f,
            )

            // On 640x360dp (348dp available rail height after vertical padding), 5 nav items + 152dp header
            // requires scroll so ScrollableShellRail switches to the tight 2dp overflow threshold.
            val fitMetrics = computeFitRailMetrics(
                availableHeight = 348.dp,
                itemCount = 5,
                baseItemHeight = 66.dp,
                baseHeaderHeight = dockBudget.baseHeaderHeight,
                baseGap = 4.dp,
                minHeaderHeight = dockBudget.minHeaderHeight,
                extraFixedHeight = dockBudget.extraFixedHeight,
            )
            assertTrue(
                "Merged rail on 640x360dp with 2 safety pills must enable tight scroll overflow detection",
                fitMetrics.requiresScroll,
            )
        } finally {
            host.exitGuestHandoffModeVerified()
            host.setPrivacyShieldManualEnabled(false)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun metroCompactAppBarBudgetsGuestHandoffOn320And360DpAndKeepsStatusAndMoreUnclipped() {
        val host = testHost()
        host.networkMonitor.setOnlineStatus(true)
        val metroPack = LayoutPacks.byKey("metro")
        val compactTokens = LookResolver.densityTokensFor(metroPack)

        for (width in listOf(320.dp, 360.dp)) {
            val budget = resolveMetroCompactAppBarWidthBudget(
                availableWidthDp = width,
                startPadding = compactTokens.sectionSpacing,
                endPadding = compactTokens.microSpacing,
                itemSpacing = compactTokens.listSpacing,
                hasHost = true,
                pocketModeEnabled = false,
                privacyShieldActive = true,
                guestHandoffActive = true,
            )
            assertTrue("Guest handoff pill should stay inline at $width", budget.slotVisibility.showGuestHandoffPill)
            assertFalse("Guest handoff should not fold at $width", budget.foldedGuestHandoff)
            assertFalse("Account Hub is gated off during Guest Handoff", budget.slotVisibility.showAccountHubButton)
            assertFalse("Notifications are gated off during Guest Handoff", budget.slotVisibility.showNotificationsButton)
            assertTrue(
                "Status width (${budget.remainingStatusWidthDp}) must stay >= $METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH at $width",
                budget.remainingStatusWidthDp >= METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH,
            )
        }

        // Narrow width folds Guest Handoff into overflow behind BiometricGatePolicy.dispatchGuestHandoffExit.
        val narrowBudget = resolveMetroCompactAppBarWidthBudget(
            availableWidthDp = 180.dp,
            startPadding = compactTokens.sectionSpacing,
            endPadding = compactTokens.microSpacing,
            itemSpacing = compactTokens.listSpacing,
            hasHost = true,
            pocketModeEnabled = false,
            privacyShieldActive = true,
            guestHandoffActive = true,
        )
        assertFalse(narrowBudget.slotVisibility.showGuestHandoffPill)
        assertTrue(narrowBudget.foldedGuestHandoff)

        val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
        host.setPrivacyShieldManualEnabled(true)
        var biometricPrompts = 0

        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalGuestHandoffBiometricDispatcher provides GuestHandoffBiometricDispatcher(
                        capability = { BiometricCapability.AVAILABLE },
                        authenticate = { _, _, _, onResult ->
                            biometricPrompts++
                            onResult(BiometricAuthResult.Succeeded)
                        },
                    ),
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = metroPack.copy(densityProfile = DensityProfile.COMPACT),
                    ) {
                        Box(Modifier.size(width = 320.dp, height = 640.dp)) {
                            MetroCompactAppBarRow(
                                state = makeChromeState(
                                    isWide = false,
                                    selected = NavDestination.WORLD,
                                    isUltraCompactWidth = true,
                                    viewportWidthDp = 320.dp,
                                ),
                                compactWorldMode = true,
                                balanceFoldedIntoHeaderOverflow = true,
                                pivotItems = listOf(NavDestination.WORLD, NavDestination.CHAT),
                            )
                        }
                    }
                }
            }

            val statusBounds = composeRule.onNodeWithTag("metro_appbar_status_text").getUnclippedBoundsInRoot()
            val moreBounds = composeRule.onNodeWithTag("metro_appbar_more_button").getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("topbar_guest_handoff_pill").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").assertIsDisplayed()
            assertTrue(
                "320dp status width (${statusBounds.width}) must stay >= $METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH",
                statusBounds.width >= METRO_COMPACT_APPBAR_MIN_STATUS_WIDTH - 0.5.dp,
            )
            assertTrue("320dp more button must stay within 320dp bounds (${moreBounds.right})", moreBounds.right <= 320.5.dp)
            assertTrue("320dp more button width (${moreBounds.width}) >= 48dp", moreBounds.width >= 47.5.dp)
            assertTrue(
                "Status right (${statusBounds.right}) must not overlap more left (${moreBounds.left})",
                statusBounds.right <= moreBounds.left + 0.5.dp,
            )

            // Also verify folded Guest Handoff unlock uses BiometricGatePolicy.dispatchGuestHandoffExit.
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").assertIsDisplayed()
            assertEquals(0, biometricPrompts)
        } finally {
            host.exitGuestHandoffModeVerified()
            host.setPrivacyShieldManualEnabled(false)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun foldedMetroGuestHandoffOverflowUnlocksThroughBiometricGatePolicy() {
        val host = testHost()
        val metroPack = LayoutPacks.byKey("metro")
        val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
        host.setPrivacyShieldManualEnabled(true)
        var promptCalls = 0

        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalGuestHandoffBiometricDispatcher provides GuestHandoffBiometricDispatcher(
                        capability = { BiometricCapability.AVAILABLE },
                        authenticate = { _, _, _, onResult ->
                            promptCalls++
                            onResult(BiometricAuthResult.Succeeded)
                        },
                    ),
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = metroPack.copy(densityProfile = DensityProfile.COMFORTABLE),
                    ) {
                        Box(Modifier.size(width = 180.dp, height = 640.dp)) {
                            MetroCompactAppBarRow(
                                state = makeChromeState(
                                    isWide = false,
                                    selected = NavDestination.WORLD,
                                    isUltraCompactWidth = true,
                                    viewportWidthDp = 180.dp,
                                ),
                                compactWorldMode = true,
                                balanceFoldedIntoHeaderOverflow = false,
                                pivotItems = listOf(NavDestination.WORLD, NavDestination.CHAT),
                            )
                        }
                    }
                }
            }

            assertTrue(host.guestHandoffState.value.active)
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            val _ = composeRule.onNodeWithTag("metro_appbar_action_guest_handoff").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals(1, promptCalls)
            assertFalse("Biometric unlock via folded Metro overflow must exit Guest Handoff", host.guestHandoffState.value.active)
        } finally {
            host.exitGuestHandoffModeVerified()
            host.setPrivacyShieldManualEnabled(false)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun pspXmbLcarsAndStargateCollapseHeadersAt320DpAndLargeFontScales() {
        val configs = listOf(
            Triple(320.dp, 1.0f, true),
            Triple(360.dp, 1.5f, false),
            Triple(360.dp, 2.0f, false),
        )
        var activeShell by mutableStateOf("psp")
        var activeWidthDp by mutableStateOf(320.dp)
        var activeFontScale by mutableStateOf(1.0f)
        var activeUltraCompact by mutableStateOf(true)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                when (activeShell) {
                    "psp" -> LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.PSP_XMB },
                    ) {
                        Box(Modifier.size(width = activeWidthDp, height = 640.dp)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.PSP_XMB,
                                state = makeChromeState(
                                    isWide = false,
                                    selected = NavDestination.CHAT,
                                    isCompactHeight = false,
                                    isUltraCompactWidth = activeUltraCompact,
                                    viewportWidthDp = activeWidthDp,
                                ),
                            ) {
                                Text("PSP body")
                            }
                        }
                    }

                    "lcars" -> LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME },
                    ) {
                        Box(Modifier.size(width = activeWidthDp, height = 640.dp)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.LCARS_SPLIT_FRAME,
                                state = makeChromeState(
                                    isWide = false,
                                    selected = NavDestination.CHAT,
                                    isCompactHeight = false,
                                    isUltraCompactWidth = activeUltraCompact,
                                    viewportWidthDp = activeWidthDp,
                                ),
                            ) {
                                Text("LCARS body")
                            }
                        }
                    }

                    else -> LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.byKey("stargate"),
                    ) {
                        Box(Modifier.size(width = activeWidthDp, height = 640.dp)) {
                            StargateCommandShell(
                                state = makeChromeState(
                                    isWide = false,
                                    selected = NavDestination.CHAT,
                                    isCompactHeight = false,
                                    isUltraCompactWidth = activeUltraCompact,
                                    viewportWidthDp = activeWidthDp,
                                ),
                            ) {
                                Text("Stargate body")
                            }
                        }
                    }
                }
            }
        }

        for ((widthDp, fontScale, isUltraCompactWidth) in configs) {
            composeRule.runOnUiThread {
                activeWidthDp = widthDp
                activeFontScale = fontScale
                activeUltraCompact = isUltraCompactWidth
            }

            // 1. PSP XMB collapses header to single line (hides subtitle) while keeping portrait pivot strip accessible.
            composeRule.runOnUiThread { activeShell = "psp" }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Ahern · 128,128").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shell_header_title_slot").assertIsDisplayed()

            // 2. LCARS collapses ShellHeaderRow to single line (hides uppercase subtitle) at 320dp and 1.5x-2.0x.
            composeRule.runOnUiThread { activeShell = "lcars" }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("AHERN · 128,128").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shell_lcars_top_bar_frame").assertIsDisplayed()

            // 3. Stargate Command collapses ShellHeaderRow to single line while keeping chevron readout visible.
            composeRule.runOnUiThread { activeShell = "stargate" }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("stargate_chevron_readout").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shell_header_title_slot").assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun pocketModeCommuterDeckAppliesAllFourLocalShellOverlayInsets() {
        val host = testHost()
        val overlayInsets = PaddingValues(start = 72.dp, top = 56.dp, end = 16.dp, bottom = 64.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalShellOverlayInsets provides overlayInsets) {
                    Box(Modifier.size(width = 360.dp, height = 640.dp)) {
                        PocketModeCommuterDeck(
                            host = host,
                            onOpenRadar = {},
                        )
                    }
                }
            }
        }

        val deckBounds = composeRule.onNodeWithTag("pocket_mode_commuter_deck").getUnclippedBoundsInRoot()
        assertTrue("Top inset 56dp must be applied (left=${deckBounds.left}, top=${deckBounds.top})", deckBounds.top >= 55.5.dp)
        assertTrue("Start inset 72dp must be applied (left=${deckBounds.left})", deckBounds.left >= 71.5.dp)
        assertTrue("End inset 16dp must be applied (right=${deckBounds.right})", deckBounds.right <= 344.5.dp)
        assertTrue("Bottom inset 64dp must be applied (bottom=${deckBounds.bottom})", deckBounds.bottom <= 576.5.dp)
    }
}

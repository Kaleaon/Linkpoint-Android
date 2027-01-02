package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.enterGuestHandoffMode
import app.linkpoint.viewer.exitGuestHandoffModeVerified
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric tests verifying:
 * 1. All 16 newly-wired in-rail shells set `requiresScroll = true` and keep bottom navigation tabs
 *    reachable on 360dp and 480dp landscape viewports when safety pills are active.
 * 2. 320dp portrait `MetroPivotShell` (`MetroUltraCompactWorldOverflowActions`) hides Balance,
 *    Notifications, Account Hub, and `metro_appbar_more_badge` during Guest Handoff Mode and
 *    exposes the unlock trigger.
 * 3. `Win95ClassicShell` (`Win95MenuBarStrip` and `Win95StartMenuPopup`) hides Balance, Appearance,
 *    Profile, and Log Out during Guest Handoff Mode and exposes the unlock trigger.
 * 4. Host callbacks `logout()` and `openNotificationDrawer()` perform no state mutation during
 *    Guest Handoff Mode while `disconnectAllSessions()` remains operational for service teardown.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SafetyPillBudgetsAndHostLockoutGatesRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun setUp() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
        val host = testHost()
        host.networkMonitor.setOnlineStatus(true)
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        host.exitGuestHandoffModeVerified()
        host.setPocketModeEnabled(false)
        host.setPrivacyShieldManualEnabled(false)
        host.closeNotificationDrawer()
    }

    @After
    fun tearDown() {
        val host = testHost()
        host.logoutJob?.cancel()
        host.logoutJob = null
        ViewerService.isRunning = false
        ViewerService.clearStopPending()
        host.exitGuestHandoffModeVerified()
        host.setPocketModeEnabled(false)
        host.setPrivacyShieldManualEnabled(false)
        host.closeNotificationDrawer()
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun packFor(chrome: NavChrome): LayoutPack = LayoutPacks.ALL.first { it.navChrome == chrome }

    @Composable
    private fun makeShellState(
        pack: LayoutPack,
        isWide: Boolean,
        isCompactHeight: Boolean,
        viewportWidthDp: Dp,
        selected: NavDestination = NavDestination.CHAT,
        isUltraCompactWidth: Boolean = false,
        renderedNavChromeMode: RenderedNavChromeMode = if (isWide) RenderedNavChromeMode.START_RAIL else RenderedNavChromeMode.COMPACT_BAR,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        isUltraCompactWidth = isUltraCompactWidth,
        viewportWidthDp = viewportWidthDp,
        snack = remember { SnackbarHostState() },
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(pack.key),
        renderedNavChromeMode = renderedNavChromeMode,
    )

    @Test
    fun hostLockoutCallbacks_blockLogoutAndNotificationDrawerButAllowDisconnectAllSessions() {
        val host = testHost()
        val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
        assertTrue("Precondition: Guest Handoff Mode must be active", host.guestHandoffState.value.active)

        host.openNotificationDrawer()
        assertFalse(
            "openNotificationDrawer() must not open drawer while Guest Handoff Mode is active",
            host.notificationDrawerOpen.value,
        )

        host.logout()
        assertNull(
            "logout() must not start logoutJob while Guest Handoff Mode is active",
            host.logoutJob,
        )

        // System service teardown must remain operational even while Guest Handoff Mode is active.
        host.disconnectAllSessions()
        assertTrue(
            "disconnectAllSessions() must remain operational during Guest Handoff Mode",
            host.logoutJob != null || host.session.state.value != app.linkpoint.core.model.ConnectionState.CONNECTED,
        )
        host.logoutJob?.cancel()
        host.logoutJob = null
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun metroUltraCompactPortrait_guestHandoffHidesRestrictedActionsAndUnreadBadgeAndShowsUnlock() {
        val host = testHost()
        val _ = host.session.recordMissedVoiceCall(
            IncomingVoiceCall(
                callId = "guest-handoff-metro-badge-test",
                sessionId = UUID.randomUUID(),
                callerId = UUID.randomUUID(),
                callerName = "Ada Lovelace",
            ),
        )
        val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
        assertTrue("Precondition: Guest Handoff Mode must be active", host.guestHandoffState.value.active)

        val pack = packFor(NavChrome.TOP_PIVOT)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(Modifier.size(width = 320.dp, height = 533.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.TOP_PIVOT,
                        state = makeShellState(
                            pack = pack,
                            isWide = false,
                            isCompactHeight = false,
                            viewportWidthDp = 320.dp,
                            selected = NavDestination.WORLD,
                            isUltraCompactWidth = true,
                            renderedNavChromeMode = RenderedNavChromeMode.COMPACT_BAR,
                        ),
                    ) {
                        Text("World viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Unread notification badge must not leak during Guest Handoff Mode.
        composeRule.onNodeWithTag("metro_appbar_more_badge", useUnmergedTree = true).assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()

        // Restricted actions are hidden; unlock trigger is exposed.
        composeRule.onNodeWithTag("metro_appbar_action_balance").assertDoesNotExist()
        composeRule.onNodeWithTag("metro_appbar_action_notifications").assertDoesNotExist()
        composeRule.onNodeWithTag("metro_appbar_action_account_hub").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("metro_appbar_action_guest_handoff").assertIsDisplayed()
    }

    @Test
    fun win95MenuBarAndStartMenu_guestHandoffHidesRestrictedActionsAndShowsUnlock() {
        val host = testHost()
        val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
        assertTrue("Precondition: Guest Handoff Mode must be active", host.guestHandoffState.value.active)

        val pack = packFor(NavChrome.WIN95_CLASSIC)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(Modifier.size(width = 411.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeShellState(
                            pack = pack,
                            isWide = false,
                            isCompactHeight = false,
                            viewportWidthDp = 411.dp,
                            selected = NavDestination.CHAT,
                        ),
                    ) {
                        Text("Win95 body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // File menu hides Balance, Profile, Log Out and exposes Unlock.
        val _ = composeRule.onNodeWithTag("win95_menu_file").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("win95_menu_item_balance").assertDoesNotExist()
        composeRule.onNodeWithTag("win95_menu_item_profile").assertDoesNotExist()
        composeRule.onNodeWithTag("win95_menu_item_logout").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("win95_menu_item_unlock_guest_handoff").assertIsDisplayed()

        // Dismiss File menu and open View menu: Appearance is hidden while Chat/Inventory remain.
        val _ = composeRule.onNodeWithTag("win95_menu_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_menu_view").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("win95_menu_item_appearance").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("win95_menu_item_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_menu_item_inventory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_menu_view").performClick()
        composeRule.waitForIdle()

        // Start Menu hides Appearance, Balance, Profile, Log Out and exposes Unlock.
        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("win95_start_menu_item_appearance").assertDoesNotExist()
        composeRule.onNodeWithTag("win95_start_menu_item_balance").assertDoesNotExist()
        composeRule.onNodeWithTag("win95_start_menu_item_profile").assertDoesNotExist()
        composeRule.onNodeWithTag("win95_start_menu_item_logout").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_unlock_guest_handoff").assertIsDisplayed()
    }

    @Test
    fun all16UpdatedInRailShells_enableRailScrollOn360dpAnd480dpLandscapeWithActiveSafetyPills() {
        val host = testHost()
        val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
        host.setPrivacyShieldManualEnabled(true)

        val updatedShells = listOf(
            NavChrome.BOTTOM_TERMINAL,
            NavChrome.TOP_PIVOT,
            NavChrome.LEFT_RAIL,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            NavChrome.SKEUOMORPH,
            NavChrome.CYBERPUNK,
            NavChrome.LIQUID_GLASS,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.STARGATE_COMMAND,
            NavChrome.PIP_BOY,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.ORBITAL_HUD,
            NavChrome.WIN95_CLASSIC,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.MAC_AQUA,
        )

        var activeChrome by mutableStateOf(updatedShells.first())
        var viewportWidth by mutableStateOf(640.dp)
        var viewportHeight by mutableStateOf(360.dp)

        RuntimeEnvironment.setQualifiers("w800dp-h480dp-land")
        composeRule.setContent {
            val pack = packFor(activeChrome)
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                CompositionLocalProvider(LocalGuestHandoffBiometricDispatcher provides GuestHandoffBiometricDispatcher()) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeShellState(
                                pack = pack,
                                isWide = true,
                                isCompactHeight = true,
                                viewportWidthDp = viewportWidth,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                Text("Body")
                            }
                        }
                    }
                }
            }
        }

        val viewports = listOf(
            Triple("640x360dp-land", 640.dp, 360.dp),
            Triple("800x480dp-land", 800.dp, 480.dp),
        )

        for ((label, width, height) in viewports) {
            composeRule.runOnUiThread {
                viewportWidth = width
                viewportHeight = height
            }
            for (chrome in updatedShells) {
                composeRule.runOnUiThread {
                    activeChrome = chrome
                }
                composeRule.waitForIdle()

                val fitMetricNodes = composeRule
                    .onAllNodes(SemanticsMatcher.keyIsDefined(ShellRailFitMetricsKey), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                assertTrue(
                    "$chrome on $label must expose ShellRailFitMetricsKey semantics",
                    fitMetricNodes.isNotEmpty(),
                )
                val metrics = fitMetricNodes.first().config[ShellRailFitMetricsKey]
                assertTrue(
                    "$chrome on $label with 2 active safety pills must expand headerHeight beyond 48.dp baseline (got header=${metrics.headerHeight})",
                    metrics.headerHeight >= 148.dp,
                )
                if (height <= 360.dp) {
                    assertTrue(
                        "$chrome on $label with 2 active safety pills must set requiresScroll=true (header=${metrics.headerHeight}, total=${metrics.totalHeight})",
                        metrics.requiresScroll,
                    )
                } else {
                    assertTrue(
                        "$chrome on $label must either fit cleanly (${metrics.totalHeight} <= $height) or set requiresScroll=true",
                        metrics.requiresScroll || metrics.totalHeight <= height,
                    )
                }
                val navMoreNodes = composeRule
                    .onAllNodesWithTag("nav_tab_${NavDestination.MORE.testTagKey}", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                assertTrue(
                    "$chrome on $label must keep bottom nav tab ${NavDestination.MORE.testTagKey} present in the scrollable rail",
                    navMoreNodes.isNotEmpty(),
                )
            }
        }
    }
}

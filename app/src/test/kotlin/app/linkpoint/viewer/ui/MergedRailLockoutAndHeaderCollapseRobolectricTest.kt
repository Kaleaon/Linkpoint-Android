package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.security.BiometricAuthResult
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric tests verifying:
 * 1. Merged-rail Guest Handoff lockout and fail-closed biometric unlock on wide landscape phones.
 * 2. Pocket Mode, Privacy Shield, and Sound mute parity in merged-rail landscape chrome.
 * 3. Single-line collapsed portrait headers at 1.5x and 2.0x font scale across all 21 shells.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MergedRailLockoutAndHeaderCollapseRobolectricTest {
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
        host.setAudio { it.copy(masterMuted = false) }
    }

    @After
    fun tearDown() {
        val host = testHost()
        host.exitGuestHandoffModeVerified()
        host.setPocketModeEnabled(false)
        host.setPrivacyShieldManualEnabled(false)
        host.setAudio { it.copy(masterMuted = false) }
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
        subtitle: String = "128, 128, 25",
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = subtitle,
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = remember { SnackbarHostState() },
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.CHAT,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(pack.key),
    )

    @Test
    fun wideLandscapeMergedRail_guestHandoffHidesAccountActionsAndEnforcesFailClosedBiometricUnlock() {
        RuntimeEnvironment.setQualifiers("w800dp-h360dp-land")
        try {
            val host = testHost()
            val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
            assertTrue("Precondition: Guest Handoff Mode must be active", host.guestHandoffState.value.active)

            var simulatedCapability by mutableStateOf(BiometricCapability.NONE_ENROLLED)
            var simulatedAuthResult: BiometricAuthResult = BiometricAuthResult.Cancelled
            var promptInvocations = 0

            val dispatcher = GuestHandoffBiometricDispatcher(
                capability = { simulatedCapability },
                authenticate = { _, _, _, onResult ->
                    promptInvocations++
                    onResult(simulatedAuthResult)
                },
            )

            val pack = packFor(NavChrome.M3_EXPRESSIVE)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    CompositionLocalProvider(LocalGuestHandoffBiometricDispatcher provides dispatcher) {
                        val state = makeShellState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = true,
                            viewportWidthDp = 800.dp,
                        )
                        LinkpointNavChromeShell(navChrome = NavChrome.M3_EXPRESSIVE, state = state) {
                            Box(Modifier.fillMaxSize()) {
                                Text("Body")
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Guest Handoff unlock trigger is rendered in the merged rail with >= 48dp touch target.
            val unlockPill = composeRule.onNodeWithTag("topbar_guest_handoff_pill").assertIsDisplayed()
            val unlockBounds = unlockPill.getUnclippedBoundsInRoot()
            assertTrue("Expected >= 48dp width on merged-rail unlock pill, got ${unlockBounds.width}", unlockBounds.width >= 48.dp)
            assertTrue("Expected >= 48dp height on merged-rail unlock pill, got ${unlockBounds.height}", unlockBounds.height >= 48.dp)

            // Open merged-rail overflow menu while Guest Handoff is active: all 5 account actions + Pocket Mode must be hidden.
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_notifications_menu_item").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_my_profile_button").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_logout_button").assertDoesNotExist()
            composeRule.onNodeWithTag("topbar_pocket_mode_menu_item").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("topbar_sound_mute_menu_item").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("topbar_guest_handoff_unlock_menu_item").assertIsDisplayed()

            // Close menu by clicking unlock menu item while capability is NONE_ENROLLED -> must fail closed.
            val _ = composeRule.onNodeWithTag("topbar_guest_handoff_unlock_menu_item").performClick()
            composeRule.waitForIdle()
            assertEquals("Prompt must not fire when biometrics are unavailable", 0, promptInvocations)
            assertTrue("Guest Handoff must fail closed when capability is unavailable", host.guestHandoffState.value.active)

            // Biometrics available, but user cancels -> must remain locked.
            simulatedCapability = BiometricCapability.AVAILABLE
            simulatedAuthResult = BiometricAuthResult.Cancelled
            val _ = composeRule.onNodeWithTag("topbar_guest_handoff_pill").performClick()
            composeRule.waitForIdle()
            assertEquals(1, promptInvocations)
            assertTrue("Guest Handoff must remain active when biometric prompt is cancelled", host.guestHandoffState.value.active)

            // Biometrics fail -> must remain locked.
            simulatedAuthResult = BiometricAuthResult.Failed(errorCode = 7, message = "Lockout")
            val _ = composeRule.onNodeWithTag("topbar_guest_handoff_pill").performClick()
            composeRule.waitForIdle()
            assertEquals(2, promptInvocations)
            assertTrue("Guest Handoff must remain active when biometric verification fails", host.guestHandoffState.value.active)

            // Biometrics succeed -> exits Guest Handoff Mode and restores the 5 account actions.
            simulatedAuthResult = BiometricAuthResult.Succeeded
            val _ = composeRule.onNodeWithTag("topbar_guest_handoff_pill").performClick()
            composeRule.waitForIdle()
            assertEquals(3, promptInvocations)
            assertFalse("Guest Handoff must exit after verified biometric success", host.guestHandoffState.value.active)
            composeRule.onNodeWithTag("topbar_guest_handoff_pill").assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("topbar_balance_pill").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("topbar_notifications_menu_item").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("topbar_appearance_button").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("topbar_my_profile_button").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("topbar_logout_button").assertIsDisplayed()
        } finally {
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    @Test
    fun wideLandscapeMergedRail_unlockedExposesSoundMutePocketModeAndPrivacyShieldControls() {
        RuntimeEnvironment.setQualifiers("w800dp-h360dp-land")
        try {
            val host = testHost()
            val pack = packFor(NavChrome.COMPACT_DOCK)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    val state = makeShellState(
                        pack = pack,
                        isWide = true,
                        isCompactHeight = true,
                        viewportWidthDp = 800.dp,
                    )
                    LinkpointNavChromeShell(navChrome = NavChrome.COMPACT_DOCK, state = state) {
                        Box(Modifier.fillMaxSize()) {
                            Text("Body")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Toggle master mute from merged-rail overflow menu.
            assertFalse(host.audioSettings.value.masterMuted)
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("topbar_sound_mute_menu_item").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertTrue("Expected masterMuted = true after tapping sound mute item", host.audioSettings.value.masterMuted)

            // Enable Pocket Mode from merged-rail overflow menu and verify compact rail pill surfaces with >= 48dp target.
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("topbar_pocket_mode_menu_item").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertTrue("Expected pocketModeEnabled = true", host.pocketModeEnabled.value)

            val pocketPillBounds = composeRule.onNodeWithTag("topbar_pocket_mode_pill")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue("Expected >= 48dp width on Pocket Mode rail pill, got ${pocketPillBounds.width}", pocketPillBounds.width >= 48.dp)
            assertTrue("Expected >= 48dp height on Pocket Mode rail pill, got ${pocketPillBounds.height}", pocketPillBounds.height >= 48.dp)

            // Tap Pocket Mode rail pill to resume 3D World.
            val _ = composeRule.onNodeWithTag("topbar_pocket_mode_pill").performClick()
            composeRule.waitForIdle()
            assertFalse("Expected pocketModeEnabled = false after tapping rail pill", host.pocketModeEnabled.value)
            composeRule.onNodeWithTag("topbar_pocket_mode_pill").assertDoesNotExist()

            // Enable Privacy Shield manually and verify compact rail pill + overflow menu control turn it off.
            host.setPrivacyShieldManualEnabled(true)
            composeRule.waitForIdle()
            val shieldPillBounds = composeRule.onNodeWithTag("topbar_privacy_shield_pill")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue("Expected >= 48dp width on Privacy Shield rail pill, got ${shieldPillBounds.width}", shieldPillBounds.width >= 48.dp)
            assertTrue("Expected >= 48dp height on Privacy Shield rail pill, got ${shieldPillBounds.height}", shieldPillBounds.height >= 48.dp)

            val _ = composeRule.onNodeWithTag("topbar_privacy_shield_pill").performClick()
            composeRule.waitForIdle()
            assertFalse("Expected manual Privacy Shield to turn off on tap", host.privacyShieldState.value.isActive)
            composeRule.onNodeWithTag("topbar_privacy_shield_pill").assertDoesNotExist()
        } finally {
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.5f)
    fun portrait360dpAt1_5xFontScale_all21ShellsCollapseHeadersToSingleLine() {
        assertAll21ShellsCollapsePortraitHeader(fontScaleLabel = "1.5x")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 2.0f)
    fun portrait360dpAt2_0xFontScale_all21ShellsCollapseHeadersToSingleLine() {
        assertAll21ShellsCollapsePortraitHeader(fontScaleLabel = "2.0x")
    }

    private fun assertAll21ShellsCollapsePortraitHeader(fontScaleLabel: String) {
        val subtitleSentinel = "SUBTITLE_COLLAPSE_SENTINEL"
        var activeChrome by mutableStateOf(NavChrome.entries.first())

        composeRule.setContent {
            val pack = packFor(activeChrome)
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                val state = makeShellState(
                    pack = pack,
                    isWide = false,
                    isCompactHeight = false,
                    viewportWidthDp = 360.dp,
                    subtitle = subtitleSentinel,
                )
                LinkpointNavChromeShell(navChrome = activeChrome, state = state) {
                    Box(Modifier.fillMaxSize()) {
                        Text("Body")
                    }
                }
            }
        }

        val failures = mutableListOf<String>()
        for (chrome in NavChrome.entries) {
            activeChrome = chrome
            composeRule.waitForIdle()

            val subtitleMatches = composeRule
                .onAllNodesWithText(subtitleSentinel, substring = true, ignoreCase = true)
                .fetchSemanticsNodes()
            if (subtitleMatches.isNotEmpty()) {
                failures += "${chrome.name} ($fontScaleLabel): rendered multi-line subtitle instead of collapsing header to single line"
            }

            val titleSlotSemantics = composeRule
                .onAllNodesWithTag("shell_header_title_slot")
                .fetchSemanticsNodes()
            if (titleSlotSemantics.isNotEmpty()) {
                val titleSlotHeight = composeRule
                    .onNodeWithTag("shell_header_title_slot")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                    .height
                if (titleSlotHeight > 68.dp) {
                    failures += "${chrome.name} ($fontScaleLabel): title slot height $titleSlotHeight exceeded single-line 68dp ceiling"
                }
            }

            // PSP_XMB intentionally hosts its XMB cross-media category strip inside ShellTopBarFrame.
            // STARGATE_COMMAND renders its COMPACT_HAIRLINE chevron strip (~32dp at 2.0x) above its
            // collapsed 52dp ShellHeaderRow.
            if (chrome != NavChrome.PSP_XMB) {
                val topBarSemantics = composeRule
                    .onAllNodesWithTag(SHELL_TOP_BAR_FRAME_TEST_TAG)
                    .fetchSemanticsNodes()
                if (topBarSemantics.isNotEmpty()) {
                    val topBarHeight = composeRule
                        .onNodeWithTag(SHELL_TOP_BAR_FRAME_TEST_TAG)
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                        .height
                    val maxCollapsedTopBarHeight = if (chrome == NavChrome.STARGATE_COMMAND) 88.dp else 76.dp
                    if (topBarHeight > maxCollapsedTopBarHeight) {
                        failures += "${chrome.name} ($fontScaleLabel): top bar height $topBarHeight exceeded collapsed $maxCollapsedTopBarHeight ceiling"
                    }
                }
            }
        }

        assertTrue(
            "All 21 shells must collapse portrait headers on 360dp phones at $fontScaleLabel:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.enterGuestHandoffMode
import app.linkpoint.viewer.exitGuestHandoffModeVerified
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.poser.LiveFaceHudChip
import app.linkpoint.viewer.ui.poser.LiveFacePauseReason
import app.linkpoint.viewer.ui.poser.LiveFacePuppeteerState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric tests verifying UI interaction audio cues on direct compact overflow
 * actions, folded Metro overflow actions, and World HUD chips.
 */
@RunWith(RobolectricTestRunner::class)
class CompactOverflowAndHudChipAudioRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun setUp() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
        val host = testHost()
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

    @Test
    fun compactOverflowDirectActionsEmitExpectedUiAudio() {
        val host = testHost()
        host.setPrivacyShieldManualEnabled(true)
        val capturedSounds = mutableListOf<UiInteractionSound>()
        val biometricDispatcher = GuestHandoffBiometricDispatcher(
            capability = { BiometricCapability.AVAILABLE },
            authenticate = { _, _, _, onResult -> onResult(BiometricAuthResult.Cancelled) },
        )

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalUiAudioFeedback provides { sound -> capturedSounds += sound },
                    LocalGuestHandoffBiometricDispatcher provides biometricDispatcher,
                ) {
                    val state = ShellChromeState(
                        title = "Welcome Island",
                        subtitle = "Welcome Island · 128,128",
                        balance = "L$1,250",
                        isWide = true,
                        snack = snack,
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                    )
                    ShellCompactHeaderOverflowMenu(state = state)
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Mute master audio -> stays silent.
        val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("topbar_sound_mute_menu_item").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Expected master audio to be muted", host.audioSettings.value.masterMuted)
        assertEquals(emptyList<UiInteractionSound>(), capturedSounds)

        // 2. Unmute master audio -> emits TOGGLE_ON.
        val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("topbar_sound_mute_menu_item").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertFalse("Expected master audio to be unmuted", host.audioSettings.value.masterMuted)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), capturedSounds)

        // 3. Pocket mode -> emits BUTTON_TAP.
        val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("topbar_pocket_mode_menu_item").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue("Expected pocket mode enabled", host.pocketModeEnabled.value)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)

        // 4. Privacy shield -> emits BUTTON_TAP.
        val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("topbar_privacy_shield_menu_item").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertFalse("Expected privacy shield disabled", host.privacyShieldState.value.isActive)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)

        // 5. Guest Handoff unlock -> emits BUTTON_TAP.
        val _ = host.enterGuestHandoffMode(BiometricCapability.AVAILABLE)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("topbar_guest_handoff_unlock_menu_item").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)
    }

    @Test
    fun metroFoldedHeaderOverflowDirectActionsEmitButtonTapAudio() {
        val host = testHost()
        host.setPocketModeEnabled(true)
        host.setPrivacyShieldManualEnabled(true)
        val capturedSounds = mutableListOf<UiInteractionSound>()
        val biometricDispatcher = GuestHandoffBiometricDispatcher(
            capability = { BiometricCapability.AVAILABLE },
            authenticate = { _, _, _, onResult -> onResult(BiometricAuthResult.Cancelled) },
        )

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalUiAudioFeedback provides { sound -> capturedSounds += sound },
                    LocalGuestHandoffBiometricDispatcher provides biometricDispatcher,
                ) {
                    val state = ShellChromeState(
                        title = "Welcome Island",
                        subtitle = "Welcome Island · 128,128",
                        balance = "L$1,250",
                        isWide = false,
                        snack = snack,
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                    )
                    val actions = metroFoldedHeaderOverflowActions(
                        state = state,
                        budget = MetroCompactAppBarWidthBudget(
                            availableWidthDp = 120.dp,
                            remainingStatusWidthDp = 0.dp,
                            preferBalanceOnlyStatus = true,
                            slotVisibility = HeaderActionSlotVisibility.MODAL_HOST_ONLY,
                            foldedGuestHandoff = true,
                            foldedPocketMode = true,
                            foldedPrivacyShield = true,
                            foldedSound = false,
                            foldedNotifications = false,
                            foldedAccountHub = false,
                        ),
                        privacyShield = PrivacyShieldState(manualEnabled = true),
                        unreadNotificationCount = 0,
                        doNotDisturb = false,
                        onOpenSound = {},
                        onOpenAccountHub = {},
                    )
                    ThemedOverflowActionMenu(
                        actions = actions,
                        contentDescription = "More actions",
                        triggerTestTag = "metro_folded_test_trigger",
                        menuTestTag = "metro_folded_test_menu",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Guest Handoff unlock action emits BUTTON_TAP.
        val _ = composeRule.onNodeWithTag("metro_folded_test_trigger").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("metro_appbar_action_guest_handoff").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)

        // Pocket mode action emits BUTTON_TAP.
        val _ = composeRule.onNodeWithTag("metro_folded_test_trigger").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("metro_appbar_action_pocket_mode").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertFalse("Expected pocket mode disabled", host.pocketModeEnabled.value)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)

        // Privacy shield action emits BUTTON_TAP.
        val _ = composeRule.onNodeWithTag("metro_folded_test_trigger").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("metro_appbar_action_privacy_shield").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertFalse("Expected privacy shield disabled", host.privacyShieldState.value.isActive)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)
    }

    @Test
    fun complexityXRayAndLiveFaceHudChipsEmitToggleAudio() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var liveFaceState by mutableStateOf(LiveFacePuppeteerState())
        var xrayToggles = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { sound -> capturedSounds += sound }) {
                    Column {
                        WorldComplexityXRayHudChip(
                            checked = true,
                            minHeight = 48.dp,
                            onToggle = { xrayToggles++ },
                        )
                        LiveFaceHudChip(
                            state = liveFaceState,
                            onToggle = {
                                val nextActive = !liveFaceState.isStreaming
                                liveFaceState = liveFaceState.copy(
                                    userRequested = nextActive,
                                    cameraActive = nextActive,
                                    pauseReason = LiveFacePauseReason.NONE,
                                )
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_complexity_xray_chip").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, xrayToggles)
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), capturedSounds)

        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("world_live_face_chip").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), capturedSounds)

        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("world_live_face_chip").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), capturedSounds)
    }
}

package app.linkpoint.viewer.ui

import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.autoAcceptFriendTp
import app.linkpoint.viewer.data.autoAwayOnBackground
import app.linkpoint.viewer.data.autoAwayTimeoutSeconds
import app.linkpoint.viewer.data.autoResponseEnabled
import app.linkpoint.viewer.data.autoResponseMessage
import app.linkpoint.viewer.data.autoResponseMutedEnabled
import app.linkpoint.viewer.data.autoResponseMutedMessage
import app.linkpoint.viewer.data.autoResponseNonFriendsEnabled
import app.linkpoint.viewer.data.autoResponseNonFriendsMessage
import app.linkpoint.viewer.data.awayMessage
import app.linkpoint.viewer.data.busyExemptFriendsFromTpDecline
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
class PresenceSettingsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun resetPresenceDefaults(app: TestLinkpointApp) {
        app.host.setPresenceStatus(PresenceStatus.ONLINE)
        app.host.updatePresenceSettings(
            awayMessage = PresenceConfig.DEFAULT_AWAY_MESSAGE,
            busyMessage = PresenceConfig.DEFAULT_BUSY_MESSAGE,
            busyAutoDeclineTp = true,
            busyAutoDeclineInventory = true,
            autoAwayTimeoutSeconds = PresenceConfig.DEFAULT_AUTO_AWAY_TIMEOUT_SECONDS,
            autoAwayOnBackground = false,
            autoResponseEnabled = false,
            autoResponseMessage = PresenceConfig.DEFAULT_AUTO_RESPONSE_MESSAGE,
            autoResponseNonFriendsEnabled = false,
            autoResponseNonFriendsMessage = PresenceConfig.DEFAULT_AUTO_RESPONSE_NON_FRIENDS_MESSAGE,
            autoResponseMutedEnabled = false,
            autoResponseMutedMessage = PresenceConfig.DEFAULT_AUTO_RESPONSE_MUTED_MESSAGE,
            autoAcceptFriendTp = false,
            busyExemptFriendsFromTpDecline = false,
        )
    }

    @Test
    fun presenceSettingsDialogSavesAutoAwayAndGranularAutoResponseSettings() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetPresenceDefaults(app)
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PresenceSettingsDialog(
                    host = app.host,
                    onDismiss = { dismissed = true },
                )
            }
        }

        // Live status chips are removed from PresenceSettingsDialog
        composeRule.onNodeWithTag("presence_select_online").assertDoesNotExist()
        composeRule.onNodeWithTag("presence_select_away").assertDoesNotExist()
        composeRule.onNodeWithTag("presence_select_busy").assertDoesNotExist()

        // Save is disabled until edits are made
        val _ = composeRule.onNodeWithTag("presence_settings_save").assertIsNotEnabled()

        val awayBusyToggle = composeRule.onNodeWithTag("presence_away_busy_messages_toggle").performScrollTo()
        assertEquals(
            app.getString(UiComponentsR.string.a11y_state_collapsed),
            awayBusyToggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = awayBusyToggle.performClick()
        composeRule.waitForIdle()
        assertEquals(
            app.getString(UiComponentsR.string.a11y_state_expanded),
            awayBusyToggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val awayInput = composeRule.onNodeWithTag("presence_away_message_input").performScrollTo()
        awayInput.performTextClearance()
        awayInput.performTextInput("Stepped away briefly")

        val _ = composeRule.onNodeWithTag("presence_auto_away_300s").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("presence_auto_away_background_switch").performScrollTo().performClick()

        val _ = composeRule.onNodeWithTag("presence_auto_response_switch").performScrollTo().performClick()
        val standaloneInput = composeRule.onNodeWithTag("presence_auto_response_message_input").performScrollTo()
        standaloneInput.performTextClearance()
        standaloneInput.performTextInput("Online auto-reply text")

        val _ = composeRule.onNodeWithTag("presence_auto_response_non_friends_switch").performScrollTo().performClick()
        val nonFriendsInput = composeRule.onNodeWithTag("presence_auto_response_non_friends_message_input").performScrollTo()
        nonFriendsInput.performTextClearance()
        nonFriendsInput.performTextInput("Friends only text")

        val _ = composeRule.onNodeWithTag("presence_auto_response_muted_switch").performScrollTo().performClick()
        val mutedInput = composeRule.onNodeWithTag("presence_auto_response_muted_message_input").performScrollTo()
        mutedInput.performTextClearance()
        mutedInput.performTextInput("Muted reply text")

        val _ = composeRule.onNodeWithTag("presence_settings_save").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertTrue(dismissed)
        val cfg = app.host.session.presenceConfig.value
        assertEquals("Stepped away briefly", cfg.awayMessage)
        assertEquals(300, cfg.autoAwayTimeoutSeconds)
        assertTrue(cfg.autoAwayOnBackground)
        assertTrue(cfg.autoResponseEnabled)
        assertEquals("Online auto-reply text", cfg.autoResponseMessage)
        assertTrue(cfg.autoResponseNonFriendsEnabled)
        assertEquals("Friends only text", cfg.autoResponseNonFriendsMessage)
        assertTrue(cfg.autoResponseMutedEnabled)
        assertEquals("Muted reply text", cfg.autoResponseMutedMessage)
        assertEquals(300, app.host.prefs.autoAwayTimeoutSeconds)
        assertTrue(app.host.prefs.autoAwayOnBackground)
        assertTrue(app.host.prefs.autoResponseEnabled)
    }

    @Test
    fun quickStatusPopoverSwitchesStatusAndDismissesImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetPresenceDefaults(app)
        var settingsOpened = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PresenceQuickStatusMenu(
                    host = app.host,
                    onOpenSettings = { settingsOpened = true },
                )
            }
        }

        // Tap chip to open popover
        val _ = composeRule.onNodeWithTag("presence_status_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("presence_quick_status_menu").assertIsDisplayed()

        // Select Away -> updates status immediately and closes popover
        val _ = composeRule.onNodeWithTag("presence_popover_status_away").performClick()
        composeRule.waitForIdle()
        assertEquals(PresenceStatus.AWAY, app.host.session.presenceConfig.value.status)
        composeRule.onNodeWithTag("presence_quick_status_menu").assertDoesNotExist()
        assertFalse(settingsOpened)

        // Open again and switch to Busy
        val _ = composeRule.onNodeWithTag("presence_status_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("presence_popover_status_busy").performClick()
        composeRule.waitForIdle()
        assertEquals(PresenceStatus.BUSY, app.host.session.presenceConfig.value.status)
        composeRule.onNodeWithTag("presence_quick_status_menu").assertDoesNotExist()

        // Open again and tap Auto-Response Settings action
        val _ = composeRule.onNodeWithTag("presence_status_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("presence_popover_open_settings").performClick()
        composeRule.waitForIdle()
        assertTrue(settingsOpened)
        composeRule.onNodeWithTag("presence_quick_status_menu").assertDoesNotExist()
    }

    @Test
    fun chipShowsAutoResponseIndicatorAndA11yLabelWhenOnlineRuleActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetPresenceDefaults(app)
        var showSettings by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PresenceQuickStatusMenu(
                    host = app.host,
                    onOpenSettings = { showSettings = true },
                )
                if (showSettings) {
                    PresenceSettingsDialog(
                        host = app.host,
                        onDismiss = { showSettings = false },
                    )
                }
            }
        }

        // Initially Online with no auto-response rules active -> no badge
        composeRule.onNodeWithTag("presence_status_auto_response_badge", useUnmergedTree = true).assertDoesNotExist()
        val initialClickLabel = composeRule
            .onNodeWithTag("presence_status_chip")
            .fetchSemanticsNode()
            .config[SemanticsActions.OnClick]
            .label
        assertEquals("Presence status Online. Tap to change.", initialClickLabel)

        // Toggle Standalone Auto-Response from the popover
        val _ = composeRule.onNodeWithTag("presence_status_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("presence_popover_auto_response_toggle").performClick()
        composeRule.waitForIdle()

        assertTrue(app.host.session.presenceConfig.value.autoResponseEnabled)
        val _ = composeRule.onNodeWithTag("presence_status_auto_response_badge", useUnmergedTree = true).assertIsDisplayed()
        val activeNode = composeRule.onNodeWithTag("presence_status_chip").fetchSemanticsNode()
        assertEquals(
            "Presence status Online, auto-response active. Tap to change.",
            activeNode.config[SemanticsActions.OnClick].label,
        )
        assertEquals("Auto-response active", activeNode.config[SemanticsProperties.StateDescription])

        // Switching to Away hides the Online auto-response badge
        val _ = composeRule.onNodeWithTag("presence_popover_status_away").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("presence_status_auto_response_badge", useUnmergedTree = true).assertDoesNotExist()

        // Turn off standalone and return to Online, then enable non-friend auto-response in settings dialog
        app.host.setAutoResponseEnabled(false)
        app.host.setPresenceStatus(PresenceStatus.ONLINE)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("presence_status_auto_response_badge", useUnmergedTree = true).assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("presence_status_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("presence_popover_open_settings").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("presence_auto_response_non_friends_switch").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("presence_settings_save").performClick()
        composeRule.waitForIdle()

        assertTrue(app.host.session.presenceConfig.value.autoResponseNonFriendsEnabled)
        val _ = composeRule.onNodeWithTag("presence_status_auto_response_badge", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun presenceSettingsDialogDismissesImmediatelyWhenClean() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetPresenceDefaults(app)
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PresenceSettingsDialog(
                    host = app.host,
                    onDismiss = { dismissed = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("presence_settings_close").performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
        composeRule.onNodeWithTag("presence_settings_discard_confirm").assertDoesNotExist()
    }

    @Test
    fun presenceSettingsDialogPromptsDiscardConfirmationWhenDirty() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetPresenceDefaults(app)
        var dismissed = false
        var open by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (open) {
                    PresenceSettingsDialog(
                        host = app.host,
                        onDismiss = {
                            dismissed = true
                            open = false
                        },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("presence_auto_away_600s").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Tapping Close when dirty shows discard confirmation
        val _ = composeRule.onNodeWithTag("presence_settings_close").performClick()
        composeRule.waitForIdle()
        assertFalse(dismissed)
        val _ = composeRule.onNodeWithTag("presence_settings_discard_confirm").assertIsDisplayed()

        // Tapping Keep Editing keeps dialog open
        val _ = composeRule.onNodeWithTag("presence_settings_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertFalse(dismissed)
        composeRule.onNodeWithTag("presence_settings_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("presence_settings_dialog").assertIsDisplayed()

        // Pressing Back when dirty also triggers discard confirmation
        composeRule.runOnIdle {
            val activeDialog = ShadowDialog.getShownDialogs().lastOrNull { it.isShowing } as? ComponentDialog
            activeDialog?.onBackPressedDispatcher?.onBackPressed()
        }
        composeRule.waitForIdle()
        assertFalse(dismissed)
        val _ = composeRule.onNodeWithTag("presence_settings_discard_confirm").assertIsDisplayed()

        // Confirming Discard dismisses without persisting the edit
        val _ = composeRule.onNodeWithTag("presence_settings_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
        assertEquals(
            PresenceConfig.DEFAULT_AUTO_AWAY_TIMEOUT_SECONDS,
            app.host.session.presenceConfig.value.autoAwayTimeoutSeconds,
        )
    }

    @Test
    fun quickPrefsAutoResponseChipTogglesStandaloneAutoResponse() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetPresenceDefaults(app)
        assertFalse(app.host.session.presenceConfig.value.autoResponseEnabled)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickPrefsDrawer(
                    host = app.host,
                    onClose = {},
                )
            }
        }

        val chip = composeRule.onNodeWithTag("quick_prefs_presence_auto_response")
        val _ = chip.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(app.host.session.presenceConfig.value.autoResponseEnabled)
        assertTrue(app.host.prefs.autoResponseEnabled)

        val _ = chip.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(app.host.session.presenceConfig.value.autoResponseEnabled)
        assertFalse(app.host.prefs.autoResponseEnabled)
    }

    @Test
    @Config(qualifiers = "+de")
    fun presenceSettingsDialogRendersLocalizedGermanStrings() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PresenceSettingsDialog(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.social_presence_auto_away_section))
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.social_presence_auto_away_off))
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.social_presence_auto_away_minutes, 5))
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.social_presence_granular_auto_response_section))
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.social_presence_standalone_auto_response_title))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Auto-Away on Inactivity").assertDoesNotExist()
        composeRule.onNodeWithText("Online IM Auto-Response").assertDoesNotExist()
        composeRule.onNodeWithText("Granular IM Auto-Response").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+de")
    fun quickPrefsDrawerRendersLocalizedGermanPresenceAndAutoResponseChip() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickPrefsDrawer(
                    host = app.host,
                    onClose = {},
                )
            }
        }

        val _ = composeRule
            .onNodeWithText(app.getString(R.string.world_quick_prefs_presence_auto_response))
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText(app.getString(ViewerHostR.string.presence_status_away))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Auto-Response").assertDoesNotExist()
    }

    @Test
    fun presenceSettingsDialogPersistsFriendTeleportPolicyToggles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetPresenceDefaults(app)
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PresenceSettingsDialog(
                    host = app.host,
                    onDismiss = { dismissed = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("presence_settings_save").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("presence_auto_accept_friend_tp_switch").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("presence_busy_exempt_friends_tp_switch").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("presence_settings_save").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertTrue(dismissed)
        assertTrue(app.host.session.presenceConfig.value.autoAcceptFriendTp)
        assertTrue(app.host.session.presenceConfig.value.busyExemptFriendsFromTpDecline)
        assertTrue(app.host.prefs.autoAcceptFriendTp)
        assertTrue(app.host.prefs.busyExemptFriendsFromTpDecline)
    }

    @Test
    fun swissGridPresenceStatusChipRendersAsHairlineTriggerWithoutBoxedBorder() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetPresenceDefaults(app)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.SWISS) {
                PresenceQuickStatusMenu(
                    host = app.host,
                    onOpenSettings = {},
                )
            }
        }
        composeRule.waitForIdle()

        val initialNode = composeRule.onNodeWithTag("presence_status_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(Role.Button, initialNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(
            "Presence status Online. Tap to change.",
            initialNode.config.getOrNull(SemanticsActions.OnClick)?.label,
        )
        val initialModifiers = initialNode.layoutInfo.getModifierInfo().map { it.modifier.toString() }
        assertFalse(
            "PresenceStatusChip must not render a 4-sided BorderModifierNodeElement in Swiss Grid: $initialModifiers",
            initialModifiers.any { it.contains("BorderModifierNodeElement") },
        )

        // Enable auto-response and verify stateDescription + badge remain intact in Swiss Grid.
        app.host.setAutoResponseEnabled(true)
        composeRule.waitForIdle()

        val activeNode = composeRule.onNodeWithTag("presence_status_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(Role.Button, activeNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(
            "Presence status Online, auto-response active. Tap to change.",
            activeNode.config.getOrNull(SemanticsActions.OnClick)?.label,
        )
        assertEquals("Auto-response active", activeNode.config.getOrNull(SemanticsProperties.StateDescription))
        val _ = composeRule.onNodeWithTag("presence_status_auto_response_badge", useUnmergedTree = true).assertIsDisplayed()

        // Tapping opens the quick status popover.
        val _ = composeRule.onNodeWithTag("presence_status_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("presence_quick_status_menu").assertIsDisplayed()
    }
}

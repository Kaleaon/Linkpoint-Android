package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.UserInfoError
import app.linkpoint.core.model.UserInfoState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AccountPrivacySettingsPanelComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun connectedPanelRendersSwitchesEmailSummaryConfirmationAndCallbacks() {
        val onlineToggles = mutableListOf<Boolean>()
        val emailToggles = mutableListOf<Boolean>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                AccountPrivacySettingsPanelContent(
                    isConnected = true,
                    userInfo = UserInfoState(
                        imViaEmail = true,
                        directoryVisibility = UserInfoState.DIRECTORY_VISIBILITY_HIDDEN,
                        email = "resident@example.com",
                        loaded = true,
                        updating = false,
                        lastConfirmedAtMs = 1_700_000_000_000L,
                    ),
                    confirmationMessage = null,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onToggleOnlyFriendsOnline = { onlineToggles += it },
                    onToggleImViaEmail = { emailToggles += it },
                )
            }
        }

        val _ = composeRule.onNodeWithTag(SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Account Privacy").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Friends & groups only · IMs to email on").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Forward offline instant messages to resident@example.com.").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_account_privacy_confirmed").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Synced with Second Life").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("settings_account_privacy_online_visibility")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsOn()
            .performClick()

        val _ = composeRule.onNodeWithTag("settings_account_privacy_im_via_email")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsOn()
            .performClick()

        assertEquals(listOf(false), onlineToggles)
        assertEquals(listOf(false), emailToggles)
    }

    @Test
    fun disconnectedPanelDisablesSwitchesAndShowsDisconnectedNotice() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                AccountPrivacySettingsPanelContent(
                    isConnected = false,
                    userInfo = UserInfoState(),
                    confirmationMessage = null,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onToggleOnlyFriendsOnline = {},
                    onToggleImViaEmail = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("settings_account_privacy_online_visibility")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertIsOff()
        val _ = composeRule.onNodeWithTag("settings_account_privacy_im_via_email")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertIsOff()
        val _ = composeRule.onNodeWithTag("settings_account_privacy_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Connect to a grid to sync account privacy.").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_account_privacy_confirmed").assertDoesNotExist()
    }

    @Test
    fun updatingAndErrorStatesDisplayInlineStatusText() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                AccountPrivacySettingsPanelContent(
                    isConnected = true,
                    userInfo = UserInfoState(
                        imViaEmail = false,
                        directoryVisibility = UserInfoState.DIRECTORY_VISIBILITY_ALL,
                        email = "",
                        loaded = true,
                        updating = true,
                    ),
                    confirmationMessage = null,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onToggleOnlyFriendsOnline = {},
                    onToggleImViaEmail = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("settings_account_privacy_online_visibility").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_account_privacy_im_via_email").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_account_privacy_syncing").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Syncing account privacy with grid…").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "Forward offline instant messages to your registered account email.",
        ).assertIsDisplayed()
    }

    @Test
    fun timeoutErrorDisplaysInlineErrorStatusText() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                AccountPrivacySettingsPanelContent(
                    isConnected = true,
                    userInfo = UserInfoState(
                        imViaEmail = false,
                        directoryVisibility = UserInfoState.DIRECTORY_VISIBILITY_ALL,
                        email = "resident@example.com",
                        loaded = true,
                        updating = false,
                        lastErrorReason = UserInfoError.Timeout,
                    ),
                    confirmationMessage = null,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onToggleOnlyFriendsOnline = {},
                    onToggleImViaEmail = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("settings_account_privacy_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "Could not update account privacy: Timed out waiting for the grid to confirm account privacy.",
        ).assertIsDisplayed()
    }

    @Test
    fun updateFailedDisplaysLocalizedMessageWithoutRawExceptionText() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                AccountPrivacySettingsPanelContent(
                    isConnected = true,
                    userInfo = UserInfoState(
                        imViaEmail = false,
                        directoryVisibility = UserInfoState.DIRECTORY_VISIBILITY_ALL,
                        email = "resident@example.com",
                        loaded = true,
                        updating = false,
                        lastError = "java.net.SocketException: raw stack detail",
                        lastErrorReason = UserInfoError.UpdateFailed,
                    ),
                    confirmationMessage = null,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onToggleOnlyFriendsOnline = {},
                    onToggleImViaEmail = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("settings_account_privacy_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "Could not update account privacy: The grid could not save your account privacy changes.",
        ).assertIsDisplayed()
    }

    @Test
    fun settingsSearchMatchesPrivacyOnlineStatusOfflineImAndEmailForwarding() {
        val descriptor = SETTINGS_PANEL_DESCRIPTORS.first { it.key == SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY }
        assertEquals(SettingsPanelCategory.ACCOUNT_SAFETY, descriptor.category)

        val privacyIdx = SETTINGS_PANEL_DESCRIPTORS.indexOfFirst { it.key == SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY }
        val securityIdx = SETTINGS_PANEL_DESCRIPTORS.indexOfFirst { it.key == SETTINGS_SECURITY_PANEL_KEY }
        assertTrue(
            "Account Privacy must appear directly above Security & Biometrics",
            privacyIdx >= 0 && privacyIdx == securityIdx - 1,
        )

        val queries = listOf("privacy", "online status", "offline im", "email forwarding")
        for (query in queries) {
            val matches = filterSettingsPanels(
                descriptors = SETTINGS_PANEL_DESCRIPTORS,
                query = query,
                titleProvider = {
                    if (it.key == SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY) "Account Privacy" else ""
                },
                keywordsProvider = {
                    if (it.key == SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY) {
                        "privacy online status friends groups offline im email forwarding visibility"
                    } else {
                        ""
                    }
                },
            )
            assertTrue(
                "Expected query '$query' to match Account Privacy panel, got ${matches.map { it.key }}",
                matches.any { it.key == SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY },
            )
        }
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AvatarName
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SetDisplayNameResult
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class EditDisplayNameDialogComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun setSessionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Test
    fun displayNameSaveFailuresResetSubmittingRestoreDismissibilityAndShowServerError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionState(host.session, ConnectionState.CONNECTED)

        var nextAction: suspend (String) -> SetDisplayNameResult = {
            throw IllegalStateException("Not connected to Second Life")
        }
        var updatedName: String? = null
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EditDisplayNameDialog(
                    host = host,
                    currentAvatarName = AvatarName(
                        agentId = UUID.randomUUID(),
                        username = "tester",
                        displayName = "Old Name",
                        legacyFirstName = "Tester",
                        legacyLastName = "Resident",
                    ),
                    onUpdated = { updatedName = it },
                    onDismiss = { dismissed = true },
                    submitDisplayName = { name -> nextAction(name) },
                )
            }
        }
        composeRule.waitForIdle()

        val saveLabel = app.getString(UiComponentsR.string.social_profile_display_name_save)
        val savingLabel = app.getString(UiComponentsR.string.social_profile_display_name_saving)
        val cancelLabel = app.getString(FeatureSocialR.string.social_info_cancel)
        val disconnectedMsg = app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)

        // 1) IllegalStateException (disconnect race during save) routes to disconnected message
        //    and clears submitting so Save/Cancel remain enabled and dialog is dismissible.
        composeRule.onNodeWithTag("profile_display_name_input").performTextClearance()
        composeRule.onNodeWithTag("profile_display_name_input").performTextInput("Aria Vance")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("profile_display_name_save_btn")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(null, updatedName)
        assertFalse(dismissed)
        val _ = composeRule.onNodeWithTag("profile_display_name_save_btn").assertIsEnabled()
        val _ = composeRule.onNodeWithText(saveLabel).assertIsDisplayed()
        composeRule.onNodeWithText(savingLabel).assertDoesNotExist()
        val _ = composeRule.onNodeWithText(cancelLabel).assertIsEnabled()
        val disconnectError = composeRule.onNodeWithTag("profile_display_name_input")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.Error)
        assertEquals(disconnectedMsg, disconnectError)

        // 2) Network IOException maps through toUserFacingError without leaking raw text,
        //    clears submitting, and keeps the dialog dismissible.
        val rawLeak = "SetDisplayName capability HTTP 503 raw-leak-token"
        nextAction = { throw IOException(rawLeak) }
        val _ = composeRule.onNodeWithTag("profile_display_name_save_btn")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("profile_display_name_save_btn").assertIsEnabled()
        val _ = composeRule.onNodeWithText(saveLabel).assertIsDisplayed()
        composeRule.onNodeWithText(savingLabel).assertDoesNotExist()
        val networkError = composeRule.onNodeWithTag("profile_display_name_input")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.Error)
        assertNotNull("Expected serverError to be populated on IOException", networkError)
        assertTrue("Expected non-blank serverError", networkError!!.isNotBlank())
        assertFalse("serverError must not leak raw exception details", networkError.contains("raw-leak-token"))

        // Verify Cancel dismisses cleanly once submitting is reset.
        val _ = composeRule.onNodeWithText(cancelLabel).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertTrue("Dialog should be dismissible after failure", dismissed)
    }

    @Test
    fun displayNameResetButtonSubmitsEmptyPayloadDuringCooldownAndFallsBackToLegacyFullName() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionState(host.session, ConnectionState.CONNECTED)

        val agentId = UUID.randomUUID()
        val submitted = mutableListOf<String>()
        var updatedName: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EditDisplayNameDialog(
                    host = host,
                    currentAvatarName = AvatarName(
                        agentId = agentId,
                        username = "luna.resident",
                        displayName = "Luna ★",
                        legacyFirstName = "Luna",
                        legacyLastName = "Resident",
                        isDisplayNameDefault = false,
                        nextUpdateMs = System.currentTimeMillis() + 5L * 86_400_000L,
                    ),
                    onUpdated = { updatedName = it },
                    onDismiss = {},
                    submitDisplayName = { name ->
                        submitted += name
                        SetDisplayNameResult.Accepted(
                            AvatarName(
                                agentId = agentId,
                                username = "luna.resident",
                                displayName = "",
                                legacyFirstName = "Luna",
                                legacyLastName = "Resident",
                                isDisplayNameDefault = true,
                            ),
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val resetLabel = app.getString(UiComponentsR.string.social_profile_display_name_reset)
        val _ = composeRule.onNodeWithText(resetLabel).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("profile_display_name_reset_btn")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(""), submitted)
        assertEquals("Luna Resident", updatedName)
    }

    @Test
    fun displayNameResetButtonDisabledWhenDisplayNameIsAlreadyDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionState(host.session, ConnectionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EditDisplayNameDialog(
                    host = host,
                    currentAvatarName = AvatarName(
                        agentId = UUID.randomUUID(),
                        username = "luna.resident",
                        displayName = "Luna",
                        legacyFirstName = "Luna",
                        legacyLastName = "Resident",
                        isDisplayNameDefault = true,
                    ),
                    onUpdated = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("profile_display_name_reset_btn")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun displayNameResetFailureResetsSubmittingAndKeepsDialogDismissible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionState(host.session, ConnectionState.CONNECTED)

        var updatedName: String? = null
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                EditDisplayNameDialog(
                    host = host,
                    currentAvatarName = AvatarName(
                        agentId = UUID.randomUUID(),
                        username = "luna.resident",
                        displayName = "Luna ★",
                        legacyFirstName = "Luna",
                        legacyLastName = "Resident",
                        isDisplayNameDefault = false,
                    ),
                    onUpdated = { updatedName = it },
                    onDismiss = { dismissed = true },
                    submitDisplayName = { throw IOException("SetDisplayName reset HTTP 503 raw-reset-leak") },
                )
            }
        }
        composeRule.waitForIdle()

        val resetLabel = app.getString(UiComponentsR.string.social_profile_display_name_reset)
        val resettingLabel = app.getString(UiComponentsR.string.social_profile_display_name_resetting)
        val cancelLabel = app.getString(FeatureSocialR.string.social_info_cancel)

        val _ = composeRule.onNodeWithTag("profile_display_name_reset_btn")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(null, updatedName)
        assertFalse(dismissed)
        val _ = composeRule.onNodeWithTag("profile_display_name_reset_btn").assertIsEnabled()
        val _ = composeRule.onNodeWithText(resetLabel).assertIsDisplayed()
        composeRule.onNodeWithText(resettingLabel).assertDoesNotExist()
        val networkError = composeRule.onNodeWithTag("profile_display_name_input")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.Error)
        assertNotNull("Expected serverError to be populated on reset IOException", networkError)
        assertTrue("Expected non-blank serverError", networkError!!.isNotBlank())
        assertFalse("serverError must not leak raw exception details", networkError.contains("raw-reset-leak"))

        val _ = composeRule.onNodeWithText(cancelLabel).assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertTrue("Dialog should be dismissible after reset failure", dismissed)
    }
}

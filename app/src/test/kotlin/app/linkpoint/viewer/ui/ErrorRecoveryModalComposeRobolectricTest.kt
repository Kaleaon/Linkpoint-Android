package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import app.linkpoint.feature.settings.R as SettingsR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class ErrorRecoveryModalComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun triggerRecoveryError(app: TestLinkpointApp, code: String = "NET_TEST_TIMEOUT", category: String = "network") {
        runBlocking {
            app.host.errorRecoveryManager.setOnlineStatus(true)
            app.host.errorRecoveryManager.enqueueRetry(
                category = category,
                code = code,
                description = "Simulated connection recovery failure",
                maxRetries = 1,
                reportErrorOnFailure = true,
            ) {
                throw IOException("simulated transient failure")
            }
        }
    }

    @Test
    fun collapsedRecoveryModalShowsPlainCopyAndPrimaryActionsOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.bugReporter.setUploadEndpoint("https://reports.example.test/ingest")
        triggerRecoveryError(app, code = "NET_TEST_TIMEOUT", category = "network")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                ErrorRecoveryModal(host = app.host, onNavigateFallback = {})
            }
        }

        val issueText = app.getString(WorldToolsR.string.shell_error_recovery_issue, "NET_TEST_TIMEOUT", "network")
        val _ = composeRule.onNodeWithText(app.getString(WorldToolsR.string.shell_error_recovery_connection_recovery)).assertIsDisplayed()
        composeRule.onNodeWithText(issueText).assertDoesNotExist()

        val retryNode = composeRule.onNodeWithText(app.getString(UiComponentsR.string.shell_error_recovery_retry))
        val _ = retryNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val safeHomeNode = composeRule.onNodeWithText(app.getString(WorldToolsR.string.shell_error_recovery_safe_home))
        val _ = safeHomeNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val returnToLoginNode = composeRule.onNodeWithText(app.getString(WorldToolsR.string.shell_error_recovery_return_to_login))
        val _ = returnToLoginNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val detailsToggle = composeRule.onNodeWithText(app.getString(WorldToolsR.string.core_recovery_show_technical_details))
        val _ = detailsToggle.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        composeRule.onNodeWithText(app.getString(WorldToolsR.string.shell_error_recovery_view_chat)).assertDoesNotExist()
        composeRule.onNodeWithTag("error_recovery_send_endpoint_button").assertDoesNotExist()
        composeRule.onNodeWithText(app.getString(WorldToolsR.string.shell_error_recovery_share_bug_report)).assertDoesNotExist()
    }

    @Test
    fun expandingTechnicalDetailsRevealsRawIssueAndDiagnosticActionsAndKeepsNoticeOnCollapse() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.bugReporter.setUploadEndpoint("https://reports.example.test/ingest")
        triggerRecoveryError(app, code = "SIM_DROP_42", category = "circuit")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                ErrorRecoveryModal(host = app.host, onNavigateFallback = {})
            }
        }

        val issueText = app.getString(WorldToolsR.string.shell_error_recovery_issue, "SIM_DROP_42", "circuit")
        composeRule.onNodeWithText(issueText).assertDoesNotExist()

        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.core_recovery_show_technical_details))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText(issueText).performScrollTo().assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.shell_error_recovery_view_chat))
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val sendButton = composeRule.onNodeWithTag("error_recovery_send_endpoint_button")
        val _ = sendButton.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule
            .onNodeWithContentDescription(app.getString(WorldToolsR.string.shell_error_recovery_send_report_cd))
            .assertExists()
        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.shell_error_recovery_share_bug_report))
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        val _ = sendButton.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("error_recovery_report_notice").fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule
            .onNodeWithTag("error_recovery_report_notice")
            .performScrollTo()
            .assertIsDisplayed()

        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.core_recovery_hide_technical_details))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(issueText).assertDoesNotExist()
        composeRule.onNodeWithTag("error_recovery_send_endpoint_button").assertDoesNotExist()
        val _ = composeRule
            .onNodeWithTag("error_recovery_report_notice")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun invalidEndpointHidesSendButtonWhileKeepingShareReportAvailableInDetails() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.bugReporter.setUploadEndpoint("")
        triggerRecoveryError(app, code = "CAP_TIMEOUT", category = "caps")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                ErrorRecoveryModal(host = app.host, onNavigateFallback = {})
            }
        }

        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.core_recovery_show_technical_details))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("error_recovery_send_endpoint_button").assertDoesNotExist()
        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.shell_error_recovery_share_bug_report))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun recoveryAndBugReportStringsUsePlainCopyWithoutEndpointJargon() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sendLabel = app.getString(SettingsR.string.shell_bug_report_send_to_endpoint)
        val sendingLabel = app.getString(SettingsR.string.shell_bug_report_sending_to_endpoint)
        val sendCd = app.getString(WorldToolsR.string.shell_error_recovery_send_report_cd)
        val captureFailed = app.getString(WorldToolsR.string.shell_bug_report_capture_failed)

        assertFalse("Send label must not expose endpoint jargon: $sendLabel", sendLabel.contains("endpoint", ignoreCase = true))
        assertFalse("Sending label must not expose endpoint jargon: $sendingLabel", sendingLabel.contains("endpoint", ignoreCase = true))
        assertFalse("Recovery send contentDescription must not expose endpoint jargon: $sendCd", sendCd.contains("endpoint", ignoreCase = true))
        assertTrue("Send label must be non-blank", sendLabel.isNotBlank())
        assertTrue("Sending label must be non-blank", sendingLabel.isNotBlank())
        assertEquals("Could not capture diagnostic bug report.", captureFailed)
    }

    @Test
    fun disconnectedSafeHomeButtonNavigatesToProvidedSafeHomeDestination() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        triggerRecoveryError(app, code = "DISCONNECTED_HOME_TEST", category = "network")
        var fallbackTarget: NavDestination? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { !it.light }) {
                ErrorRecoveryModal(
                    host = app.host,
                    onNavigateFallback = { fallbackTarget = it },
                    safeHomeDestination = NavDestination.FRIENDS,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithText(app.getString(WorldToolsR.string.shell_error_recovery_safe_home))
            .performClick()
        composeRule.waitForIdle()

        assertEquals(NavDestination.FRIENDS, fallbackTarget)
    }
}

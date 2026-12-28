package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.Friend
import app.linkpoint.core.tools.TeleportRallyMember
import app.linkpoint.core.tools.TeleportRallyMemberStatus
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class TeleportRallyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val aliceId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val bobId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val carolId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val daveId = UUID.fromString("44444444-4444-4444-4444-444444444444")

    @Test
    fun batchTeleportConfirmDialogDefaultsOfflineSlurlToggleOffAndAllowsOptIn() {
        val online = listOf(Friend(id = aliceId, name = "Alice", rightsGiven = 0, rightsHas = 0, online = true))
        val offline = listOf(
            Friend(id = bobId, name = "Bob", rightsGiven = 0, rightsHas = 0, online = false),
            Friend(id = carolId, name = "Carol", rightsGiven = 0, rightsHas = 0, online = false),
        )
        var confirmedMessage: String? = null
        var confirmedOfflineSlurl: Boolean? = null

        composeRule.setContent {
            MaterialTheme {
                BatchTeleportConfirmDialog(
                    setName = "Club Staff",
                    recipients = online,
                    offlineRecipients = offline,
                    hostSlurl = "secondlife://Ahern/128/128/25",
                    resolveDisplayName = { it.name.orEmpty() },
                    onConfirm = { msg, sendOffline ->
                        confirmedMessage = msg
                        confirmedOfflineSlurl = sendOffline
                    },
                    onDismiss = {},
                )
            }
        }

        // Toggle is strictly OFF by default
        val _ = composeRule.onNodeWithTag("contact_set_batch_tp_offline_slurl_toggle")
            .assertIsDisplayed()
            .assertIsOff()

        // Confirm without enabling toggle -> sendOfflineSlurl == false
        val _ = composeRule.onNodeWithTag("contact_set_batch_tp_confirm_btn").performClick()
        assertFalse(confirmedOfflineSlurl == true)
        assertTrue(confirmedMessage?.isNotBlank() == true)

        // Toggle ON and confirm again -> sendOfflineSlurl == true
        val _ = composeRule.onNodeWithTag("contact_set_batch_tp_offline_slurl_toggle")
            .performClick()
            .assertIsOn()
        val _ = composeRule.onNodeWithTag("contact_set_batch_tp_confirm_btn").performClick()
        assertTrue(confirmedOfflineSlurl == true)
    }

    @Test
    fun conferenceSelectionActionBarExposesBothConferenceAndTeleportActions() {
        var teleportClicked = false
        var conferenceClicked = false

        composeRule.setContent {
            MaterialTheme {
                ConferenceSelectionActionBar(
                    selectedCount = 1,
                    onStart = { conferenceClicked = true },
                    onCancel = {},
                    barTestTag = "friends_conference_action_bar",
                    buttonTestTag = "friends_conference_start_btn",
                    onTeleport = { teleportClicked = true },
                    teleportEnabled = true,
                    teleportButtonTestTag = "friends_conference_teleport_btn",
                )
            }
        }

        // With 1 selected friend: Conference is disabled (<2), Teleport is enabled (>=1)
        val _ = composeRule.onNodeWithTag("friends_conference_start_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("friends_conference_teleport_btn")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertTrue(teleportClicked)
        assertFalse(conferenceClicked)
    }

    @Test
    fun conferenceSelectionActionBarDisablesStartWhenOfflineAndDisplaysErrorBanner() {
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                ConferenceSelectionActionBar(
                    selectedCount = 2,
                    isConnected = false,
                    feedback = AsyncActionFeedback.Error("Unable to start conference right now."),
                    onDismissFeedback = { dismissed = true },
                    feedbackTestTag = "friends_conference_feedback_banner",
                    onStart = {},
                    onCancel = {},
                    barTestTag = "friends_conference_action_bar",
                    buttonTestTag = "friends_conference_start_btn",
                )
            }
        }

        // Even with 2 selected friends, Start is disabled while disconnected.
        val _ = composeRule.onNodeWithTag("friends_conference_start_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("friends_conference_feedback_banner")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Unable to start conference right now.")))
        val _ = composeRule.onNodeWithText("Dismiss").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun teleportRallyStatusCardDisplaysProgressAndDispatchesActions() {
        val rally = sampleRally()
        var detailsOpened = false
        var resendClicked = false
        var conferenceClicked = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                TeleportRallyStatusCard(
                    rally = rally,
                    isConnected = true,
                    onExpandDetails = { detailsOpened = true },
                    onResendPending = { resendClicked = true },
                    onStartConference = { conferenceClicked = true },
                    onDismiss = { dismissed = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("teleport_rally_status_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("1 / 3 arrived").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_rally_offline_badge").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("teleport_rally_details_btn").performClick()
        val _ = composeRule.onNodeWithTag("teleport_rally_resend_btn").performClick()
        val _ = composeRule.onNodeWithTag("teleport_rally_conference_btn").performClick()
        val _ = composeRule.onNodeWithTag("teleport_rally_dismiss_btn").performClick()

        assertTrue(detailsOpened)
        assertTrue(resendClicked)
        assertTrue(conferenceClicked)
        assertTrue(dismissed)
    }

    @Test
    fun teleportRallyDetailContentGroupsMembersByStatusAndWiresActions() {
        val rally = sampleRally()
        var resendClicked = false
        var conferenceClicked = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                TeleportRallyDetailContent(
                    rally = rally,
                    isConnected = true,
                    onResendPending = { resendClicked = true },
                    onStartConference = { conferenceClicked = true },
                    onDismissRally = { dismissed = true },
                    onCloseSheet = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("teleport_rally_detail_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_rally_group_arrived").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_rally_group_accepted").assertIsDisplayed()
        val members = composeRule.onNodeWithTag("teleport_rally_member_list")
        val _ = members.performScrollToNode(hasTestTag("teleport_rally_group_declined"))
        val _ = composeRule.onNodeWithTag("teleport_rally_group_declined").assertIsDisplayed()
        val _ = members.performScrollToNode(hasText("Busy building"))
        val _ = composeRule.onNodeWithText("Busy building").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_rally_member_list")
            .performScrollToNode(hasTestTag("teleport_rally_group_offline_slurl_sent"))
        val _ = composeRule.onNodeWithTag("teleport_rally_group_offline_slurl_sent").assertIsDisplayed()

        val _ = members.performScrollToNode(hasTestTag("teleport_rally_sheet_resend_btn"))
        val _ = composeRule.onNodeWithTag("teleport_rally_sheet_resend_btn").performClick()
        val _ = composeRule.onNodeWithTag("teleport_rally_sheet_conference_btn").performClick()
        val _ = composeRule.onNodeWithTag("teleport_rally_sheet_dismiss_btn").performClick()

        assertTrue(resendClicked)
        assertTrue(conferenceClicked)
        assertTrue(dismissed)
        assertEquals(1, rally.pendingOrDeclinedOnlineIds.size)
    }

    @Test
    fun singleRallyMemberKeepsUsableScrollViewport() {
        val rally = sampleRally().let { it.copy(members = it.members.take(1)) }
        composeRule.setContent {
            MaterialTheme {
                TeleportRallyDetailContent(
                    rally = rally,
                    isConnected = true,
                    onResendPending = {},
                    onStartConference = {},
                    onDismissRally = {},
                    onCloseSheet = {},
                )
            }
        }
        val _ = composeRule.onNodeWithTag("teleport_rally_member_list").assertHeightIsAtLeast(72.dp)
    }

    private fun sampleRally(): TeleportRallyState = TeleportRallyState(
        id = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
        title = "Club Staff",
        hostRegionName = "Ahern",
        hostSlurl = "secondlife://Ahern/128/128/25",
        inviteMessage = "Join me at the stage",
        startedAtMs = 1_000L,
        lastActivityMs = 2_000L,
        members = listOf(
            TeleportRallyMember(
                agentId = aliceId,
                displayName = "Alice",
                isOnlineTarget = true,
                status = TeleportRallyMemberStatus.ARRIVED,
                updatedAtMs = 2_000L,
            ),
            TeleportRallyMember(
                agentId = bobId,
                displayName = "Bob",
                isOnlineTarget = true,
                status = TeleportRallyMemberStatus.ACCEPTED,
                updatedAtMs = 1_500L,
            ),
            TeleportRallyMember(
                agentId = carolId,
                displayName = "Carol",
                isOnlineTarget = true,
                status = TeleportRallyMemberStatus.DECLINED,
                updatedAtMs = 1_600L,
                replyMessage = "Busy building",
            ),
            TeleportRallyMember(
                agentId = daveId,
                displayName = "Dave",
                isOnlineTarget = false,
                status = TeleportRallyMemberStatus.OFFLINE_SLURL_SENT,
                updatedAtMs = 1_700L,
            ),
        ),
    )
}

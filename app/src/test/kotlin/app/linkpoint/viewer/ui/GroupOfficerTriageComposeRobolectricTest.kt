package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.group.GroupMemberInactivityFilter
import app.linkpoint.core.group.GroupMemberSortMode
import app.linkpoint.viewer.data.GroupNoticeTemplate
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GroupOfficerTriageComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun inactivityFilterRowAndBulkActionBarToggleSelectionAndActions() {
        var filter by mutableStateOf(GroupMemberInactivityFilter.ALL)
        var sortMode by mutableStateOf(GroupMemberSortMode.DEFAULT)
        var selectionMode by mutableStateOf(false)
        var selectedCount by mutableStateOf(0)
        var rolesClicked = 0
        var ejectClicked = 0
        var banClicked = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    GroupMembersInactivityFilterRow(
                        inactivityFilter = filter,
                        onInactivityFilterChange = { filter = it },
                        sortMode = sortMode,
                        onSortModeChange = { sortMode = it },
                        canBulkTriage = true,
                        selectionMode = selectionMode,
                        onToggleSelectionMode = { selectionMode = !selectionMode },
                        eligibleVisibleCount = 3,
                        allEligibleSelected = selectedCount == 3,
                        onToggleSelectAllVisible = { selectedCount = if (selectedCount == 3) 0 else 3 },
                    )
                    if (selectionMode) {
                        GroupMembersBulkActionBar(
                            selectedCount = selectedCount,
                            canManageRoles = true,
                            canEject = true,
                            canBan = true,
                            isConnected = true,
                            applyOverlayBottomPadding = false,
                            onBulkRoles = { rolesClicked++ },
                            onBulkEject = { ejectClicked++ },
                            onBulkBan = { banClicked++ },
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("group_members_inactivity_chip_30d").performClick()
        composeRule.waitForIdle()
        assertEquals(GroupMemberInactivityFilter.OVER_30_DAYS, filter)

        val _ = composeRule.onNodeWithTag("group_members_selection_mode_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(selectionMode)
        val _ = composeRule.onNodeWithTag("group_members_bulk_eject_btn").assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("group_members_select_all_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(3, selectedCount)

        val _ = composeRule.onNodeWithTag("group_members_bulk_roles_btn").assertIsEnabled().performClick()
        val _ = composeRule.onNodeWithTag("group_members_bulk_eject_btn").assertIsEnabled().performClick()
        val _ = composeRule.onNodeWithTag("group_members_bulk_ban_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, rolesClicked)
        assertEquals(1, ejectClicked)
        assertEquals(1, banClicked)
    }

    @Test
    fun memberCardInSelectionModeRendersCheckboxAndProtectedOwnerLockRow() {
        val eligibleId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val ownerId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        var toggled = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    GroupMemberCard(
                        agentId = eligibleId,
                        displayName = "Alex Vance",
                        subtitle = "Member · 42d ago",
                        isSelf = false,
                        isFriend = false,
                        isConnected = true,
                        canAssignRoles = true,
                        canEject = true,
                        canBan = true,
                        onOpenProfile = {},
                        onSendIm = {},
                        onOfferTeleport = {},
                        onAddFriend = {},
                        onAssignRoles = {},
                        onEject = {},
                        onBan = {},
                        selectionMode = true,
                        isSelected = false,
                        isProtected = false,
                        onToggleSelect = { toggled++ },
                    )
                    GroupMemberCard(
                        agentId = ownerId,
                        displayName = "Elena Rostova",
                        subtitle = "Owner · Online",
                        isSelf = false,
                        isFriend = false,
                        isConnected = true,
                        canAssignRoles = true,
                        canEject = false,
                        canBan = false,
                        onOpenProfile = {},
                        onSendIm = {},
                        onOfferTeleport = {},
                        onAddFriend = {},
                        onAssignRoles = {},
                        onEject = {},
                        onBan = {},
                        selectionMode = true,
                        isSelected = false,
                        isProtected = true,
                        onToggleSelect = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("group_member_checkbox_$eligibleId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_member_card_$eligibleId").performClick()
        composeRule.waitForIdle()
        assertEquals(1, toggled)

        val _ = composeRule.onNodeWithTag("group_member_protected_$ownerId").assertIsDisplayed()
        composeRule.onNodeWithTag("group_member_checkbox_$ownerId").assertDoesNotExist()
    }

    @Test
    fun bulkSafetyConfirmDialogShowsSkippedProtectedWarningAndConfirms() {
        var confirmed = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BulkMemberSafetyConfirmDialog(
                    actionKind = BulkMemberActionKind.EJECT,
                    groupName = "Builders Guild",
                    selectedCount = 4,
                    skippedProtectedCount = 2,
                    onConfirm = { confirmed++ },
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("group_bulk_protected_warning").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_bulk_safety_confirm_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(1, confirmed)
    }

    @Test
    fun scheduledNoticesSummaryStripAndQueueCardExposeManageAndSendNow() {
        var managed = 0
        var sentNow = 0
        val dueNotice = ScheduledGroupNotice(
            id = "sched-1",
            accountScope = "acc",
            groupId = UUID.randomUUID().toString(),
            groupName = "Builders Guild",
            subject = "Saturday Showcase",
            body = "Starts at noon SLT",
            scheduledAtMs = System.currentTimeMillis() + 3_600_000L,
            createdAtMs = System.currentTimeMillis(),
            status = ScheduledNoticeStatus.DUE_OFFLINE,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    ScheduledNoticesSummaryStrip(
                        scheduledNotices = listOf(dueNotice),
                        onManageClick = { managed++ },
                    )
                    ScheduledNoticesQueueCard(
                        scheduledNotices = listOf(dueNotice),
                        isConnected = true,
                        onSendNow = { sentNow++ },
                        onCancelNotice = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("group_scheduled_notices_summary_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_scheduled_notices_manage_btn").performClick()
        val _ = composeRule.onNodeWithTag("group_scheduled_notice_send_now_sched-1").performClick()
        composeRule.waitForIdle()
        assertEquals(1, managed)
        assertEquals(1, sentNow)
    }

    @Test
    fun postGroupNoticeComposerAutoSavesDraftAndLoadsTemplate() {
        var savedSubject: String? = null
        var dismissed = 0
        val template = GroupNoticeTemplate(
            id = "tpl-welcome",
            groupId = UUID.randomUUID().toString(),
            name = "Weekly Kickoff",
            subject = "Weekly Kickoff",
            body = "Welcome everyone to this week's build session!",
            createdAtMs = 100L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PostGroupNoticeDialogContent(
                    inv = app.linkpoint.core.model.InventoryState(),
                    onSendNotice = { _, _, _ -> Result.success(Unit) },
                    onDismiss = { dismissed++ },
                    attachmentPickerSheet = { _, _ -> },
                    templates = listOf(template),
                    onSaveDraft = { subject, _, _, _ -> savedSubject = subject },
                    onSaveTemplate = { _, _, _, _, _ -> },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("group_post_notice_templates_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_notice_template_item_tpl-welcome").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Weekly Kickoff").assertIsDisplayed()
        composeRule.onNodeWithTag("group_post_notice_subject").performTextInput("!")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_post_notice_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissed)
        assertTrue(savedSubject?.contains("Weekly Kickoff") == true)
    }

    @Test
    fun postGroupNoticeComposerCanScheduleNotice() {
        var scheduledSubject: String? = null
        var scheduledAtMs = 0L
        var dismissed = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PostGroupNoticeDialogContent(
                    inv = app.linkpoint.core.model.InventoryState(),
                    onSendNotice = { _, _, _ -> Result.success(Unit) },
                    onDismiss = { dismissed++ },
                    attachmentPickerSheet = { _, _ -> },
                    onScheduleNotice = { subject, _, _, atMs ->
                        scheduledSubject = subject
                        scheduledAtMs = atMs
                        Result.success(Unit)
                    },
                )
            }
        }

        composeRule.onNodeWithTag("group_post_notice_subject").performTextInput("Friday Party")
        val _ = composeRule.onNodeWithTag("group_post_notice_mode_schedule").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_post_notice_send").performClick()
        composeRule.waitForIdle()

        assertEquals("Friday Party", scheduledSubject)
        assertTrue(scheduledAtMs > System.currentTimeMillis() - 60_000L)
        assertEquals(1, dismissed)
    }
}

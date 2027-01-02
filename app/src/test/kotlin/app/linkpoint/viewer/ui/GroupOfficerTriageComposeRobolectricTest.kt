package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.group.GroupMemberInactivityFilter
import app.linkpoint.core.group.GroupMemberSortMode
import app.linkpoint.core.inventory.NotecardEmbedBlockedReason
import app.linkpoint.core.model.GroupBanEntry
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.GroupNoticeTemplate
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeFailureCode
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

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
        var selectedCount by mutableIntStateOf(0)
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
        var isSelected by mutableStateOf(false)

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
                        isSelected = isSelected,
                        isProtected = false,
                        onToggleSelect = {
                            toggled++
                            isSelected = !isSelected
                        },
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

        val cardNode = composeRule.onNodeWithTag("group_member_card_$eligibleId")
        val _ = cardNode
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        val mergedText = cardNode.fetchSemanticsNode().config[SemanticsProperties.Text]
            .joinToString(" ") { it.text }
        assertTrue(mergedText.contains("Alex Vance"))
        assertTrue(mergedText.contains("Member · 42d ago"))

        val _ = composeRule
            .onNodeWithTag("group_member_checkbox_$eligibleId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = composeRule
            .onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assertCountEquals(1)

        val _ = cardNode.performClick()
        composeRule.waitForIdle()
        assertEquals(1, toggled)
        val _ = cardNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

        val _ = composeRule.onNodeWithTag("group_member_protected_$ownerId").assertIsDisplayed()
        composeRule.onNodeWithTag("group_member_checkbox_$ownerId", useUnmergedTree = true).assertDoesNotExist()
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

    @Test
    fun banEntryCardSelectionModeExposesSingleLabeledCheckboxAndNonSelectionKeepsUnbanButton() {
        val selectedBanId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val regularBanId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val selectedEntry = GroupBanEntry(agentId = selectedBanId, banDateIso = "2026-10-01")
        val regularEntry = GroupBanEntry(agentId = regularBanId, banDateIso = "2026-10-02")
        var isBanSelected by mutableStateOf(false)
        var toggledId: UUID? = null
        var unbannedId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    GroupBanEntryCard(
                        entry = selectedEntry,
                        resolvedName = "Morgan Slate",
                        selectionMode = true,
                        isBanSelected = isBanSelected,
                        onToggleBanSelected = { id ->
                            toggledId = id
                            isBanSelected = !isBanSelected
                        },
                        onUnban = {},
                    )
                    GroupBanEntryCard(
                        entry = regularEntry,
                        resolvedName = "Riley Ash",
                        selectionMode = false,
                        isBanSelected = false,
                        onToggleBanSelected = {},
                        onUnban = { unbannedId = it.agentId },
                    )
                }
            }
        }

        val banCard = composeRule.onNodeWithTag("group_ban_row_$selectedBanId")
        val _ = banCard
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        val mergedText = banCard.fetchSemanticsNode().config[SemanticsProperties.Text]
            .joinToString(" ") { it.text }
        assertTrue(mergedText.contains("Morgan Slate"))
        assertTrue(mergedText.contains("2026-10-01"))
        assertTrue(mergedText.contains(selectedBanId.toString()))

        val _ = composeRule
            .onNodeWithTag("group_ban_checkbox_$selectedBanId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        val _ = composeRule
            .onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assertCountEquals(1)

        val _ = banCard.performClick()
        composeRule.waitForIdle()
        assertEquals(selectedBanId, toggledId)
        val _ = banCard.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

        val _ = composeRule
            .onNodeWithTag("group_ban_row_$regularBanId")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Role))
        val _ = composeRule.onNodeWithTag("group_unban_$regularBanId").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(regularBanId, unbannedId)
    }

    @Test
    fun inactivityFilterRowAndBulkActionBarExposeSelectableGroupAndPoliteStatus() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    GroupMembersInactivityFilterRow(
                        inactivityFilter = GroupMemberInactivityFilter.ALL,
                        onInactivityFilterChange = {},
                        sortMode = GroupMemberSortMode.DEFAULT,
                        onSortModeChange = {},
                        canBulkTriage = true,
                        selectionMode = true,
                        onToggleSelectionMode = {},
                        eligibleVisibleCount = 3,
                        allEligibleSelected = false,
                        onToggleSelectAllVisible = {},
                    )
                    GroupMembersBulkActionBar(
                        selectedCount = 2,
                        canManageRoles = true,
                        canEject = true,
                        canBan = true,
                        isConnected = true,
                        applyOverlayBottomPadding = false,
                        onBulkRoles = {},
                        onBulkEject = {},
                        onBulkBan = {},
                    )
                }
            }
        }

        listOf("all", "30d", "90d", "unknown").forEach { suffix ->
            val chipNode = composeRule
                .onNodeWithTag("group_members_inactivity_chip_$suffix")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            assertTrue(
                "Expected SelectableGroup ancestor for group_members_inactivity_chip_$suffix",
                hasSelectableGroupAncestor(chipNode),
            )
        }
        listOf(
            "group_members_sort_button",
            "group_members_selection_mode_toggle",
            "group_members_select_all_btn",
        ).forEach { tag ->
            val node = composeRule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode()
            assertFalse(
                "Expected $tag to stay outside SelectableGroup",
                hasSelectableGroupAncestor(node),
            )
        }

        val _ = composeRule
            .onNodeWithTag("group_members_selected_count_label")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun bulkAssignRolesDialogModeChipsExposeSelectableGroup() {
        val roleId = UUID.fromString("55555555-5555-5555-5555-555555555555")
        val ownerRoleId = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val roles = listOf(
            GroupRoleData(
                roleId = roleId,
                name = "Officers",
                title = "Officer",
                description = "Moderators",
                powers = 0L,
                memberCount = 2,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BulkAssignRolesDialog(
                    memberCount = 2,
                    roles = roles,
                    ownerRoleId = ownerRoleId,
                    effectivePowers = GroupPowers.ROLE_ASSIGN_MEMBER or GroupPowers.ROLE_REMOVE_MEMBER,
                    isConnected = true,
                    onApply = { _, _ -> null },
                    onDismiss = {},
                )
            }
        }

        listOf("group_bulk_roles_mode_add", "group_bulk_roles_mode_remove").forEach { tag ->
            val chipNode = composeRule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode()
            assertTrue(
                "Expected SelectableGroup ancestor for $tag",
                hasSelectableGroupAncestor(chipNode),
            )
        }
    }

    @Test
    fun scheduledNoticesQueueCardExposesSectionHeadingSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val headingText = app.getString(R.string.group_scheduled_notices_section_title)
        val notice = ScheduledGroupNotice(
            id = "sched-heading-1",
            accountScope = "acc",
            groupId = UUID.randomUUID().toString(),
            groupName = "Builders Guild",
            subject = "Sunday Build Jam",
            body = "Bring your latest mesh.",
            scheduledAtMs = System.currentTimeMillis() + 3_600_000L,
            createdAtMs = System.currentTimeMillis(),
            status = ScheduledNoticeStatus.PENDING,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScheduledNoticesQueueCard(
                    scheduledNotices = listOf(notice),
                    isConnected = true,
                    onSendNow = {},
                    onCancelNotice = {},
                )
            }
        }

        val _ = composeRule
            .onNodeWithText(headingText)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun scheduledNoticesQueueCardRendersLocalizedFailureCodeAndGenericFallbackForLegacyEntries() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val typedFailedNotice = ScheduledGroupNotice(
            id = "sched-failed-typed",
            accountScope = "acc",
            groupId = UUID.randomUUID().toString(),
            groupName = "Builders Guild",
            subject = "Typed Failure Notice",
            body = "Body",
            scheduledAtMs = System.currentTimeMillis() - 60_000L,
            createdAtMs = System.currentTimeMillis() - 120_000L,
            status = ScheduledNoticeStatus.FAILED,
            lastError = "RAW_DIAGNOSTIC_DO_NOT_SHOW",
            lastErrorCode = ScheduledNoticeFailureCode.ATTACHMENT_LIBRARY_ITEM,
        )
        val legacyFailedNotice = ScheduledGroupNotice(
            id = "sched-failed-legacy",
            accountScope = "acc",
            groupId = UUID.randomUUID().toString(),
            groupName = "Builders Guild",
            subject = "Legacy Failure Notice",
            body = "Body",
            scheduledAtMs = System.currentTimeMillis() - 60_000L,
            createdAtMs = System.currentTimeMillis() - 120_000L,
            status = ScheduledNoticeStatus.FAILED,
            lastError = "LEGACY_RAW_ENGLISH_ERROR",
            lastErrorCode = null,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScheduledNoticesQueueCard(
                    scheduledNotices = listOf(typedFailedNotice, legacyFailedNotice),
                    isConnected = true,
                    onSendNow = {},
                    onCancelNotice = {},
                )
            }
        }

        val expectedTypedStatus = app.getString(
            FeatureSocialR.string.group_scheduled_notice_status_failed_detail,
            app.getString(R.string.group_notice_attachment_blocked_library_item),
        )
        val expectedGenericStatus = app.getString(FeatureSocialR.string.group_scheduled_notice_status_failed)

        val _ = composeRule.onNodeWithText(expectedTypedStatus).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedGenericStatus).assertIsDisplayed()
        composeRule.onNodeWithText("RAW_DIAGNOSTIC_DO_NOT_SHOW", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("LEGACY_RAW_ENGLISH_ERROR", substring = true).assertDoesNotExist()

        // Verify all typed error enums resolve to localized non-English text in German locale.
        val germanConfig = Configuration(app.resources.configuration).apply {
            setLocale(Locale.GERMAN)
        }
        val germanContext = app.createConfigurationContext(germanConfig)

        for (code in ScheduledNoticeFailureCode.entries) {
            val en = app.getString(code.messageResId())
            val de = germanContext.getString(code.messageResId())
            assertTrue("Expected non-blank English text for $code", en.isNotBlank())
            assertTrue("Expected non-blank German text for $code", de.isNotBlank())
            assertNotEquals("Expected localized German text for $code", en, de)
        }
        for (reason in GroupNoticeAttachmentBlockedReason.entries) {
            val en = app.getString(reason.messageResId)
            val de = germanContext.getString(reason.messageResId)
            assertTrue("Expected non-blank English text for $reason", en.isNotBlank())
            assertTrue("Expected non-blank German text for $reason", de.isNotBlank())
            assertNotEquals("Expected localized German text for $reason", en, de)
        }
        for (reason in NotecardEmbedBlockedReason.entries) {
            val en = app.getString(reason.messageResId())
            val de = germanContext.getString(reason.messageResId())
            assertTrue("Expected non-blank English text for $reason", en.isNotBlank())
            assertTrue("Expected non-blank German text for $reason", de.isNotBlank())
            assertNotEquals("Expected localized German text for $reason", en, de)
        }
    }

    private fun hasSelectableGroupAncestor(node: SemanticsNode): Boolean {
        var current = node.parent
        while (current != null) {
            if (SemanticsProperties.SelectableGroup in current.config) {
                return true
            }
            current = current.parent
        }
        return false
    }
}

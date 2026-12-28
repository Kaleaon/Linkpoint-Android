package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RlvaSetGroupComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val controllerId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1")

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    private fun applySetGroupLock(app: TestLinkpointApp, enabled: Boolean) {
        app.host.setRlvaEnabled(enabled)
        app.host.session.rlva.enabled = enabled
        val _ = app.host.session.rlva.processCommand(
            controllerId,
            "Collar",
            if (enabled) "@setgroup=n" else "@setgroup=y",
        )
        setSessionFlow(app.host.session, "_rlvaRestrictions", app.host.session.rlva.activeRestrictions())
    }

    private fun testGroupProfile(
        groupId: UUID,
        name: String,
        memberTitle: String = "Member",
        memberCount: Int = 10,
        roleCount: Int = 2,
    ): GroupProfile = GroupProfile(
        groupId = groupId,
        name = name,
        charter = "",
        memberTitle = memberTitle,
        founderId = Messages.NULL_UUID,
        insigniaId = Messages.NULL_UUID,
        membershipFee = 0,
        openEnrollment = true,
        memberCount = memberCount,
        roleCount = roleCount,
    )

    private fun hasStateDescription(expected: String): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expected)

    @Test
    fun localizedNoticeMapsRlvaSetGroupRestricted() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val notice = ViewerNotice.Error(
            "Changing active group is restricted by RLVa",
            typedReason = SessionNoticeReason.RlvaSetGroupRestricted,
        )
        assertEquals(
            app.getString(R.string.core_notice_rlva_setgroup_restricted),
            notice.formatLocalized(app),
        )
    }

    @Test
    fun groupsListAndBannerDisableTagControlsUnderSetGroupAndReenableWhenDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activeGroupId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherGroupId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val groups = listOf(
            GroupInfo(activeGroupId, "Builders Guild", acceptNotices = true),
            GroupInfo(otherGroupId, "Explorers Club", acceptNotices = true),
        )
        val lockedState = app.getString(R.string.world_rlva_locked_state)

        applySetGroupLock(app, enabled = true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupsListAndNoticesView(
                    host = host,
                    groups = groups,
                    activeSessions = emptySet(),
                    groupChat = emptyMap(),
                    liveNotices = emptyList(),
                    chatUnread = ChatUnreadState(),
                    unreadGroupNotices = emptyMap(),
                    activeGroupId = activeGroupId,
                    profiles = emptyMap(),
                    titlesMap = emptyMap(),
                    groupSearchQuery = "",
                    onGroupSearchQueryChange = {},
                    groupSortMode = GroupListSortMode.NAME,
                    onGroupSortModeChange = {},
                    onSelectGroup = {},
                    onOpenGroupRoles = {},
                    digestTotalCount = 0,
                    digestUnreadCount = 0,
                    digestAttachmentCount = 0,
                    onOpenNoticesDigest = {},
                    prefUpdateFailedMsg = "Failed",
                    runGroupInlineSessionAction = { _, block -> block() },
                    modals = GroupsModalState(),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("groups_active_title_rlva_locked").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_clear_active_tag_button")
            .assertIsNotEnabled()
            .assert(hasStateDescription(lockedState))
        val _ = composeRule.onNodeWithTag("group_activate_tag_$activeGroupId")
            .assertIsNotEnabled()
            .assert(hasStateDescription(lockedState))
        val _ = composeRule.onNodeWithTag("group_activate_tag_$otherGroupId")
            .assertIsNotEnabled()
            .assert(hasStateDescription(lockedState))
        // Chat, Roles, and Notices controls remain unaffected by @setgroup=n.
        val _ = composeRule.onNodeWithTag("group_open_chat_$activeGroupId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("group_open_roles_$activeGroupId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("group_toggle_notices_$activeGroupId").assertIsEnabled()

        // Disabling RLVa immediately re-enables group controls.
        app.host.setRlvaEnabled(false)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("groups_active_title_rlva_locked").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("group_clear_active_tag_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("group_activate_tag_$activeGroupId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("group_activate_tag_$otherGroupId").assertIsEnabled()
    }

    @Test
    fun groupDetailDisablesTagTitleAndActiveLeaveWhileAllowingNonActiveLeave() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activeGroupId = UUID.fromString("33333333-3333-4333-8333-333333333331")
        val otherGroupId = UUID.fromString("33333333-3333-4333-8333-333333333332")
        val roleId = UUID.fromString("44444444-4444-4444-8444-444444444441")
        val lockedState = app.getString(R.string.world_rlva_locked_state)
        val activeGroup = GroupInfo(activeGroupId, "Active Guild", acceptNotices = true)
        val otherGroup = GroupInfo(otherGroupId, "Other Guild", acceptNotices = true)
        val titles = listOf(GroupTitle(roleId = roleId, title = "Member", selected = true))

        applySetGroupLock(app, enabled = true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.lazy.LazyColumn {
                    groupDetailOverviewItems(
                        host = host,
                        current = activeGroup,
                        profile = testGroupProfile(groupId = activeGroupId, name = "Active Guild"),
                        groupTitles = titles,
                        groupRoles = emptyList(),
                        groupTitlesLoader = GroupInlineLoaderController(
                            state = GroupInlineLoadState.Idle,
                            retry = {},
                        ),
                        activeRoleTitle = "Member",
                        totalMembersCount = 10,
                        totalRolesCount = 2,
                        totalContributedTier = null,
                        isActive = true,
                        canChangeIdentity = false,
                        canSendNotices = false,
                        canInvite = false,
                        titleUpdateFailedMsg = "Failed",
                        prefUpdateFailedMsg = "Failed",
                        runGroupInlineSessionAction = { _, block -> block() },
                        modals = GroupsModalState(),
                        cs = androidx.compose.material3.MaterialTheme.colorScheme,
                        canSetGroup = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_title_$roleId")
            .assertIsNotEnabled()
            .assert(hasStateDescription(lockedState))
        val _ = composeRule.onNodeWithTag("group_leave_button")
            .performScrollTo()
            .assertIsNotEnabled()
            .assert(hasStateDescription(lockedState))

        // Verify leaving a non-active group remains enabled under @setgroup=n.
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.lazy.LazyColumn {
                    groupDetailOverviewItems(
                        host = host,
                        current = otherGroup,
                        profile = testGroupProfile(groupId = otherGroupId, name = "Other Guild", memberCount = 5, roleCount = 1),
                        groupTitles = titles,
                        groupRoles = emptyList(),
                        groupTitlesLoader = GroupInlineLoaderController(
                            state = GroupInlineLoadState.Idle,
                            retry = {},
                        ),
                        activeRoleTitle = "Member",
                        totalMembersCount = 5,
                        totalRolesCount = 1,
                        totalContributedTier = null,
                        isActive = false,
                        canChangeIdentity = false,
                        canSendNotices = false,
                        canInvite = false,
                        titleUpdateFailedMsg = "Failed",
                        prefUpdateFailedMsg = "Failed",
                        runGroupInlineSessionAction = { _, block -> block() },
                        modals = GroupsModalState(),
                        cs = androidx.compose.material3.MaterialTheme.colorScheme,
                        canSetGroup = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_title_$roleId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("group_leave_button")
            .performScrollTo()
            .assertIsEnabled()
    }

    @Test
    fun groupsRolesSubViewDisablesRoleTitleChipsUnderSetGroup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.fromString("55555555-5555-4555-8555-555555555551")
        val roleId = UUID.fromString("55555555-5555-4555-8555-555555555552")
        val lockedState = app.getString(R.string.world_rlva_locked_state)
        val group = GroupInfo(groupId, "Roles Guild", acceptNotices = true)

        applySetGroupLock(app, enabled = true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupsRolesSubView(
                    host = host,
                    groups = listOf(group),
                    activeGroupId = groupId,
                    current = group,
                    rolesGroupId = groupId,
                    titlesMap = mapOf(groupId to listOf(GroupTitle(roleId, "Officer", selected = false))),
                    rolesMap = emptyMap(),
                    profiles = mapOf(groupId to testGroupProfile(groupId = groupId, name = "Roles Guild")),
                    isConnected = true,
                    disconnectedMsg = "Disconnected",
                    titleUpdateFailedMsg = "Failed",
                    roleTitleLoadFailedMsg = "Failed",
                    roleTitleLoadTimeoutMsg = "Timeout",
                    rolesLoadFailedMsg = "Failed",
                    rolesLoadTimeoutMsg = "Timeout",
                    runGroupInlineSessionAction = { _, block -> block() },
                    onSelectRolesGroupId = {},
                    onBackToGroups = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_roles_title_$roleId")
            .assertIsNotEnabled()
            .assert(hasStateDescription(lockedState))
    }

    @Test
    fun gridSearchGroupDetailDialogDisablesActivateButtonUnderSetGroup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val lockedState = app.getString(R.string.world_rlva_locked_state)
        val groupId = UUID.fromString("66666666-6666-4666-8666-666666666661")
        val profile = testGroupProfile(groupId = groupId, name = "Search Guild", memberCount = 12, roleCount = 3)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchGroupDetailDialog(
                    profile = profile,
                    isMember = true,
                    needsFeeConfirmation = false,
                    isConnected = true,
                    canSetGroup = false,
                    groupJoinController = GroupJoinController(),
                    onOpenFounderProfile = {},
                    onActivateTag = {},
                    onStartGroupChat = {},
                    onDispatchJoin = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_group_activate")
            .assertIsNotEnabled()
            .assert(hasStateDescription(lockedState))
        val _ = composeRule.onNodeWithTag("grid_search_group_chat").assertIsEnabled()
    }

    @Test
    fun rlvaAuditSheetDisplaysSetGroupDescriptionAndGuardChip() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        applySetGroupLock(app, enabled = true)

        val expectedFlag = app.getString(R.string.social_rlva_flag_setgroup_locked)
        val expectedDesc = app.getString(R.string.social_rlva_desc_setgroup)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = app.host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val summary = composeRule.onNodeWithTag("rlva_active_guards_summary").assertIsDisplayed()
        val _ = summary.assertTextContains(expectedFlag, substring = true)
        val _ = composeRule.onNodeWithText("(@setgroup=n)", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedDesc, substring = true).assertIsDisplayed()
    }
}

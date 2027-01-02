package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class GroupsBannerActionsAndRolePowersComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionDisconnected(session: ViewerSession) {
        setSessionFlow(session, "_state", ConnectionState.RECONNECTING)
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = null
        circuitField.set(session, null)
    }

    private fun setSessionConnected(session: ViewerSession, agentId: UUID = UUID.randomUUID()) {
        val sessionId = UUID.randomUUID()
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, agentId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, sessionId)

        val loginField = ViewerSession::class.java.getDeclaredField("login")
        loginField.isAccessible = true
        loginField.set(
            session,
            LoginResult(
                agentId = agentId.toString(),
                sessionId = sessionId.toString(),
                secureSessionId = UUID.randomUUID().toString(),
                circuitCode = 1234,
                simIp = "127.0.0.1",
                simPort = 9000,
                seedCapability = "",
                firstName = "Test",
                lastName = "Resident",
                regionX = 1000,
                regionY = 1000,
                message = "Welcome",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
            ),
        )

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)

        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
    }

    @Test
    fun activeTitleBannerResolvesTitleFallbacksAndEmptyStateWith48dpTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("60000000-0000-0000-0000-000000000001")
        val roleId = UUID.fromString("60000000-0000-0000-0000-000000000010")
        val groupName = "Caledon Steampunk Society"

        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(GroupInfo(groupId, groupName, acceptNotices = true)),
        )
        setSessionFlow(app.host.session, "_activeGroupId", groupId)
        setSessionFlow(
            app.host.session,
            "_groupTitles",
            mapOf(
                groupId to listOf(
                    GroupTitle(roleId = roleId, title = "Chief Airshipwright", selected = true),
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groupProfiles",
            mapOf(
                groupId to GroupProfile(
                    groupId = groupId,
                    name = groupName,
                    charter = "Steam & brass.",
                    memberTitle = "Profile Fallback Title",
                    founderId = UUID.randomUUID(),
                    insigniaId = UUID(0L, 0L),
                    membershipFee = 0,
                    openEnrollment = true,
                    memberCount = 42,
                    roleCount = 3,
                ),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupsScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        // Selected title from titlesMap takes precedence and group name is displayed.
        val _ = composeRule.onNodeWithTag("groups_active_title_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("groups_active_title_value")
            .assertIsDisplayed()
            .assertTextContains("Chief Airshipwright")
        val _ = composeRule.onNodeWithTag("groups_active_group_name")
            .assertIsDisplayed()
            .assertTextContains(groupName)
        val _ = composeRule.onNodeWithTag("group_create_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("group_clear_active_tag_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Removing titlesMap falls back to profiles[activeGroupId]?.memberTitle.
        setSessionFlow(app.host.session, "_groupTitles", emptyMap<UUID, List<GroupTitle>>())
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("groups_active_title_value")
            .assertIsDisplayed()
            .assertTextContains("Profile Fallback Title")

        // Removing profile falls back to group name.
        setSessionFlow(app.host.session, "_groupProfiles", emptyMap<UUID, GroupProfile>())
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("groups_active_title_value")
            .assertIsDisplayed()
            .assertTextContains(groupName)

        // Clearing activeGroupId shows none state and hides the clear button.
        setSessionFlow<UUID?>(app.host.session, "_activeGroupId", null)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("groups_active_title_none").assertIsDisplayed()
        composeRule.onNodeWithTag("group_clear_active_tag_button").assertDoesNotExist()
    }

    @Test
    fun narrow360dpGroupCardPlacesFullWidthNameAboveWrapping48dpFooterActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("61000000-0000-0000-0000-000000000001")
        val longName = "International Builders & Collaborative Scripters Guild"

        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(GroupInfo(groupId, longName, acceptNotices = true, listInProfile = true)),
        )
        setSessionFlow<UUID?>(app.host.session, "_activeGroupId", null)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupsScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("group_row_$groupId").getUnclippedBoundsInRoot()
        val nameBounds = composeRule.onNodeWithTag("group_name_$groupId", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("group_footer_$groupId", useUnmergedTree = true).getUnclippedBoundsInRoot()

        // Footer sits strictly below group name, giving the group name full width beside the icon.
        assertTrue(
            "Expected footer (${footerBounds.top}) below group name (${nameBounds.bottom})",
            footerBounds.top >= nameBounds.bottom,
        )
        val nameWidth = nameBounds.right - nameBounds.left
        val cardWidth = cardBounds.right - cardBounds.left
        assertTrue(
            "Expected group name width ($nameWidth) to span most of card width ($cardWidth) on 360dp viewport",
            nameWidth >= cardWidth * 0.7f,
        )

        // All 4 footer quick actions are displayed, have >= 48dp touch height, and stay inside card bounds.
        val actionTags = listOf(
            "group_open_chat_$groupId",
            "group_activate_tag_$groupId",
            "group_open_roles_$groupId",
            "group_toggle_notices_$groupId",
        )
        actionTags.forEach { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            val _ = node.assertHeightIsAtLeast(48.dp)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $tag right (${bounds.right}) within card right (${cardBounds.right})",
                bounds.right <= cardBounds.right + 1.dp,
            )
        }
    }

    @Test
    fun rolesActionOpensPreselectedRolesSubViewWithDecodedPowerChipsAndBackReturnsToGroups() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val activeId = UUID.fromString("62000000-0000-0000-0000-000000000001")
        val targetId = UUID.fromString("62000000-0000-0000-0000-000000000002")
        val roleId = UUID.fromString("62000000-0000-0000-0000-000000000020")

        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(
                GroupInfo(activeId, "Alpha Guild", acceptNotices = true),
                GroupInfo(targetId, "Beta Artisans", acceptNotices = true),
            ),
        )
        setSessionFlow(app.host.session, "_activeGroupId", activeId)
        setSessionFlow(
            app.host.session,
            "_groupTitles",
            mapOf(targetId to listOf(GroupTitle(roleId, "Master Artisan", selected = true))),
        )
        setSessionFlow(
            app.host.session,
            "_groupRoles",
            mapOf(
                targetId to listOf(
                    GroupRoleData(
                        roleId = roleId,
                        name = "Officers",
                        title = "Master Artisan",
                        description = "Manages invites and notices.",
                        powers = GroupPowers.MEMBER_INVITE or GroupPowers.NOTICES_SEND,
                        memberCount = 4,
                    ),
                ),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupsScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        // Tapping Roles on Beta Artisans switches to roles sub-view with Beta Artisans preselected.
        val _ = composeRule.onNodeWithTag("group_open_roles_$targetId")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("roles", app.host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_GROUPS])
        val _ = composeRule.onNodeWithTag("groups_roles_view").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("groups_roles_selected_group_title")
            .assertIsDisplayed()
            .assertTextContains("Beta Artisans")
        val _ = composeRule.onNodeWithTag("group_role_row_$roleId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_role_powers_$roleId").assertIsDisplayed()

        // Decoded localized ability chips are rendered inside the role card.
        val _ = composeRule.onNodeWithText(app.getString(R.string.group_ability_invite)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.group_ability_send_notices)).assertIsDisplayed()

        // Back to Groups header button has >= 48dp touch height and returns to the groups sub-view.
        val backBtn = composeRule.onNodeWithTag("groups_roles_back_button")
        val _ = backBtn.assertIsDisplayed()
        val _ = backBtn.assertHeightIsAtLeast(48.dp)
        val _ = backBtn.performClick()
        composeRule.waitForIdle()

        assertEquals("groups", app.host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_GROUPS])
        val _ = composeRule.onNodeWithTag("groups_screen").assertIsDisplayed()
    }

    @Test
    fun noticesActionTogglesAcceptNoticesPreservingListInProfileAndGuardsDisconnectedSession() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("63000000-0000-0000-0000-000000000001")

        setSessionConnected(app.host.session)
        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(GroupInfo(groupId, "Notice Test Group", acceptNotices = true, listInProfile = false)),
        )
        setSessionFlow<UUID?>(app.host.session, "_activeGroupId", null)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snackbarHostState = remember { SnackbarHostState() }
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        GroupsScreen(app.host)
                        SnackbarHost(hostState = snackbarHostState)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Connected: toggling Notices flips acceptNotices from true -> false and preserves listInProfile = false.
        val _ = composeRule.onNodeWithTag("group_toggle_notices_$groupId").performClick()
        composeRule.waitForIdle()

        val updated = app.host.session.groups.value.first { it.id == groupId }
        assertFalse("Expected acceptNotices to toggle off", updated.acceptNotices)
        assertFalse("Expected listInProfile to remain preserved as false", updated.listInProfile)

        // Disconnected: tapping Notices does not mutate state and shows the disconnected snackbar.
        setSessionDisconnected(app.host.session)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_toggle_notices_$groupId").performClick()
        composeRule.waitForIdle()

        val afterDisconnected = app.host.session.groups.value.first { it.id == groupId }
        assertFalse("Expected acceptNotices to stay unchanged while disconnected", afterDisconnected.acceptNotices)
        val _ = composeRule
            .onNodeWithText(app.getString(UiComponentsR.string.shell_reconnecting_action_unavailable))
            .assertIsDisplayed()
    }

    @Test
    fun groupListCardRendersCharterRoleFallbackMemberCountUnreadPillAndOmitsDuplicateNoticeText() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("64000000-0000-0000-0000-000000000001")
        val roleId = UUID.fromString("64000000-0000-0000-0000-000000000010")
        val charterText =
            "Collaborative urban architectural collective building the historic Bay City municipal grid and public tramway system across mainland sims."

        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(GroupInfo(groupId, "Bay City Builders", acceptNotices = true)),
        )
        setSessionFlow(app.host.session, "_activeGroupId", groupId)
        setSessionFlow(
            app.host.session,
            "_groupTitles",
            mapOf(
                groupId to listOf(
                    GroupTitle(roleId = roleId, title = "Chief Surveyor", selected = true),
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groupProfiles",
            mapOf(
                groupId to GroupProfile(
                    groupId = groupId,
                    name = "Bay City Builders",
                    charter = charterText,
                    memberTitle = "Profile Fallback Surveyor",
                    founderId = UUID.randomUUID(),
                    insigniaId = UUID(0L, 0L),
                    membershipFee = 0,
                    openEnrollment = true,
                    memberCount = 412,
                    roleCount = 4,
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = UUID.randomUUID(),
                    groupId = groupId,
                    groupName = "Bay City Builders",
                    senderName = "Mayor",
                    subject = "Tramway maintenance",
                    body = "Scheduled maintenance at noon.",
                    timestampMs = 1_700_000_000_000L,
                ),
                GroupNotice(
                    id = UUID.randomUUID(),
                    groupId = groupId,
                    groupName = "Bay City Builders",
                    senderName = "Mayor",
                    subject = "Parcel open house",
                    body = "Tour begins at 3 PM.",
                    timestampMs = 1_700_000_100_000L,
                ),
            ),
        )
        setSessionFlow(app.host.session, "_unreadGroupNoticeCounts", mapOf(groupId to 4))
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupsScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_charter_$groupId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Collaborative urban architectural collective", substring = true)
        val _ = composeRule.onNodeWithTag("group_role_chip_$groupId", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("group_role_chip_$groupId")) and
                hasText(app.getString(FeatureSocialR.string.social_info_group_role_chip, "Chief Surveyor")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_member_count_chip_$groupId", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("group_member_count_chip_$groupId")) and
                hasText(app.resources.getQuantityString(R.plurals.social_profile_group_members, 412, 412)),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_unread_notices_badge_$groupId", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("group_unread_notices_badge_$groupId")) and
                hasText(
                    app.resources.getQuantityString(
                        FeatureSocialR.plurals.social_info_group_unread_notice_count,
                        4,
                        4,
                    ),
                ),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        // Status line keeps active tag + notice preference and omits duplicate notice/member text when unread badge is shown.
        val statusNode = composeRule.onNodeWithTag("group_status_$groupId", useUnmergedTree = true)
        val _ = statusNode.assertIsDisplayed()
        val statusText = statusNode.fetchSemanticsNode().config[SemanticsProperties.Text]
            .joinToString("") { it.text }
        assertTrue("Expected active tag prefix in status: $statusText", statusText.contains("Active Tag"))
        assertTrue("Expected notice preference in status: $statusText", statusText.contains("Receives group notices"))
        assertFalse("Expected duplicate notice count omitted when unread badge shown: $statusText", statusText.contains("2 notices"))
        assertFalse("Expected member count omitted from status when shown as chip: $statusText", statusText.contains("412 members"))

        // Removing titlesMap falls back to GroupProfile.memberTitle.
        setSessionFlow(app.host.session, "_groupTitles", emptyMap<UUID, List<GroupTitle>>())
        composeRule.waitForIdle()

        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("group_role_chip_$groupId")) and
                hasText(app.getString(FeatureSocialR.string.social_info_group_role_chip, "Profile Fallback Surveyor")),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        // Clearing unread counts hides the unread pill and restores the total notice count suffix in the status line.
        setSessionFlow(app.host.session, "_unreadGroupNoticeCounts", emptyMap<UUID, Int>())
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("group_unread_notices_badge_$groupId", useUnmergedTree = true).assertDoesNotExist()
        val updatedStatusText = composeRule.onNodeWithTag("group_status_$groupId", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.Text]
            .joinToString("") { it.text }
        assertTrue("Expected notice count suffix restored when unread count is 0: $updatedStatusText", updatedStatusText.contains("2 notices"))
    }

    @Test
    fun groupListCardGracefullyOmitsMetadataWhenProfileMissingAndCountsZero() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("65000000-0000-0000-0000-000000000001")

        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(GroupInfo(groupId, "Empty Profile Guild", acceptNotices = false)),
        )
        setSessionFlow(app.host.session, "_groupProfiles", emptyMap<UUID, GroupProfile>())
        setSessionFlow(app.host.session, "_groupTitles", emptyMap<UUID, List<GroupTitle>>())
        setSessionFlow(app.host.session, "_unreadGroupNoticeCounts", emptyMap<UUID, Int>())
        setSessionFlow<UUID?>(app.host.session, "_activeGroupId", null)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupsScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_row_$groupId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_name_$groupId", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_status_$groupId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains(app.getString(FeatureSocialR.string.social_info_group_notices_off))
        composeRule.onNodeWithTag("group_charter_$groupId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("group_metadata_$groupId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("group_role_chip_$groupId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("group_member_count_chip_$groupId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("group_unread_notices_badge_$groupId", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun contactsGroupsTabRendersGroupMetadataAndUnreadNoticePill() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("66000000-0000-0000-0000-000000000001")
        val roleId = UUID.fromString("66000000-0000-0000-0000-000000000010")

        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(GroupInfo(groupId, "Sansara Cartographers", acceptNotices = true)),
        )
        setSessionFlow(
            app.host.session,
            "_groupTitles",
            mapOf(
                groupId to listOf(
                    GroupTitle(roleId = roleId, title = "Route Surveyor", selected = true),
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groupProfiles",
            mapOf(
                groupId to GroupProfile(
                    groupId = groupId,
                    name = "Sansara Cartographers",
                    charter = "Mapping the highways, waterways, and historic public roads across Sansara.",
                    memberTitle = "Member",
                    founderId = UUID.randomUUID(),
                    insigniaId = UUID(0L, 0L),
                    membershipFee = 0,
                    openEnrollment = true,
                    memberCount = 88,
                    roleCount = 2,
                ),
            ),
        )
        setSessionFlow(app.host.session, "_unreadGroupNoticeCounts", mapOf(groupId to 3))
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_CONTACTS, "groups")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ContactsScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_charter_$groupId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Mapping the highways", substring = true)
        val _ = composeRule.onNodeWithTag("group_role_chip_$groupId", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("group_role_chip_$groupId")) and
                hasText(app.getString(FeatureSocialR.string.social_info_group_role_chip, "Route Surveyor")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_member_count_chip_$groupId", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("group_member_count_chip_$groupId")) and
                hasText(app.resources.getQuantityString(R.plurals.social_profile_group_members, 88, 88)),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_unread_notices_badge_$groupId", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("group_unread_notices_badge_$groupId")) and
                hasText(
                    app.resources.getQuantityString(
                        FeatureSocialR.plurals.social_info_group_unread_notice_count,
                        3,
                        3,
                    ),
                ),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun hydrateMissingGroupProfilesEffectSkipsDisconnectedAndDeduplicatesRequests() {
        val loadedId = UUID.fromString("67000000-0000-0000-0000-000000000001")
        val missingIdA = UUID.fromString("67000000-0000-0000-0000-000000000002")
        val missingIdB = UUID.fromString("67000000-0000-0000-0000-000000000003")
        val requested = mutableListOf<UUID>()
        var isConnected by mutableStateOf(false)
        var profiles by mutableStateOf(
            mapOf(
                loadedId to GroupProfile(
                    groupId = loadedId,
                    name = "Loaded Guild",
                    charter = "Already hydrated.",
                    memberTitle = "Member",
                    founderId = UUID.randomUUID(),
                    insigniaId = UUID(0L, 0L),
                    membershipFee = 0,
                    openEnrollment = true,
                    memberCount = 10,
                    roleCount = 1,
                ),
            ),
        )
        val groups = listOf(
            GroupInfo(loadedId, "Loaded Guild", acceptNotices = true),
            GroupInfo(missingIdA, "Missing Guild A", acceptNotices = true),
            GroupInfo(missingIdB, "Missing Guild B", acceptNotices = true),
        )

        composeRule.setContent {
            HydrateMissingGroupProfilesEffect(
                groups = groups,
                profiles = profiles,
                isConnected = isConnected,
                requestDelayMs = 0L,
                onRequestProfile = { requested += it },
            )
        }
        composeRule.waitForIdle()
        assertTrue("Expected no profile requests while disconnected", requested.isEmpty())

        isConnected = true
        composeRule.waitForIdle()
        assertEquals(listOf(missingIdA, missingIdB), requested)

        // Updating profiles or toggling connection does not re-request already requested group IDs in the same session.
        profiles = profiles + (
            missingIdA to GroupProfile(
                groupId = missingIdA,
                name = "Missing Guild A",
                charter = "Hydrated now.",
                memberTitle = "Scout",
                founderId = UUID.randomUUID(),
                insigniaId = UUID(0L, 0L),
                membershipFee = 0,
                openEnrollment = true,
                memberCount = 15,
                roleCount = 2,
            )
            )
        composeRule.waitForIdle()
        assertEquals(listOf(missingIdA, missingIdB), requested)
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class RlvaSetGroupComposeRobolectricTest {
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
    fun groupsListAndBannerDisableTagControlsUnderSetGroupLockAndReEnableWhenRlvaDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionConnected(host.session)

        val activeGroupId = UUID.fromString("71000000-0000-4000-8000-000000000001")
        val secondGroupId = UUID.fromString("71000000-0000-4000-8000-000000000002")
        val collarId = UUID.fromString("71000000-0000-4000-8000-000000000099")
        val groups = listOf(
            GroupInfo(id = activeGroupId, name = "Alpha Builders", acceptNotices = true, listInProfile = true),
            GroupInfo(id = secondGroupId, name = "Beta Explorers", acceptNotices = true, listInProfile = true),
        )
        setSessionFlow(host.session, "_groups", groups)
        setSessionFlow(host.session, "_activeGroupId", activeGroupId)

        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setgroup=n")
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        GroupsScreen(host = host)
                        SnackbarHost(hostState = snackbarHostState)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("groups_active_title_rlva_lock").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_clear_active_tag_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("group_activate_tag_$activeGroupId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("group_activate_tag_$secondGroupId").assertIsNotEnabled()

        // Disabling RLVa immediately re-enables all group tag controls.
        host.setRlvaEnabled(false)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_clear_active_tag_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("group_activate_tag_$activeGroupId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("group_activate_tag_$secondGroupId").assertIsEnabled()
    }

    @Test
    fun groupDetailDisablesTagTitleAndActiveLeaveButAllowsLeavingNonActiveGroup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionConnected(host.session)

        val activeGroupId = UUID.fromString("72000000-0000-4000-8000-000000000001")
        val otherGroupId = UUID.fromString("72000000-0000-4000-8000-000000000002")
        val roleId = UUID.fromString("72000000-0000-4000-8000-000000000010")
        val collarId = UUID.fromString("72000000-0000-4000-8000-000000000099")

        val activeGroup = GroupInfo(id = activeGroupId, name = "Active Guild", acceptNotices = true, listInProfile = true)
        val otherGroup = GroupInfo(id = otherGroupId, name = "Side Club", acceptNotices = true, listInProfile = true)

        setSessionFlow(host.session, "_groups", listOf(activeGroup, otherGroup))
        setSessionFlow(host.session, "_activeGroupId", activeGroupId)
        setSessionFlow(
            host.session,
            "_groupTitles",
            mapOf(
                activeGroupId to listOf(GroupTitle(roleId = roleId, title = "Member", selected = true)),
                otherGroupId to listOf(GroupTitle(roleId = roleId, title = "Guest", selected = true)),
            ),
        )

        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setgroup=n")
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    GroupsScreen(host = host, initialSelectedGroupId = activeGroupId)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_activate_tag").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("group_detail_titles_rlva_lock").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_title_$roleId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("group_detail_list").performScrollToNode(hasTestTag("group_leave_button"))
        val _ = composeRule.onNodeWithTag("group_leave_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("group_leave_rlva_lock").assertIsDisplayed()

        // Switch active group to a different group so the viewed group is no longer active;
        // leaving a non-active group must become enabled under @setgroup=n.
        setSessionFlow(host.session, "_activeGroupId", otherGroupId)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_leave_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("group_activate_tag").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("group_detail_list").performScrollToNode(hasTestTag("group_title_$roleId"))
        val _ = composeRule.onNodeWithTag("group_title_$roleId").assertIsNotEnabled()
    }

    @Test
    fun groupsRolesSubViewDisablesRoleTitleChipsUnderSetGroupLock() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionConnected(host.session)

        val groupId = UUID.fromString("73000000-0000-4000-8000-000000000001")
        val roleId = UUID.fromString("73000000-0000-4000-8000-000000000010")
        val collarId = UUID.fromString("73000000-0000-4000-8000-000000000099")
        val group = GroupInfo(id = groupId, name = "Role Builders", acceptNotices = true, listInProfile = true)

        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setgroup=n")
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupsRolesSubView(
                    host = host,
                    groups = listOf(group),
                    activeGroupId = groupId,
                    current = group,
                    rolesGroupId = groupId,
                    titlesMap = mapOf(groupId to listOf(GroupTitle(roleId = roleId, title = "Architect", selected = true))),
                    rolesMap = emptyMap(),
                    profiles = emptyMap(),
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

        val _ = composeRule.onNodeWithTag("group_roles_titles_rlva_lock").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roles_title_$roleId").assertIsNotEnabled()
    }

    @Test
    fun gridSearchGroupDetailDisablesActivateButtonAndNeverShowsSuccessWhenActivateGroupReturnsFalse() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionConnected(host.session)

        val groupId = UUID.fromString("74000000-0000-4000-8000-000000000001")
        val collarId = UUID.fromString("74000000-0000-4000-8000-000000000099")
        val profile = GroupProfile(
            groupId = groupId,
            name = "Search Guild",
            charter = "A test guild",
            memberTitle = "Member",
            memberCount = 12,
            roleCount = 3,
            founderId = UUID(0L, 0L),
            insigniaId = UUID(0L, 0L),
            openEnrollment = true,
            membershipFee = 0,
            showInList = true,
            maturePublish = false,
            allowPublish = true,
            powersMask = 0L,
        )

        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@setgroup=n")
        host.session.setRlvaEnabled(true)

        var successShown = false
        val onActivateTag = {
            var activated = false
            if (runConnectedSessionAction(session = host.session) {
                    activated = host.session.activateGroup(profile.groupId)
                } && activated
            ) {
                successShown = true
            }
        }

        // Direct invocation (e.g. stale click) must return false and never set success banner.
        onActivateTag()
        assertFalse(successShown)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchGroupDetailDialog(
                    profile = profile,
                    isMember = true,
                    needsFeeConfirmation = false,
                    isConnected = true,
                    canSetGroup = rememberRlvaCanSetGroup(host),
                    groupJoinController = remember { GroupJoinController() },
                    onOpenFounderProfile = {},
                    onActivateTag = onActivateTag,
                    onStartGroupChat = {},
                    onDispatchJoin = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_group_activate").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("grid_search_group_rlva_lock").assertIsDisplayed()
        assertEquals(
            app.getString(UiComponentsR.string.core_notice_rlva_setgroup_restricted),
            SessionNoticeReason.RlvaSetGroupRestricted.formatLocalized(app),
        )
    }
}

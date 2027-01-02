package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.feature.social.TestFeatureSocialApp
import app.linkpoint.viewer.ScreenSubViewRegistry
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupsTitlesSubViewComposeRobolectricTest {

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

        activeCircuit?.close()
        val circuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        activeCircuit = circuit
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(session, circuit)

        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
    }

    private fun seedGroupTitles(session: ViewerSession, map: Map<UUID, List<GroupTitle>>) {
        val socialStateField = ViewerSession::class.java.getDeclaredField("socialState")
        socialStateField.isAccessible = true
        val socialState = socialStateField.get(session)
        val backingField = socialState.javaClass.getDeclaredField("groupTitlesBacking")
        backingField.isAccessible = true
        val backing = backingField.get(socialState)
        val setMethod = backing.javaClass.getMethod("set", Any::class.java, Any::class.java)
        map.forEach { (groupId, titles) ->
            setMethod.invoke(backing, groupId, titles)
        }
        setSessionFlow(session, "_groupTitles", map)
    }

    @Test
    fun switchTitleChipNavigatesToTitlesSubviewAndSupportsSearchAssignAndActivate() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val host = app.host
        setSessionConnected(host.session)
        host.groupTitleRegionCoordinator.bindAccount("agni_${"a".repeat(64)}")

        val buildersId = UUID.randomUUID()
        val leadRoleId = UUID.randomUUID()
        val studioId = UUID.randomUUID()
        val managerRoleId = UUID.randomUUID()

        setSessionFlow(
            host.session,
            "_groups",
            listOf(
                GroupInfo(id = buildersId, name = "Linden Builders Guild", acceptNotices = true),
                GroupInfo(id = studioId, name = "Solstice Mesh Studio", acceptNotices = true),
            ),
        )
        setSessionFlow(host.session, "_activeGroupId", buildersId)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Ahern", access = 13, handle = 42L))
        seedGroupTitles(
            host.session,
            mapOf(
                buildersId to listOf(GroupTitle(roleId = leadRoleId, title = "Lead Builder", selected = true)),
                studioId to listOf(GroupTitle(roleId = managerRoleId, title = "Store Manager", selected = false)),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    Box(Modifier.fillMaxSize()) {
                        GroupsScreen(host = host, showSubViewFilterBar = true)
                        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }

        // Switch Title chip is visible with >= 48dp touch target and opens the Titles subview.
        composeRule.onNodeWithTag("group_switch_title_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals("titles", host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_GROUPS))
        composeRule.onNodeWithTag("groups_titles_view").assertIsDisplayed()

        // Assign Store Manager to Ahern and toggle Default.
        val studioTag = "${studioId}_$managerRoleId"
        composeRule.onNodeWithTag("groups_titles_view")
            .performScrollToNode(hasTestTag("group_title_row_$studioTag"))
        composeRule.onNodeWithTag("group_title_assign_region_$studioTag")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(studioId, host.groupTitleRegionCoordinator.rules.value.regionRules["ahern"]?.groupId)

        composeRule.onNodeWithTag("group_title_default_$studioTag")
            .performClick()
        composeRule.waitForIdle()
        assertEquals(studioId, host.groupTitleRegionCoordinator.rules.value.defaultAssignment?.groupId)

        // Search by group/role filters immediately.
        composeRule.onNodeWithTag("groups_titles_view")
            .performScrollToNode(hasTestTag("groups_titles_search_input"))
        composeRule.onNodeWithTag("groups_titles_search_input").performTextInput("Store Manager")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("groups_titles_view")
            .performScrollToNode(hasTestTag("group_title_row_$studioTag"))
        composeRule.onNodeWithTag("group_title_row_$studioTag").assertIsDisplayed()
        composeRule.onNodeWithTag("group_title_row_${buildersId}_$leadRoleId").assertDoesNotExist()

        // Tapping the Store Manager card activates Solstice Mesh Studio + Store Manager role.
        composeRule.onNodeWithTag("group_title_row_$studioTag").performClick()
        composeRule.waitForIdle()
        assertEquals(studioId, host.session.activeGroupId.value)
        assertTrue(host.session.groupTitles.value[studioId]?.first { it.roleId == managerRoleId }?.selected == true)

        // Tapping No active group clears the active group.
        composeRule.onNodeWithTag("groups_titles_view")
            .performScrollToNode(hasTestTag("group_title_no_active_group_row"))
        composeRule.onNodeWithTag("group_title_no_active_group_row").performClick()
        composeRule.waitForIdle()
        assertNull(host.session.activeGroupId.value)
    }

    @Test
    fun rlvaSetGroupLockDisablesTitleActivationAndShowsLockNotice() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val host = app.host
        setSessionConnected(host.session)
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@setgroup=n")
        host.session.setRlvaEnabled(true)

        val buildersId = UUID.randomUUID()
        val leadRoleId = UUID.randomUUID()
        val studioId = UUID.randomUUID()
        val managerRoleId = UUID.randomUUID()

        setSessionFlow(
            host.session,
            "_groups",
            listOf(
                GroupInfo(id = buildersId, name = "Linden Builders Guild", acceptNotices = true),
                GroupInfo(id = studioId, name = "Solstice Mesh Studio", acceptNotices = true),
            ),
        )
        setSessionFlow(host.session, "_activeGroupId", buildersId)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Ahern", access = 13, handle = 43L))
        seedGroupTitles(
            host.session,
            mapOf(
                buildersId to listOf(GroupTitle(roleId = leadRoleId, title = "Lead Builder", selected = true)),
                studioId to listOf(GroupTitle(roleId = managerRoleId, title = "Store Manager", selected = false)),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "titles")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GroupsScreen(host = host, showSubViewFilterBar = false)
            }
        }

        composeRule.onNodeWithTag("groups_titles_rlva_lock").assertIsDisplayed()
        assertFalse(host.session.rlva.canSetGroup())

        // Tapping another row or No active group must not change activeGroupId under RLVa lock.
        val studioTag = "${studioId}_$managerRoleId"
        composeRule.onNodeWithTag("groups_titles_view")
            .performScrollToNode(hasTestTag("group_title_row_$studioTag"))
        composeRule.onNodeWithTag("group_title_row_$studioTag").performClick()
        composeRule.waitForIdle()
        assertEquals(buildersId, host.session.activeGroupId.value)

        composeRule.onNodeWithTag("groups_titles_view")
            .performScrollToNode(hasTestTag("group_title_no_active_group_row"))
        composeRule.onNodeWithTag("group_title_no_active_group_row").performClick()
        composeRule.waitForIdle()
        assertEquals(buildersId, host.session.activeGroupId.value)
    }
}

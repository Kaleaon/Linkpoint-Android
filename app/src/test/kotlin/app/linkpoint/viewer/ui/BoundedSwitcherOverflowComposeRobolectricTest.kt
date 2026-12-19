package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = TestLinkpointApp::class)
class BoundedSwitcherOverflowComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun groupThreadSwitcherCapsInlineChipsAndOpensOverflowGroup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groups = (1..8).map { idx ->
            GroupInfo(
                id = UUID(0x100L, idx.toLong()),
                name = "Guild $idx",
                acceptNotices = true,
            )
        }
        setSessionFlow(host.session, "_groups", groups)
        setSessionFlow(host.session, "_activeGroupSessions", emptySet<UUID>())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(360.dp).fillMaxSize()) {
                    ChatScreen(host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("group_thread_switcher_strip").assertIsDisplayed()
        // First 6 groups (alphabetical Guild 1..Guild 6) are rendered inline; Guild 7 & Guild 8 are routed to overflow.
        val _ = composeRule.onNodeWithTag("group_thread_chip_${groups[0].id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_thread_chip_${groups[5].id}").assertIsDisplayed()
        composeRule.onNodeWithTag("group_thread_chip_${groups[6].id}").assertDoesNotExist()
        composeRule.onNodeWithTag("group_thread_chip_${groups[7].id}").assertDoesNotExist()

        val overflowBtn = composeRule.onNodeWithTag("group_thread_switcher_overflow_button")
        val _ = overflowBtn.assertIsDisplayed()
        val _ = composeRule.onNodeWithContentDescription("More groups (2)").assertIsDisplayed()
        val _ = overflowBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_thread_switcher_overflow_menu").assertIsDisplayed()
        val overflowLast = composeRule.onNodeWithTag("group_thread_overflow_${groups[7].id}")
        val _ = overflowLast.assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Selecting the overflow group opens that group conversation and collapses the strip.
        composeRule.onNodeWithTag("group_thread_switcher_strip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("group_header_more_button").assertIsDisplayed()
    }

    @Test
    fun postDisconnectChatSheetCapsImAndGroupThreadStripsAndKeepsSelectedOverflowThreadInline() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        val imPeerIds = (1..8).map { UUID(0x200L, it.toLong()) }
        val imEntries = imPeerIds.mapIndexed { index, peerId ->
            ChatEntry(
                id = (index + 1).toLong(),
                timestampMs = 1_000L + index,
                fromId = peerId,
                fromName = "Peer ${index + 1}",
                text = "Hello from Peer ${index + 1}",
                kind = ChatKind.IM,
            )
        }
        val groupIds = (1..8).map { UUID(0x300L, it.toLong()) }
        val groups = groupIds.mapIndexed { index, gid ->
            GroupInfo(id = gid, name = "Group ${index + 1}", acceptNotices = true)
        }
        val groupChat = groupIds.mapIndexed { index, gid ->
            gid to listOf(
                GroupChatEntry(
                    id = (100 + index).toLong(),
                    timestampMs = 2_000L + index,
                    groupId = gid,
                    fromId = UUID(0x400L, index.toLong()),
                    fromName = "Member ${index + 1}",
                    text = "Group msg ${index + 1}",
                ),
            )
        }.toMap()

        setSessionFlow(host.session, "_chat", imEntries)
        setSessionFlow(host.session, "_groups", groups)
        setSessionFlow(host.session, "_groupChat", groupChat)

        val notice = DisconnectNotice(
            reason = "Connection lost",
            regionName = "TestRegion",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PostDisconnectChatSheet(
                    host = host,
                    notice = notice,
                    reconnectLabel = "Reconnect",
                    canReconnect = true,
                    onDismiss = {},
                    onReconnect = {},
                )
            }
        }

        // Switch to IM tab: 6 inline chips + overflow menu for remaining 2 IM threads.
        val _ = composeRule.onNodeWithTag("post_disconnect_chat_tab_im")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("post_disconnect_chat_im_threads").assertIsDisplayed()
        val imOverflowBtn = composeRule.onNodeWithTag("post_disconnect_chat_im_threads_overflow_button")
        val _ = imOverflowBtn.assertIsDisplayed()
        val _ = composeRule.onNodeWithContentDescription("More IM threads (2)").assertIsDisplayed()
        val _ = imOverflowBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val overflowPeerKey = "im_${imPeerIds[0]}"
        val _ = composeRule.onNodeWithTag("post_disconnect_chat_thread_overflow_$overflowPeerKey")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Selected overflow thread moves inline and is marked selected.
        val _ = composeRule.onNodeWithTag("post_disconnect_chat_thread_$overflowPeerKey")
            .assertIsDisplayed()
            .assertIsSelected()

        // Switch to Groups tab: 6 inline chips + overflow menu for remaining 2 group threads.
        val _ = composeRule.onNodeWithTag("post_disconnect_chat_tab_groups")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("post_disconnect_chat_group_threads").assertIsDisplayed()
        val groupOverflowBtn = composeRule.onNodeWithTag("post_disconnect_chat_group_threads_overflow_button")
        val _ = groupOverflowBtn.assertIsDisplayed()
        val _ = composeRule.onNodeWithContentDescription("More group threads (2)").assertIsDisplayed()
        val _ = groupOverflowBtn.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val overflowGroupKey = "group_${groupIds[0]}"
        val _ = composeRule.onNodeWithTag("post_disconnect_chat_thread_overflow_$overflowGroupKey")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("post_disconnect_chat_thread_$overflowGroupKey")
            .assertIsDisplayed()
            .assertIsSelected()
    }

    @Test
    fun areaSearchPanelScrollsFiltersAndResultsTogetherAt320DpAnd200PercentFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        session.scene.putForTest(
            SimObject(
                localId = 501L,
                fullId = UUID(5L, 501L),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 30f),
                text = "Compact Viewport Chair",
            ),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.size(width = 320.dp, height = 480.dp)) {
                        AreaSearchPanel(host = app.host)
                    }
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithText("1 matches in region", substring = true).assertExists()
                true
            }.getOrDefault(false)
        }

        // Single LazyColumn scrolls past the search field & 9 wrapped filter chips to reveal the result row.
        val _ = composeRule.onNodeWithTag("area_search_results_list")
            .performScrollToNode(hasTestTag("area_search_row_501"))
        val _ = composeRule.onNodeWithTag("area_search_row_501").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("area_search_results_list")
            .performScrollToNode(hasTestTag("area_search_input"))
        val _ = composeRule.onNodeWithTag("area_search_input").assertIsDisplayed()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }
}

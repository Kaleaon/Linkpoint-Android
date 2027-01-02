package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewBarWidthPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupsChatChromeWidthAlignmentRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostAlignsWithGroupsChatTwoPaneAndGuardsSecondaryHosts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID(0L, 99L)
        val groupName = "Builders Guild"
        var containerWidthDp by mutableStateOf(1024.dp)
        var layoutClass by mutableStateOf(classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT))
        var showMainGroupsChat by mutableStateOf(true)
        var showBubbleGroupsChat by mutableStateOf(false)
        var showFloaterOutfits by mutableStateOf(false)
        var showSplitCockpitOutfits by mutableStateOf(false)

        try {
            host.subViews.reset()
            host.chatNavigationState.clearAll()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            setSessionFlow(
                host.session,
                "_groups",
                listOf(GroupInfo(id = groupId, name = groupName, acceptNotices = true)),
            )
            host.chatNavigationState.openGroup(groupId, groupName)
            val bubbleNavState = ChatNavigationStateStore().apply {
                openGroup(groupId, groupName)
            }

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                        Column(Modifier.size(containerWidthDp, 768.dp)) {
                            SubViewBarHost(
                                host = host,
                                screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                                hideOnLcars = false,
                            )
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                if (showMainGroupsChat) {
                                    GroupsChat(
                                        host = host,
                                        groupTarget = null,
                                        isConnected = true,
                                    )
                                }
                                if (showBubbleGroupsChat) {
                                    GroupsChat(
                                        host = host,
                                        groupTarget = groupId to groupName,
                                        isConnected = true,
                                        chatNavigationState = bubbleNavState,
                                        consumeHostTargets = false,
                                        clearNotificationOnOpen = false,
                                    )
                                }
                                if (showFloaterOutfits) {
                                    CompositionLocalProvider(LocalEmbeddedInFloater provides true) {
                                        OutfitsAppearanceScreen(host = host)
                                    }
                                }
                                if (showSplitCockpitOutfits) {
                                    CompositionLocalProvider(LocalInSplitCockpitPane provides true) {
                                        OutfitsAppearanceScreen(host = host)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Main-shell GroupsChat on 1024dp tablet starts with roster closed, so all chrome stays at READING width.
            assertNull(
                "Expected CHAT width policy override to remain null while roster is closed",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val closedRosterBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(CHAT roster closed) width (${closedRosterBar.width}) <= 524dp",
                closedRosterBar.width <= 524.dp,
            )
            val closedRosterHeader = composeRule.onNodeWithTag("group_thread_header", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press GroupSessionHeader(roster closed) width (${closedRosterHeader.width}) <= 524dp",
                closedRosterHeader.width <= 524.dp,
            )
            val closedRosterComposerInput = composeRule.onNodeWithTag("chat_composer_input", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val closedRosterComposerSend = composeRule.onNodeWithTag("chat_composer_send", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val closedRosterComposerSpan = closedRosterComposerSend.right - closedRosterComposerInput.left
            assertTrue(
                "Expected Press GroupChat Composer(roster closed) span ($closedRosterComposerSpan) <= 524dp",
                closedRosterComposerSpan <= 524.dp,
            )

            // Opening the roster pane on 1024dp activates two-pane mode and expands all Group Chat chrome to FULL_WORKSPACE.
            val _ = composeRule.onNodeWithTag("group_roster_toggle", useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.FULL_WORKSPACE,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val wideChatBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(CHAT two-pane) width (${wideChatBar.width}) >= 900dp",
                wideChatBar.width >= 900.dp,
            )
            val wideHeader = composeRule.onNodeWithTag("group_thread_header", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press GroupSessionHeader(roster open) width (${wideHeader.width}) >= 900dp",
                wideHeader.width >= 900.dp,
            )
            val wideComposerInput = composeRule.onNodeWithTag("chat_composer_input", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val wideComposerSend = composeRule.onNodeWithTag("chat_composer_send", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val wideComposerSpan = wideComposerSend.right - wideComposerInput.left
            assertTrue(
                "Expected Press GroupChat Composer(roster open) span ($wideComposerSpan) >= 700dp",
                wideComposerSpan >= 700.dp,
            )

            // Narrowing viewport to single-pane width while roster is open clears the override and restores READING width.
            composeRule.runOnIdle {
                containerWidthDp = 500.dp
                layoutClass = classifyWindowLayout(500f, 768f, WindowPostureState.FLAT)
            }
            composeRule.waitForIdle()
            assertNull(
                "Expected CHAT width policy override to clear at narrow viewport",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )

            // Restoring 1024dp with roster still open re-applies FULL_WORKSPACE; closing the roster restores READING width.
            composeRule.runOnIdle {
                containerWidthDp = 1024.dp
                layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
            }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.FULL_WORKSPACE,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )

            val _ = composeRule.onNodeWithTag("group_roster_toggle", useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            assertNull(
                "Expected CHAT width policy override to clear when closing roster",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val reclosedRosterBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(CHAT roster re-closed) width (${reclosedRosterBar.width}) <= 524dp",
                reclosedRosterBar.width <= 524.dp,
            )
            val reclosedRosterHeader = composeRule.onNodeWithTag("group_thread_header", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press GroupSessionHeader(roster re-closed) width (${reclosedRosterHeader.width}) <= 524dp",
                reclosedRosterHeader.width <= 524.dp,
            )
            val reclosedComposerInput = composeRule.onNodeWithTag("chat_composer_input", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val reclosedComposerSend = composeRule.onNodeWithTag("chat_composer_send", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val reclosedComposerSpan = reclosedComposerSend.right - reclosedComposerInput.left
            assertTrue(
                "Expected Press GroupChat Composer(roster re-closed) span ($reclosedComposerSpan) <= 524dp",
                reclosedComposerSpan <= 524.dp,
            )

            // Re-opening the roster and closing the group thread clears the override and restores READING width.
            val _ = composeRule.onNodeWithTag("group_roster_toggle", useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.FULL_WORKSPACE,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )

            composeRule.runOnIdle {
                host.chatNavigationState.clearActiveGroup()
            }
            composeRule.waitForIdle()
            assertNull(
                "Expected CHAT width policy override to clear when closing group thread",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val closedThreadBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(CHAT thread closed) width (${closedThreadBar.width}) <= 524dp",
                closedThreadBar.width <= 524.dp,
            )

            // Opening bubble chat (consumeHostTargets = false) on a wide viewport, even with roster open, must NOT widen main shell bar.
            composeRule.runOnIdle {
                showMainGroupsChat = false
                showBubbleGroupsChat = true
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("group_roster_toggle", useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            assertNull(
                "Expected bubble GroupsChat (consumeHostTargets=false) not to overwrite main shell CHAT width policy",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val bubbleBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected main shell SubViewBarHost to stay <= 524dp while bubble chat is open (was ${bubbleBar.width})",
                bubbleBar.width <= 524.dp,
            )

            // Secondary hosts (desktop floater & split-cockpit pane) must not overwrite or clear main-shell OUTFITS policy.
            composeRule.runOnIdle {
                host.subViews.setActiveWidthPolicy(
                    ScreenSubViewRegistry.SCREEN_OUTFITS,
                    SubViewBarWidthPolicy.WIDE_GRID,
                )
                showBubbleGroupsChat = false
                showFloaterOutfits = true
                showSplitCockpitOutfits = true
            }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )

            // Disposing secondary hosts must not clear the main-shell OUTFITS policy.
            composeRule.runOnIdle {
                showFloaterOutfits = false
                showSplitCockpitOutfits = false
            }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
        } finally {
            host.chatNavigationState.clearAll()
            setSessionFlow(host.session, "_groups", emptyList<GroupInfo>())
            host.subViews.reset()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }
}

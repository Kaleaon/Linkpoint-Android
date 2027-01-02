package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ChatNavigationState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatUnifiedTabBarAndFavoritesVisibilityRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shouldCollapseChatTabUtilitiesCollapsesOnNarrowWidthsAndLargeFontScale() {
        assertTrue(shouldCollapseChatTabUtilities(availableWidth = 360.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldCollapseChatTabUtilities(availableWidth = 412.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldCollapseChatTabUtilities(availableWidth = 440.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldCollapseChatTabUtilities(availableWidth = 840.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldCollapseChatTabUtilities(availableWidth = 600.dp, effectiveFontScale = 1.3f))
        assertTrue(shouldCollapseChatTabUtilities(availableWidth = 840.dp, effectiveFontScale = 1.5f))
    }

    @Test
    fun narrowPhoneCollapsesPresenceAndSearchIntoOverflowWhileKeepingTabLabelsUntruncated() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.groupTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.width(360.dp).fillMaxSize()) {
                    SubViewBarHost(
                        host = host,
                        screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                        bookMaxWidthDp = 360.dp,
                    )
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        ChatScreen(host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // All three Chat tabs render cleanly on the unified bar.
        val _ = composeRule.onNodeWithTag("chat_tab_local").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_tab_messages").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_tab_groups").assertIsDisplayed()

        // Narrow phone collapses inline presence and search into chat_chrome_more_button.
        composeRule.onNodeWithTag("presence_status_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("local_chat_search_button").assertDoesNotExist()

        val moreBtn = composeRule.onNodeWithTag("chat_chrome_more_button")
        val _ = moreBtn.assertIsDisplayed()
        val _ = moreBtn.assertWidthIsAtLeast(48.dp)
        val _ = moreBtn.assertHeightIsAtLeast(48.dp)
        val _ = moreBtn.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_chrome_presence_action").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_chat_search_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_chat_auto_translate_chip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_open_logs_chip").assertIsDisplayed()

        // Tapping search inside overflow opens the inline transcript search bar in LocalChat.
        val _ = composeRule.onNodeWithTag("local_chat_search_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_chat_search_bar").assertIsDisplayed()
    }

    @Test
    fun foldableWidthRendersInlinePresenceSearchAndOverflowAcrossListViews() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.groupTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.width(840.dp).fillMaxSize()) {
                    SubViewBarHost(
                        host = host,
                        screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                        bookMaxWidthDp = 840.dp,
                    )
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        ChatScreen(host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_tab_local").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_tab_messages").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_tab_groups").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("presence_status_chip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_chat_search_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("chat_chrome_more_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Switching to Messages list keeps presence and overflow accessible while hiding Local search.
        val _ = composeRule.onNodeWithTag("chat_tab_messages").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("presence_status_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("local_chat_search_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_chrome_more_button").assertIsDisplayed()

        // Switching to Groups list keeps presence and overflow accessible.
        val _ = composeRule.onNodeWithTag("chat_tab_groups").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("presence_status_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("local_chat_search_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("chat_chrome_more_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_open_logs_chip").assertIsDisplayed()
    }

    @Test
    fun favoritesBarHiddenOnChatByDefaultAndVisibleOnNonChatDestinations() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setShowFavoritesBar(true)
        host.setShowFavoritesBarOnChat(false)

        assertFalse(
            PlacesUiLogic.shouldShowFavoritesBar(
                isZen = false,
                showFavoritesBarPref = host.showFavoritesBar.value,
                rlvaEnabled = false,
                canTeleportLandmark = true,
                destination = NavDestination.CHAT,
                showFavoritesBarOnChatPref = host.showFavoritesBarOnChat.value,
            ),
        )
        assertTrue(
            PlacesUiLogic.shouldShowFavoritesBar(
                isZen = false,
                showFavoritesBarPref = host.showFavoritesBar.value,
                rlvaEnabled = false,
                canTeleportLandmark = true,
                destination = NavDestination.MAP,
                showFavoritesBarOnChatPref = host.showFavoritesBarOnChat.value,
            ),
        )

        host.setShowFavoritesBarOnChat(true)
        assertTrue(
            PlacesUiLogic.shouldShowFavoritesBar(
                isZen = false,
                showFavoritesBarPref = host.showFavoritesBar.value,
                rlvaEnabled = false,
                canTeleportLandmark = true,
                destination = NavDestination.CHAT,
                showFavoritesBarOnChatPref = host.showFavoritesBarOnChat.value,
            ),
        )
        host.setShowFavoritesBarOnChat(false)
    }

    @Test
    fun isChatThreadOpenForSubViewEvaluatesLocalImConferenceAndGroupStates() {
        val emptyNav = ChatNavigationState()
        val peerId = UUID.randomUUID()
        val confId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        assertFalse(
            isChatThreadOpenForSubView(
                activeSubView = "local",
                chatNavState = emptyNav,
                imTarget = peerId to "Alice",
                conferenceTarget = confId to "Conf",
                groupTarget = groupId to "Builders",
            ),
        )
        assertFalse(
            isChatThreadOpenForSubView(
                activeSubView = "im",
                chatNavState = emptyNav,
                imTarget = null,
                conferenceTarget = null,
                groupTarget = groupId to "Builders",
            ),
        )
        assertTrue(
            isChatThreadOpenForSubView(
                activeSubView = "im",
                chatNavState = emptyNav,
                imTarget = peerId to "Alice",
                conferenceTarget = null,
                groupTarget = null,
            ),
        )
        assertTrue(
            isChatThreadOpenForSubView(
                activeSubView = "im",
                chatNavState = emptyNav,
                imTarget = null,
                conferenceTarget = confId to "Conf",
                groupTarget = null,
            ),
        )
        assertFalse(
            isChatThreadOpenForSubView(
                activeSubView = "group",
                chatNavState = emptyNav,
                imTarget = peerId to "Alice",
                conferenceTarget = confId to "Conf",
                groupTarget = null,
            ),
        )
        assertTrue(
            isChatThreadOpenForSubView(
                activeSubView = "group",
                chatNavState = emptyNav,
                imTarget = null,
                conferenceTarget = null,
                groupTarget = groupId to "Builders",
            ),
        )
    }

    @Test
    fun pressPackDrawsSharedBottomHairlineOnOuterBarWithTrailingControlsAndAlignsActiveTab() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.groupTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PRESS,
                ) {
                    Column(Modifier.width(360.dp).fillMaxSize()) {
                        SubViewBarHost(
                            host = host,
                            screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                            bookMaxWidthDp = 360.dp,
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            ChatScreen(host)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val barInteraction = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
        val _ = barInteraction.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar_trailing", useUnmergedTree = true)
            .assertIsDisplayed()

        val outerHasDrawBehind = barInteraction
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .any { it.modifier::class.java.name.contains("DrawBehind") }
        assertTrue(
            "PRESS segmented subview bar must draw the shared SegStyle.TEXT bottom hairline on the outer bar Row",
            outerHasDrawBehind,
        )

        val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").getUnclippedBoundsInRoot()
        val activeTabBounds = composeRule.onNodeWithTag("chat_tab_local").getUnclippedBoundsInRoot()
        val bottomDeltaDp = abs((barBounds.bottom - activeTabBounds.bottom).value)
        assertTrue(
            "Active tab underline must rest flush on the outer PRESS bottom hairline (delta=${bottomDeltaDp}dp)",
            bottomDeltaDp <= 1.0f,
        )
    }

    @Test
    fun pressPackOmitsTrailingSlotAndSpansFullBarWidthWhenImConferenceOrGroupThreadIsOpen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.groupTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
            ) {
                Column(Modifier.width(412.dp).fillMaxSize()) {
                    SubViewBarHost(
                        host = host,
                        screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                        bookMaxWidthDp = 412.dp,
                    )
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        ChatScreen(host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Messages list view shows trailing controls alongside the tabs.
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar_trailing", useUnmergedTree = true)
            .assertIsDisplayed()

        // Opening an IM thread omits the trailing Row completely so tabs span full bar width.
        composeRule.runOnIdle {
            host.imTarget.value = UUID.randomUUID() to "Alice"
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("themed_segmented_subview_bar_trailing", useUnmergedTree = true)
            .assertDoesNotExist()
        val barBoundsIm = composeRule.onNodeWithTag("themed_segmented_subview_bar").getUnclippedBoundsInRoot()
        val firstTabIm = composeRule.onNodeWithTag("chat_tab_local").getUnclippedBoundsInRoot()
        val lastTabIm = composeRule.onNodeWithTag("chat_tab_groups").getUnclippedBoundsInRoot()
        val startMarginIm = (firstTabIm.left - barBoundsIm.left).value
        val endMarginIm = (barBoundsIm.right - lastTabIm.right).value
        assertTrue(
            "Open IM thread tab strip must have balanced horizontal margins (start=${startMarginIm}dp, end=${endMarginIm}dp)",
            abs(startMarginIm - endMarginIm) <= 2.0f,
        )

        // Opening a Conference thread also omits the trailing Row.
        composeRule.runOnIdle {
            host.imTarget.value = null
            host.conferenceTarget.value = UUID.randomUUID() to "Team Conf"
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("themed_segmented_subview_bar_trailing", useUnmergedTree = true)
            .assertDoesNotExist()

        // Switching to Groups list restores trailing controls; opening a Group thread omits them again.
        composeRule.runOnIdle {
            host.conferenceTarget.value = null
            host.chatNavigationState.clearAll()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar_trailing", useUnmergedTree = true)
            .assertIsDisplayed()

        composeRule.runOnIdle {
            host.groupTarget.value = UUID.randomUUID() to "Builders"
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("themed_segmented_subview_bar_trailing", useUnmergedTree = true)
            .assertDoesNotExist()

        // Clean up shared host state.
        composeRule.runOnIdle {
            host.imTarget.value = null
            host.conferenceTarget.value = null
            host.groupTarget.value = null
            host.chatNavigationState.clearAll()
        }
    }
}

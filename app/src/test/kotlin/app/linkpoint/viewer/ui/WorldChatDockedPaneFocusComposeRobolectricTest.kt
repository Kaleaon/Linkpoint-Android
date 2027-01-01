package app.linkpoint.viewer.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Compose Robolectric coverage verifying World chat triggers unify on the docked-pane
 * handler on split-capable tablets/foldables while preserving phone full-screen Chat navigation
 * and Escape return-to-viewport focus behavior.
 */
@RunWith(RobolectricTestRunner::class)
class WorldChatDockedPaneFocusComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testApp() = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

    private fun testHost() = testApp().host

    @After
    fun tearDown() {
        val host = testHost()
        host.imTarget.value = null
        host.setDesktopFloatersEnabled(false)
        host.worldInput.overlayOpen = false
    }

    private data class MountedWorldHarness(
        val isWorldVisible: () -> Boolean,
        val isZenMode: () -> Boolean,
        val triggerToggleZen: () -> Unit,
        val triggerFocusChat: () -> Unit,
        val focusStubViewport: () -> Unit,
        val viewportFocusReturnNonce: () -> Int,
    )

    private fun mountMainInWorld(
        posture: WindowPostureState = WindowPostureState.FLAT,
    ): MountedWorldHarness {
        val host = testHost()
        host.imTarget.value = null
        host.setDesktopFloatersEnabled(false)
        host.worldInput.overlayOpen = false
        val _ = host.requestAppNavigation(tab = "WORLD")

        var latestWorldVisible = false
        var latestZenMode = false
        var latestToggleZen: () -> Unit = {}
        var latestFocusChat: () -> Unit = {}
        var latestViewportFocusRequester: FocusRequester? = null
        var latestViewportFocusReturnNonce = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        onViewportFocusReturnNonceChanged = { latestViewportFocusReturnNonce = it },
                        worldViewportOverride = { isVisible, isZen, toggleZen, focusChat ->
                            latestWorldVisible = isVisible
                            latestZenMode = isZen
                            latestToggleZen = toggleZen
                            latestFocusChat = focusChat
                            val viewportFocusRequester = remember { FocusRequester() }
                            latestViewportFocusRequester = viewportFocusRequester
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .focusRequester(viewportFocusRequester)
                                    .focusable()
                                    .testTag("stub_world_viewport"),
                            ) {
                                Column {
                                    Button(
                                        onClick = focusChat,
                                        modifier = Modifier.testTag("stub_open_full_chat"),
                                    ) {
                                        Text("Open Full Chat")
                                    }
                                    Button(
                                        onClick = toggleZen,
                                        modifier = Modifier.testTag("stub_toggle_zen"),
                                    ) {
                                        Text("Toggle Zen")
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        return MountedWorldHarness(
            isWorldVisible = { latestWorldVisible },
            isZenMode = { latestZenMode },
            triggerToggleZen = { latestToggleZen() },
            triggerFocusChat = { latestFocusChat() },
            focusStubViewport = {
                val _ = runCatching { latestViewportFocusRequester?.requestFocus() }
            },
            viewportFocusReturnNonce = { latestViewportFocusReturnNonce },
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun collapsedTabletFocusChatKeepsWorldActiveExpandsDockedChatAndMovesFocus() {
        val harness = mountMainInWorld()
        val chatLabel = testApp().getString(SplitCockpitPane.CHAT.labelRes)

        assertTrue(harness.isWorldVisible())
        val _ = composeRule.onNodeWithTag("stub_world_viewport").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("split_cockpit_expand").assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertDoesNotExist()

        // Tapping Open Full Chat in collapsed tablet World keeps World active and expands docked Chat.
        val _ = composeRule.onNodeWithTag("stub_open_full_chat").performClick()
        composeRule.waitForIdle()

        assertTrue("Tablet World chat trigger must keep NavDestination.WORLD active", harness.isWorldVisible())
        val _ = composeRule.onNodeWithTag("world_split_primary_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_split_secondary_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("split_cockpit_expand").assertDoesNotExist()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("adaptive_split_cockpit_pane")) and hasText(chatLabel, ignoreCase = true),
            useUnmergedTree = true,
        ).assertExists()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").assertIsFocused()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun collapsedTabletZenModeFocusChatExitsZenExpandsDockedChatAndMovesFocus() {
        val harness = mountMainInWorld()

        // Enter Zen mode on tablet World.
        val _ = composeRule.onNodeWithTag("stub_toggle_zen").performClick()
        composeRule.waitForIdle()
        assertTrue(harness.isZenMode())
        composeRule.onNodeWithTag("split_cockpit_expand").assertDoesNotExist()
        composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertDoesNotExist()

        // Triggering chat exits Zen mode, stays in World, expands docked Chat, and moves focus.
        composeRule.runOnUiThread {
            harness.triggerFocusChat()
        }
        composeRule.waitForIdle()

        assertFalse("Chat trigger from Zen mode must exit Zen mode", harness.isZenMode())
        assertTrue("Chat trigger from Zen mode must keep NavDestination.WORLD active", harness.isWorldVisible())
        val _ = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").assertIsFocused()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun expandedTabletFocusChatSelectsChatMovesFocusAndPreservesEscapeReturn() {
        val harness = mountMainInWorld()
        val chatLabel = testApp().getString(SplitCockpitPane.CHAT.labelRes)

        // Expand split cockpit and switch docked pane away from Chat to Sound.
        val _ = composeRule.onNodeWithTag("split_cockpit_expand").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("split_pane_tab_sound").performClick()
        composeRule.waitForIdle()

        // Move focus back into the 3D viewport stub.
        composeRule.runOnUiThread {
            harness.focusStubViewport()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stub_world_viewport").assertIsFocused()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").assertIsNotFocused()

        // Triggering focusChat switches to Chat and moves focus into AdaptiveSplitCockpitPane.
        composeRule.runOnUiThread {
            harness.triggerFocusChat()
        }
        composeRule.waitForIdle()

        assertTrue(harness.isWorldVisible())
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("adaptive_split_cockpit_pane")) and hasText(chatLabel, ignoreCase = true),
            useUnmergedTree = true,
        ).assertExists()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").assertIsFocused()

        // Even when Chat is already selected, re-triggering focusChat from the viewport moves focus again.
        composeRule.runOnUiThread {
            harness.focusStubViewport()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stub_world_viewport").assertIsFocused()

        composeRule.runOnUiThread {
            harness.triggerFocusChat()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").assertIsFocused()

        // Pressing Escape in the docked pane still returns focus to the 3D viewport.
        val returnNonceBefore = harness.viewportFocusReturnNonce()
        val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertEquals(
            "Escape from docked Chat pane must still increment viewportFocusReturnNonce",
            returnNonceBefore + 1,
            harness.viewportFocusReturnNonce(),
        )
    }

    @Test
    fun phoneFocusChatNavigatesToFullScreenChatDestination() {
        val harness = mountMainInWorld()

        assertTrue(harness.isWorldVisible())
        val _ = composeRule.onNodeWithTag("stub_world_viewport").assertIsDisplayed()
        composeRule.onNodeWithTag("split_cockpit_expand").assertDoesNotExist()
        composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertDoesNotExist()

        // On compact phone layouts where split cockpit is unavailable, focusChat exits World to full-screen Chat.
        val _ = composeRule.onNodeWithTag("stub_open_full_chat").performClick()
        composeRule.waitForIdle()

        assertFalse("Phone chat trigger must navigate away from NavDestination.WORLD", harness.isWorldVisible())
        composeRule.onNodeWithTag("adaptive_split_cockpit_pane").assertDoesNotExist()
    }
}

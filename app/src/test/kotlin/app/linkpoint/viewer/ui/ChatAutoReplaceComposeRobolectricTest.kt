package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.DefaultAutoReplaceLists
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatAutoReplaceComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldChatBarExpandsAbbreviationShowsUndoAndRestoresOriginalWithoutReExpanding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setChatAutoReplaceLists(DefaultAutoReplaceLists.defaults())
        app.host.setChatAutoReplaceEnabled(true)

        composeRule.setContent {
            WorldChatBar(
                host = app.host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
            )
        }

        val input = composeRule.onNodeWithTag("world_chat_input")
        input.performTextInput("brb ")
        composeRule.waitForIdle()

        val _ = input.assertTextContains("be right back ")
        val undoBanner = composeRule.onNodeWithTag("chat_autoreplace_undo_banner")
        val _ = undoBanner.assertIsDisplayed()

        val undoButton = composeRule.onNodeWithTag("chat_autoreplace_undo_button")
        val _ = undoButton.assertHeightIsAtLeast(48.dp)
        val _ = undoButton.assertWidthIsAtLeast(48.dp)
        val _ = undoButton.performClick()
        composeRule.waitForIdle()

        val _ = input.assertTextContains("brb ")
        composeRule.onNodeWithTag("chat_autoreplace_undo_banner").assertDoesNotExist()
    }

    @Test
    fun disablingAutoReplaceStopsExpansionWithoutDeletingSavedLists() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setChatAutoReplaceLists(DefaultAutoReplaceLists.defaults())
        app.host.setChatAutoReplaceEnabled(false)

        composeRule.setContent {
            WorldChatBar(
                host = app.host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
            )
        }

        val input = composeRule.onNodeWithTag("world_chat_input")
        input.performTextInput("brb ")
        composeRule.waitForIdle()

        val _ = input.assertTextContains("brb ")
        assertEquals(2, app.host.chatAutoReplaceLists.value.size)
    }

    @Test
    fun autoReplaceSettingsScreenDisplaysControlsReordersListsAndMaintains48dpTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setChatAutoReplaceEnabled(true)
        app.host.setChatAutoReplaceLists(
            listOf(
                AutoReplaceList("Abbreviations", linkedMapOf("brb" to "be right back", "ty" to "thank you")),
                AutoReplaceList("Spelling Corrections", linkedMapOf("brb" to "custom spelling override", "teh" to "the")),
            ),
        )

        var backPressed = false
        composeRule.setContent {
            AutoReplaceSettingsScreen(
                host = app.host,
                onBack = { backPressed = true },
            )
        }

        val _ = composeRule.onNodeWithTag("auto_replace_settings_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("auto_replace_back_button")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("auto_replace_master_switch")
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("auto_replace_import_button")
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("auto_replace_export_button")
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("auto_replace_new_list_button")
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("auto_replace_move_up_Spelling Corrections")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)

        // Reorder Spelling Corrections above Abbreviations
        val _ = composeRule.onNodeWithTag("auto_replace_move_up_Spelling Corrections")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("Spelling Corrections", app.host.chatAutoReplaceLists.value.first().name)

        // Toggle master switch off
        val _ = composeRule.onNodeWithTag("auto_replace_master_switch")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertFalse(app.host.chatAutoReplaceEnabled.value)

        // Scroll the LazyColumn to the entries card for the selected list and verify its entry is displayed
        val _ = composeRule.onNode(hasScrollAction()).performScrollToKey("entries_card_Abbreviations")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("be right back").assertIsDisplayed()

        // Tap Back (fixed top bar)
        val _ = composeRule.onNodeWithTag("auto_replace_back_button").performClick()
        composeRule.waitForIdle()
        assertTrue(backPressed)
    }

    @Test
    fun autoReplaceSettingsDialogHostPreservesStateAndChildDialogAcrossModalBreakpoints() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setChatAutoReplaceEnabled(true)
        app.host.setChatAutoReplaceLists(
            listOf(
                AutoReplaceList("Abbreviations", linkedMapOf("brb" to "be right back")),
                AutoReplaceList("Roleplay", linkedMapOf("ooc" to "(out of character)")),
            ),
        )

        var windowWidthDp by mutableStateOf(411.dp)
        var windowHeightDp by mutableStateOf(891.dp)
        var dismissCount = 0

        composeRule.setContent {
            val density = LocalDensity.current
            val containerSize = with(density) {
                IntSize(windowWidthDp.roundToPx(), windowHeightDp.roundToPx())
            }
            val dynamicWindowInfo = object : WindowInfo {
                override val isWindowFocused: Boolean = true
                override val containerSize: IntSize = containerSize
            }
            CompositionLocalProvider(LocalWindowInfo provides dynamicWindowInfo) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AutoReplaceSettingsDialogHost(
                        host = app.host,
                        onDismiss = { dismissCount++ },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        // Compact phone (< 600dp width): full-screen layout, no bounded tablet modal frame.
        val _ = composeRule.onNodeWithTag("auto_replace_settings_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("auto_replace_settings_modal_frame").assertDoesNotExist()

        // Open child "New List" dialog (stored in remember state) and type a draft list name.
        val _ = composeRule.onNodeWithTag("auto_replace_new_list_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val listNameInput = composeRule.onNodeWithTag("auto_replace_new_list_name_input")
        val _ = listNameInput.assertIsDisplayed()
        listNameInput.performTextInput("Foldable Draft List")
        composeRule.waitForIdle()
        val _ = listNameInput.assertTextContains("Foldable Draft List")

        // Cross 600dp width upward into bounded tablet modal (840x768): child dialog & draft must survive.
        composeRule.runOnUiThread {
            windowWidthDp = 840.dp
            windowHeightDp = 768.dp
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("auto_replace_settings_modal_frame").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("auto_replace_new_list_name_input")
            .assertIsDisplayed()
            .assertTextContains("Foldable Draft List")

        // Cross 480dp height downward (840x420): exits bounded tablet modal back to full-screen, state still survives.
        composeRule.runOnUiThread {
            windowHeightDp = 420.dp
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("auto_replace_settings_modal_frame").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("auto_replace_new_list_name_input")
            .assertIsDisplayed()
            .assertTextContains("Foldable Draft List")

        // Confirm creating the list and verify the dismiss callback still works after transitions.
        val _ = composeRule.onNodeWithTag("auto_replace_create_list_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(app.host.chatAutoReplaceLists.value.any { it.name == "Foldable Draft List" })

        val _ = composeRule.onNodeWithTag("auto_replace_back_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }
}

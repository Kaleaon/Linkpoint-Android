package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class FocusAutoScrollAndPlainChatComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun linkpointBringIntoViewOnFocusScrollsOffscreenChildInto320dpViewport() {
        lateinit var scrollState: ScrollState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                scrollState = rememberScrollState()
                Row(
                    modifier = Modifier
                        .width(320.dp)
                        .horizontalScroll(scrollState)
                        .testTag("test_horizontal_strip"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(8) { index ->
                        ThemedButton(
                            onClick = {},
                            modifier = Modifier
                                .defaultMinSize(minWidth = 96.dp, minHeight = 48.dp)
                                .linkpointBringIntoViewOnFocus()
                                .testTag("strip_item_$index"),
                        ) {
                            Text("Item $index")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(0, scrollState.value)
        assertTrue("Strip must overflow a 320dp viewport", scrollState.maxValue > 0)

        val lastItem = composeRule.onNodeWithTag("strip_item_7")
        val _ = lastItem.requestFocus()
        composeRule.waitForIdle()

        val _ = lastItem.assertIsFocused()
        assertTrue(
            "Focusing the last off-screen item must advance ScrollState.value (was ${scrollState.value})",
            scrollState.value > 0,
        )
        val stripBounds = composeRule.onNodeWithTag("test_horizontal_strip").getUnclippedBoundsInRoot()
        val itemBounds = lastItem.getUnclippedBoundsInRoot()
        assertTrue(
            "Focused item right edge (${itemBounds.right}) should be brought within strip right edge (${stripBounds.right})",
            itemBounds.right <= stripBounds.right + 1.dp,
        )
    }

    @Test
    fun linkpointBringIntoViewOnFocusReturnsUnchangedModifierWhenDisabled() {
        val base = Modifier.testTag("disabled_probe")
        var resolved: Modifier? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val candidate = base.linkpointBringIntoViewOnFocus(enabled = false)
                resolved = candidate
                Box(modifier = candidate)
            }
        }

        composeRule.waitForIdle()
        assertSame(base, resolved)
    }

    @Test
    fun pipBoyInventoryThumbTabsScrollsLastOffscreenTabInto320dpViewportOnFocus() {
        val entries = listOf(
            SubViewEntry(id = "all", label = "All"),
            SubViewEntry(id = "recent", label = "Recent"),
            SubViewEntry(id = "worn", label = "Worn"),
            SubViewEntry(id = "inbox", label = "Inbox"),
            SubViewEntry(id = "marketplace", label = "Marketplace"),
            SubViewEntry(id = "library", label = "Library"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(320.dp)) {
                    PipBoyInventoryThumbTabs(
                        entries = entries,
                        activeSubId = "all",
                        inboxCount = 2,
                        onSelect = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val libraryTab = composeRule.onNodeWithTag("inventory_tab_library")
        val _ = libraryTab.requestFocus()
        composeRule.waitForIdle()

        val _ = libraryTab.assertIsFocused()
        val stripBounds = composeRule.onNodeWithTag("inventory_pipboy_thumb_tabs").getUnclippedBoundsInRoot()
        val tabBounds = libraryTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Focused library tab right edge (${tabBounds.right}) should be within strip right edge (${stripBounds.right})",
            tabBounds.right <= stripBounds.right + 1.dp,
        )
    }

    @Test
    fun plainLinkifiedMessageTextFocusesOpensCopyMenuWithDirectionCenterAndCopiesMessage() {
        val raw = "Plain flip-phone chat line without links."

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    LinkifiedMessageText(
                        messageId = "plain-msg-center",
                        rawText = raw,
                        onLinkClick = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        // Plain chat bubbles keep full text width with no trailing icon button.
        composeRule.onNodeWithTag("chat_link_menu_trigger").assertDoesNotExist()

        val textNode = composeRule.onNodeWithText(raw)
        val _ = textNode.requestFocus()
        composeRule.waitForIdle()
        val _ = textNode.assertIsFocused()

        val _ = textNode.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_link_copy_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_copy_message_action")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val clipboard = ApplicationProvider
            .getApplicationContext<Context>()
            .getSystemService(ClipboardManager::class.java)
        assertEquals(raw, clipboard?.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test
    fun plainLinkifiedMessageTextOpensCopyMenuWithEnterSpacebarAndMenuKeys() {
        val activationKeys = listOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.Menu)
        val activeCase = mutableIntStateOf(0)

        composeRule.setContent {
            val idx = activeCase.intValue
            val raw = "Plain message activation test $idx"
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    key(idx) {
                        LinkifiedMessageText(
                            messageId = "plain-msg-key-$idx",
                            rawText = raw,
                            onLinkClick = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        activationKeys.forEachIndexed { idx, key ->
            activeCase.intValue = idx
            composeRule.waitForIdle()

            val raw = "Plain message activation test $idx"
            val textNode = composeRule.onNodeWithText(raw)
            val _ = textNode.requestFocus()
            composeRule.waitForIdle()
            val _ = textNode.assertIsFocused()

            val _ = textNode.performKeyInput { pressKey(key) }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("chat_link_copy_menu").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("chat_copy_message_action").assertIsDisplayed()
        }
    }

    @Test
    fun plainLinkifiedMessageTextPreservesTalkBackCustomAction() {
        val raw = "Plain message with TalkBack action."

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 320.dp, height = 533.dp)) {
                    LinkifiedMessageText(
                        messageId = "plain-msg-a11y",
                        rawText = raw,
                        onLinkClick = {},
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("plain_msg_container"),
                    )
                }
            }
        }

        val container = composeRule.onNodeWithTag("plain_msg_container")
        val actions = container.fetchSemanticsNode().config.getOrElseNullable(SemanticsActions.CustomActions) { null }
        assertTrue("Expected TalkBack copy custom action on message container", !actions.isNullOrEmpty())
        assertTrue(actions!!.first().action())
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_link_copy_menu").assertIsDisplayed()
    }
}

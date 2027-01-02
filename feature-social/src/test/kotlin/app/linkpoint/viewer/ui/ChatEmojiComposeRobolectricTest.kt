package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.EmojiEntry
import app.linkpoint.feature.social.TestFeatureSocialApp
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.data.loadChatRecentEmojis
import app.linkpoint.viewer.data.saveChatRecentEmojis
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class ChatEmojiComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldChatBarShowsEmojiShortcodeChipsAndAcceptsOnTapAndTab() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        app.host.prefs.saveChatRecentEmojis(emptyList())
        app.host.recentEmojiShortcodes.value = emptyList()

        composeRule.setContent {
            WorldChatBar(
                host = app.host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
            )
        }

        val input = composeRule.onNodeWithTag("world_chat_input")
        input.performTextInput("Sending :he")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_emoji_strip").assertIsDisplayed()
        val heartChip = composeRule.onNodeWithTag("chat_emoji_chip_heart")
        val _ = heartChip.assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = input.assertTextContains("Sending ❤️")
        composeRule.onNodeWithTag("chat_emoji_strip").assertDoesNotExist()
        assertEquals("heart", app.host.recentEmojiShortcodes.value.firstOrNull())

        // Tab accepts top match for :sm
        input.performTextInput(" :sm")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_emoji_strip").assertIsDisplayed()
        input.performKeyInput {
            pressKey(Key.Tab)
        }
        composeRule.waitForIdle()

        val _ = input.assertTextContains("Sending ❤️ 😄")
        composeRule.onNodeWithTag("chat_emoji_strip").assertDoesNotExist()
        assertEquals("smile", app.host.recentEmojiShortcodes.value.firstOrNull())
    }

    @Test
    fun exactShortcodeCommitReplacesWithoutAutoReplaceUndoBannerAndIgnoresTimestampsUrlsAndMuPoses() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        app.host.setChatAutoReplaceEnabled(true)
        app.host.setChatAutoReplaceLists(
            listOf(
                AutoReplaceList(
                    name = "Conflict",
                    entries = linkedMapOf("heart" to "HEART_WORD", ":heart" to "BROKEN"),
                ),
            ),
        )

        composeRule.setContent {
            WorldChatBar(
                host = app.host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
            )
        }

        val input = composeRule.onNodeWithTag("world_chat_input")
        input.performTextInput("Meet 12:30 https://secondlife.com :waves :heart:")
        composeRule.waitForIdle()

        val _ = input.assertTextContains("Meet 12:30 https://secondlife.com :waves ❤️")
        composeRule.onNodeWithTag("chat_autoreplace_undo_banner").assertDoesNotExist()
        assertEquals("heart", app.host.recentEmojiShortcodes.value.firstOrNull())
    }

    @Test
    fun imeCompositionSuppressesShortcodeMutation() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        lateinit var controller: ChatAutoReplaceController
        var draft by mutableStateOf("")

        composeRule.setContent {
            controller = rememberChatAutoReplaceController(
                host = app.host,
                text = draft,
                onTextChange = { draft = it },
                isLocalChat = true,
            )
        }

        composeRule.runOnIdle {
            controller.onFieldValueChange(
                TextFieldValue(
                    text = ":heart:",
                    selection = TextRange(7),
                    composition = TextRange(0, 7),
                ),
            )
        }
        composeRule.waitForIdle()

        assertEquals(":heart:", draft)
        assertEquals(":heart:", controller.fieldValue.text)
    }

    @Test
    fun composerOpensEmojiPickerFiltersByKeywordInsertsAtCursorAndRecordsRecent() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        app.host.prefs.saveChatRecentEmojis(emptyList())
        app.host.recentEmojiShortcodes.value = emptyList()
        RuntimeEnvironment.setQualifiers("w720dp-h800dp")

        var draft by mutableStateOf("Hi ")
        composeRule.setContent {
            Composer(
                host = app.host,
                text = draft,
                onText = { draft = it },
                hint = "Message",
                dictationKey = ChatDraftKey.Local,
                isLocalChat = true,
                onSend = {},
            )
        }

        val toggle = composeRule.onNodeWithTag("chat_composer_emoji_toggle")
        val _ = toggle.assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_emoji_picker_sheet").assertIsDisplayed()
        val search = composeRule.onNodeWithTag("chat_emoji_picker_search")
        search.performTextInput("dragon")
        composeRule.waitForIdle()

        val dragonCell = composeRule.onNodeWithTag("chat_emoji_cell_dragon")
        val _ = dragonCell
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals("Hi 🐉", draft)
        assertTrue(app.host.recentEmojiShortcodes.value.firstOrNull() == "dragon")
        assertEquals(listOf("dragon"), app.host.prefs.loadChatRecentEmojis())

        // Clear search and verify Recent tab shows dragon
        val _ = composeRule.onNodeWithTag("chat_emoji_picker_search_clear").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_emoji_tab_recent").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_emoji_recent_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_emoji_cell_dragon").assertIsDisplayed()
    }

    @Test
    fun pickerScrollsLastCategoryIntoCompactViewportForKeyboardFocus() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatEmojiPickerSheet(
                    recentShortcodes = emptyList(),
                    onSelectEmoji = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        val lastTab = composeRule.onNodeWithTag("chat_emoji_tab_objects")
        val _ = lastTab.requestFocus()
        composeRule.waitForIdle()
        val _ = lastTab.assertIsFocused()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val stripBounds = composeRule.onNodeWithTag("chat_emoji_picker_tabs").getUnclippedBoundsInRoot()
        val tabBounds = lastTab.getUnclippedBoundsInRoot()
        assertTrue("Focused category must be visible within strip", tabBounds.right <= stripBounds.right + 1.dp)
        val _ = lastTab.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = lastTab.assertIsSelected()
    }

    @Test
    fun compactWorldChatBarExposesEmojiPickerInOverflowMenuWith48dpTargets() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()

        composeRule.setContent {
            Box(
                modifier = Modifier
                    .width(360.dp)
                    .padding(horizontal = 8.dp),
            ) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    compactLayout = true,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_chat_overflow_toggle").performClick()
        composeRule.waitForIdle()
        val emojiItem = composeRule.onNodeWithTag("world_chat_emoji_toggle")
        val _ = emojiItem.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_emoji_picker_sheet").assertIsDisplayed()
    }

    @Test
    fun emojiPickerKeepsNonZeroTappableGridWhenBodyHeightIsBetween72dpAnd124dp() {
        // 220dp window height leaves ~136dp after drag handle + sheet header: above the base 72dp
        // threshold but below the 72dp + 124dp header-reserve threshold, exercising chrome unpinning.
        RuntimeEnvironment.setQualifiers("w640dp-h220dp-land")
        var selectedEmoji: EmojiEntry? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ChatEmojiPickerSheet(
                    recentShortcodes = listOf("heart"),
                    onSelectEmoji = { selectedEmoji = it },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val gridBounds = composeRule.onNodeWithTag("chat_emoji_picker_grid")
            .performScrollTo()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected emoji grid to retain positive height (>= 48dp) under 72dp..124dp body height, got ${gridBounds.height}",
            gridBounds.height >= 48.dp,
        )

        val heartCell = composeRule.onNodeWithTag("chat_emoji_cell_heart")
        val _ = heartCell
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals("heart", selectedEmoji?.shortcode)
    }

    @Test
    fun emojiPickerPreservesSearchFocusAndTextAcrossUnifiedScrollToggle() {
        RuntimeEnvironment.setQualifiers("w720dp-h800dp")
        var unifiedScroll by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides unifiedScroll) {
                    ChatEmojiPickerSheet(
                        recentShortcodes = listOf("heart"),
                        onSelectEmoji = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val search = composeRule.onNodeWithTag("chat_emoji_picker_search")
        val _ = search.requestFocus()
        composeRule.waitForIdle()
        val _ = search.assertIsFocused()

        search.performTextInput("dragon")
        composeRule.waitForIdle()
        val _ = search.assertIsFocused().assertTextContains("dragon")
        val _ = composeRule.onNodeWithTag("chat_emoji_cell_dragon").assertIsDisplayed()

        // Toggle LocalCompactChromeUnifiedScroll from false -> true (simulating IME/compact-height unpinning)
        composeRule.runOnIdle { unifiedScroll = true }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_emoji_picker_search")
            .assertIsFocused()
            .assertTextContains("dragon")
        val _ = composeRule.onNodeWithTag("chat_emoji_cell_dragon").assertIsDisplayed()

        // Toggle back true -> false and confirm focus and query remain intact
        composeRule.runOnIdle { unifiedScroll = false }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_emoji_picker_search")
            .assertIsFocused()
            .assertTextContains("dragon")
        val _ = composeRule.onNodeWithTag("chat_emoji_cell_dragon").assertIsDisplayed()
    }
}

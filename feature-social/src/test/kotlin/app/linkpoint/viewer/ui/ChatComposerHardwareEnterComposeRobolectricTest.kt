package app.linkpoint.viewer.ui

import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.feature.social.TestFeatureSocialApp
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Robolectric Compose regression tests verifying hardware `Enter` / `NumPadEnter` send handling
 * in multiline [Composer], including `Shift+Enter` newline preservation, blank draft handling,
 * emoji autocomplete priority, and active IME composition pass-through.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class ChatComposerHardwareEnterComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun unmodifiedEnterSendsNonBlankDraftWithoutInsertingNewline() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        var draft by mutableStateOf("")
        val sentMessages = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                Composer(
                    host = app.host,
                    text = draft,
                    onText = { draft = it },
                    hint = "Say something...",
                    dictationKey = ChatDraftKey.Local,
                    isLocalChat = true,
                    onSend = {
                        sentMessages += it
                        draft = ""
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("chat_composer_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        input.performTextInput("Hello grid")
        composeRule.waitForIdle()

        input.performKeyInput {
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()

        assertEquals(listOf("Hello grid"), sentMessages)
        assertEquals("", draft)
        assertFalse("Unmodified Enter must not leave a stray newline", draft.contains('\n'))
    }

    @Test
    fun unmodifiedNumPadEnterSendsNonBlankDraftWithoutInsertingNewline() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        var draft by mutableStateOf("")
        val sentMessages = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                Composer(
                    host = app.host,
                    text = draft,
                    onText = { draft = it },
                    hint = "Say something...",
                    dictationKey = ChatDraftKey.Local,
                    isLocalChat = true,
                    onSend = {
                        sentMessages += it
                        draft = ""
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("chat_composer_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        input.performTextInput("NumPad message")
        composeRule.waitForIdle()

        input.performKeyInput {
            pressKey(Key.NumPadEnter)
        }
        composeRule.waitForIdle()

        assertEquals(listOf("NumPad message"), sentMessages)
        assertEquals("", draft)
    }

    @Test
    fun shiftEnterInsertsNewlineWithoutSending() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        var draft by mutableStateOf("")
        val sentMessages = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                Composer(
                    host = app.host,
                    text = draft,
                    onText = { draft = it },
                    hint = "Say something...",
                    dictationKey = ChatDraftKey.Local,
                    isLocalChat = true,
                    onSend = {
                        sentMessages += it
                        draft = ""
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("chat_composer_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        input.performTextInput("Line 1")
        composeRule.waitForIdle()

        input.performKeyInput {
            withKeyDown(Key.ShiftLeft) {
                pressKey(Key.Enter)
            }
        }
        composeRule.waitForIdle()
        input.performTextInput("Line 2")
        composeRule.waitForIdle()

        assertTrue("Shift+Enter must not send the draft", sentMessages.isEmpty())
        assertEquals("Line 1\nLine 2", draft)
        val _ = input.assertTextContains("Line 1\nLine 2")
    }

    @Test
    fun unmodifiedEnterOnBlankDraftDoesNotSendInsertNewlineOrClearFocus() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        var draft by mutableStateOf("   ")
        val sentMessages = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                Composer(
                    host = app.host,
                    text = draft,
                    onText = { draft = it },
                    hint = "Say something...",
                    dictationKey = ChatDraftKey.Local,
                    isLocalChat = true,
                    onSend = {
                        sentMessages += it
                        draft = ""
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("chat_composer_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        input.performKeyInput {
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()

        assertTrue("Blank draft must not send on Enter", sentMessages.isEmpty())
        assertEquals("   ", draft)
        val _ = input.assertIsFocused()
    }

    @Test
    fun emojiAutocompleteKeepsPriorityOverDirectEnterSend() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        var draft by mutableStateOf("")
        val sentMessages = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                Composer(
                    host = app.host,
                    text = draft,
                    onText = { draft = it },
                    hint = "Say something...",
                    dictationKey = ChatDraftKey.Local,
                    isLocalChat = true,
                    onSend = {
                        sentMessages += it
                        draft = ""
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("chat_composer_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        input.performTextInput("Hello :smi")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_emoji_strip").assertIsDisplayed()

        input.performKeyInput {
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()

        assertTrue("Enter while emoji autocomplete is open must select emoji instead of sending", sentMessages.isEmpty())
        composeRule.onNodeWithTag("chat_emoji_strip").assertDoesNotExist()
        assertFalse("Emoji shortcode should be replaced after Enter", draft.contains(":smi"))
        assertTrue("Draft should still start with original prefix", draft.startsWith("Hello "))
    }

    @Test
    fun mentionAutocompleteAcceptsTopSuggestionOnEnterWithoutSending() {
        assertMentionAutocompleteAcceptsOnUnmodifiedKey(Key.Enter)
    }

    @Test
    fun mentionAutocompleteAcceptsTopSuggestionOnNumPadEnterWithoutSending() {
        assertMentionAutocompleteAcceptsOnUnmodifiedKey(Key.NumPadEnter)
    }

    @Test
    fun mentionAutocompleteAcceptsTopSuggestionOnTabAndKeepsFocus() {
        assertMentionAutocompleteAcceptsOnUnmodifiedKey(Key.Tab)
    }

    @Test
    fun mentionAutocompleteAllowsShiftEnterToInsertNewlineWithoutAcceptingOrSending() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        seedNearbyAvatars(
            app.host.session,
            listOf(
                NearbyAvatar(id = UUID.randomUUID(), name = "Aria Vance", x = 128, y = 128, z = 24, distance = 6.0),
            ),
        )
        try {
            var draft by mutableStateOf("")
            val sentMessages = mutableListOf<String>()

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Composer(
                        host = app.host,
                        text = draft,
                        onText = { draft = it },
                        hint = "Say something...",
                        dictationKey = ChatDraftKey.Local,
                        isLocalChat = true,
                        onSend = {
                            sentMessages += it
                            draft = ""
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val input = composeRule.onNodeWithTag("chat_composer_input")
            val _ = input.requestFocus()
            composeRule.waitForIdle()
            input.performTextInput("Hey @ari")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("chat_mention_strip").assertIsDisplayed()

            input.performKeyInput {
                withKeyDown(Key.ShiftLeft) {
                    pressKey(Key.Enter)
                }
            }
            composeRule.waitForIdle()

            assertTrue("Shift+Enter must not send while @mention suggestions are open", sentMessages.isEmpty())
            assertEquals("Hey @ari\n", draft)
            val _ = input.assertIsFocused()
        } finally {
            seedNearbyAvatars(app.host.session, emptyList())
        }
    }

    @Test
    fun mentionAutocompletePreservesActiveImeCompositionOnEnter() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        seedNearbyAvatars(
            app.host.session,
            listOf(
                NearbyAvatar(id = UUID.randomUUID(), name = "Aria Vance", x = 128, y = 128, z = 24, distance = 6.0),
            ),
        )
        try {
            var draft by mutableStateOf("")
            val sentMessages = mutableListOf<String>()
            var hostView: View? = null

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Composer(
                        host = app.host,
                        text = draft,
                        onText = { draft = it },
                        hint = "Say something...",
                        dictationKey = ChatDraftKey.Local,
                        isLocalChat = true,
                        onSend = {
                            sentMessages += it
                            draft = ""
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val input = composeRule.onNodeWithTag("chat_composer_input")
            val _ = input.requestFocus()
            composeRule.waitForIdle()
            val _ = input.assertIsFocused()

            val view = checkNotNull(hostView) { "Expected Composer host view to be attached" }
            composeRule.runOnUiThread {
                val ic = view.onCreateInputConnection(EditorInfo())
                assertNotNull("Expected active InputConnection for focused Composer text field", ic)
                val _ = ic!!.setComposingText("Hey @ari", 1)
            }
            composeRule.waitForIdle()
            assertEquals("Hey @ari", draft)
            val _ = composeRule.onNodeWithTag("chat_mention_strip").assertIsDisplayed()

            input.performKeyInput {
                pressKey(Key.Enter)
            }
            composeRule.waitForIdle()

            assertTrue(
                "Enter must pass through to the IME instead of sending while composition != null",
                sentMessages.isEmpty(),
            )
            assertFalse(
                "Enter must not accept @mention while composition != null",
                draft.contains("@Aria Vance"),
            )
        } finally {
            seedNearbyAvatars(app.host.session, emptyList())
        }
    }

    private fun assertMentionAutocompleteAcceptsOnUnmodifiedKey(key: Key) {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val ariaId = UUID.randomUUID()
        val arikId = UUID.randomUUID()
        seedNearbyAvatars(
            app.host.session,
            listOf(
                NearbyAvatar(id = arikId, name = "Arik Solis", x = 128, y = 128, z = 24, distance = 18.0),
                NearbyAvatar(id = ariaId, name = "Aria Vance", x = 128, y = 128, z = 24, distance = 6.0),
            ),
        )
        try {
            var draft by mutableStateOf("")
            val sentMessages = mutableListOf<String>()

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Composer(
                        host = app.host,
                        text = draft,
                        onText = { draft = it },
                        hint = "Say something...",
                        dictationKey = ChatDraftKey.Local,
                        isLocalChat = true,
                        onSend = {
                            sentMessages += it
                            draft = ""
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val input = composeRule.onNodeWithTag("chat_composer_input")
            val _ = input.requestFocus()
            composeRule.waitForIdle()
            input.performTextInput("Hey @ari")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("chat_mention_strip").assertIsDisplayed()

            input.performKeyInput {
                pressKey(key)
            }
            composeRule.waitForIdle()

            assertTrue("Unmodified $key while @mention autocomplete is open must not send", sentMessages.isEmpty())
            assertEquals("Hey @Aria Vance ", draft)
            composeRule.onNodeWithTag("chat_mention_strip").assertDoesNotExist()
            val _ = input.assertIsFocused()
        } finally {
            seedNearbyAvatars(app.host.session, emptyList())
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedNearbyAvatars(session: ViewerSession, avatars: List<NearbyAvatar>) {
        val field = ViewerSession::class.java.getDeclaredField("_nearby")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<NearbyAvatar>>).value = avatars
    }

    @Test
    fun activeImeCompositionKeepsPriorityOverDirectEnterSend() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        var draft by mutableStateOf("")
        val sentMessages = mutableListOf<String>()
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                Composer(
                    host = app.host,
                    text = draft,
                    onText = { draft = it },
                    hint = "Say something...",
                    dictationKey = ChatDraftKey.Local,
                    isLocalChat = true,
                    onSend = {
                        sentMessages += it
                        draft = ""
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("chat_composer_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        val view = checkNotNull(hostView) { "Expected Composer host view to be attached" }
        composeRule.runOnUiThread {
            val ic = view.onCreateInputConnection(EditorInfo())
            assertNotNull("Expected active InputConnection for focused Composer text field", ic)
            val _ = ic!!.setComposingText("nihon", 1)
        }
        composeRule.waitForIdle()
        assertEquals("nihon", draft)

        input.performKeyInput {
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()

        assertTrue(
            "Enter must pass through to the IME instead of sending while composition != null",
            sentMessages.isEmpty(),
        )
    }
}

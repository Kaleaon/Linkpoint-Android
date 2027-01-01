package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.DisconnectNotice
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Robolectric Compose UI regression tests verifying focus retention and scroll/slot identity
 * preservation across the refactored IME and compact-scroll movable slot sites.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
class ImeMovableSlotsContinuityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableReducedMotion() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreState() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFlow(app.host.session, "_chat", emptyList<ChatEntry>())
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun blockedListAddDialog_preservesSearchAndManualUuidFocusAcrossModeSwitches() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MUTE_LIST, "sounds")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                BlockedListScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("blocked_add_button").performClick()
        composeRule.waitForIdle()

        // Focus sound search input, then switch Sound -> Resident -> Object -> Sound and verify
        // the shared search field retains focus across every branch flip.
        val soundSearch = composeRule.onNodeWithTag("block_sound_search_input")
        val _ = soundSearch.requestFocus().assertIsFocused()
        soundSearch.performTextInput("chime")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("block_type_agent").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_name_input").assertIsFocused()
        composeRule.onNodeWithTag("block_name_input").performTextInput("Maya")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_name_input").assertTextContains("Maya")

        val _ = composeRule.onNodeWithTag("block_type_object").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_name_input").assertIsFocused()

        val _ = composeRule.onNodeWithTag("block_type_sound").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_sound_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("block_sound_search_input").assertTextContains("chime")
    }

    @Test
    fun chatTranscriptList_preservesScrollStateAcrossCompactScrollToggle() {
        var compactUnifiedScroll by mutableStateOf(false)
        val listState = LazyListState()
        val senderId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val messages = List(30) { idx ->
            ChatEntry(
                id = idx.toLong() + 1L,
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Maya Lin",
                text = "Transcript message #$idx",
                timestampMs = 1_000L + idx * 1_000L,
            ).toTranscriptMessage()
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val outerScrollState = rememberScrollState()
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides compactUnifiedScroll) {
                    val containerModifier = if (compactUnifiedScroll) {
                        Modifier.width(420.dp).height(360.dp).verticalScroll(outerScrollState)
                    } else {
                        Modifier.width(420.dp).height(360.dp)
                    }
                    Box(modifier = containerModifier) {
                        TranscriptList(
                            messages = messages,
                            emptyMessage = "No messages",
                            clipboardLabel = "Chat",
                            rowTestTagPrefix = "test_chat_row_",
                            readOnly = true,
                            listState = listState,
                            initialAtBottom = false,
                            searchPausedAutoScroll = true,
                            headerContent = {
                                Text("Pinned Header", modifier = Modifier.testTag("test_transcript_header"))
                            },
                            modifier = if (compactUnifiedScroll) Modifier.width(420.dp) else Modifier.width(420.dp).height(360.dp),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // While header is visible at index 0, toggling compact unified scroll keeps header and transcript displayed.
        val _ = composeRule.onNodeWithTag("test_transcript_header").assertIsDisplayed()
        composeRule.runOnUiThread { compactUnifiedScroll = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_transcript_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_chat_row_1").assertIsDisplayed()
        composeRule.runOnUiThread { compactUnifiedScroll = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_transcript_header").assertIsDisplayed()

        // Scroll LazyColumn down to item 12 and verify scroll offset survives compact unified scroll toggle.
        composeRule.runOnUiThread {
            runBlocking {
                listState.scrollToItem(12)
            }
        }
        composeRule.waitForIdle()
        assertEquals(12, listState.firstVisibleItemIndex)

        composeRule.runOnUiThread { compactUnifiedScroll = true }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { compactUnifiedScroll = false }
        composeRule.waitForIdle()
        assertEquals("LazyListState scroll index must survive compact scroll toggle", 12, listState.firstVisibleItemIndex)
    }

    @Test
    fun postDisconnectChatSheet_preservesTranscriptStateAcrossCompactScrollAndHeightToggles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val senderId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val entries = List(12) { idx ->
            ChatEntry(
                id = idx.toLong() + 1L,
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Jules Vance",
                text = "Disconnect retained line #$idx",
                timestampMs = 5_000L + idx * 1_000L,
            )
        }
        setSessionFlow(host.session, "_chat", entries)

        var unifiedChromeScroll by mutableStateOf(false)
        var sheetHeightDp by mutableStateOf(640.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides unifiedChromeScroll) {
                    Box(modifier = Modifier.width(420.dp).height(sheetHeightDp)) {
                        PostDisconnectChatSheet(
                            host = host,
                            notice = DisconnectNotice(
                                reason = "Region restarted",
                                regionName = "Sandbox Cordova",
                            ),
                            reconnectLabel = "Reconnect",
                            canReconnect = true,
                            onDismiss = {},
                            onReconnect = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()

        // Flip to compact height (useUnifiedCompactList branch).
        composeRule.runOnUiThread { sheetHeightDp = 320.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()

        // Flip to unified chrome scroll (isUnifiedChromeScroll branch).
        composeRule.runOnUiThread { unifiedChromeScroll = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()

        // Flip back to default expanded branch.
        composeRule.runOnUiThread {
            unifiedChromeScroll = false
            sheetHeightDp = 640.dp
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()
    }
}

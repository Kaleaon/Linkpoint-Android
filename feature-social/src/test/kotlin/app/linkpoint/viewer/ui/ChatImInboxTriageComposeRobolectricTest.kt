package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.core.net.Messages
import app.linkpoint.feature.social.TestFeatureSocialApp
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.data.ImMessageBookmark
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatImInboxTriageComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Test
    fun pinSnoozeFilterChipsAndBookmarksEndToEndInMessagesInbox() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerAlice = UUID.randomUUID()
        val peerBob = UUID.randomUUID()
        val sessionAlice = Messages.imSessionId(selfId, peerAlice)
        val sessionBob = Messages.imSessionId(selfId, peerBob)
        val nowMs = System.currentTimeMillis()
        val slurlText = "Meet at secondlife://Ahern/128/128/24 tonight!"

        host.imInboxTriage.bindAccount("agni_compose_triage_${UUID.randomUUID()}")
        host.chatNavigationState.setImInboxFilter(ImInboxFilter.ALL)
        host.chatNavigationState.setImInboxSearchQuery("")
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    fromName = "Alice Builder",
                    fromId = peerAlice,
                    text = slurlText,
                    kind = ChatKind.IM,
                    sessionId = sessionAlice,
                    timestampMs = nowMs - 10_000L,
                ),
                ChatEntry(
                    id = 2L,
                    fromName = "Bob Resident",
                    fromId = peerBob,
                    text = "Hey there",
                    kind = ChatKind.IM,
                    sessionId = sessionBob,
                    timestampMs = nowMs - 5_000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_chatUnreadState",
            ChatUnreadState(imCounts = mapOf(sessionAlice to 2)),
        )
        host.imTarget.value = null
        host.groupTarget.value = null
        host.conferenceTarget.value = null
        host.chatTabTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            ChatScreen(host)
        }

        fun selectFilterChip(filter: ImInboxFilter) {
            val tag = "im_inbox_filter_chip_${filter.wireKey}"
            val _ = composeRule.onNodeWithTag("im_inbox_filter_chips").performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val chip = composeRule.onNodeWithTag(tag)
            val _ = chip.assertIsDisplayed()
            val _ = chip.assertHeightIsAtLeast(48.dp)
            val _ = chip.performClick()
            composeRule.waitForIdle()
        }

        // Verify all filter chips render with >= 48dp touch targets.
        for (filter in ImInboxFilter.entries) {
            val tag = "im_inbox_filter_chip_${filter.wireKey}"
            val _ = composeRule.onNodeWithTag("im_inbox_filter_chips").performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val chip = composeRule.onNodeWithTag(tag)
            val _ = chip.assertIsDisplayed()
            val _ = chip.assertHeightIsAtLeast(48.dp)
        }
        selectFilterChip(ImInboxFilter.ALL)

        // Pin Alice via row action menu -> Pinned & Recent section headers appear.
        val aliceMenuBtn = composeRule.onNodeWithTag("im_thread_menu_row_$peerAlice")
        val _ = aliceMenuBtn.assertWidthIsAtLeast(48.dp)
        val _ = aliceMenuBtn.assertHeightIsAtLeast(48.dp)
        val _ = aliceMenuBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_thread_pin_row_$peerAlice").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_inbox_section_pinned").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_inbox_section_recent").assertIsDisplayed()
        assertTrue(host.imInboxTriage.state.value.isPinned(peerAlice))

        // Switch to Unread filter -> only Alice (2 unread) is shown, Bob (0 unread) is hidden.
        selectFilterChip(ImInboxFilter.UNREAD)
        val _ = composeRule.onNodeWithTag("im_thread_row_$peerAlice").assertIsDisplayed()
        composeRule.onNodeWithTag("im_thread_row_$peerBob").assertDoesNotExist()

        // Switch back to All, then snooze Bob for 1 hour via row menu -> snooze picker sheet.
        selectFilterChip(ImInboxFilter.ALL)
        val _ = composeRule.onNodeWithTag("im_thread_menu_row_$peerBob").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_thread_snooze_row_$peerBob").performClick()
        composeRule.waitForIdle()
        val preset1h = composeRule.onNodeWithTag("im_snooze_preset_1h")
        val _ = preset1h.assertIsDisplayed()
        val _ = preset1h.assertHeightIsAtLeast(48.dp)
        val _ = preset1h.performClick()
        composeRule.waitForIdle()

        // Bob is hidden from All and appears in Snoozed with an inline snooze badge.
        composeRule.onNodeWithTag("im_thread_row_$peerBob").assertDoesNotExist()
        selectFilterChip(ImInboxFilter.SNOOZED)
        val _ = composeRule.onNodeWithTag("im_thread_row_$peerBob").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_thread_snooze_badge_$peerBob").assertIsDisplayed()

        // Open Alice's thread from Pinned filter, open message actions, and save a bookmark.
        selectFilterChip(ImInboxFilter.PINNED)
        val _ = composeRule.onNodeWithTag("im_thread_row_$peerAlice").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_1")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val bookmarkAction = composeRule.onNodeWithTag("chat_message_action_bookmark")
        val _ = bookmarkAction.performScrollTo()
        val _ = bookmarkAction.assertIsDisplayed()
        val _ = bookmarkAction.assertHeightIsAtLeast(48.dp)
        val _ = bookmarkAction.assertTextContains("Save bookmark")
        val _ = bookmarkAction.performClick()
        composeRule.waitForIdle()

        val savedBookmarks = host.imInboxTriage.state.value.bookmarks
        assertEquals(1, savedBookmarks.size)
        val bookmark = savedBookmarks.single()
        assertEquals("secondlife://Ahern/128/128/24", bookmark.slurl)

        // Reopen message action sheet and verify it marks the message as saved ("Remove bookmark").
        val _ = composeRule.onNodeWithTag("chat_message_row_actions_1")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val removeBookmarkAction = composeRule.onNodeWithTag("chat_message_action_bookmark")
        val _ = removeBookmarkAction.performScrollTo()
        val _ = removeBookmarkAction.assertIsDisplayed()
        val _ = removeBookmarkAction.assertTextContains("Remove bookmark")
        // Dismiss sheet by pressing copy or clicking outside; navigate back to inbox.
        val _ = composeRule.onNodeWithTag("chat_message_action_copy").performClick()
        composeRule.waitForIdle()

        // Return to inbox, open Saved filter, verify bookmark card + SLURL + open thread + remove.
        host.chatNavigationState.clearActiveImPeer()
        composeRule.waitForIdle()
        selectFilterChip(ImInboxFilter.SAVED)
        val _ = composeRule.onNodeWithTag("im_bookmark_row_${bookmark.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_bookmark_open_${bookmark.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_bookmark_slurl_${bookmark.id}").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(slurlText).assertIsDisplayed()

        // Search query composes with Saved filter.
        composeRule.onNodeWithTag("im_inbox_search_input").performTextInput("Ahern")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_bookmark_row_${bookmark.id}").assertIsDisplayed()

        // Removing bookmark updates Saved filter to empty state.
        val _ = composeRule.onNodeWithTag("im_bookmark_remove_${bookmark.id}").performClick()
        composeRule.waitForIdle()
        assertTrue(host.imInboxTriage.state.value.bookmarks.isEmpty())
    }

    @Test
    fun savedBookmarksRedactSenderNameWhenHideNamesIsActive() {
        val bookmark = ImMessageBookmark(
            id = "bm_redacted",
            peerId = UUID.randomUUID(),
            peerName = "Secret Resident",
            senderId = UUID.randomUUID(),
            senderName = "Secret Resident",
            bodyText = "Parcel coordinates",
            timestampMs = 1_700_000_000_000L,
            savedAtMs = 1_700_000_000_000L,
        )
        // Search query must NOT match redacted sender/peer names when hideNames is true.
        val hiddenMatch = filterImBookmarks(
            bookmarks = listOf(bookmark),
            query = "Secret",
            hideNames = true,
            canShowName = { false },
        )
        assertTrue(hiddenMatch.isEmpty())

        // Body text still matches even when names are hidden.
        val bodyMatch = filterImBookmarks(
            bookmarks = listOf(bookmark),
            query = "coordinates",
            hideNames = true,
            canShowName = { false },
        )
        assertEquals(1, bodyMatch.size)
    }

    @Test
    fun inboxGroupHeadersRespectLayoutUppercaseHeaders() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerPinned = UUID.randomUUID()
        val peerRecent = UUID.randomUUID()
        val peerSnoozed = UUID.randomUUID()
        val nowMs = System.currentTimeMillis()

        host.imInboxTriage.bindAccount("agni_header_casing_${UUID.randomUUID()}")
        host.chatNavigationState.setImInboxFilter(ImInboxFilter.ALL)
        host.chatNavigationState.setImInboxSearchQuery("")
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 101L,
                    fromName = "Alice Pinned",
                    fromId = peerPinned,
                    text = "Pinned message",
                    kind = ChatKind.IM,
                    sessionId = Messages.imSessionId(selfId, peerPinned),
                    timestampMs = nowMs - 15_000L,
                ),
                ChatEntry(
                    id = 102L,
                    fromName = "Bob Recent",
                    fromId = peerRecent,
                    text = "Recent message",
                    kind = ChatKind.IM,
                    sessionId = Messages.imSessionId(selfId, peerRecent),
                    timestampMs = nowMs - 10_000L,
                ),
                ChatEntry(
                    id = 103L,
                    fromName = "Carol Snoozed",
                    fromId = peerSnoozed,
                    text = "Snoozed message",
                    kind = ChatKind.IM,
                    sessionId = Messages.imSessionId(selfId, peerSnoozed),
                    timestampMs = nowMs - 5_000L,
                ),
            ),
        )
        val _ = host.imInboxTriage.togglePin(peerPinned)
        val _ = host.imInboxTriage.snoozeThread(
            peerId = peerSnoozed,
            peerName = "Carol Snoozed",
            preview = "Snoozed message",
            snoozeUntilMs = nowMs + 3_600_000L,
        )
        val _ = host.imInboxTriage.toggleBookmark(
            ImMessageBookmark(
                id = "bm_header_casing",
                peerId = peerPinned,
                peerName = "Alice Pinned",
                senderId = peerPinned,
                senderName = "Alice Pinned",
                bodyText = "Saved message",
                timestampMs = nowMs - 15_000L,
                savedAtMs = nowMs,
            ),
        )
        host.imTarget.value = null
        host.groupTarget.value = null
        host.conferenceTarget.value = null
        host.chatTabTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        var activeLayout by mutableStateOf(LayoutPacks.PRESS)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(""),
                layout = activeLayout,
            ) {
                ChatScreen(host)
            }
        }
        composeRule.waitForIdle()

        fun assertGroupHeaderText(tag: String, expected: String) {
            val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag(tag).onChild().assertTextEquals(expected)
        }

        // Under LayoutPacks.PRESS (uppercaseHeaders = false), all four inbox group headers stay in natural case.
        assertGroupHeaderText("im_inbox_section_pinned", "Pinned")
        assertGroupHeaderText("im_inbox_section_recent", "Recent")

        host.chatNavigationState.setImInboxFilter(ImInboxFilter.SNOOZED)
        composeRule.waitForIdle()
        assertGroupHeaderText("im_inbox_section_snoozed", "Snoozed")

        host.chatNavigationState.setImInboxFilter(ImInboxFilter.SAVED)
        composeRule.waitForIdle()
        assertGroupHeaderText("im_inbox_section_saved", "Saved messages")

        // Under LayoutPacks.TERMINAL (uppercaseHeaders = true), all four inbox group headers render uppercase.
        activeLayout = LayoutPacks.TERMINAL
        composeRule.waitForIdle()
        assertGroupHeaderText("im_inbox_section_saved", "SAVED MESSAGES")

        host.chatNavigationState.setImInboxFilter(ImInboxFilter.SNOOZED)
        composeRule.waitForIdle()
        assertGroupHeaderText("im_inbox_section_snoozed", "SNOOZED")

        host.chatNavigationState.setImInboxFilter(ImInboxFilter.ALL)
        composeRule.waitForIdle()
        assertGroupHeaderText("im_inbox_section_pinned", "PINNED")
        assertGroupHeaderText("im_inbox_section_recent", "RECENT")
    }
}

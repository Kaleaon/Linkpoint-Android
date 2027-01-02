package app.linkpoint.viewer.ui.components

import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ChatDraftStore
import app.linkpoint.viewer.QuickReplySendFailure
import app.linkpoint.viewer.QuickReplySendResult
import app.linkpoint.viewer.QuickReplyToastCandidate
import app.linkpoint.viewer.QuickReplyToastContext
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastFallbacks
import app.linkpoint.viewer.QuickReplyToastItem
import app.linkpoint.viewer.QuickReplyToastKind
import app.linkpoint.viewer.QuickReplyToastPolicy
import app.linkpoint.viewer.QuickReplyToastWiring
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickReplyToastHostTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val peerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val groupId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val confId = UUID.fromString("33333333-3333-3333-3333-333333333333")

    private class FakeAccessibilityManager(
        private val transform: (Long) -> Long,
    ) : AccessibilityManager {
        val calls = mutableListOf<TimeoutQuery>()

        data class TimeoutQuery(
            val originalTimeoutMillis: Long,
            val containsIcons: Boolean,
            val containsText: Boolean,
            val containsControls: Boolean,
        )

        override fun calculateRecommendedTimeoutMillis(
            originalTimeoutMillis: Long,
            containsIcons: Boolean,
            containsText: Boolean,
            containsControls: Boolean,
        ): Long {
            calls += TimeoutQuery(
                originalTimeoutMillis = originalTimeoutMillis,
                containsIcons = containsIcons,
                containsText = containsText,
                containsControls = containsControls,
            )
            return transform(originalTimeoutMillis)
        }
    }

    private fun offerToast(
        controller: QuickReplyToastController,
        kind: QuickReplyToastKind = QuickReplyToastKind.PRIVATE_IM,
        targetId: UUID? = peerId,
        conversationKey: String = when (kind) {
            QuickReplyToastKind.PRIVATE_IM -> "im:$peerId"
            QuickReplyToastKind.GROUP_IM -> "group:$groupId"
            QuickReplyToastKind.CONFERENCE_IM -> "conference:$confId"
        },
        title: String = "Ada Resident",
        text: String = "See you at the landing",
        nowMs: Long = System.currentTimeMillis(),
        replyPeerName: String? = null,
    ) {
        val _ = controller.offer(
            candidate = QuickReplyToastCandidate(
                kind = kind,
                conversationKey = conversationKey,
                senderId = peerId.toString(),
                messageTimestampMs = nowMs,
            ),
            title = title,
            text = text,
            context = QuickReplyToastContext(
                nowMs = nowMs,
                appInForeground = true,
                doNotDisturb = false,
            ),
            replyTargetId = targetId,
            replyPeerName = replyPeerName,
        )
    }

    @Test
    fun `blank drafts cannot be sent`() {
        assertFalse(canSendQuickReply(""))
        assertFalse(canSendQuickReply("   "))
        assertFalse(canSendQuickReply("\n\t"))
        assertFalse(canSendQuickReply("hi", sendAvailable = false))
    }

    @Test
    fun `typed drafts can be sent`() {
        assertTrue(canSendQuickReply("hi"))
        assertTrue(canSendQuickReply("  hi there  "))
    }

    @Test
    fun `announcement is title then text for a single message`() {
        assertEquals(
            "Ada: see you at the landing",
            quickReplyAnnouncement("Ada", "see you at the landing", 1, null),
        )
    }

    @Test
    fun `announcement carries the folded count label`() {
        assertEquals(
            "Builders: meeting moved (3 new messages)",
            quickReplyAnnouncement("Builders", "meeting moved", 3, "3 new messages"),
        )
    }

    @Test
    fun `announcement drops empty parts and a missing count label`() {
        assertEquals(
            "just text",
            quickReplyAnnouncement("  ", "just text", 1, null),
        )
        assertEquals(
            "Ada: ping",
            quickReplyAnnouncement("Ada", "ping", 4, null),
        )
        assertEquals(
            "Ada: ping",
            quickReplyAnnouncement("Ada", "ping", 4, "  "),
        )
    }

    @Test
    fun `channel icons are distinct per toast kind`() {
        assertEquals(LinkpointIcons.Avatar.Profile, quickReplyChannelIcon(QuickReplyToastKind.PRIVATE_IM))
        assertEquals(LinkpointIcons.Avatar.NearbyGroup, quickReplyChannelIcon(QuickReplyToastKind.GROUP_IM))
        assertEquals(LinkpointIcons.Comms.ChatThread, quickReplyChannelIcon(QuickReplyToastKind.CONFERENCE_IM))
    }

    @Test
    fun `card renders distinct channel badges and icons for private group and conference`() {
        val controller = QuickReplyToastController()
        offerToast(controller, kind = QuickReplyToastKind.PRIVATE_IM, targetId = peerId, title = "Ada")
        offerToast(controller, kind = QuickReplyToastKind.GROUP_IM, targetId = groupId, title = "Builders")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickReplyToastHost(
                    controller = controller,
                    onSend = { _, _ -> QuickReplySendResult.Sent },
                    onOpen = {},
                )
            }
        }

        composeRule.onNodeWithTag("quick_reply_channel_icon_im:$peerId").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_reply_channel_badge_im:$peerId")
            .assertIsDisplayed()
            .assertTextContains("Direct IM")
        composeRule.onNodeWithTag("quick_reply_channel_icon_group:$groupId").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_reply_channel_badge_group:$groupId")
            .assertIsDisplayed()
            .assertTextContains("Group")

        // Replace with conference toast to verify the third channel badge
        controller.clear()
        offerToast(controller, kind = QuickReplyToastKind.CONFERENCE_IM, targetId = confId, title = "Call")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("quick_reply_channel_icon_conference:$confId").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_reply_channel_badge_conference:$confId")
            .assertIsDisplayed()
            .assertTextContains("Conference")
    }

    @Test
    fun `failed send shows polite inline error preserves draft and clears on edit or retry`() {
        val draftStore = ChatDraftStore()
        val controller = QuickReplyToastController(draftStore = draftStore)
        offerToast(controller, kind = QuickReplyToastKind.PRIVATE_IM, targetId = peerId)
        var nextResult: QuickReplySendResult = QuickReplySendFailure.TransportError

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickReplyToastHost(
                    controller = controller,
                    draftStore = draftStore,
                    onSend = { _, _ -> nextResult },
                    onOpen = {},
                )
            }
        }

        val key = "im:$peerId"
        // Starts collapsed: reply field and send button are hidden until reply toggle is tapped
        composeRule.onNodeWithTag("quick_reply_field_$key").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_reply_send_$key").assertDoesNotExist()
        assertFalse(controller.items.value.single().expiryPaused)

        // Tapping reply toggle expands inline composer and pauses auto-dismiss
        composeRule.onNodeWithTag("quick_reply_toggle_$key").performClick()
        composeRule.waitForIdle()
        assertTrue(controller.items.value.single().expiryPaused)

        composeRule.onNodeWithTag("quick_reply_field_$key").performTextInput("On my way")
        assertEquals("On my way", draftStore.draftFor(ChatDraftKey.Im(peerId)))

        composeRule.onNodeWithTag("quick_reply_send_$key").performClick()
        composeRule.waitForIdle()

        // Card stays open with polite error and intact draft
        composeRule.onNodeWithTag("quick_reply_error_$key")
            .assertIsDisplayed()
            .assertTextContains("Could not send reply. Try again.")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertEquals("On my way", draftStore.draftFor(ChatDraftKey.Im(peerId)))
        assertEquals(1, controller.items.value.size)

        // Editing draft clears the prior error
        composeRule.onNodeWithTag("quick_reply_field_$key").performTextInput("!")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_reply_error_$key").assertDoesNotExist()
        assertEquals("On my way!", draftStore.draftFor(ChatDraftKey.Im(peerId)))

        // Successful retry clears ChatDraftStore and dismisses the card
        nextResult = QuickReplySendResult.Sent
        composeRule.onNodeWithTag("quick_reply_send_$key").performClick()
        composeRule.waitForIdle()
        assertTrue(controller.items.value.isEmpty())
        assertEquals("", draftStore.draftFor(ChatDraftKey.Im(peerId)))
    }

    @Test
    fun `offline and rlva sendim unavailability disables send while allowing open and dismiss`() {
        val draftStore = ChatDraftStore()
        val controller = QuickReplyToastController(draftStore = draftStore)
        offerToast(controller, kind = QuickReplyToastKind.PRIVATE_IM, targetId = peerId)
        var openedItem: QuickReplyToastItem? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickReplyToastHost(
                    controller = controller,
                    draftStore = draftStore,
                    onSend = { _, _ -> QuickReplySendResult.Sent },
                    onOpen = { item ->
                        openedItem = item
                        val _ = controller.dismiss(item.coalesceKey)
                    },
                    sendUnavailableReason = { QuickReplySendFailure.RlvaRestricted },
                )
            }
        }

        val key = "im:$peerId"
        composeRule.onNodeWithTag("quick_reply_toggle_$key").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_reply_field_$key").performTextInput("Cannot send yet")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("quick_reply_error_$key")
            .assertIsDisplayed()
            .assertTextContains("Blocked by RLVa @sendim restriction.")
        composeRule.onNodeWithTag("quick_reply_send_$key").assertIsNotEnabled()
        composeRule.onNodeWithTag("quick_reply_open_$key").assertIsEnabled()
        composeRule.onNodeWithTag("quick_reply_dismiss_$key").assertIsEnabled()

        // Tapping card body opens conversation and dismisses the toast while preserving the shared draft
        composeRule.onNodeWithTag("quick_reply_open_$key").performClick()
        composeRule.waitForIdle()
        assertEquals(peerId, openedItem?.replyTargetId)
        assertTrue(controller.items.value.isEmpty())
        assertEquals("Cannot send yet", draftStore.draftFor(ChatDraftKey.Im(peerId)))
    }

    @Test
    fun `horizontal swipe on card dismisses while preserving draft and text field drag does not dismiss`() {
        val draftStore = ChatDraftStore()
        val controller = QuickReplyToastController(draftStore = draftStore)
        offerToast(controller, kind = QuickReplyToastKind.GROUP_IM, targetId = groupId, title = "Builders")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickReplyToastHost(
                    controller = controller,
                    draftStore = draftStore,
                    onSend = { _, _ -> QuickReplySendResult.Sent },
                    onOpen = {},
                )
            }
        }

        val key = "group:$groupId"
        composeRule.onNodeWithTag("quick_reply_toggle_$key").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_reply_field_$key").performTextInput("Keep this draft")
        composeRule.waitForIdle()

        // Horizontal drag inside ThemedTextField must not dismiss the toast
        composeRule.onNodeWithTag("quick_reply_field_$key").performTouchInput {
            swipeRight()
        }
        composeRule.waitForIdle()
        assertEquals(1, controller.items.value.size)

        // Horizontal swipe on the swipe area dismisses the card while keeping the draft
        composeRule.onNodeWithTag("quick_reply_swipe_area_$key").performTouchInput {
            swipeRight()
        }
        composeRule.waitForIdle()
        assertTrue(controller.items.value.isEmpty())
        assertEquals("Keep this draft", draftStore.draftFor(ChatDraftKey.Group(groupId)))
    }

    @Test
    fun `accessibility timeout scales toast ttl and indefinite Long MAX_VALUE never auto-dismisses`() {
        composeRule.mainClock.autoAdvance = false
        var fakeNowMs = 100_000L
        val scaledA11y = FakeAccessibilityManager { original -> original * 3L }
        val controller = QuickReplyToastController()
        offerToast(controller, kind = QuickReplyToastKind.PRIVATE_IM, targetId = peerId, nowMs = fakeNowMs)

        composeRule.setContent {
            CompositionLocalProvider(LocalAccessibilityManager provides scaledA11y) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    QuickReplyToastHost(
                        controller = controller,
                        onSend = { _, _ -> QuickReplySendResult.Sent },
                        onOpen = {},
                        nowMsProvider = { fakeNowMs },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            scaledA11y.calls.any {
                it.originalTimeoutMillis == QuickReplyToastPolicy.TOAST_TTL_MS &&
                    it.containsIcons &&
                    it.containsText &&
                    it.containsControls
            },
        )
        assertTrue(
            scaledA11y.calls.any {
                it.originalTimeoutMillis == QuickReplyToastController.UNFOCUS_GRACE_MS &&
                    it.containsIcons &&
                    it.containsText &&
                    it.containsControls
            },
        )

        // Still visible past the default 10s TTL because OS recommended 30s.
        fakeNowMs += 15_000L
        composeRule.mainClock.advanceTimeBy(15_000L)
        composeRule.waitForIdle()
        assertEquals(1, controller.items.value.size)

        // Expires once the scaled 30s TTL elapses.
        fakeNowMs += 15_000L
        composeRule.mainClock.advanceTimeBy(15_000L)
        composeRule.waitForIdle()
        assertTrue(controller.items.value.isEmpty())
    }

    @Test
    fun `indefinite accessibility timeout skips auto-dismissal`() {
        composeRule.mainClock.autoAdvance = false
        var fakeNowMs = 100_000L
        val indefiniteA11y = FakeAccessibilityManager { Long.MAX_VALUE }
        val controller = QuickReplyToastController()
        offerToast(controller, kind = QuickReplyToastKind.PRIVATE_IM, targetId = peerId, nowMs = fakeNowMs)

        composeRule.setContent {
            CompositionLocalProvider(LocalAccessibilityManager provides indefiniteA11y) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    QuickReplyToastHost(
                        controller = controller,
                        onSend = { _, _ -> QuickReplySendResult.Sent },
                        onOpen = {},
                        nowMsProvider = { fakeNowMs },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        fakeNowMs += 3_600_000L
        composeRule.mainClock.advanceTimeBy(3_600_000L)
        composeRule.waitForIdle()
        assertEquals(1, controller.items.value.size)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `card focus on dismiss button pauses expiry and escape dismisses only the focused card`() {
        val controller = QuickReplyToastController()
        offerToast(controller, kind = QuickReplyToastKind.PRIVATE_IM, targetId = peerId, title = "Ada")
        offerToast(controller, kind = QuickReplyToastKind.GROUP_IM, targetId = groupId, title = "Builders")
        val outsideFocusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    ThemedButton(
                        onClick = {},
                        modifier = Modifier
                            .focusRequester(outsideFocusRequester)
                            .testTag("outside_focus_target"),
                    ) {
                        androidx.compose.material3.Text("Outside")
                    }
                    QuickReplyToastHost(
                        controller = controller,
                        onSend = { _, _ -> QuickReplySendResult.Sent },
                        onOpen = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val firstKey = "im:$peerId"
        val secondKey = "group:$groupId"
        assertFalse(controller.items.value.first { it.conversationKey == firstKey }.expiryPaused)

        // Focusing Dismiss button on the collapsed card pauses expiry at the card container level.
        composeRule.onNodeWithTag("quick_reply_dismiss_$firstKey").requestFocus()
        composeRule.waitForIdle()
        assertTrue(controller.items.value.first { it.conversationKey == firstKey }.expiryPaused)
        assertFalse(controller.items.value.first { it.conversationKey == secondKey }.expiryPaused)

        // Moving focus outside the card resumes expiry.
        composeRule.runOnIdle {
            val _ = runCatching { outsideFocusRequester.requestFocus() }
        }
        composeRule.waitForIdle()
        assertFalse(controller.items.value.first { it.conversationKey == firstKey }.expiryPaused)

        // Re-focusing the first card and pressing Escape dismisses only that card.
        composeRule.onNodeWithTag("quick_reply_dismiss_$firstKey").requestFocus()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_reply_dismiss_$firstKey").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertEquals(listOf(secondKey), controller.items.value.map { it.conversationKey })
    }

    @Test
    fun `stacked toasts expose entity-qualified labels using RLVa-gated title`() {
        val controller = QuickReplyToastController()
        offerToast(
            controller,
            kind = QuickReplyToastKind.PRIVATE_IM,
            targetId = peerId,
            title = "Someone",
            replyPeerName = "Secret Real Name",
        )
        offerToast(
            controller,
            kind = QuickReplyToastKind.GROUP_IM,
            targetId = groupId,
            title = "Builders",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickReplyToastHost(
                    controller = controller,
                    onSend = { _, _ -> QuickReplySendResult.Sent },
                    onOpen = {},
                )
            }
        }
        composeRule.waitForIdle()

        val firstKey = "im:$peerId"
        val secondKey = "group:$groupId"

        // Collapsed controls carry entity-qualified labels using item.title (never raw replyPeerName).
        composeRule.onNodeWithTag("quick_reply_dismiss_$firstKey")
            .assertContentDescriptionEquals("Dismiss, Someone")
        composeRule.onNodeWithTag("quick_reply_toggle_$firstKey")
            .assertContentDescriptionEquals("Reply…, Someone")
        composeRule.onNodeWithTag("quick_reply_open_$firstKey").assert(
            SemanticsMatcher("onClick label is Open, Someone") { node ->
                node.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == "Open, Someone"
            },
        )
        composeRule.onNodeWithTag("quick_reply_dismiss_$secondKey")
            .assertContentDescriptionEquals("Dismiss, Builders")

        // Expanding both exposes entity-qualified Open, Send, and Reply field labels.
        composeRule.onNodeWithTag("quick_reply_toggle_$firstKey").performClick()
        composeRule.onNodeWithTag("quick_reply_toggle_$secondKey").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("quick_reply_open_action_$firstKey")
            .assertContentDescriptionEquals("Open, Someone")
        composeRule.onNodeWithTag("quick_reply_send_$firstKey")
            .assertContentDescriptionEquals("Send, Someone")
        composeRule.onNodeWithTag("quick_reply_field_$firstKey")
            .assertContentDescriptionEquals("Reply…, Someone")

        composeRule.onNodeWithTag("quick_reply_open_action_$secondKey")
            .assertContentDescriptionEquals("Open, Builders")
        composeRule.onNodeWithTag("quick_reply_send_$secondKey")
            .assertContentDescriptionEquals("Send, Builders")
        composeRule.onNodeWithTag("quick_reply_field_$secondKey")
            .assertContentDescriptionEquals("Reply…, Builders")
    }

    @Test
    fun `expanded reply composer reflows cleanly at 320dp width and 200 percent font scale`() {
        val controller = QuickReplyToastController()
        offerToast(controller, kind = QuickReplyToastKind.PRIVATE_IM, targetId = peerId, title = "Ada")

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        QuickReplyToastHost(
                            controller = controller,
                            onSend = { _, _ -> QuickReplySendResult.Sent },
                            onOpen = {},
                            applyTopInsetPadding = false,
                            applyHorizontalPadding = false,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val key = "im:$peerId"
        composeRule.onNodeWithTag("quick_reply_toggle_$key").performClick()
        composeRule.waitForIdle()

        val fieldBounds = composeRule.onNodeWithTag("quick_reply_field_$key").getUnclippedBoundsInRoot()
        val openActionBounds = composeRule.onNodeWithTag("quick_reply_open_action_$key").getUnclippedBoundsInRoot()
        val sendBounds = composeRule.onNodeWithTag("quick_reply_send_$key").getUnclippedBoundsInRoot()

        assertTrue(
            "Reply field width (${fieldBounds.width}) must stay wide and uncollapsed at 320dp",
            fieldBounds.width >= 240.dp,
        )
        assertTrue(
            "Open action (${openActionBounds.top}) must sit below the full-width reply field (${fieldBounds.bottom})",
            openActionBounds.top >= fieldBounds.bottom,
        )
        assertTrue(
            "Send action (${sendBounds.top}) must sit below the full-width reply field (${fieldBounds.bottom})",
            sendBounds.top >= fieldBounds.bottom,
        )
        assertTrue(
            "Open action right (${openActionBounds.right}) must fit within 320dp viewport",
            openActionBounds.right <= 320.dp,
        )
        assertTrue(
            "Send action right (${sendBounds.right}) must fit within 320dp viewport",
            sendBounds.right <= 320.dp,
        )
        composeRule.onNodeWithTag("quick_reply_open_action_$key")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("quick_reply_send_$key")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `mid-string cursor edits and rapid sequential keystrokes preserve text and cursor position`() {
        val draftStore = ChatDraftStore()
        val controller = QuickReplyToastController(draftStore = draftStore)
        offerToast(controller, kind = QuickReplyToastKind.PRIVATE_IM, targetId = peerId)
        var sentText: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickReplyToastHost(
                    controller = controller,
                    draftStore = draftStore,
                    onSend = { _, text ->
                        sentText = text
                        QuickReplySendResult.Sent
                    },
                    onOpen = {},
                )
            }
        }

        val key = "im:$peerId"
        composeRule.onNodeWithTag("quick_reply_toggle_$key").performClick()
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("quick_reply_field_$key")
        // Rapid sequential single-character keystrokes must not drop characters.
        for (ch in "hello world") {
            field.performTextInput(ch.toString())
        }
        composeRule.waitForIdle()
        field.assertTextContains("hello world")
        assertEquals("hello world", draftStore.draftFor(ChatDraftKey.Im(peerId)))

        // Move cursor into the middle ("hello| world") and insert " there" without cursor jumping to end.
        field.performTextInputSelection(TextRange(5))
        composeRule.waitForIdle()
        field.performTextInput(" there")
        composeRule.waitForIdle()

        field.assertTextContains("hello there world")
        assertEquals(
            TextRange(11),
            field.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )
        assertEquals("hello there world", draftStore.draftFor(ChatDraftKey.Im(peerId)))

        composeRule.onNodeWithTag("quick_reply_send_$key").performClick()
        composeRule.waitForIdle()
        assertEquals("hello there world", sentText)
    }

    @Test
    fun `active IME composing span and leading whitespace survive draft store sync`() {
        val draftStore = ChatDraftStore()
        val controller = QuickReplyToastController(draftStore = draftStore)
        offerToast(controller, kind = QuickReplyToastKind.PRIVATE_IM, targetId = peerId)
        var composeView: View? = null

        composeRule.setContent {
            composeView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickReplyToastHost(
                    controller = controller,
                    draftStore = draftStore,
                    onSend = { _, _ -> QuickReplySendResult.Sent },
                    onOpen = {},
                )
            }
        }

        val key = "im:$peerId"
        composeRule.onNodeWithTag("quick_reply_toggle_$key").performClick()
        composeRule.waitForIdle()

        val field = composeRule.onNodeWithTag("quick_reply_field_$key")
        // Leading whitespace pruned by ChatDraftStore must not be clobbered while typing.
        field.performTextInput("  ")
        composeRule.waitForIdle()
        assertEquals("", draftStore.draftFor(ChatDraftKey.Im(peerId)))
        field.performTextInput("hi")
        composeRule.waitForIdle()
        field.assertTextContains("  hi")
        assertEquals("  hi", draftStore.draftFor(ChatDraftKey.Im(peerId)))

        // Exercise a real Android IME composing span via InputConnection.
        val inputConnection = composeRule.runOnIdle {
            requireNotNull(composeView).onCreateInputConnection(EditorInfo())
        }
        assertNotNull("Focused quick-reply field must provide an InputConnection", inputConnection)
        composeRule.runOnIdle {
            val _ = inputConnection!!.setComposingText("にほん", 1)
        }
        composeRule.waitForIdle()
        field.assertTextContains("  hiにほん")

        // Updating the active composing span must replace "にほん" rather than duplicating it.
        composeRule.runOnIdle {
            val _ = inputConnection!!.setComposingText("にほんご", 1)
        }
        composeRule.waitForIdle()
        field.assertTextContains("  hiにほんご")

        // Committing the composing text replaces the composing span cleanly.
        composeRule.runOnIdle {
            val _ = inputConnection!!.commitText("日本語", 1)
        }
        composeRule.waitForIdle()
        field.assertTextContains("  hi日本語")
        assertEquals("  hi日本語", draftStore.draftFor(ChatDraftKey.Im(peerId)))
    }

    @Test
    fun `single draftFlow collector runs per visible toast when both wiring and host are active`() {
        val draftStore = ChatDraftStore()
        val controller = QuickReplyToastController(draftStore = draftStore)
        val wiringScope = CoroutineScope(Dispatchers.Unconfined)
        val wiring = QuickReplyToastWiring(
            scope = wiringScope,
            controller = controller,
            chat = MutableStateFlow(emptyList()),
            groupChat = MutableStateFlow(emptyMap()),
            conferenceChat = MutableStateFlow(emptyMap()),
            connectionState = MutableStateFlow(ConnectionState.CONNECTED),
            fallbacksProvider = {
                QuickReplyToastFallbacks("Resident", "Group", "Conference", "Member")
            },
            selfIdProvider = { null },
            appInForeground = { true },
            doNotDisturb = { false },
            notificationsEnabled = { true },
            mutedIds = { emptySet() },
            isGroupMuted = { false },
            openConversationKey = { null },
            openBubbleConversationKeys = { emptySet() },
            isPrivacyShieldActive = { false },
            canShowNames = { true },
            groupNameProvider = { "Builders" },
            conferenceTitleProvider = { "Call" },
            draftStore = draftStore,
        )
        wiring.start()
        try {
            offerToast(controller, kind = QuickReplyToastKind.PRIVATE_IM, targetId = peerId)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    QuickReplyToastHost(
                        controller = controller,
                        draftStore = draftStore,
                        onSend = { _, _ -> QuickReplySendResult.Sent },
                        onOpen = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val draftKey = ChatDraftKey.Im(peerId)
            assertEquals(1, draftStore.activeKeyFlowCountForTesting())
            assertEquals(1, draftStore.activeCollectorCountForTesting(draftKey))

            // External draft updates from full chat still sync into the visible toast and pause expiry.
            draftStore.setDraft(draftKey, "Synced via single collector")
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("quick_reply_field_im:$peerId")
                .assertIsDisplayed()
                .assertTextContains("Synced via single collector")
            assertTrue(controller.items.value.single().expiryPaused)

            // External clear syncs back to empty.
            draftStore.clear(draftKey)
            composeRule.waitForIdle()
            assertEquals("", controller.items.value.single().draft)
        } finally {
            wiringScope.cancel()
        }
    }
}

package app.linkpoint.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickReplyToastControllerTest {
    private fun candidate(
        kind: QuickReplyToastKind = QuickReplyToastKind.PRIVATE_IM,
        conversationKey: String = "im:11111111-1111-1111-1111-111111111111",
        timestampMs: Long = 100_000L,
    ) = QuickReplyToastCandidate(
        kind = kind,
        conversationKey = conversationKey,
        senderId = "sender-1",
        messageTimestampMs = timestampMs,
    )

    private fun context(nowMs: Long = 100_000L) = QuickReplyToastContext(
        nowMs = nowMs,
        appInForeground = true,
        doNotDisturb = false,
    )

    private fun offer(
        controller: QuickReplyToastController,
        conversationKey: String = "im:11111111-1111-1111-1111-111111111111",
        nowMs: Long = 100_000L,
        text: String = "hello",
        kind: QuickReplyToastKind = QuickReplyToastKind.PRIVATE_IM,
    ) = controller.offer(
        candidate(kind, conversationKey, nowMs),
        title = "Resident",
        text = text,
        context = context(nowMs),
    )

    @Test
    fun showPresentsToastAndSuppressionPresentsNothing() {
        val controller = QuickReplyToastController()
        val shown = offer(controller)
        assertEquals(QuickReplyToastAction.SHOW, shown.decision.action)
        assertEquals(1, controller.items.value.size)
        assertEquals("hello", controller.items.value.single().latestText)
        assertEquals(100_000L + QuickReplyToastPolicy.TOAST_TTL_MS, controller.nextExpiryMs())

        val suppressed = controller.offer(
            candidate(),
            title = "Resident",
            text = "again",
            context = context().copy(doNotDisturb = true),
        )
        assertEquals(QuickReplyToastAction.SUPPRESS, suppressed.decision.action)
        assertNull(suppressed.item)
        assertEquals(1, controller.items.value.size)
    }

    @Test
    fun repeatInsideWindowCoalescesIntoVisibleToast() {
        val controller = QuickReplyToastController()
        offer(controller, text = "first")
        val key = controller.items.value.single().coalesceKey
        controller.setDraft(key, "typing")
        val folded = offer(controller, nowMs = 101_000L, text = "second")
        assertEquals(QuickReplyToastAction.COALESCE_INTO_VISIBLE, folded.decision.action)
        val item = controller.items.value.single()
        assertEquals(2, item.messageCount)
        assertEquals("second", item.latestText)
        assertEquals("typing", item.draft)
        assertEquals(101_000L + QuickReplyToastPolicy.TOAST_TTL_MS, item.expiresAtMs)
    }

    @Test
    fun repeatAfterWindowStillFoldsInsteadOfDuplicatingCard() {
        val controller = QuickReplyToastController()
        offer(controller, text = "first")
        val again = offer(controller, nowMs = 105_000L, text = "later")
        assertEquals(QuickReplyToastAction.SHOW, again.decision.action)
        assertEquals(1, controller.items.value.size)
        assertEquals(2, controller.items.value.single().messageCount)
        assertEquals("later", controller.items.value.single().latestText)
    }

    @Test
    fun capEvictsOldestUnprotectedToast() {
        val controller = QuickReplyToastController()
        offer(controller, conversationKey = "im:aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        offer(controller, conversationKey = "im:bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", nowMs = 100_500L)
        val third = offer(
            controller,
            conversationKey = "group:cccccccc-cccc-cccc-cccc-cccccccccccc",
            nowMs = 101_000L,
            kind = QuickReplyToastKind.GROUP_IM,
        )
        assertEquals(QuickReplyToastPolicy.MAX_VISIBLE_TOASTS, controller.items.value.size)
        assertEquals(
            "im:aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
            third.evicted?.conversationKey,
        )
        assertFalse(third.droppedForProtectedCap)
    }

    @Test
    fun capNeverEvictsToastBeingAnswered() {
        val controller = QuickReplyToastController()
        offer(controller, conversationKey = "im:aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        offer(controller, conversationKey = "im:bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", nowMs = 100_500L)
        val keys = controller.items.value.map { it.coalesceKey }
        controller.setDraft(keys[0], "half a reply")
        controller.setReplyFocused(keys[1], focused = true, nowMs = 100_600L)
        val third = offer(
            controller,
            conversationKey = "im:cccccccc-cccc-cccc-cccc-cccccccccccc",
            nowMs = 101_000L,
        )
        assertTrue(third.droppedForProtectedCap)
        assertNull(third.item)
        assertEquals(keys, controller.items.value.map { it.coalesceKey })
        assertEquals("half a reply", controller.items.value[0].draft)
    }

    @Test
    fun expirySkipsFocusedAndDraftToastsAndUnfocusGrantsGrace() {
        val controller = QuickReplyToastController()
        offer(controller)
        val key = controller.items.value.single().coalesceKey
        controller.setReplyFocused(key, focused = true, nowMs = 101_000L)
        assertTrue(controller.pruneExpired(200_000L).isEmpty())
        assertNull(controller.nextExpiryMs())

        controller.setReplyFocused(key, focused = false, nowMs = 200_000L)
        assertEquals(
            200_000L + QuickReplyToastController.UNFOCUS_GRACE_MS,
            controller.nextExpiryMs(),
        )
        assertTrue(controller.pruneExpired(202_999L).isEmpty())
        assertEquals(1, controller.pruneExpired(203_000L).size)
        assertTrue(controller.items.value.isEmpty())
    }

    @Test
    fun dismissedToastRepresentsOnRepeatInsideWindow() {
        val controller = QuickReplyToastController()
        offer(controller, text = "first")
        val key = controller.items.value.single().coalesceKey
        assertTrue(controller.dismiss(key))
        assertFalse(controller.dismiss(key))
        val again = offer(controller, nowMs = 101_000L, text = "second")
        assertEquals(QuickReplyToastAction.SHOW, again.decision.action)
        assertEquals(1, controller.items.value.single().messageCount)
    }

    @Test
    fun clearDropsEverything() {
        val controller = QuickReplyToastController()
        offer(controller)
        controller.clear()
        assertTrue(controller.items.value.isEmpty())
        assertNull(controller.nextExpiryMs())
    }
}

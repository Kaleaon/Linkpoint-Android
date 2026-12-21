package app.linkpoint.core.chat

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatIntelligenceTest {

    @Test
    fun `captureUnreadSlice captures unread tail before mark-read when meeting threshold`() {
        val messages = (1L..10L).map { idx ->
            ChatDigestMessage(
                id = idx,
                senderName = "Speaker$idx",
                text = "Message $idx",
                timestampMs = idx * 1000L,
                isOutgoing = false,
            )
        }

        val snapshot = UnreadSliceCapture.captureUnreadSlice(
            threadKey = "group_test",
            messages = messages,
            unreadCount = 5,
            threshold = 5,
            isOptedOut = false,
        )

        assertNotNull(snapshot)
        assertEquals("group_test", snapshot!!.threadKey)
        assertEquals(5, snapshot.unreadCount)
        assertEquals(5, snapshot.messages.size)
        assertEquals(6L, snapshot.messages.first().id)
        assertEquals(10L, snapshot.messages.last().id)
    }

    @Test
    fun `captureUnreadSlice returns null when below threshold or opted out`() {
        val messages = (1L..6L).map { idx ->
            ChatDigestMessage(
                id = idx,
                senderName = "Alice",
                text = "Hello $idx",
                timestampMs = idx * 1000L,
            )
        }

        assertNull(
            UnreadSliceCapture.captureUnreadSlice(
                threadKey = "im_alice",
                messages = messages,
                unreadCount = 4,
                threshold = 5,
            ),
        )
        assertNull(
            UnreadSliceCapture.captureUnreadSlice(
                threadKey = "im_alice",
                messages = messages,
                unreadCount = 6,
                threshold = 5,
                isOptedOut = true,
            ),
        )
    }

    @Test
    fun `extractive summarizer groups mentions, SLURLs, questions, and caps at 3 bullets`() {
        val messages = listOf(
            ChatDigestMessage(1L, "Alice", "Hey everyone, music starts soon", 1000L),
            ChatDigestMessage(2L, "Bob", "Here is the venue secondlife://Sandbox/128/128/25", 2000L),
            ChatDigestMessage(3L, "Carol", "Can anyone bring extra chairs?", 3000L),
            ChatDigestMessage(4L, "Dave", "Kalea are you coming over soon?", 4000L),
            ChatDigestMessage(5L, "System", "Region restart notice", 5000L, isSystem = true),
        )

        val result = ExtractiveChatDigestEngine.summarize(
            ChatDigestRequest(
                threadKey = "group_party",
                threadTitle = "Party Crew",
                messages = messages,
                selfDisplayName = "Kalea Resident",
                maxBullets = 3,
            ),
        )

        assertEquals(ChatDigestTier.EXTRACTIVE_FALLBACK, result.tier)
        assertEquals(3, result.bullets.size)
        assertEquals(4, result.messageCount)
        assertEquals(4, result.speakerCount)
        assertEquals(listOf("secondlife://Sandbox/128/128/25"), result.slurls)
        assertEquals(
            listOf(ChatDigestMention(senderName = "Dave", snippet = "Kalea are you coming over soon?")),
            result.mentions,
        )
        assertTrue(
            result.bullets.any {
                it is ChatDigestBullet.Mention && it.senderName == "Dave" && it.snippet.contains("Kalea")
            },
        )
        assertTrue(
            result.bullets.any {
                it is ChatDigestBullet.TeleportWithRegion &&
                    it.senderName == "Bob" &&
                    it.regionHint == "Sandbox"
            },
        )
        assertTrue(
            result.bullets.any {
                it is ChatDigestBullet.Question && it.senderName == "Carol"
            },
        )
        val summary = requireNotNull(result.catchUpSummary)
        assertEquals(4, summary.unreadCount)
        assertEquals(4, summary.speakerCount)
        assertNull(summary.singleSpeakerName)
        assertEquals(1, summary.mentionCount)
        assertEquals(1, summary.slurlCount)
        assertEquals(2, summary.questionCount)
    }

    @Test
    fun `extractive summarizer handles blank sender names, teleport without region, and non-ASCII question marks`() {
        assertTrue(ExtractiveChatDigestEngine.isQuestion("今から行きますか？"))
        assertTrue(ExtractiveChatDigestEngine.isQuestion("هل أنت قادم؟"))

        val result = ExtractiveChatDigestEngine.summarize(
            ChatDigestRequest(
                threadKey = "im_anon",
                threadTitle = "Chat",
                messages = listOf(
                    ChatDigestMessage(1L, "   ", "Please send tp when ready", 1000L),
                    ChatDigestMessage(2L, "", "今から行きますか？", 2000L),
                ),
                selfDisplayName = "Kalea",
                maxBullets = 3,
            ),
        )

        assertEquals(2, result.bullets.size)
        assertTrue(result.bullets.any { it is ChatDigestBullet.Teleport && it.senderName == null })
        assertTrue(result.bullets.any { it is ChatDigestBullet.Question && it.senderName == null })
        val summary = requireNotNull(result.catchUpSummary)
        assertEquals(1, summary.speakerCount)
        assertNull(summary.singleSpeakerName)
        assertEquals(1, summary.questionCount)
    }

    @Test
    fun `notification catch-up summary captures counts and highlight for bursts exceeding 6 messages`() {
        val burst = (1L..12L).map { idx ->
            ChatDigestMessage(
                id = idx,
                senderName = if (idx % 2L == 0L) "Maya" else "Liam",
                text = if (idx == 9L) "Join us at hop://grid.example.com/Plaza/64/64/22" else "Chat line $idx",
                timestampMs = idx * 1000L,
            )
        }

        val summary = requireNotNull(
            ExtractiveChatDigestEngine.summarizeNotificationCatchUp(
                messages = burst,
                totalUnreadCount = 12,
            ),
        )

        assertEquals(12, summary.unreadCount)
        assertEquals(2, summary.speakerCount)
        assertNull(summary.singleSpeakerName)
        assertEquals(0, summary.mentionCount)
        assertEquals(1, summary.slurlCount)
        assertEquals(0, summary.questionCount)
        assertTrue(summary.highlightSnippet.contains("hop://grid.example.com/Plaza/64/64/22"))
    }

    @Test
    fun `smart reply ranker prioritizes Second Life teleport replies and caps at 3`() {
        val messages = listOf(
            ChatDigestMessage(
                id = 1L,
                senderName = "Maya",
                text = "Come join us! secondlife://BlueMoon/120/90/24",
                timestampMs = 1000L,
            ),
        )

        val ranked = SecondLifeSmartReplyRanker.rank(
            recentMessages = messages,
            mlKitSuggestions = listOf("Okay", "Thanks", "okay", "Sure"),
            maxSuggestions = 3,
        )

        assertEquals(3, ranked.size)
        assertEquals(SmartReplySuggestion.Contextual(SmartReplyKey.ON_MY_WAY_EXCL), ranked[0])
        assertEquals(SmartReplySuggestion.Contextual(SmartReplyKey.SEND_TP_PLEASE), ranked[1])
        assertEquals(SmartReplySuggestion.FreeText("Okay"), ranked[2])
    }

    @Test
    fun `smart reply ranker suppresses chips on muted peers, opted-out threads, system notices, and outgoing turns`() {
        val incoming = listOf(
            ChatDigestMessage(1L, "Maya", "Hey, are you around?", 1000L),
        )
        assertTrue(
            SecondLifeSmartReplyRanker.rank(
                recentMessages = incoming,
                mlKitSuggestions = listOf("Yes"),
                isPeerMuted = true,
            ).isEmpty(),
        )
        assertTrue(
            SecondLifeSmartReplyRanker.rank(
                recentMessages = incoming,
                mlKitSuggestions = listOf("Yes"),
                isOptedOut = true,
            ).isEmpty(),
        )
        assertTrue(
            SecondLifeSmartReplyRanker.rank(
                recentMessages = listOf(
                    ChatDigestMessage(2L, "System", "Teleport complete", 2000L, isSystem = true),
                ),
                mlKitSuggestions = listOf("Thanks"),
            ).isEmpty(),
        )
        assertTrue(
            SecondLifeSmartReplyRanker.rank(
                recentMessages = listOf(
                    ChatDigestMessage(3L, "Me", "On my way!", 3000L, isOutgoing = true),
                ),
                mlKitSuggestions = listOf("Ok"),
            ).isEmpty(),
        )
    }

    @Test
    fun `deterministic engine runs on pure JVM without AICore`() = runTest {
        val engine = DeterministicChatIntelligenceEngine()
        assertEquals(ChatAiCapabilityStatus.UNAVAILABLE, engine.checkSummarizerCapability())

        val replies = engine.suggestReplies(
            recentMessages = listOf(ChatDigestMessage(1L, "Ari", "Hey! How are you?", 1000L)),
        )
        assertFalse(replies.usedMlKit)
        assertFalse(replies.timedOut)
        assertEquals(3, replies.suggestions.size)
    }
}

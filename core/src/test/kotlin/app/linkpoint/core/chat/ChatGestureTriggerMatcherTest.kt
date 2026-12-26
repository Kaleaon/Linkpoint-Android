package app.linkpoint.core.chat

import app.linkpoint.core.tools.ActiveGesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

class ChatGestureTriggerMatcherTest {

    private fun gesture(
        name: String,
        trigger: String,
        id: UUID = UUID.randomUUID(),
    ): ActiveGesture = ActiveGesture(
        itemId = id,
        assetId = UUID.randomUUID(),
        name = name,
        trigger = trigger,
        loaded = true,
    )

    @Test
    fun extractTriggerQueryActivatesOnSlashAtStartOrTokenBoundary() {
        val startQuery = ChatGestureTriggerMatcher.extractTriggerQuery("/wa", 3)
        assertNotNull(startQuery)
        assertEquals(0, startQuery!!.startIndex)
        assertEquals(3, startQuery.endIndex)
        assertEquals("/wa", startQuery.rawToken)

        val bareSlash = ChatGestureTriggerMatcher.extractTriggerQuery("/", 1)
        assertNotNull(bareSlash)
        assertEquals("/", bareSlash!!.rawToken)

        val midSentence = ChatGestureTriggerMatcher.extractTriggerQuery("Hello /da", 9)
        assertNotNull(midSentence)
        assertEquals(6, midSentence!!.startIndex)
        assertEquals(9, midSentence.endIndex)
        assertEquals("/da", midSentence.rawToken)

        val afterParen = ChatGestureTriggerMatcher.extractTriggerQuery("(/wave", 6)
        assertNotNull(afterParen)
        assertEquals(1, afterParen!!.startIndex)
        assertEquals("/wave", afterParen.rawToken)
    }

    @Test
    fun extractTriggerQueryRejectsSelectionUrlsAndDoubleSlash() {
        assertNull(ChatGestureTriggerMatcher.extractTriggerQuery("/wave", cursorPosition = 5, selectionStart = 1))
        assertNull(ChatGestureTriggerMatcher.extractTriggerQuery("https://secondlife.com/wa", 25))
        assertNull(ChatGestureTriggerMatcher.extractTriggerQuery("//comment", 9))
        assertNull(ChatGestureTriggerMatcher.extractTriggerQuery("foo/bar", 7))
    }

    @Test
    fun extractTriggerQuerySupportsCustomNonSlashTriggerPrefixes() {
        val clap = gesture("Clap", "!clap")
        val laugh = gesture("Laugh", "haha")

        val bang = ChatGestureTriggerMatcher.extractTriggerQuery("!", 1, activeGestures = listOf(clap, laugh))
        assertNotNull(bang)
        assertEquals("!", bang!!.rawToken)

        // Single alphanumeric char should not trigger normal prose.
        assertNull(ChatGestureTriggerMatcher.extractTriggerQuery("h", 1, activeGestures = listOf(clap, laugh)))

        // Two+ alphanumeric chars matching an active trigger should activate.
        val alpha = ChatGestureTriggerMatcher.extractTriggerQuery("ha", 2, activeGestures = listOf(clap, laugh))
        assertNotNull(alpha)
        assertEquals("ha", alpha!!.rawToken)
    }

    @Test
    fun matchSuggestionsRanksByExactThenPrefixThenFavoriteThenRecency() {
        val waveLong = gesture("Wave Enthusiastically", "/wavebig")
        val waveFav = gesture("Wave Favorite", "/wavehi")
        val waveRecent = gesture("Wave Recent", "/wavenow")
        val waveExact = gesture("Wave Exact", "/wave")
        val waveNameOnly = gesture("Waving Dance", "/dance")
        val unrelated = gesture("Clap", "/clap")

        val query = ChatGestureTriggerMatcher.extractTriggerQuery("/WAVE", 5)!!
        val results = ChatGestureTriggerMatcher.matchSuggestions(
            query = query,
            activeGestures = listOf(waveLong, waveRecent, waveNameOnly, unrelated, waveFav, waveExact),
            favoriteIds = setOf(waveFav.itemId),
            recentUsedAtMs = mapOf(
                waveRecent.itemId to 5000L,
                waveLong.itemId to 1000L,
            ),
        )

        assertEquals(
            listOf(waveExact.itemId, waveFav.itemId, waveRecent.itemId, waveLong.itemId),
            results.map { it.gesture.itemId },
        )
    }

    @Test
    fun matchSuggestionsSupportsSlashNamePrefixFallbackAndCapsResults() {
        val gestures = (1..12).map { index ->
            gesture("Party Move $index", "/pm$index")
        }
        val query = ChatGestureTriggerMatcher.extractTriggerQuery("/par", 4)!!
        val results = ChatGestureTriggerMatcher.matchSuggestions(
            query = query,
            activeGestures = gestures,
            maxResults = 5,
        )

        assertEquals(5, results.size)
        assertEquals("/pm1", results.first().trigger)
    }

    @Test
    fun applyTriggerAndRemoveTriggerTokenPreserveSurroundingText() {
        val wave = gesture("Wave", "/wave")
        val query = ChatGestureTriggerMatcher.extractTriggerQuery("Hey /wa there", 7)!!
        val suggestion = ChatGestureTriggerMatcher.matchSuggestions(query, listOf(wave)).single()

        val replaced = ChatGestureTriggerMatcher.applyTrigger("Hey /wa there", query, suggestion)
        assertEquals("Hey /wave there", replaced.text)
        assertEquals(9, replaced.cursorPosition)

        val replacedAtEnd = ChatGestureTriggerMatcher.applyTrigger(
            "Hey /wa",
            ChatGestureTriggerMatcher.extractTriggerQuery("Hey /wa", 7)!!,
            suggestion,
        )
        assertEquals("Hey /wave ", replacedAtEnd.text)
        assertEquals(10, replacedAtEnd.cursorPosition)

        val (removedText, removedCursor) = ChatGestureTriggerMatcher.removeTriggerToken("Hey /wa", query)
        assertEquals("Hey ", removedText)
        assertEquals(4, removedCursor)
    }
}

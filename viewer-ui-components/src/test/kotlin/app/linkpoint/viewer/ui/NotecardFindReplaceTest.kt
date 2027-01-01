package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.viewer.ui.components.NotecardFindReplaceState
import app.linkpoint.viewer.ui.components.computeNotecardParagraphMatches
import app.linkpoint.viewer.ui.components.findNotecardEmbeddedTokenRanges
import app.linkpoint.viewer.ui.components.findNotecardMatchRanges
import app.linkpoint.viewer.ui.components.formatSearchMatchCounter
import app.linkpoint.viewer.ui.components.replaceAllNotecardMatches
import app.linkpoint.viewer.ui.components.replaceNotecardMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class NotecardFindReplaceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun findNotecardMatchRangesSupportsCaseInsensitiveCaseSensitiveAndLiteralSyntax() {
        val text = "Channel_id = 1\nchannel_id = 2\n[a-z]+ literal"

        assertEquals(emptyList<IntRange>(), findNotecardMatchRanges(text, ""))
        assertEquals(emptyList<IntRange>(), findNotecardMatchRanges(text, "   "))

        assertEquals(
            listOf(0..9, 15..24),
            findNotecardMatchRanges(text, "channel_id", matchCase = false),
        )
        assertEquals(
            listOf(15..24),
            findNotecardMatchRanges(text, "channel_id", matchCase = true),
        )
        // Regex metacharacters must be treated literally.
        assertEquals(
            listOf(30..35),
            findNotecardMatchRanges(text, "[a-z]+", matchCase = true),
        )
    }

    @Test
    fun findNotecardEmbeddedTokenRangesDetectsValidTokensAndIgnoresMalformedBrackets() {
        val body = "Intro [[Embedded #0: Store Landmark]] mid [[Embedded #12: Gift Box]] bad [[Embedded #x: Foo]] [[Embedded #1: Multi\nLine]] end"
        val tokenRanges = findNotecardEmbeddedTokenRanges(body)
        assertEquals(2, tokenRanges.size)
        assertEquals("[[Embedded #0: Store Landmark]]", body.substring(tokenRanges[0]))
        assertEquals("[[Embedded #12: Gift Box]]", body.substring(tokenRanges[1]))
    }

    @Test
    fun replaceAndReplaceAllPreserveEmbeddedTokensAndRoundTripRestoreEmbeddedMarkers() {
        val marker0 = String(Character.toChars(0x100000))
        val items = listOf(
            NotecardEmbeddedItem(
                extCharIndex = 0,
                itemId = UUID.fromString("11111111-1111-4111-8111-111111111111"),
                name = "Store Landmark",
                assetType = 3,
                invType = 3,
            ),
        )
        val rawBody = "Store setup\n$marker0\nVisit Store plaza"
        val editable = NotecardParser.encodeBodyForEditing(rawBody, items)
        assertTrue(editable.contains("[[Embedded #0: Store Landmark]]"))

        // Protected find skips "Store" inside [[Embedded #0: Store Landmark]].
        val protectedRanges = findNotecardMatchRanges(
            text = editable,
            query = "Store",
            matchCase = false,
            protectEmbeddedTokens = true,
        )
        assertEquals(2, protectedRanges.size)

        // Single replace on a range inside the token is rejected defensively.
        val tokenRange = findNotecardEmbeddedTokenRanges(editable).single()
        val blocked = replaceNotecardMatch(
            text = editable,
            matchRange = tokenRange,
            replacement = "Shop",
            protectEmbeddedTokens = true,
        )
        assertEquals(0, blocked.replacedCount)
        assertEquals(editable, blocked.text)

        // Replace All updates only non-token occurrences and preserves exact marker restoration.
        val replacedAll = replaceAllNotecardMatches(
            text = editable,
            query = "Store",
            replacement = "Boutique",
            matchCase = true,
            protectEmbeddedTokens = true,
            maxUtf8Bytes = NotecardParser.MAX_NOTECARD_BODY_BYTES,
        )
        assertFalse(replacedAll.rejectedForByteLimit)
        assertEquals(2, replacedAll.replacedCount)
        assertTrue(replacedAll.text.contains("[[Embedded #0: Store Landmark]]"))
        assertEquals(
            "Boutique setup\n[[Embedded #0: Store Landmark]]\nVisit Boutique plaza",
            replacedAll.text,
        )

        val restored = NotecardParser.restoreEmbeddedMarkers(
            editedText = replacedAll.text,
            originalBodyText = rawBody,
            embeddedItems = items,
        )
        assertEquals("Boutique setup\n$marker0\nVisit Boutique plaza", restored)
    }

    @Test
    fun replaceAllRejectsExpansionExceedingMaxNotecardUtf8Bytes() {
        val repeated = "a".repeat(20_000)
        val expansion = "1234" // 20,000 * 4 = 80,000 bytes > 65,536
        val result = replaceAllNotecardMatches(
            text = repeated,
            query = "a",
            replacement = expansion,
            matchCase = false,
            protectEmbeddedTokens = true,
            maxUtf8Bytes = NotecardParser.MAX_NOTECARD_BODY_BYTES,
        )
        assertTrue(result.rejectedForByteLimit)
        assertEquals(0, result.replacedCount)
        assertEquals(repeated, result.text)
        assertEquals(80_000, result.resultingByteCount)
    }

    @Test
    fun paragraphMatchesAndStateNavigationWrapCleanly() {
        val paragraphs = listOf(
            "First paragraph mentions Alpha once.",
            "Second paragraph has no hit.",
            "Third paragraph mentions alpha and ALPHA.",
        )
        val matches = computeNotecardParagraphMatches(paragraphs, "alpha", matchCase = false)
        assertEquals(3, matches.size)
        assertEquals(0, matches[0].paragraphIndex)
        assertEquals(0, matches[0].occurrenceInParagraph)
        assertEquals(2, matches[1].paragraphIndex)
        assertEquals(0, matches[1].occurrenceInParagraph)
        assertEquals(2, matches[2].paragraphIndex)
        assertEquals(1, matches[2].occurrenceInParagraph)

        val state = NotecardFindReplaceState()
        state.open()
        state.updateQuery("alpha")
        state.syncMatches(matches.size)
        assertEquals(0, state.activeMatchIndex)
        assertEquals("1 / 3", formatSearchMatchCounter(state.activeMatchIndex, matches.size))

        state.previousMatch(matches.size)
        assertEquals(2, state.activeMatchIndex)
        assertEquals("3 / 3", formatSearchMatchCounter(state.activeMatchIndex, matches.size))

        state.nextMatch(matches.size)
        assertEquals(0, state.activeMatchIndex)
        assertEquals("1 / 3", formatSearchMatchCounter(state.activeMatchIndex, matches.size))

        state.toggleMatchCase()
        assertTrue(state.matchCase)
        val caseSensitiveMatches = computeNotecardParagraphMatches(paragraphs, "alpha", matchCase = state.matchCase)
        state.syncMatches(caseSensitiveMatches.size)
        assertEquals(1, caseSensitiveMatches.size)
        assertEquals(0, state.activeMatchIndex)
        assertEquals("1 / 1", formatSearchMatchCounter(state.activeMatchIndex, caseSensitiveMatches.size))

        state.close()
        assertFalse(state.isOpen)
        assertEquals("", state.query)
        assertEquals(-1, state.activeMatchIndex)
    }
}

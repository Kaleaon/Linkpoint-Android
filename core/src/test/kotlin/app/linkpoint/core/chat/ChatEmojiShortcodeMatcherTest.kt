package app.linkpoint.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatEmojiShortcodeMatcherTest {

    @Test
    fun extractsActiveShortcodeQueryWithAtLeastTwoCharacters() {
        assertNull(ChatEmojiShortcodeMatcher.extractShortcodeQuery(":s", cursorPosition = 2))

        val query = ChatEmojiShortcodeMatcher.extractShortcodeQuery("See you there :sm", cursorPosition = 17)
        assertNotNull(query)
        assertEquals(14, query!!.startIndex)
        assertEquals(17, query.endIndex)
        assertEquals("sm", query.query)
    }

    @Test
    fun ignoresNonCollapsedSelectionTimestampsUrlsAndStandaloneDigits() {
        // Non-collapsed selection
        assertNull(
            ChatEmojiShortcodeMatcher.extractShortcodeQuery(
                text = "hello :sm",
                cursorPosition = 9,
                selectionStart = 6,
            ),
        )
        // Numeric timestamps
        assertNull(ChatEmojiShortcodeMatcher.extractShortcodeQuery("Meet at 12:30", cursorPosition = 13))
        assertNull(ChatEmojiShortcodeMatcher.extractShortcodeQuery(":30", cursorPosition = 3))
        // URL schemes
        assertNull(ChatEmojiShortcodeMatcher.extractShortcodeQuery("https://secondlife.com", cursorPosition = 22))
        assertNull(ChatEmojiShortcodeMatcher.extractShortcodeQuery("http://example.com", cursorPosition = 18))
        assertNull(ChatEmojiShortcodeMatcher.extractShortcodeQuery("secondlife://Ahern/128/128/24", cursorPosition = 29))
        // Embedded colon inside a word
        assertNull(ChatEmojiShortcodeMatcher.extractShortcodeQuery("foo:smile", cursorPosition = 9))
    }

    @Test
    fun commitsExactShortcodeWhenClosingColonIsTypedAndPreservesUncommittedMuPose() {
        val committed = ChatEmojiShortcodeMatcher.tryCommitExactShortcode(
            previousText = "Sending :heart",
            currentText = "Sending :heart:",
            cursorPosition = 15,
        )
        assertNotNull(committed)
        assertEquals("Sending ❤️", committed!!.text)
        assertEquals("heart", committed.entry.shortcode)
        assertEquals("Sending ❤️".length, committed.cursorPosition)

        // Alias support (e.g. :+1:)
        val aliasCommit = ChatEmojiShortcodeMatcher.tryCommitExactShortcode(
            previousText = ":+1",
            currentText = ":+1:",
            cursorPosition = 4,
        )
        assertNotNull(aliasCommit)
        assertEquals("👍", aliasCommit!!.text)
        assertEquals("thumbsup", aliasCommit.entry.shortcode)

        // Uncommitted MU* pose without closing colon must NOT commit
        assertNull(
            ChatEmojiShortcodeMatcher.tryCommitExactShortcode(
                previousText = ":wave",
                currentText = ":waves",
                cursorPosition = 6,
            ),
        )
        assertNull(
            ChatEmojiShortcodeMatcher.tryCommitExactShortcode(
                previousText = ":waves",
                currentText = ":waves ",
                cursorPosition = 7,
            ),
        )
        // Timestamps and URLs never commit
        assertNull(
            ChatEmojiShortcodeMatcher.tryCommitExactShortcode(
                previousText = "12:3",
                currentText = "12:30",
                cursorPosition = 5,
            ),
        )
        assertNull(
            ChatEmojiShortcodeMatcher.tryCommitExactShortcode(
                previousText = "https",
                currentText = "https:",
                cursorPosition = 6,
            ),
        )
        // Backspacing does not trigger commit
        assertNull(
            ChatEmojiShortcodeMatcher.tryCommitExactShortcode(
                previousText = ":heart:x",
                currentText = ":heart:",
                cursorPosition = 7,
            ),
        )
    }

    @Test
    fun interceptsExactShortcodeBeforeAutoReplaceEngineClosingColonTrigger() {
        val lists = listOf(
            AutoReplaceList(
                name = "Custom",
                entries = linkedMapOf("heart" to "HEART_WORD", ":heart" to "BROKEN"),
            ),
        )
        // Without emoji interception, ChatAutoReplaceEngine treats ':' as trailing boundary punctuation
        // and would match ':heart' when preceded by MU* pose stripping or exact match.
        val uninterceptedAutoReplace = ChatAutoReplaceEngine.tryLiveReplace(
            previousText = ":heart",
            currentText = ":heart:",
            cursorPosition = 7,
            lists = lists,
            isLocalChat = true,
            commandLineEnabled = true,
            isViewerCommandInput = { false },
        )
        assertNotNull(uninterceptedAutoReplace)

        val emojiCommit = ChatEmojiShortcodeMatcher.tryCommitExactShortcode(
            previousText = ":heart",
            currentText = ":heart:",
            cursorPosition = 7,
        )
        assertNotNull(emojiCommit)
        assertEquals("❤️", emojiCommit!!.text)

        // Meanwhile, uncommitted leading MU* pose ':brb ' still allows auto-replace on 'brb'
        val muPoseEdit = ChatAutoReplaceEngine.tryLiveReplace(
            previousText = ":brb",
            currentText = ":brb ",
            cursorPosition = 5,
            lists = DefaultAutoReplaceLists.defaults(),
            isLocalChat = true,
            commandLineEnabled = true,
            isViewerCommandInput = { false },
        )
        assertNotNull(muPoseEdit)
        assertEquals(":be right back ", muPoseEdit!!.text)
    }

    @Test
    fun dictionarySearchRanksExactPrefixAndRecency() {
        val heMatches = EmojiDictionary.search("he")
        assertTrue(heMatches.isNotEmpty())
        assertEquals("heart", heMatches.first().shortcode)

        val smMatches = EmojiDictionary.search("sm")
        assertTrue(smMatches.any { it.shortcode == "smile" })
        assertTrue(smMatches.any { it.shortcode == "smirk" })
        assertEquals("smile", smMatches.first().shortcode)

        // Recency boosts another prefix match within the same specificity tier
        val boosted = EmojiDictionary.search("sm", recentShortcodes = listOf("smirk"))
        assertEquals("smirk", boosted.first().shortcode)
    }

    @Test
    fun insertGlyphInsertsAtCursorAndReplacesSelection() {
        val heart = requireNotNull(EmojiDictionary.findByShortcode("heart"))
        val inserted = ChatEmojiShortcodeMatcher.insertGlyph(
            text = "Hello world",
            selectionStart = 5,
            selectionEnd = 5,
            entry = heart,
        )
        assertEquals("Hello❤️ world", inserted.text)
        assertEquals(5 + heart.glyph.length, inserted.cursorPosition)

        val replaced = ChatEmojiShortcodeMatcher.insertGlyph(
            text = "Hello world",
            selectionStart = 6,
            selectionEnd = 11,
            entry = heart,
        )
        assertEquals("Hello ❤️", replaced.text)
        assertEquals(6 + heart.glyph.length, replaced.cursorPosition)
    }
}

package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorldChatSlashCommandAutocompleteTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun catalogIncludesAllFirestormAndViewerSlashCommands() {
        val tokens = CHAT_SLASH_COMMAND_CATALOG.map { it.token }.toSet()
        val expectedFirestorm = setOf(
            "gth",
            "gtp",
            "flr",
            "tp2cam",
            "tp2",
            "tph",
            "mapto",
            "dd",
            "cao",
            "clrchat",
            "calc",
            "rezplat",
        )
        val expectedViewer = setOf(
            "tp",
            "teleport",
            "home",
            "sethome",
            "stop",
            "landmark",
            "lm",
            "follow",
            "lookat",
            "shout",
            "whisper",
            "say",
            "roll",
            "me",
        )
        assertTrue(tokens.containsAll(expectedFirestorm))
        assertTrue(tokens.containsAll(expectedViewer))

        val bareTokens = CHAT_SLASH_COMMAND_CATALOG.filter { it.supportsBareToken }.map { it.token }.toSet()
        assertEquals(expectedFirestorm, bareTokens)
    }

    @Test
    fun slashPrefixFilteringRanksExactAndShorterMatchesFirst() {
        val query = extractChatSlashCommandQuery(text = "/tp", cursorPosition = 3)
        assertNotNull(query)
        assertTrue(query!!.hasLeadingSlash)
        assertFalse(query.isTypingArguments)
        assertEquals("tp", query.rawToken)

        val suggestions = matchChatSlashCommandSuggestions(query)
        assertEquals(
            listOf("/tp", "/tp2", "/tph", "/tp2cam"),
            suggestions.map { it.displayToken },
        )
        assertEquals("/tp <x> <y> [z]", suggestions.first().syntaxTemplate)
    }

    @Test
    fun bareSlashReturnsCuratedTopCommands() {
        val query = extractChatSlashCommandQuery(text = "/", cursorPosition = 1)
        assertNotNull(query)
        assertEquals("", query!!.rawToken)
        assertTrue(query.hasLeadingSlash)

        val suggestions = matchChatSlashCommandSuggestions(query)
        assertEquals(DEFAULT_SLASH_COMMAND_MAX_RESULTS, suggestions.size)
        assertEquals("/tp", suggestions.first().displayToken)
    }

    @Test
    fun numericChannelPrefixesAndDoubleSlashDoNotTriggerAutocomplete() {
        assertNull(extractChatSlashCommandQuery(text = "/1", cursorPosition = 2))
        assertNull(extractChatSlashCommandQuery(text = "/1 hello", cursorPosition = 8))
        assertNull(extractChatSlashCommandQuery(text = " /1  ", cursorPosition = 5))
        assertNull(extractChatSlashCommandQuery(text = "/-42 reset", cursorPosition = 4))
        assertNull(extractChatSlashCommandQuery(text = "//comment", cursorPosition = 9))
        assertNull(extractChatSlashCommandQuery(text = "/tp", cursorPosition = 3, selectionStart = 0))
    }

    @Test
    fun bareFirestormCommandsRespectCommandLineEnabledAndIndexZero() {
        assertNull(extractChatSlashCommandQuery(text = "gt", cursorPosition = 2, commandLineEnabled = false))
        assertNull(extractChatSlashCommandQuery(text = "g", cursorPosition = 1, commandLineEnabled = true))
        assertNull(extractChatSlashCommandQuery(text = " gtp", cursorPosition = 4, commandLineEnabled = true))
        assertNull(extractChatSlashCommandQuery(text = "hello gtp", cursorPosition = 9, commandLineEnabled = true))
        assertNull(extractChatSlashCommandQuery(text = "look", cursorPosition = 4, commandLineEnabled = true))

        val query = extractChatSlashCommandQuery(text = "gt", cursorPosition = 2, commandLineEnabled = true)
        assertNotNull(query)
        assertFalse(query!!.hasLeadingSlash)
        assertFalse(query.isTypingArguments)

        val suggestions = matchChatSlashCommandSuggestions(query, commandLineEnabled = true)
        assertEquals(listOf("gth", "gtp"), suggestions.map { it.displayToken })
        assertEquals(
            emptyList<ChatSlashCommandSuggestion>(),
            matchChatSlashCommandSuggestions(query, commandLineEnabled = false),
        )
    }

    @Test
    fun argumentHintActivatesAfterRecognizedCommandWithArguments() {
        val slashQuery = extractChatSlashCommandQuery(text = "/lookat Ari", cursorPosition = 11)
        assertNotNull(slashQuery)
        assertTrue(slashQuery!!.isTypingArguments)
        assertEquals("lookat", slashQuery.rawToken)

        val slashHint = matchChatSlashCommandSuggestions(slashQuery)
        assertEquals(1, slashHint.size)
        assertTrue(slashHint.first().isArgumentHint)
        assertEquals("/lookat <resident>", slashHint.first().syntaxTemplate)

        val bareQuery = extractChatSlashCommandQuery(text = "gtp 128 ", cursorPosition = 8, commandLineEnabled = true)
        assertNotNull(bareQuery)
        assertTrue(bareQuery!!.isTypingArguments)
        val bareHint = matchChatSlashCommandSuggestions(bareQuery, commandLineEnabled = true)
        assertEquals(1, bareHint.size)
        assertTrue(bareHint.first().isArgumentHint)
        assertEquals("gtp <x> <y> [z]", bareHint.first().syntaxTemplate)

        assertNull(extractChatSlashCommandQuery(text = "gtp 128 ", cursorPosition = 8, commandLineEnabled = false))
        assertNull(extractChatSlashCommandQuery(text = "/flr ", cursorPosition = 5))
        assertNull(extractChatSlashCommandQuery(text = "/unknown foo", cursorPosition = 12))
    }

    @Test
    fun applyChatSlashCommandReplacesTokenAndPlacesCursorCorrectly() {
        val queryWithArgs = extractChatSlashCommandQuery(text = "/loo", cursorPosition = 4)!!
        val lookat = matchChatSlashCommandSuggestions(queryWithArgs).first()
        val replacedWithSpace = applyChatSlashCommand(text = "/loo", query = queryWithArgs, suggestion = lookat)
        assertEquals("/lookat ", replacedWithSpace.text)
        assertEquals(8, replacedWithSpace.cursorPosition)

        val queryExistingSpace = extractChatSlashCommandQuery(text = "/loo Aria", cursorPosition = 4)!!
        val replacedExistingSpace = applyChatSlashCommand(text = "/loo Aria", query = queryExistingSpace, suggestion = lookat)
        assertEquals("/lookat Aria", replacedExistingSpace.text)
        assertEquals(7, replacedExistingSpace.cursorPosition)

        val queryNoArgs = extractChatSlashCommandQuery(text = "/tp2c", cursorPosition = 5)!!
        val tp2cam = matchChatSlashCommandSuggestions(queryNoArgs).first()
        val replacedNoSpace = applyChatSlashCommand(text = "/tp2c", query = queryNoArgs, suggestion = tp2cam)
        assertEquals("/tp2cam", replacedNoSpace.text)
        assertEquals(7, replacedNoSpace.cursorPosition)

        val bareQuery = extractChatSlashCommandQuery(text = "gt", cursorPosition = 2, commandLineEnabled = true)!!
        val gtp = matchChatSlashCommandSuggestions(bareQuery, commandLineEnabled = true).first { it.spec.token == "gtp" }
        val replacedBare = applyChatSlashCommand(text = "gt", query = bareQuery, suggestion = gtp)
        assertEquals("gtp ", replacedBare.text)
        assertEquals(4, replacedBare.cursorPosition)
    }
}

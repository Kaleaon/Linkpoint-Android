package app.linkpoint.core.script

import app.linkpoint.core.model.ScriptLanguage

/** Formatted output from [ScriptDictationFormatter.format]. */
data class ScriptDictationResult(
    val textToInsert: String,
    val matchedSnippetId: String? = null,
)

/**
 * Formats voice-dictated transcripts according to cursor context in an LSL or SLua script:
 * - Inside a string literal: escapes backslashes and matching quote characters.
 * - Inside an existing line comment: inserts clean text without duplicate comment markers.
 * - In comment mode (or when spoken text starts with `"comment "`): prefixes with `// ` (LSL)
 *   or `-- ` (SLua).
 * - Outside strings/comments: matches spoken snippet trigger phrases to canonical LSL or SLua
 *   templates.
 */
object ScriptDictationFormatter {
    private data class SpokenSnippetRule(
        val id: String,
        val triggers: Set<String>,
        val lslBody: String,
        val sluaBody: String,
    )

    private val SPOKEN_SNIPPET_RULES: List<SpokenSnippetRule> = listOf(
        SpokenSnippetRule(
            id = "state_entry",
            triggers = setOf("state entry", "insert state entry", "on state entry"),
            lslBody = "state_entry()\n{\n    llSay(0, \"Ready\");\n}\n",
            sluaBody = "-- Script initialization\nll.Say(0, \"Ready\")\n",
        ),
        SpokenSnippetRule(
            id = "touch_start",
            triggers = setOf("touch start", "insert touch start", "on touch", "touch event"),
            lslBody = "touch_start(integer total_number)\n{\n    llSay(0, \"Touched by \" + llDetectedName(0));\n}\n",
            sluaBody = "LLEvents.on(\"touch_start\", function(detected)\n    ll.Say(0, \"Touched by \" .. ll.DetectedName(0))\nend)\n",
        ),
        SpokenSnippetRule(
            id = "listen_event",
            triggers = setOf("listen event", "on listen", "insert listen"),
            lslBody = "listen(integer channel, string name, key id, string message)\n{\n    llOwnerSay(name + \": \" + message);\n}\n",
            sluaBody = "LLEvents.on(\"listen\", function(channel, name, id, message)\n    ll.OwnerSay(name .. \": \" .. message)\nend)\n",
        ),
        SpokenSnippetRule(
            id = "timer_event",
            triggers = setOf("timer event", "on timer", "insert timer", "every second"),
            lslBody = "timer()\n{\n    llSetTimerEvent(0.0);\n}\n",
            sluaBody = "LLTimers.every(1.0, function()\n    ll.OwnerSay(\"Tick\")\nend)\n",
        ),
        SpokenSnippetRule(
            id = "say_hello",
            triggers = setOf("say hello", "ll say", "insert say"),
            lslBody = "llSay(0, \"Hello\");",
            sluaBody = "ll.Say(0, \"Hello\")",
        ),
        SpokenSnippetRule(
            id = "owner_say",
            triggers = setOf("owner say", "debug say", "insert owner say"),
            lslBody = "llOwnerSay(\"Debug\");",
            sluaBody = "ll.OwnerSay(\"Debug\")",
        ),
        SpokenSnippetRule(
            id = "listen_call",
            triggers = setOf("listen call", "start listening", "ll listen"),
            lslBody = "llListen(0, \"\", llGetOwner(), \"\");",
            sluaBody = "ll.Listen(0, \"\", ll.GetOwner(), \"\")",
        ),
        SpokenSnippetRule(
            id = "local_function",
            triggers = setOf("local function", "new function"),
            lslBody = "handleEvent()\n{\n    \n}\n",
            sluaBody = "local function handleEvent()\n    \nend\n",
        ),
    )

    fun format(
        source: String,
        cursorOffset: Int,
        transcript: String,
        language: ScriptLanguage,
        commentMode: Boolean = false,
    ): ScriptDictationResult {
        val trimmed = transcript.trim()
        if (trimmed.isEmpty()) return ScriptDictationResult(textToInsert = "")

        val safeCursor = cursorOffset.coerceIn(0, source.length)
        val lexState = ScriptCursorContextScanner.scanToOffset(source, safeCursor, language)

        // 1. Inside a string literal -> escape backslashes & active quote (raw long-bracket strings insert verbatim)
        if (lexState.inString) {
            val quote = lexState.stringQuote
            val text = if (quote != null) escapeForStringLiteral(trimmed, quote) else trimmed
            return ScriptDictationResult(textToInsert = text)
        }

        // 2. Inside an existing line or block comment -> append plain text (with leading space if needed)
        if (lexState.inComment) {
            val needsSpace = safeCursor > 0 && !source[safeCursor - 1].isWhitespace()
            return ScriptDictationResult(textToInsert = if (needsSpace) " $trimmed" else trimmed)
        }

        val commentPrefix = when (language) {
            ScriptLanguage.LSL -> "// "
            ScriptLanguage.SLUA -> "-- "
        }

        // 3. Explicit comment mode -> wrap with language comment prefix
        if (commentMode) {
            return ScriptDictationResult(textToInsert = formatComment(source, safeCursor, commentPrefix, trimmed))
        }

        // 4. Spoken "comment <text>" trigger
        val normalized = normalizePhrase(trimmed)
        if (normalized.startsWith("comment ") && trimmed.length > 8) {
            val body = trimmed.substring(trimmed.indexOf(' ') + 1).trim()
            if (body.isNotEmpty()) {
                return ScriptDictationResult(textToInsert = formatComment(source, safeCursor, commentPrefix, body))
            }
        }

        // 5. Spoken snippet triggers
        for (rule in SPOKEN_SNIPPET_RULES) {
            if (normalized in rule.triggers) {
                val body = when (language) {
                    ScriptLanguage.LSL -> rule.lslBody
                    ScriptLanguage.SLUA -> rule.sluaBody
                }
                return ScriptDictationResult(textToInsert = body, matchedSnippetId = rule.id)
            }
        }

        // 6. Default code context -> insert transcript cleanly
        return ScriptDictationResult(textToInsert = trimmed)
    }

    private fun escapeForStringLiteral(text: String, quote: Char): String {
        val sb = StringBuilder(text.length + 8)
        for (ch in text) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                quote -> sb.append('\\').append(quote)
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun formatComment(
        source: String,
        cursorOffset: Int,
        commentPrefix: String,
        body: String,
    ): String {
        val needsLeadingSpace = cursorOffset > 0 &&
            source[cursorOffset - 1] != '\n' &&
            !source[cursorOffset - 1].isWhitespace()
        return if (needsLeadingSpace) " $commentPrefix$body" else "$commentPrefix$body"
    }

    private fun normalizePhrase(raw: String): String {
        val sb = StringBuilder(raw.length)
        var lastWasSpace = true
        for (ch in raw) {
            when {
                ch.isLetterOrDigit() -> {
                    sb.append(ch.lowercaseChar())
                    lastWasSpace = false
                }

                ch.isWhitespace() || ch == '-' || ch == '_' -> {
                    if (!lastWasSpace) {
                        sb.append(' ')
                        lastWasSpace = true
                    }
                }
            }
        }
        return sb.toString().trim()
    }
}

package app.linkpoint.core.script

import app.linkpoint.core.model.ScriptLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptAssistantAndLinterTest {
    @Test
    fun catalogLoadsCanonicalLslAndSluaDefinitions() {
        assertTrue("Expected >300 LSL functions", ScriptApiCatalog.lslFunctions.size > 300)
        assertTrue("Expected SLua functions to include LLEvents/LLTimers", ScriptApiCatalog.sluaFunctions.size > ScriptApiCatalog.lslFunctions.size)
        assertTrue("Expected >250 constants", ScriptApiCatalog.constants.size > 250)
        assertTrue("Expected >=40 canonical events", ScriptApiCatalog.events.size >= 40)

        val setTextLsl = ScriptApiCatalog.findFunction("llSetText", ScriptLanguage.LSL)
        assertNotNull(setTextLsl)
        assertEquals(3, setTextLsl!!.params.size)
        assertEquals("llSetText(string text, vector color, float alpha)", setTextLsl.formatSignature(ScriptLanguage.LSL))

        val setTextSlua = ScriptApiCatalog.findFunction("ll.SetText", ScriptLanguage.SLUA)
        assertNotNull(setTextSlua)
        assertEquals("ll.SetText(text: string, color: vector, alpha: number)", setTextSlua!!.formatSignature(ScriptLanguage.SLUA))

        assertNotNull(ScriptApiCatalog.findFunction("LLEvents.on", ScriptLanguage.SLUA))
        assertNotNull(ScriptApiCatalog.findFunction("LLTimers.every", ScriptLanguage.SLUA))
        assertNotNull(ScriptApiCatalog.findConstant("PRIM_COLOR"))
        assertNotNull(ScriptApiCatalog.findEvent("touch_start"))
    }

    @Test
    fun prefixAutocompleteSuggestsRankedLslAndSluaCompletionsAndPlacesCursorInsideParens() {
        val lslSource = "default\n{\n    state_entry()\n    {\n        llSet\n    }\n}"
        val lslCursor = lslSource.indexOf("llSet") + "llSet".length
        val lslSuggestions = ScriptAssistantEngine.suggestCompletions(
            source = lslSource,
            cursorOffset = lslCursor,
            language = ScriptLanguage.LSL,
        )
        assertTrue("Expected llSet* suggestions", lslSuggestions.isNotEmpty())
        assertTrue(lslSuggestions.all { it.displayName.startsWith("llSet") })
        val setText = lslSuggestions.first { it.displayName == "llSetText" }
        assertEquals("llSetText()", setText.insertText)
        assertEquals("llSetText(".length, setText.cursorOffsetInInsertion)

        val applied = ScriptAssistantEngine.applyCompletion(lslSource, setText)
        assertTrue(applied.text.contains("llSetText()"))
        assertEquals(applied.text.indexOf("llSetText(") + "llSetText(".length, applied.cursorOffset)

        // SLua dot-qualified prefix
        val sluaSource = "local function run()\n    ll.S\nend"
        val sluaCursor = sluaSource.indexOf("ll.S") + "ll.S".length
        val sluaSuggestions = ScriptAssistantEngine.suggestCompletions(
            source = sluaSource,
            cursorOffset = sluaCursor,
            language = ScriptLanguage.SLUA,
        )
        assertTrue("Expected ll.S* suggestions", sluaSuggestions.isNotEmpty())
        assertTrue(sluaSuggestions.any { it.displayName == "ll.Say" })
        assertTrue(sluaSuggestions.any { it.displayName == "ll.SetText" })

        // Suppresses completions inside string literals and comments
        val inString = "llSay(0, \"llSet"
        assertTrue(
            ScriptAssistantEngine.suggestCompletions(inString, inString.length, ScriptLanguage.LSL).isEmpty(),
        )
        val inComment = "// llSet"
        assertTrue(
            ScriptAssistantEngine.suggestCompletions(inComment, inComment.length, ScriptLanguage.LSL).isEmpty(),
        )
    }

    @Test
    fun activeSignatureHintHighlightsCurrentArgumentAndRespectsLslVectors() {
        val source0 = "llSetText(\"Open\""
        val hint0 = ScriptAssistantEngine.activeSignatureHint(source0, source0.length, ScriptLanguage.LSL)
        assertNotNull(hint0)
        assertEquals("llSetText", hint0!!.functionName)
        assertEquals(0, hint0.activeParamIndex)

        val source1 = "llSetText(\"Open\", "
        val hint1 = ScriptAssistantEngine.activeSignatureHint(source1, source1.length, ScriptLanguage.LSL)
        assertNotNull(hint1)
        assertEquals(1, hint1!!.activeParamIndex)
        assertEquals("color", hint1.params[1].name)

        // Commas inside LSL vector literal `<1.0, 0.4, 0.4>` must not advance past param 1
        val sourceInVector = "llSetText(\"Open\", <1.0, 0.4, "
        val hintInVector = ScriptAssistantEngine.activeSignatureHint(sourceInVector, sourceInVector.length, ScriptLanguage.LSL)
        assertNotNull(hintInVector)
        assertEquals(1, hintInVector!!.activeParamIndex)

        val source2 = "llSetText(\"Open\", <1.0, 0.4, 0.4>, 1.0"
        val hint2 = ScriptAssistantEngine.activeSignatureHint(source2, source2.length, ScriptLanguage.LSL)
        assertNotNull(hint2)
        assertEquals(2, hint2!!.activeParamIndex)
        assertEquals("alpha", hint2.params[2].name)

        // SLua call signature
        val sluaCall = "ll.Say(0, \"Hi\""
        val sluaHint = ScriptAssistantEngine.activeSignatureHint(sluaCall, sluaCall.length, ScriptLanguage.SLUA)
        assertNotNull(sluaHint)
        assertEquals("ll.Say", sluaHint!!.functionName)
        assertEquals(1, sluaHint.activeParamIndex)

        // Outside call returns null
        assertNull(ScriptAssistantEngine.activeSignatureHint("integer x = 1;", 14, ScriptLanguage.LSL))
    }

    @Test
    fun linterAcceptsValidLslAndSluaStarterScripts() {
        val validLsl = """
            // Valid LSL script
            integer gIsOpen = FALSE;
            default
            {
                state_entry()
                {
                    llSetText("Closed", <1.0, 0.4, 0.4>, 1.0);
                }

                touch_start(integer total_number)
                {
                    gIsOpen = !gIsOpen;
                    if (gIsOpen)
                    {
                        llSay(0, "Open");
                    }
                    else
                    {
                        llSay(0, "Closed");
                    }
                }
            }
        """.trimIndent()
        assertEquals(emptyList<ScriptLintDiagnostic>(), ScriptOfflineLinter.lint(validLsl, ScriptLanguage.LSL))

        val validSlua = """
            -- Valid SLua script
            local function onTouch(detected)
                if detected ~= nil then
                    ll.Say(0, "Hello, " .. ll.DetectedName(0) .. "!")
                end
            end

            LLEvents.on("touch_start", onTouch)
            ll.Say(0, "Hello, Avatar!")
        """.trimIndent()
        assertEquals(emptyList<ScriptLintDiagnostic>(), ScriptOfflineLinter.lint(validSlua, ScriptLanguage.SLUA))
    }

    @Test
    fun linterCatchesLslSyntaxAndApiErrors() {
        // Unclosed brace
        val unclosedBrace = "default\n{\n    state_entry()\n    {\n        llSay(0, \"Hi\");\n    }\n"
        val braceDiags = ScriptOfflineLinter.lint(unclosedBrace, ScriptLanguage.LSL)
        assertTrue(braceDiags.any { it.code == "UNBALANCED_DELIMITER" && it.line == 2 })

        // Unterminated string
        val unterminatedStr = "default { state_entry() { llSay(0, \"Hi); } }"
        val strDiags = ScriptOfflineLinter.lint(unterminatedStr, ScriptLanguage.LSL)
        assertTrue(strDiags.any { it.code == "UNTERMINATED_STRING" })

        // Missing semicolon
        val missingSemi = """
            default
            {
                touch_start(integer n)
                {
                    gIsOpen = !gIsOpen
                }
            }
        """.trimIndent()
        val semiDiags = ScriptOfflineLinter.lint(missingSemi, ScriptLanguage.LSL)
        assertTrue("Expected MISSING_SEMICOLON, got $semiDiags", semiDiags.any { it.code == "MISSING_SEMICOLON" && it.line == 5 })

        // Unknown built-in and wrong arg count
        val badApi = """
            default
            {
                state_entry()
                {
                    llSay(0);
                    llNonExistentCall(1, 2);
                }
            }
        """.trimIndent()
        val apiDiags = ScriptOfflineLinter.lint(badApi, ScriptLanguage.LSL)
        assertTrue("Expected WRONG_ARG_COUNT, got $apiDiags", apiDiags.any { it.code == "WRONG_ARG_COUNT" && it.line == 5 })
        assertTrue("Expected UNKNOWN_BUILTIN, got $apiDiags", apiDiags.any { it.code == "UNKNOWN_BUILTIN" && it.line == 6 })
    }

    @Test
    fun linterCatchesSluaBlockPairingAndBuiltinErrors() {
        val unclosedBlock = """
            local function greet()
                if true then
                    ll.Say(0, "Hi")
            end
        """.trimIndent()
        val blockDiags = ScriptOfflineLinter.lint(unclosedBlock, ScriptLanguage.SLUA)
        assertTrue("Expected SLUA_UNCLOSED_BLOCK, got $blockDiags", blockDiags.any { it.code == "SLUA_UNCLOSED_BLOCK" })

        val badSluaApi = """
            ll.Say(0)
            ll.BogusFunc()
        """.trimIndent()
        val sluaApiDiags = ScriptOfflineLinter.lint(badSluaApi, ScriptLanguage.SLUA)
        assertTrue(sluaApiDiags.any { it.code == "WRONG_ARG_COUNT" && it.line == 1 })
        assertTrue(sluaApiDiags.any { it.code == "UNKNOWN_BUILTIN" && it.line == 2 })
    }

    @Test
    fun linterEmitsTypedReasonsAcrossAllSixteenDiagnosticCallSitesWithEnglishFallbacks() {
        // 1. Unterminated LSL block comment
        val lslComment = ScriptOfflineLinter.lint("/* unclosed", ScriptLanguage.LSL).single()
        assertEquals(ScriptLintReason.UnterminatedLslBlockComment, lslComment.reason)
        assertEquals("UNTERMINATED_COMMENT", lslComment.code)
        assertEquals("(1, 1) : ERROR : Unterminated block comment '/*'", lslComment.formattedLine)

        // 2. Unterminated SLua block comment
        val sluaComment = ScriptOfflineLinter.lint("--[[ unclosed", ScriptLanguage.SLUA).single()
        assertEquals(ScriptLintReason.UnterminatedSluaBlockComment, sluaComment.reason)
        assertEquals("Unterminated SLua block comment", sluaComment.message)

        // 3. Unterminated SLua multi-line string
        val multiStr = ScriptOfflineLinter.lint("local s = [[unclosed", ScriptLanguage.SLUA).single()
        assertEquals(ScriptLintReason.UnterminatedMultiLineString, multiStr.reason)
        assertEquals("UNTERMINATED_STRING", multiStr.code)

        // 4. Unterminated quoted string
        val quotedStr = ScriptOfflineLinter.lint("default { state_entry() { llSay(0, \"oops); } }", ScriptLanguage.LSL)
            .first { it.code == "UNTERMINATED_STRING" }
        assertEquals(ScriptLintReason.UnterminatedString, quotedStr.reason)

        // 5. Unexpected closing delimiter
        val unexpectedClose = ScriptOfflineLinter.lint(")", ScriptLanguage.LSL).single()
        assertEquals(ScriptLintReason.UnexpectedClosingDelimiter(')', '('), unexpectedClose.reason)

        // 6. Mismatched closing delimiter
        val mismatched = ScriptOfflineLinter.lint("(\n]", ScriptLanguage.LSL)
            .first { it.reason is ScriptLintReason.MismatchedClosingDelimiter }
        assertEquals(
            ScriptLintReason.MismatchedClosingDelimiter(closer = ']', expectedCloser = ')', opener = '(', openerLine = 1),
            mismatched.reason,
        )

        // 7. Unclosed delimiter
        val unclosedDelim = ScriptOfflineLinter.lint("{", ScriptLanguage.LSL).single()
        assertEquals(ScriptLintReason.UnclosedDelimiter(opener = '{', expectedCloser = '}'), unclosedDelim.reason)

        // 8 & 9. Unknown LSL function + wrong LSL arg count
        val lslApi = ScriptOfflineLinter.lint(
            "default { state_entry() { llSay(0); llBogusFunc(); } }",
            ScriptLanguage.LSL,
        )
        assertTrue(lslApi.any { it.reason == ScriptLintReason.UnknownLslFunction("llBogusFunc") })
        val lslWrongArgs = lslApi.first { it.code == "WRONG_ARG_COUNT" }.reason as ScriptLintReason.WrongArgCount
        assertEquals("llSay", lslWrongArgs.functionName)
        assertEquals(2, lslWrongArgs.expectedArgs)
        assertEquals(1, lslWrongArgs.actualArgs)
        assertTrue(lslWrongArgs.signature.contains("llSay"))

        // 10 & 11. Unknown SLua function + wrong SLua arg count
        val sluaApi = ScriptOfflineLinter.lint("ll.Say(0)\nll.BogusFunc()", ScriptLanguage.SLUA)
        assertTrue(sluaApi.any { it.reason == ScriptLintReason.UnknownSluaFunction("ll.BogusFunc") })
        val sluaWrongArgs = sluaApi.first { it.code == "WRONG_ARG_COUNT" }.reason as ScriptLintReason.WrongArgCount
        assertEquals("ll.Say", sluaWrongArgs.functionName)
        assertEquals(2, sluaWrongArgs.expectedArgs)
        assertEquals(1, sluaWrongArgs.actualArgs)

        // 12. Missing LSL semicolon
        val missingSemi = ScriptOfflineLinter.lint("default {\n    state_entry() {\n        x = 1\n    }\n}", ScriptLanguage.LSL)
            .first { it.code == "MISSING_SEMICOLON" }
        assertEquals(ScriptLintReason.MissingSemicolon, missingSemi.reason)

        // 13. SLua unexpected until
        val unexpectedUntil = ScriptOfflineLinter.lint("until true", ScriptLanguage.SLUA).single()
        assertEquals(ScriptLintReason.SluaUnexpectedUntil, unexpectedUntil.reason)

        // 14. SLua unexpected end
        val unexpectedEnd = ScriptOfflineLinter.lint("end", ScriptLanguage.SLUA).single()
        assertEquals(ScriptLintReason.SluaUnexpectedEnd, unexpectedEnd.reason)

        // 15. SLua repeat closed with end
        val repeatWithEnd = ScriptOfflineLinter.lint("repeat\n    x = 1\nend", ScriptLanguage.SLUA)
            .first { it.reason is ScriptLintReason.SluaRepeatClosedWithEnd }
        assertEquals(ScriptLintReason.SluaRepeatClosedWithEnd(repeatLine = 1), repeatWithEnd.reason)

        // 16. SLua unclosed block
        val unclosedBlock = ScriptOfflineLinter.lint("if true then", ScriptLanguage.SLUA).single()
        assertEquals(ScriptLintReason.SluaUnclosedBlock(opener = "if", expectedCloser = "end"), unclosedBlock.reason)
    }

    @Test
    fun dictationFormatterEscapesStringsAddsCommentsAndMatchesSnippets() {
        // Inside LSL string literal: escapes quotes and backslashes
        val insideStr = "llSay(0, \"Hello \");"
        val cursorInStr = insideStr.indexOf("Hello ") + "Hello ".length
        val escaped = ScriptDictationFormatter.format(
            source = insideStr,
            cursorOffset = cursorInStr,
            transcript = "She said \"welcome\" \\ home",
            language = ScriptLanguage.LSL,
        )
        assertEquals("She said \\\"welcome\\\" \\\\ home", escaped.textToInsert)

        // Comment mode in LSL vs SLua
        val lslComment = ScriptDictationFormatter.format(
            source = "",
            cursorOffset = 0,
            transcript = "Open the front door",
            language = ScriptLanguage.LSL,
            commentMode = true,
        )
        assertEquals("// Open the front door", lslComment.textToInsert)

        val sluaComment = ScriptDictationFormatter.format(
            source = "",
            cursorOffset = 0,
            transcript = "Open the front door",
            language = ScriptLanguage.SLUA,
            commentMode = true,
        )
        assertEquals("-- Open the front door", sluaComment.textToInsert)

        // Spoken snippet phrases
        val lslSnippet = ScriptDictationFormatter.format(
            source = "",
            cursorOffset = 0,
            transcript = "touch start",
            language = ScriptLanguage.LSL,
        )
        assertEquals("touch_start", lslSnippet.matchedSnippetId)
        assertTrue(lslSnippet.textToInsert.contains("touch_start(integer total_number)"))

        val sluaSnippet = ScriptDictationFormatter.format(
            source = "",
            cursorOffset = 0,
            transcript = "touch start",
            language = ScriptLanguage.SLUA,
        )
        assertEquals("touch_start", sluaSnippet.matchedSnippetId)
        assertTrue(sluaSnippet.textToInsert.contains("LLEvents.on(\"touch_start\""))
    }
}

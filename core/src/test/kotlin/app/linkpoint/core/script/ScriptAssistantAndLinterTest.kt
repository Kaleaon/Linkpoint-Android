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

    @Test
    fun linterCountsSluaCallbackArgumentsWithoutCountingBodyCommas() {
        val sluaWithCallbacks = """
            LLEvents.on("touch_start", function(detected)
                local a, b = 1, 2
                local c = if a > 0 then 10 else 20
                ll.Say(0, "Touched " .. tostring(a + b + c))
            end)

            LLTimers.every(1.0, function()
                local x, y, z = 1, 2, 3
                if x < y then
                    ll.OwnerSay(tostring(x + y + z))
                end
            end)
        """.trimIndent()
        assertEquals(
            emptyList<ScriptLintDiagnostic>(),
            ScriptOfflineLinter.lint(sluaWithCallbacks, ScriptLanguage.SLUA),
        )

        // Still catches genuine wrong arg count when a callback call is missing an argument
        val missingCallbackArg = """
            LLEvents.on(function(detected)
                local a, b = 1, 2
                ll.Say(0, tostring(a + b))
            end)
        """.trimIndent()
        val diags = ScriptOfflineLinter.lint(missingCallbackArg, ScriptLanguage.SLUA)
        assertTrue("Expected WRONG_ARG_COUNT for 1-arg LLEvents.on, got $diags", diags.any { it.code == "WRONG_ARG_COUNT" })
    }

    @Test
    fun lslLessThanComparisonsInsideCallsDoNotTriggerFalseArgCountOrSignatureErrors() {
        val validLslWithComparisons = """
            default
            {
                state_entry()
                {
                    integer a = 1;
                    integer b = 2;
                    llSay(a < b, "ok");
                    llSay(0 < b, "ok");
                    llSay(llGetUnixTime() < 100, "ok");
                    llSetText("Open", <1.0, 0.4, 0.4>, 1.0);
                    llSay(0, (string)<1.0, 2.0, 3.0>);
                }
            }
        """.trimIndent()
        assertEquals(
            emptyList<ScriptLintDiagnostic>(),
            ScriptOfflineLinter.lint(validLslWithComparisons, ScriptLanguage.LSL),
        )

        // Signature hint advances past comma following an LSL `<` comparison
        val cmpAfterIdent = "llSay(a < b, \"msg\""
        val hintIdent = ScriptAssistantEngine.activeSignatureHint(cmpAfterIdent, cmpAfterIdent.length, ScriptLanguage.LSL)
        assertNotNull(hintIdent)
        assertEquals("llSay", hintIdent!!.functionName)
        assertEquals(1, hintIdent.activeParamIndex)

        val cmpAfterNumber = "llSay(0 < b, \"msg\""
        val hintNumber = ScriptAssistantEngine.activeSignatureHint(cmpAfterNumber, cmpAfterNumber.length, ScriptLanguage.LSL)
        assertNotNull(hintNumber)
        assertEquals(1, hintNumber!!.activeParamIndex)

        val cmpAfterCall = "llSay(llGetUnixTime() < 100, \"msg\""
        val hintCall = ScriptAssistantEngine.activeSignatureHint(cmpAfterCall, cmpAfterCall.length, ScriptLanguage.LSL)
        assertNotNull(hintCall)
        assertEquals(1, hintCall!!.activeParamIndex)

        // LSL vector literal after type cast still masks internal commas
        val vectorAfterCast = "llSetText((string)<1.0, 2.0, "
        val hintCastVec = ScriptAssistantEngine.activeSignatureHint(vectorAfterCast, vectorAfterCast.length, ScriptLanguage.LSL)
        assertNotNull(hintCastVec)
        assertEquals(0, hintCastVec!!.activeParamIndex)
    }

    @Test
    fun linterAcceptsNestedSluaIfExpressionsAndStillCatchesUnclosedStatementIf() {
        val nestedIfExpressions = """
            local function classify(a, b, c)
                local x = if a then if b then 1 else 2 else 3
                local y = if a then 1 else if b then 2 else 3
                local z = if a then 1 elseif b then if c then 2 else 3 else 4
                return if x > 0 then if y > 0 then z else y else x
            end
        """.trimIndent()
        assertEquals(
            emptyList<ScriptLintDiagnostic>(),
            ScriptOfflineLinter.lint(nestedIfExpressions, ScriptLanguage.SLUA),
        )

        // Statement `if` nested inside statement `if` without its own `end` must still error
        val missingNestedEnd = """
            if a then
                if b then
                    ll.Say(0, "nested")
            end
        """.trimIndent()
        val diags = ScriptOfflineLinter.lint(missingNestedEnd, ScriptLanguage.SLUA)
        assertTrue("Expected SLUA_UNCLOSED_BLOCK, got $diags", diags.any { it.code == "SLUA_UNCLOSED_BLOCK" })
    }

    @Test
    fun midIdentifierCompletionReplacesFullTokenWithoutTrailingSuffix() {
        // Without trailing '('
        val lslMid = "llSetOldName"
        val lslMidCursor = "llSet".length
        val lslSuggestions = ScriptAssistantEngine.suggestCompletions(lslMid, lslMidCursor, ScriptLanguage.LSL)
        val setText = lslSuggestions.first { it.displayName == "llSetText" }
        assertEquals(0, setText.replaceStart)
        assertEquals(lslMid.length, setText.replaceEnd)
        val appliedNoParen = ScriptAssistantEngine.applyCompletion(lslMid, setText)
        assertEquals("llSetText()", appliedNoParen.text)
        assertEquals("llSetText(".length, appliedNoParen.cursorOffset)

        // With trailing '(' after the suffix
        val lslMidWithParen = "llSetOldName(\"hi\", <1,1,1>, 1.0);"
        val lslSuggestionsParen = ScriptAssistantEngine.suggestCompletions(lslMidWithParen, lslMidCursor, ScriptLanguage.LSL)
        val setTextParen = lslSuggestionsParen.first { it.displayName == "llSetText" }
        assertEquals("llSetText", setTextParen.insertText)
        assertEquals("llSetOldName".length, setTextParen.replaceEnd)
        val appliedWithParen = ScriptAssistantEngine.applyCompletion(lslMidWithParen, setTextParen)
        assertEquals("llSetText(\"hi\", <1,1,1>, 1.0);", appliedWithParen.text)
        assertEquals("llSetText".length, appliedWithParen.cursorOffset)

        // SLua dot-qualified mid-identifier completion
        val sluaMid = "ll.SetOld(0)"
        val sluaCursor = "ll.Set".length
        val sluaSuggestions = ScriptAssistantEngine.suggestCompletions(sluaMid, sluaCursor, ScriptLanguage.SLUA)
        val sluaSetText = sluaSuggestions.first { it.displayName == "ll.SetText" }
        val appliedSlua = ScriptAssistantEngine.applyCompletion(sluaMid, sluaSetText)
        assertEquals("ll.SetText(0)", appliedSlua.text)
    }

    @Test
    fun sluaLongBracketStringsAreRecognizedByCursorScannerAutocompleteAndSignatureHints() {
        val insideLongStr = "local s = [[ll.S"
        val lexSimple = ScriptCursorContextScanner.scanToOffset(insideLongStr, insideLongStr.length, ScriptLanguage.SLUA)
        assertTrue("Expected inString inside [[...]]", lexSimple.inString)
        assertTrue(
            "Expected no completions inside [[...]]",
            ScriptAssistantEngine.suggestCompletions(insideLongStr, insideLongStr.length, ScriptLanguage.SLUA).isEmpty(),
        )

        val insideLevelLongStr = "local s = [=[some ]] text ll.S"
        val lexLevel = ScriptCursorContextScanner.scanToOffset(insideLevelLongStr, insideLevelLongStr.length, ScriptLanguage.SLUA)
        assertTrue("Expected inString inside [=[...]=]", lexLevel.inString)
        assertTrue(
            "Expected no completions inside [=[...]=]",
            ScriptAssistantEngine.suggestCompletions(insideLevelLongStr, insideLevelLongStr.length, ScriptLanguage.SLUA).isEmpty(),
        )

        // After closing ]=], code context resumes
        val afterLongStr = "local s = [=[hello]=]\nll.S"
        val lexAfter = ScriptCursorContextScanner.scanToOffset(afterLongStr, afterLongStr.length, ScriptLanguage.SLUA)
        assertTrue(!lexAfter.inString && !lexAfter.inComment)
        assertTrue(
            ScriptAssistantEngine.suggestCompletions(afterLongStr, afterLongStr.length, ScriptLanguage.SLUA).isNotEmpty(),
        )

        // Commas and parens inside [[...]] / [=[...]=] do not corrupt activeSignatureHint
        val callWithLongStr = "ll.Say(0, [=[hello, world (not a call) ]=]"
        val hint = ScriptAssistantEngine.activeSignatureHint(callWithLongStr, callWithLongStr.length, ScriptLanguage.SLUA)
        assertNotNull(hint)
        assertEquals("ll.Say", hint!!.functionName)
        assertEquals(1, hint.activeParamIndex)
    }

    @Test
    fun dictationFormatterTreatsBlockCommentsAsPlainTextWithoutSnippetExpansion() {
        val lslBlock = "/* note: "
        val lslFormatted = ScriptDictationFormatter.format(
            source = lslBlock,
            cursorOffset = lslBlock.length,
            transcript = "touch start",
            language = ScriptLanguage.LSL,
            commentMode = true,
        )
        assertNull(lslFormatted.matchedSnippetId)
        assertEquals("touch start", lslFormatted.textToInsert)

        val lslBlockNeedsSpace = "/*note"
        val lslSpaced = ScriptDictationFormatter.format(
            source = lslBlockNeedsSpace,
            cursorOffset = lslBlockNeedsSpace.length,
            transcript = "say hello",
            language = ScriptLanguage.LSL,
        )
        assertNull(lslSpaced.matchedSnippetId)
        assertEquals(" say hello", lslSpaced.textToInsert)

        val sluaBlock = "--[[ note: "
        val sluaFormatted = ScriptDictationFormatter.format(
            source = sluaBlock,
            cursorOffset = sluaBlock.length,
            transcript = "touch start",
            language = ScriptLanguage.SLUA,
            commentMode = true,
        )
        assertNull(sluaFormatted.matchedSnippetId)
        assertEquals("touch start", sluaFormatted.textToInsert)
    }

    @Test
    fun linterDetectsLslLagBudgetWarningsAndProvidesVerifiedQuickFixes() {
        val riskyLsl = """
            list gLog = [];
            default
            {
                state_entry()
                {
                    llListen(0, "", NULL_KEY, "");
                    llSetTimerEvent(0.1);
                    llSensorRepeat("", NULL_KEY, AGENT, 20.0, PI, 0.5);
                }

                listen(integer ch, string name, key id, string msg)
                {
                    gLog += [msg];
                    integer i;
                    for (i = 0; i < 5; i++)
                    {
                        llSleep(0.1);
                    }
                }
            }
        """.trimIndent()

        val diags = ScriptOfflineLinter.lint(riskyLsl, ScriptLanguage.LSL)
        assertTrue("Expected zero ERROR diagnostics, got $diags", diags.none { it.severity == ScriptLintSeverity.ERROR })

        val listenWarn = requireNotNull(diags.firstOrNull { it.reason == ScriptLintReason.OpenPublicChannelListener }) {
            "Expected OpenPublicChannelListener warning, got $diags"
        }
        assertEquals(ScriptLintSeverity.WARNING, listenWarn.severity)
        assertEquals(6, listenWarn.line)
        val listenFix = requireNotNull(listenWarn.quickFix)
        assertEquals(ScriptLintQuickFixKind.FILTER_LISTENER_TO_OWNER, listenFix.kind)
        assertEquals("NULL_KEY", riskyLsl.substring(listenFix.startOffset, listenFix.endOffset))
        assertEquals("llGetOwner()", listenFix.replacement)

        val timerWarn = requireNotNull(diags.firstOrNull { it.reason is ScriptLintReason.FastTimerInterval }) {
            "Expected FastTimerInterval warning, got $diags"
        }
        assertEquals(ScriptLintSeverity.WARNING, timerWarn.severity)
        assertEquals(7, timerWarn.line)
        assertEquals("0.1", (timerWarn.reason as ScriptLintReason.FastTimerInterval).intervalSeconds)
        val timerFix = requireNotNull(timerWarn.quickFix)
        assertEquals(ScriptLintQuickFixKind.SET_TIMER_INTERVAL_ONE_SECOND, timerFix.kind)
        assertEquals("0.1", riskyLsl.substring(timerFix.startOffset, timerFix.endOffset))
        assertEquals("1.0", timerFix.replacement)

        val sensorWarn = requireNotNull(diags.firstOrNull { it.reason is ScriptLintReason.FastSensorRepeatInterval }) {
            "Expected FastSensorRepeatInterval warning, got $diags"
        }
        assertEquals(ScriptLintSeverity.WARNING, sensorWarn.severity)
        assertEquals(8, sensorWarn.line)
        val sensorFix = requireNotNull(sensorWarn.quickFix)
        assertEquals(ScriptLintQuickFixKind.SET_SENSOR_INTERVAL_TWO_SECONDS, sensorFix.kind)
        assertEquals("0.5", riskyLsl.substring(sensorFix.startOffset, sensorFix.endOffset))
        assertEquals("2.0", sensorFix.replacement)

        val listWarn = requireNotNull(diags.firstOrNull { it.reason is ScriptLintReason.UnguardedListGrowth }) {
            "Expected UnguardedListGrowth warning, got $diags"
        }
        assertEquals(ScriptLintSeverity.WARNING, listWarn.severity)
        assertEquals(13, listWarn.line)
        assertEquals("gLog", (listWarn.reason as ScriptLintReason.UnguardedListGrowth).variableName)

        val sleepWarn = requireNotNull(diags.firstOrNull { it.reason is ScriptLintReason.TightSleepInLoop }) {
            "Expected TightSleepInLoop warning, got $diags"
        }
        assertEquals(ScriptLintSeverity.WARNING, sleepWarn.severity)
        assertEquals(17, sleepWarn.line)
        assertEquals("llSleep", (sleepWarn.reason as ScriptLintReason.TightSleepInLoop).functionName)

        // Applying quick fixes sequentially removes each warning cleanly
        val afterListenFix = requireNotNull(ScriptOfflineLinter.applyQuickFix(riskyLsl, listenFix))
        assertTrue(afterListenFix.contains("llListen(0, \"\", llGetOwner(), \"\");"))
        assertTrue(
            ScriptOfflineLinter.lint(afterListenFix, ScriptLanguage.LSL)
                .none { it.reason == ScriptLintReason.OpenPublicChannelListener },
        )

        val timerAfterListen = ScriptOfflineLinter.lint(afterListenFix, ScriptLanguage.LSL)
            .first { it.reason is ScriptLintReason.FastTimerInterval }
        val afterTimerFix = requireNotNull(
            ScriptOfflineLinter.applyQuickFix(afterListenFix, requireNotNull(timerAfterListen.quickFix)),
        )
        assertTrue(afterTimerFix.contains("llSetTimerEvent(1.0);"))
        assertTrue(
            ScriptOfflineLinter.lint(afterTimerFix, ScriptLanguage.LSL)
                .none { it.reason is ScriptLintReason.FastTimerInterval },
        )

        val sensorAfterTimer = ScriptOfflineLinter.lint(afterTimerFix, ScriptLanguage.LSL)
            .first { it.reason is ScriptLintReason.FastSensorRepeatInterval }
        val afterSensorFix = requireNotNull(
            ScriptOfflineLinter.applyQuickFix(afterTimerFix, requireNotNull(sensorAfterTimer.quickFix)),
        )
        assertTrue(afterSensorFix.contains("llSensorRepeat(\"\", NULL_KEY, AGENT, 20.0, PI, 2.0);"))
        assertTrue(
            ScriptOfflineLinter.lint(afterSensorFix, ScriptLanguage.LSL)
                .none { it.reason is ScriptLintReason.FastSensorRepeatInterval },
        )
    }

    @Test
    fun linterDetectsSluaLagBudgetWarningsAndProvidesVerifiedQuickFixes() {
        val riskySlua = """
            local items = {}
            ll.Listen(0, "", NULL_KEY, "")
            LLTimers.every(0.25, function()
                table.insert(items, "tick")
            end)
            ll.SensorRepeat("", NULL_KEY, AGENT, 10.0, PI, 1.0)
            for i = 1, 5 do
                ll.Sleep(0.1)
            end
        """.trimIndent()

        val diags = ScriptOfflineLinter.lint(riskySlua, ScriptLanguage.SLUA)
        assertTrue("Expected zero ERROR diagnostics, got $diags", diags.none { it.severity == ScriptLintSeverity.ERROR })

        val listenWarn = requireNotNull(diags.firstOrNull { it.reason == ScriptLintReason.OpenPublicChannelListener }) {
            "Expected SLua OpenPublicChannelListener, got $diags"
        }
        assertEquals(2, listenWarn.line)
        val listenFix = requireNotNull(listenWarn.quickFix)
        assertEquals("ll.GetOwner()", listenFix.replacement)

        val timerWarn = requireNotNull(diags.firstOrNull { it.reason is ScriptLintReason.FastTimerInterval }) {
            "Expected SLua FastTimerInterval, got $diags"
        }
        assertEquals(3, timerWarn.line)
        assertEquals("LLTimers.every", (timerWarn.reason as ScriptLintReason.FastTimerInterval).functionName)
        assertEquals("1.0", requireNotNull(timerWarn.quickFix).replacement)

        val listWarn = requireNotNull(diags.firstOrNull { it.reason is ScriptLintReason.UnguardedListGrowth }) {
            "Expected SLua UnguardedListGrowth, got $diags"
        }
        assertEquals(4, listWarn.line)
        assertEquals("items", (listWarn.reason as ScriptLintReason.UnguardedListGrowth).variableName)

        val sensorWarn = requireNotNull(diags.firstOrNull { it.reason is ScriptLintReason.FastSensorRepeatInterval }) {
            "Expected SLua FastSensorRepeatInterval, got $diags"
        }
        assertEquals(6, sensorWarn.line)
        assertEquals("2.0", requireNotNull(sensorWarn.quickFix).replacement)

        val sleepWarn = requireNotNull(diags.firstOrNull { it.reason is ScriptLintReason.TightSleepInLoop }) {
            "Expected SLua TightSleepInLoop, got $diags"
        }
        assertEquals(8, sleepWarn.line)
        assertEquals("ll.Sleep", (sleepWarn.reason as ScriptLintReason.TightSleepInLoop).functionName)

        val patchedListen = requireNotNull(ScriptOfflineLinter.applyQuickFix(riskySlua, listenFix))
        assertTrue(patchedListen.contains("ll.Listen(0, \"\", ll.GetOwner(), \"\")"))
        assertTrue(
            ScriptOfflineLinter.lint(patchedListen, ScriptLanguage.SLUA)
                .none { it.reason == ScriptLintReason.OpenPublicChannelListener },
        )
    }

    @Test
    fun linterEmitsZeroPerformanceWarningsForFilteredListenersSafeTimersAndGuardedLists() {
        val safeLsl = """
            list gLog = [];
            default
            {
                state_entry()
                {
                    llListen(0, "", llGetOwner(), "");
                    llListen(-42, "", NULL_KEY, "");
                    llListen(0, "", NULL_KEY, "open");
                    llSetTimerEvent(1.0);
                    llSetTimerEvent(0.0);
                    llSensorRepeat("", NULL_KEY, AGENT, 20.0, PI, 2.0);
                    llSleep(0.5);
                }

                listen(integer ch, string name, key id, string msg)
                {
                    if (llGetListLength(gLog) < 20)
                    {
                        gLog = gLog + [msg];
                    }
                }
            }
        """.trimIndent()
        assertEquals(emptyList<ScriptLintDiagnostic>(), ScriptOfflineLinter.lint(safeLsl, ScriptLanguage.LSL))

        val safeSlua = """
            local items = {}
            ll.Listen(0, "", ll.GetOwner(), "")
            ll.Listen(-99, "", NULL_KEY, "")
            LLTimers.every(1.0, function()
                if #items < 20 then
                    table.insert(items, "ok")
                end
            end)
            ll.SensorRepeat("", NULL_KEY, AGENT, 20.0, PI, 2.0)
            ll.Sleep(0.5)
        """.trimIndent()
        assertEquals(emptyList<ScriptLintDiagnostic>(), ScriptOfflineLinter.lint(safeSlua, ScriptLanguage.SLUA))
    }

    @Test
    fun dictationListenCallInsertsOwnerFilteredListenerByDefault() {
        val lslResult = ScriptDictationFormatter.format(
            source = "",
            cursorOffset = 0,
            transcript = "listen call",
            language = ScriptLanguage.LSL,
        )
        assertEquals("listen_call", lslResult.matchedSnippetId)
        assertEquals("llListen(0, \"\", llGetOwner(), \"\");", lslResult.textToInsert)

        val sluaResult = ScriptDictationFormatter.format(
            source = "",
            cursorOffset = 0,
            transcript = "start listening",
            language = ScriptLanguage.SLUA,
        )
        assertEquals("listen_call", sluaResult.matchedSnippetId)
        assertEquals("ll.Listen(0, \"\", ll.GetOwner(), \"\")", sluaResult.textToInsert)
    }

    @Test
    fun malformedCommaListsPreservePermissiveCountingAndStrictLagParsingSemantics() {
        // Permissive countCallArguments behavior via ScriptOfflineLinter WRONG_ARG_COUNT:
        // llSay expects 2 args.
        val trailingComma = ScriptOfflineLinter.lint("default { state_entry() { llSay(0, ); } }", ScriptLanguage.LSL)
        assertTrue(
            "Expected llSay(0, ) to count as 2 args in permissive mode, got $trailingComma",
            trailingComma.none { it.code == "WRONG_ARG_COUNT" },
        )

        val leadingComma = ScriptOfflineLinter.lint("default { state_entry() { llSay(, 1); } }", ScriptLanguage.LSL)
        assertTrue(
            "Expected llSay(, 1) to count as 2 args in permissive mode, got $leadingComma",
            leadingComma.none { it.code == "WRONG_ARG_COUNT" },
        )

        val consecutiveComma = ScriptOfflineLinter.lint("default { state_entry() { llSay(0, , 1); } }", ScriptLanguage.LSL)
        val consecutiveReason = consecutiveComma.first { it.code == "WRONG_ARG_COUNT" }.reason as ScriptLintReason.WrongArgCount
        assertEquals(3, consecutiveReason.actualArgs)

        val onlyComma = ScriptOfflineLinter.lint("default { state_entry() { llSay(,); } }", ScriptLanguage.LSL)
        val onlyCommaReason = onlyComma.first { it.code == "WRONG_ARG_COUNT" }.reason as ScriptLintReason.WrongArgCount
        assertEquals(0, onlyCommaReason.actualArgs)

        // Strict parseCallArguments behavior via ScriptLagBudgetAnalyzer:
        // Trailing empty slot is omitted (so llSetTimerEvent(0.1, ) still has 1 arg and emits FastTimerInterval),
        // while leading or consecutive empty commas return null (no false lag advisory).
        val strictTrailing = ScriptOfflineLinter.lint(
            "default { state_entry() { llSetTimerEvent(0.1, ); } }",
            ScriptLanguage.LSL,
        )
        assertTrue(
            "Expected strict mode to omit trailing empty comma and emit FastTimerInterval, got $strictTrailing",
            strictTrailing.any { it.reason is ScriptLintReason.FastTimerInterval },
        )

        val strictLeading = ScriptOfflineLinter.lint(
            "default { state_entry() { llSetTimerEvent(, 0.1); } }",
            ScriptLanguage.LSL,
        )
        assertTrue(
            "Expected strict mode to reject leading empty comma, got $strictLeading",
            strictLeading.none { it.reason is ScriptLintReason.FastTimerInterval },
        )

        val strictConsecutive = ScriptOfflineLinter.lint(
            "default { state_entry() { llSetTimerEvent(0.1, , 1); } }",
            ScriptLanguage.LSL,
        )
        assertTrue(
            "Expected strict mode to reject consecutive empty comma, got $strictConsecutive",
            strictConsecutive.none { it.reason is ScriptLintReason.FastTimerInterval },
        )

        val strictOnlyComma = ScriptOfflineLinter.lint(
            "default { state_entry() { llSetTimerEvent(,); } }",
            ScriptLanguage.LSL,
        )
        assertTrue(
            "Expected strict mode to reject lone comma, got $strictOnlyComma",
            strictOnlyComma.none { it.reason is ScriptLintReason.FastTimerInterval },
        )
    }

    @Test
    fun sharedScannersHandleNestedSluaCallbacksLslVectorsAndUnmatchedSluaBlocks() {
        // Nested SLua callbacks with internal commas, nested if-expressions, property-access keywords,
        // and repeat/while/for loops across both linter and lag analyzer.
        val sluaNested = """
            local items = {}
            LLEvents.on("listen", function(ch, name, id, msg)
                local a, b = if ch == 0 then 1 else 2, obj.end
                local c = obj:function()
                table.insert(items, msg)
            end)
            LLTimers.every(0.2, function()
                local x, y = 1, 2
                table.insert(items, x + y)
            end)
            repeat
                ll.Sleep(0.1)
                table.insert(items, "rep")
            until done
            while active do
                ll.Sleep(0.2)
            end
        """.trimIndent()
        val sluaDiags = ScriptOfflineLinter.lint(sluaNested, ScriptLanguage.SLUA)
        assertTrue("Expected zero ERROR diagnostics, got $sluaDiags", sluaDiags.none { it.severity == ScriptLintSeverity.ERROR })
        assertTrue("Expected FastTimerInterval, got $sluaDiags", sluaDiags.any { it.reason is ScriptLintReason.FastTimerInterval })
        assertEquals(
            "Expected two TightSleepInLoop warnings (repeat and while), got $sluaDiags",
            2,
            sluaDiags.count { it.reason is ScriptLintReason.TightSleepInLoop },
        )
        assertEquals(
            "Expected three UnguardedListGrowth warnings (listen callback, timer callback, repeat loop), got $sluaDiags",
            3,
            sluaDiags.count { it.reason is ScriptLintReason.UnguardedListGrowth },
        )

        // LSL vector commas inside calls must not confuse either argument counting or lag parsing.
        val lslVectorCall = """
            default
            {
                state_entry()
                {
                    llSetText("Vec", <1.0, 2.0, 3.0>, 1.0);
                    llSensorRepeat((string)<1.0, 2.0, 3.0>, NULL_KEY, AGENT, 20.0, PI, 0.5);
                }
            }
        """.trimIndent()
        val lslDiags = ScriptOfflineLinter.lint(lslVectorCall, ScriptLanguage.LSL)
        assertTrue("Expected zero ERROR diagnostics, got $lslDiags", lslDiags.none { it.severity == ScriptLintSeverity.ERROR })
        assertTrue(
            "Expected FastSensorRepeatInterval despite vector literal arg, got $lslDiags",
            lslDiags.any { it.reason is ScriptLintReason.FastSensorRepeatInterval },
        )

        // `repeat` closed with `end` keeps the `repeat` frame on the stack so both
        // SluaUnclosedBlock (line 1) and SluaRepeatClosedWithEnd (line 3) are reported.
        val repeatClosedWithEnd = ScriptOfflineLinter.lint("repeat\n    x = 1\nend", ScriptLanguage.SLUA)
        assertEquals(
            listOf(
                ScriptLintReason.SluaUnclosedBlock(opener = "repeat", expectedCloser = "until"),
                ScriptLintReason.SluaRepeatClosedWithEnd(repeatLine = 1),
            ),
            repeatClosedWithEnd.map { it.reason },
        )

        // Nested unclosed blocks are all reported (sorted by line/column by ScriptOfflineLinter.lint).
        val nestedUnclosed = ScriptOfflineLinter.lint("function foo()\n    if cond then\n        while x do", ScriptLanguage.SLUA)
        assertEquals(
            listOf(
                ScriptLintReason.SluaUnclosedBlock(opener = "function", expectedCloser = "end"),
                ScriptLintReason.SluaUnclosedBlock(opener = "if", expectedCloser = "end"),
                ScriptLintReason.SluaUnclosedBlock(opener = "while", expectedCloser = "end"),
            ),
            nestedUnclosed.map { it.reason },
        )
    }
}

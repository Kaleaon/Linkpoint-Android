package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import app.linkpoint.core.model.ScriptLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LslScriptEditorErgonomicsTest {

    @Test
    fun editHistorySupportsBoundedUndoRedoAndClearsRedoOnNewEdit() {
        var history = LslEditHistory(maxEntries = 2)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)

        // No-op when text is unchanged
        history = history.record(LslEditorSnapshot("v0", 2, 2), "v0")
        assertFalse(history.canUndo)

        history = history.record(LslEditorSnapshot("v0", 2, 2), "v1")
        history = history.record(LslEditorSnapshot("v1", 2, 2), "v2")
        history = history.record(LslEditorSnapshot("v2", 2, 2), "v3")
        // Bounded to 2 entries: v0 dropped, undo stack has [v1, v2]
        assertEquals(2, history.undoStack.size)

        val (afterUndo1, snap1) = history.undo(LslEditorSnapshot("v3", 2, 2))
        assertEquals("v2", snap1?.text)
        assertTrue(afterUndo1.canUndo)
        assertTrue(afterUndo1.canRedo)

        val (afterRedo, redoSnap) = afterUndo1.redo(LslEditorSnapshot("v2", 2, 2))
        assertEquals("v3", redoSnap?.text)
        assertFalse(afterRedo.canRedo)

        // Undo then record a new edit clears redo stack
        val (afterUndo2, _) = afterRedo.undo(LslEditorSnapshot("v3", 2, 2))
        assertTrue(afterUndo2.canRedo)
        val afterBranch = afterUndo2.record(LslEditorSnapshot("v2", 2, 2), "v2_branch")
        assertFalse(afterBranch.canRedo)
        assertTrue(afterBranch.canUndo)
    }

    @Test
    fun insertTextReplacesSelectionAndPositionsCursor() {
        val initial = TextFieldValue("llSay(0, );", selection = TextRange(9))
        val inserted = LslScriptEditorLogic.insertText(initial, "\"hi\"")
        assertEquals("llSay(0, \"hi\");", inserted.text)
        assertEquals(TextRange(13), inserted.selection)

        val replacing = TextFieldValue("integer old = 1;", selection = TextRange(8, 11))
        val replaced = LslScriptEditorLogic.insertText(replacing, "count")
        assertEquals("integer count = 1;", replaced.text)
        assertEquals(TextRange(13), replaced.selection)
    }

    @Test
    fun indentAndUnindentSelectionHandleSingleAndMultiLineText() {
        val collapsed = TextFieldValue("llSay(0, \"hi\");", selection = TextRange(0))
        val indentedSingle = LslScriptEditorLogic.indentSelection(collapsed)
        assertEquals("    llSay(0, \"hi\");", indentedSingle.text)
        assertEquals(TextRange(4), indentedSingle.selection)

        val unindentedSingle = LslScriptEditorLogic.unindentSelection(indentedSingle)
        assertEquals("llSay(0, \"hi\");", unindentedSingle.text)
        assertEquals(TextRange(0), unindentedSingle.selection)

        val multi = TextFieldValue("a()\nb()\nc()", selection = TextRange(0, 7))
        val indentedMulti = LslScriptEditorLogic.indentSelection(multi)
        assertEquals("    a()\n    b()\nc()", indentedMulti.text)
        assertEquals(TextRange(4, 15), indentedMulti.selection)

        val unindentedMulti = LslScriptEditorLogic.unindentSelection(indentedMulti)
        assertEquals("a()\nb()\nc()", unindentedMulti.text)
        assertEquals(TextRange(0, 7), unindentedMulti.selection)

        // Tab prefix unindents cleanly by 1 character
        val tabPrefixed = TextFieldValue("\tllSay(0, \"x\");", selection = TextRange(1))
        val unindentedTab = LslScriptEditorLogic.unindentSelection(tabPrefixed)
        assertEquals("llSay(0, \"x\");", unindentedTab.text)
        assertEquals(TextRange(0), unindentedTab.selection)
    }

    @Test
    fun detectScriptLanguageDistinguishesLslAndSlua() {
        assertEquals(
            ScriptLanguage.LSL,
            LslScriptEditorLogic.detectScriptLanguage(LslScriptEditorLogic.DEFAULT_LSL_SOURCE, "Greeter.lsl"),
        )
        assertEquals(
            ScriptLanguage.LSL,
            LslScriptEditorLogic.detectScriptLanguage("", "Untitled"),
        )
        assertEquals(
            ScriptLanguage.SLUA,
            LslScriptEditorLogic.detectScriptLanguage("", "greeter.slua"),
        )
        assertEquals(
            ScriptLanguage.SLUA,
            LslScriptEditorLogic.detectScriptLanguage("", "controller.luau"),
        )
        val sluaSource = """
            -- SLua greeting script
            local function greet(name)
                if name ~= "" then
                    ll.Say(0, "Hello " .. name)
                end
            end
        """.trimIndent()
        assertEquals(
            ScriptLanguage.SLUA,
            LslScriptEditorLogic.detectScriptLanguage(sluaSource, "My Script"),
        )
    }

    @Test
    fun syntaxTransformationHighlightsSluaTokensAndPreservesLslHighlighting() {
        val sluaCode = "-- comment\nlocal function f()\n    if true then\n        ll.Say(0, 'hi')\n    end\nend"
        val keywordColor = Color.Blue
        val eventColor = Color.Cyan
        val builtinColor = Color.Magenta
        val stringColor = Color.Green
        val commentColor = Color.Gray

        val sluaTransform = LslSyntaxTransformation(
            keywordColor = keywordColor,
            eventColor = eventColor,
            builtinColor = builtinColor,
            stringColor = stringColor,
            commentColor = commentColor,
            language = ScriptLanguage.SLUA,
        )
        val transformed = sluaTransform.filter(AnnotatedString(sluaCode))
        assertEquals(sluaCode, transformed.text.text)
        assertEquals(OffsetMapping.Identity, transformed.offsetMapping)

        val spans = transformed.text.spanStyles
        assertTrue(spans.any { it.item.color == commentColor && sluaCode.substring(it.start, it.end) == "-- comment" })
        assertTrue(spans.any { it.item.color == keywordColor && sluaCode.substring(it.start, it.end) == "local" })
        assertTrue(spans.any { it.item.color == keywordColor && sluaCode.substring(it.start, it.end) == "function" })
        assertTrue(spans.any { it.item.color == keywordColor && sluaCode.substring(it.start, it.end) == "then" })
        assertTrue(spans.any { it.item.color == keywordColor && sluaCode.substring(it.start, it.end) == "end" })
        assertTrue(spans.any { it.item.color == builtinColor && sluaCode.substring(it.start, it.end) == "ll.Say" })
        assertTrue(spans.any { it.item.color == stringColor && sluaCode.substring(it.start, it.end) == "'hi'" })

        // Verify LSL mode still highlights LSL events and builtins without regressions
        val lslCode = "default { state_entry() { llSay(0, \"ok\"); } }"
        val lslTransform = LslSyntaxTransformation(
            keywordColor = keywordColor,
            eventColor = eventColor,
            builtinColor = builtinColor,
            stringColor = stringColor,
            commentColor = commentColor,
            language = ScriptLanguage.LSL,
        )
        val lslSpans = lslTransform.filter(AnnotatedString(lslCode)).text.spanStyles
        assertTrue(lslSpans.any { it.item.color == keywordColor && lslCode.substring(it.start, it.end) == "default" })
        assertTrue(lslSpans.any { it.item.color == eventColor && lslCode.substring(it.start, it.end) == "state_entry" })
        assertTrue(lslSpans.any { it.item.color == builtinColor && lslCode.substring(it.start, it.end) == "llSay" })
    }
}

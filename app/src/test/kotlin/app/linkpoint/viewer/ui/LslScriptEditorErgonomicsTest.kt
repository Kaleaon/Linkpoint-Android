package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LslScriptEditorErgonomicsTest {

    @Test
    fun editHistorySupportsBoundedUndoRedoAndClearsRedoOnNewEdit() {
        val history = ScriptEditHistory(maxEntries = 2)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)

        // No-op when text is unchanged
        history.record(TextFieldValue("v0", TextRange(2)), TextFieldValue("v0", TextRange(2)))
        assertFalse(history.canUndo)

        history.record(TextFieldValue("v0", TextRange(2)), TextFieldValue("v1", TextRange(2)))
        history.record(TextFieldValue("v1", TextRange(2)), TextFieldValue("v2", TextRange(2)))
        history.record(TextFieldValue("v2", TextRange(2)), TextFieldValue("v3", TextRange(2)))
        // Bounded to 2 entries: v0 dropped, undo stack has [v1, v2]
        assertEquals(2, history.undoDepth)

        val snap1 = history.undo(TextFieldValue("v3", TextRange(2)))
        assertEquals("v2", snap1?.text)
        assertTrue(history.canUndo)
        assertTrue(history.canRedo)

        val redoSnap = history.redo(TextFieldValue("v2", TextRange(2)))
        assertEquals("v3", redoSnap?.text)
        assertFalse(history.canRedo)

        // Undo then record a new edit clears redo stack
        val undo2 = history.undo(TextFieldValue("v3", TextRange(2)))
        assertEquals("v2", undo2?.text)
        assertTrue(history.canRedo)
        history.record(TextFieldValue("v2", TextRange(2)), TextFieldValue("v2_branch", TextRange(9)))
        assertFalse(history.canRedo)
        assertTrue(history.canUndo)
    }

    @Test
    fun editHistoryEnforcesCumulativeByteCapAndHandlesOversizedSnapshotSafely() {
        // Each 100-char snapshot is 200 UTF-16 bytes; cap at 500 bytes fits at most 2 snapshots.
        val history = ScriptEditHistory(maxEntries = 100, maxTotalBytes = 500)
        val s0 = TextFieldValue("a".repeat(100), TextRange(100))
        val s1 = TextFieldValue("b".repeat(100), TextRange(100))
        val s2 = TextFieldValue("c".repeat(100), TextRange(100))
        val s3 = TextFieldValue("d".repeat(100), TextRange(100))

        history.record(s0, s1, coalesce = false)
        history.record(s1, s2, coalesce = false)
        assertEquals(2, history.undoDepth)
        assertEquals(400, history.retainedBytes)

        // Third snapshot pushes total to 600 > 500 -> oldest (s0) is evicted first.
        history.record(s2, s3, coalesce = false)
        assertEquals(2, history.undoDepth)
        assertEquals(400, history.retainedBytes)
        assertEquals(s2.text, history.undo(s3)?.text)
        assertEquals(s1.text, history.undo(s2)?.text)
        assertFalse(history.canUndo)

        // Oversized single snapshot (e.g. 256 KiB imported script > constrained cap) drops older
        // history cleanly without crashing or exceeding maxTotalBytes.
        val constrainedSmall = ScriptEditHistory(maxEntries = 30, maxTotalBytes = 1024)
        constrainedSmall.record(s0, s1, coalesce = false)
        assertEquals(1, constrainedSmall.undoDepth)
        val huge = TextFieldValue("x".repeat(ScriptFileTransferLogic.MAX_SCRIPT_FILE_BYTES), TextRange(0))
        constrainedSmall.record(huge, s2, coalesce = false)
        assertTrue(constrainedSmall.retainedBytes <= constrainedSmall.maxTotalBytes)
        assertEquals(0, constrainedSmall.undoDepth)
    }

    @Test
    fun editHistoryCoalescesRapidSingleCharTypingButKeepsBulkEditsSeparate() {
        var nowMs = 1_000L
        val history = ScriptEditHistory(
            maxEntries = 50,
            coalesceWindowMs = 750L,
            clockMs = { nowMs },
        )

        // Rapid single-char insertions coalesce into a single undo step.
        var current = TextFieldValue("", TextRange(0))
        for (ch in "llSay") {
            val next = TextFieldValue(current.text + ch, TextRange(current.text.length + 1))
            history.record(current, next, coalesce = true)
            current = next
            nowMs += 100L
        }
        assertEquals(1, history.undoDepth)

        // Pausing past coalesceWindowMs starts a new undo step.
        nowMs += 1_000L
        val afterPause = TextFieldValue(current.text + "(", TextRange(current.text.length + 1))
        history.record(current, afterPause, coalesce = true)
        current = afterPause
        assertEquals(2, history.undoDepth)

        // Switching to rapid backspaces starts a new undo step and coalesces subsequent backspaces.
        nowMs += 100L
        val del1 = TextFieldValue(current.text.dropLast(1), TextRange(current.text.length - 1))
        history.record(current, del1, coalesce = true)
        current = del1
        nowMs += 100L
        val del2 = TextFieldValue(current.text.dropLast(1), TextRange(current.text.length - 1))
        history.record(current, del2, coalesce = true)
        current = del2
        assertEquals(3, history.undoDepth)

        // Bulk edits (snippets, Find & Replace, dictation, file imports) use coalesce = false
        // and always push a separate undo step even within the time window.
        nowMs += 50L
        val snippetInserted = TextFieldValue(current.text + "y(0, \"hi\");", TextRange(current.text.length + 11))
        history.record(current, snippetInserted, coalesce = false)
        current = snippetInserted
        assertEquals(4, history.undoDepth)

        // Undoing steps back through snippet -> pre-backspace -> pre-pause -> empty string.
        val u1 = history.undo(current)!!
        assertEquals("llSa", u1.text)
        val u2 = history.undo(u1)!!
        assertEquals("llSay(", u2.text)
        val u3 = history.undo(u2)!!
        assertEquals("llSay", u3.text)
        val u4 = history.undo(u3)!!
        assertEquals("", u4.text)
    }

    @Test
    fun editHistoryScalesLimitsByDeviceTierAndPrunesOnMemoryTrim() {
        val constrained = ScriptEditHistory.limitsFor(DeviceTier.CONSTRAINED)
        val standard = ScriptEditHistory.limitsFor(DeviceTier.STANDARD)
        val highEnd = ScriptEditHistory.limitsFor(DeviceTier.HIGH_END)

        assertTrue(constrained.maxEntries < standard.maxEntries)
        assertTrue(standard.maxEntries < highEnd.maxEntries)
        assertTrue(constrained.maxTotalBytes < standard.maxTotalBytes)
        assertTrue(standard.maxTotalBytes < highEnd.maxTotalBytes)

        val history = ScriptEditHistory.forDeviceTier(DeviceTier.HIGH_END)
        var current = TextFieldValue("v0", TextRange(2))
        for (i in 1..40) {
            val next = TextFieldValue("step_$i", TextRange(6))
            history.record(current, next, coalesce = false)
            current = next
        }
        assertEquals(40, history.undoDepth)

        // Downgrading tier to CONSTRAINED immediately evicts entries above constrained cap.
        val tierEvicted = history.applyDeviceTier(DeviceTier.CONSTRAINED)
        assertEquals(40 - constrained.maxEntries, tierEvicted)
        assertEquals(constrained.maxEntries, history.undoDepth)

        // Create redo entries, then run NORMAL trim: redo clears and undo prunes by half.
        val afterUndo1 = history.undo(current)!!
        val afterUndo2 = history.undo(afterUndo1)!!
        assertEquals(2, history.redoDepth)
        val normalEvicted = history.trim(aggressive = false)
        assertTrue(normalEvicted > 0)
        assertFalse(history.canRedo)
        assertTrue(history.undoDepth in 1..constrained.maxEntries / 2)
        assertTrue(history.retainedBytes <= constrained.maxTotalBytes / 2)

        // AGGRESSIVE trim drops all remaining non-essential snapshots.
        val aggressiveEvicted = history.trim(aggressive = true)
        assertTrue(aggressiveEvicted > 0)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertEquals(0, history.retainedBytes)
        assertTrue(afterUndo2.text.isNotEmpty())
    }

    @Test
    fun insertAtCursorReplacesSelectionAndPositionsCursor() {
        val initial = TextFieldValue("llSay(0, );", selection = TextRange(9))
        val inserted = LslScriptEditorLogic.insertAtCursor(initial, "\"hi\"")
        assertEquals("llSay(0, \"hi\");", inserted.text)
        assertEquals(TextRange(13), inserted.selection)

        val replacing = TextFieldValue("integer old = 1;", selection = TextRange(8, 11))
        val replaced = LslScriptEditorLogic.insertAtCursor(replacing, "count")
        assertEquals("integer count = 1;", replaced.text)
        assertEquals(TextRange(13), replaced.selection)
    }

    @Test
    fun indentAndOutdentSelectionHandleSingleAndMultiLineText() {
        val collapsed = TextFieldValue("llSay(0, \"hi\");", selection = TextRange(0))
        val indentedSingle = LslScriptEditorLogic.indentSelection(collapsed)
        assertEquals("    llSay(0, \"hi\");", indentedSingle.text)
        assertEquals(TextRange(4), indentedSingle.selection)

        val outdentedSingle = LslScriptEditorLogic.outdentSelection(indentedSingle)
        assertEquals("llSay(0, \"hi\");", outdentedSingle.text)
        assertEquals(TextRange(0), outdentedSingle.selection)

        val multi = TextFieldValue("a()\nb()\nc()", selection = TextRange(0, 7))
        val indentedMulti = LslScriptEditorLogic.indentSelection(multi)
        assertEquals("    a()\n    b()\nc()", indentedMulti.text)
        assertEquals(TextRange(4, 15), indentedMulti.selection)

        val outdentedMulti = LslScriptEditorLogic.outdentSelection(indentedMulti)
        assertEquals("a()\nb()\nc()", outdentedMulti.text)
        assertEquals(TextRange(0, 7), outdentedMulti.selection)

        // Trailing-newline selection only outdents lines before the trailing newline
        val trailingNewline = TextFieldValue("    a()\n    b()", selection = TextRange(0, 8))
        val outdentedTrailing = LslScriptEditorLogic.outdentSelection(trailingNewline)
        assertEquals("a()\n    b()", outdentedTrailing.text)
        assertEquals(TextRange(0, 4), outdentedTrailing.selection)

        // Tab prefix outdents cleanly by 1 character
        val tabPrefixed = TextFieldValue("\tllSay(0, \"x\");", selection = TextRange(1))
        val outdentedTab = LslScriptEditorLogic.outdentSelection(tabPrefixed)
        assertEquals("llSay(0, \"x\");", outdentedTab.text)
        assertEquals(TextRange(0), outdentedTab.selection)
    }

    @Test
    fun detectLikelyTargetDistinguishesLslAndSlua() {
        assertEquals(
            ScriptTarget.MONO,
            LslScriptEditorLogic.detectLikelyTarget(
                source = LslScriptEditorLogic.DEFAULT_LSL_SOURCE,
                scriptName = "Greeter.lsl",
                supportsSlua = true,
            ),
        )
        assertEquals(
            ScriptTarget.MONO,
            LslScriptEditorLogic.detectLikelyTarget(
                source = "",
                scriptName = "Untitled",
                supportsSlua = true,
            ),
        )
        assertEquals(
            ScriptTarget.SLUA,
            LslScriptEditorLogic.detectLikelyTarget(
                source = "",
                scriptName = "greeter.slua",
                supportsSlua = true,
            ),
        )
        assertEquals(
            ScriptTarget.SLUA,
            LslScriptEditorLogic.detectLikelyTarget(
                source = "",
                scriptName = "controller.luau",
                supportsSlua = true,
            ),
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
            ScriptTarget.SLUA,
            LslScriptEditorLogic.detectLikelyTarget(
                source = sluaSource,
                scriptName = "My Script",
                supportsSlua = true,
            ),
        )
        assertEquals(
            ScriptTarget.MONO,
            LslScriptEditorLogic.detectLikelyTarget(
                source = sluaSource,
                scriptName = "greeter.slua",
                supportsSlua = false,
            ),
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

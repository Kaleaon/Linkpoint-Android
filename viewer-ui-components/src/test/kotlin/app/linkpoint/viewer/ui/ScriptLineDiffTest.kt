package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Unit tests for the bounded pure-Kotlin [ScriptLineDiff] engine. */
class ScriptLineDiffTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun identicalTextsProduceEmptyDiff() {
        val src = "default\n{\n    state_entry()\n    {\n        llSay(0, \"hi\");\n    }\n}"
        val result = ScriptLineDiff.compute(src, src)
        assertFalse(result.hasChanges)
        assertEquals(0, result.addedLines)
        assertEquals(0, result.removedLines)
        assertTrue(result.hunks.isEmpty())
        assertFalse(result.truncated)
    }

    @Test
    fun computesAdditionsRemovalsAndContextHunks() {
        val oldSrc = listOf(
            "// Header",
            "default",
            "{",
            "    state_entry()",
            "    {",
            "        llSay(0, \"old\");",
            "    }",
            "}",
        ).joinToString("\n")
        val newSrc = listOf(
            "// Header",
            "default",
            "{",
            "    state_entry()",
            "    {",
            "        llOwnerSay(\"new\");",
            "        llSetTimerEvent(1.0);",
            "    }",
            "}",
        ).joinToString("\n")

        val result = ScriptLineDiff.compute(oldSrc, newSrc, contextLines = 1)
        assertTrue(result.hasChanges)
        assertEquals(2, result.addedLines)
        assertEquals(1, result.removedLines)
        assertFalse(result.truncated)
        assertEquals(1, result.hunks.size)

        val hunk = result.hunks.single()
        assertEquals(5, hunk.oldStart)
        assertEquals(5, hunk.newStart)
        assertEquals(
            listOf(
                ScriptDiffLineKind.UNCHANGED,
                ScriptDiffLineKind.REMOVED,
                ScriptDiffLineKind.ADDED,
                ScriptDiffLineKind.ADDED,
                ScriptDiffLineKind.UNCHANGED,
            ),
            hunk.lines.map { it.kind },
        )
    }

    @Test
    fun splitsDistantChangesIntoSeparateHunksAndNormalizesCrLf() {
        val oldLines = (1..20).map { "line $it" }
        val newLines = oldLines.toMutableList().apply {
            this[1] = "line 2 edited"
            this[18] = "line 19 edited"
        }
        val result = ScriptLineDiff.compute(
            oldText = oldLines.joinToString("\r\n"),
            newText = newLines.joinToString("\n"),
            contextLines = 2,
        )
        assertEquals(2, result.hunks.size)
        assertEquals(2, result.addedLines)
        assertEquals(2, result.removedLines)
        assertFalse(result.truncated)
    }

    @Test
    fun handlesEmptyToNonEmptyAndFallbackOnBoundedEditDistance() {
        val fromEmpty = ScriptLineDiff.compute("", "a\nb")
        assertEquals(2, fromEmpty.addedLines)
        assertEquals(0, fromEmpty.removedLines)

        val toEmpty = ScriptLineDiff.compute("a\nb", "")
        assertEquals(0, toEmpty.addedLines)
        assertEquals(2, toEmpty.removedLines)

        // Exceeding maxEditDistance falls back cleanly with truncated = true instead of stalling.
        val oldBig = (1..100).joinToString("\n") { "old_$it" }
        val newBig = (1..100).joinToString("\n") { "new_$it" }
        val bounded = ScriptLineDiff.compute(oldBig, newBig, maxEditDistance = 8)
        assertTrue(bounded.truncated)
        assertEquals(100, bounded.removedLines)
        assertEquals(100, bounded.addedLines)
    }
}

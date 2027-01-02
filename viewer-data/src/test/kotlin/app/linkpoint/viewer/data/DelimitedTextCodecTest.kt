package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class DelimitedTextCodecTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun pipeSingleLineRoundTripsDelimitersAndBackslashes() {
        val samples = listOf(
            "",
            "Ahern",
            "Sunset | Pier",
            "C:\\Users\\Alice\\Snapshots",
            "mixed | \\p | \\\\ | \\",
            "unicode ☃ | café \\ test",
        )
        for (sample in samples) {
            val escaped = DelimitedTextCodec.escapePipeSingleLine(sample)
            assertEquals(sample, DelimitedTextCodec.unescapePipeSingleLine(escaped))
        }
    }

    @Test
    fun pipeSingleLineLineBreakAndStripCrHandling() {
        assertEquals("a|b\\c", DelimitedTextCodec.unescapePipeSingleLine(DelimitedTextCodec.escapePipeSingleLine("a|b\\\r\nc")))
        assertEquals("ab", DelimitedTextCodec.escapePipeSingleLine("a\r\nb"))
        assertEquals("a\rb", DelimitedTextCodec.escapePipeSingleLine("a\r\nb", stripCr = false))
        assertEquals("a\rb", DelimitedTextCodec.unescapePipeSingleLine(DelimitedTextCodec.escapePipeSingleLine("a\r\nb", stripCr = false)))
        assertEquals("a\tb", DelimitedTextCodec.escapePipeSingleLine("a\tb"))
    }

    @Test
    fun pipeSingleLineTrailingBackslashAndUnknownEscapes() {
        assertEquals("abc\\", DelimitedTextCodec.unescapePipeSingleLine("abc\\"))
        assertEquals("abc\\", DelimitedTextCodec.unescapePipeSingleLine("abc\\\\"))
        assertEquals("abc\\\\", DelimitedTextCodec.unescapePipeSingleLine("abc\\\\\\"))
        assertEquals("x|n\\t", DelimitedTextCodec.unescapePipeSingleLine("\\x\\p\\n\\\\\\t"))
    }

    @Test
    fun pipeMultilineRoundTripsDelimitersBackslashesAndNewlines() {
        val samples = listOf(
            "",
            "plain text",
            "Line 1 | pipe\nLine 2 \\ slash\nLine 3 \\n literal",
            "trailing backslash \\",
            "double \\\\ and pipe \\p and newline \\n",
        )
        for (sample in samples) {
            val escaped = DelimitedTextCodec.escapePipeMultiline(sample)
            assertEquals(sample, DelimitedTextCodec.unescapePipeMultiline(escaped))
        }
    }

    @Test
    fun pipeMultilineLineBreaksTrailingBackslashAndUnknownEscapes() {
        assertEquals("a\\nb", DelimitedTextCodec.escapePipeMultiline("a\r\nb"))
        assertEquals("a\nb", DelimitedTextCodec.unescapePipeMultiline(DelimitedTextCodec.escapePipeMultiline("a\r\nb")))
        assertEquals("ab", DelimitedTextCodec.escapePipeMultiline("a\rb"))
        assertEquals("end\\", DelimitedTextCodec.unescapePipeMultiline("end\\"))
        assertEquals("end\\", DelimitedTextCodec.unescapePipeMultiline("end\\\\"))
        assertEquals("end\\\\", DelimitedTextCodec.unescapePipeMultiline("end\\\\\\"))
        assertEquals("|\n\\xt", DelimitedTextCodec.unescapePipeMultiline("\\p\\n\\\\\\x\\t"))
    }

    @Test
    fun tabMultilineRoundTripsTabsNewlinesAndBackslashes() {
        val samples = listOf(
            "",
            "plain message",
            "col1\tcol2\nline2\\path\t\\t\\n",
            "pipe | stays literal",
            "trailing \\",
        )
        for (sample in samples) {
            val escaped = DelimitedTextCodec.escapeTabMultiline(sample)
            assertEquals(sample, DelimitedTextCodec.unescapeTabMultiline(escaped))
        }
    }

    @Test
    fun tabMultilineLineBreaksTrailingBackslashAndUnknownEscapes() {
        assertEquals("a\\tb\\nc", DelimitedTextCodec.escapeTabMultiline("a\tb\r\nc"))
        assertEquals("a\tb\nc", DelimitedTextCodec.unescapeTabMultiline(DelimitedTextCodec.escapeTabMultiline("a\tb\r\nc")))
        assertEquals("ab", DelimitedTextCodec.escapeTabMultiline("a\rb"))
        assertEquals("end\\", DelimitedTextCodec.unescapeTabMultiline("end\\"))
        assertEquals("end\\", DelimitedTextCodec.unescapeTabMultiline("end\\\\"))
        assertEquals("end\\\\", DelimitedTextCodec.unescapeTabMultiline("end\\\\\\"))
        assertEquals("\t\n\\px", DelimitedTextCodec.unescapeTabMultiline("\\t\\n\\\\\\p\\x"))
    }
}

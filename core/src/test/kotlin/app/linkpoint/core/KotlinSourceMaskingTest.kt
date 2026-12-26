package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KotlinSourceMaskingTest {

    @Test
    fun masksNestedTemplateStringsWithQuotesAndPreservesExactOffsets() {
        // Modeled on AssetBlacklistScreen.kt:L330
        val source =
            """
            fun Sample(isPermanent: Boolean, id: String) {
                val key = "${'$'}{if (isPermanent) "perm" else "temp"}:${'$'}id"
                val nested = "${'$'}{if (isPermanent) "outer:${'$'}{mapOf("a" to "b")}" else "fallback"}"
                Button(onClick = {}) {}
            }
            """.trimIndent()

        for (preserveDelimiters in listOf(false, true)) {
            val masked = KotlinSourceMasking.maskCommentsAndStrings(
                source = source,
                preserveStringDelimiters = preserveDelimiters,
            )
            assertExactOffsetsAndNewlines(source, masked)
            assertFalse(
                "Inner template string tokens must remain masked (preserveDelimiters=$preserveDelimiters)",
                masked.contains("perm") || masked.contains("temp") || masked.contains("fallback"),
            )
            val buttonIdx = source.indexOf("Button(onClick = {}) {}")
            assertEquals(
                "Code after nested template strings must remain intact at exact offset",
                "Button(onClick = {}) {}",
                masked.substring(buttonIdx, buttonIdx + "Button(onClick = {}) {}".length),
            )
        }
    }

    @Test
    fun masksFourAndFiveQuoteRawStringEndingsWithoutDesynchronizingSubsequentCode() {
        val rawFourQuote = "val quoted = \"\"\"hello \"\"\"\"\nButton(onClick = {}) {}"
        val rawFiveQuote = "val quoted2 = \"\"\"world \"\"\"\"\"\nSwitch(checked = true, onCheckedChange = {})"
        val combined = "$rawFourQuote\n$rawFiveQuote"

        for (preserveDelimiters in listOf(false, true)) {
            val masked = KotlinSourceMasking.maskCommentsAndStrings(
                source = combined,
                preserveStringDelimiters = preserveDelimiters,
            )
            assertExactOffsetsAndNewlines(combined, masked)
            assertTrue(
                "Button after 4-quote raw string must remain unmasked",
                masked.contains("Button(onClick = {}) {}"),
            )
            assertTrue(
                "Switch after 5-quote raw string must remain unmasked",
                masked.contains("Switch(checked = true, onCheckedChange = {})"),
            )
            assertFalse(
                "Raw string contents must be masked",
                masked.contains("hello") || masked.contains("world"),
            )
        }

        val preserved = KotlinSourceMasking.maskCommentsAndStrings(
            source = rawFourQuote,
            preserveStringDelimiters = true,
        )
        assertTrue(
            "Preserved delimiter mode should keep closing triple quotes at end of 4-quote run",
            preserved.startsWith("val quoted = \"\"\"       \"\"\"\n"),
        )
    }

    @Test
    fun masksTripleQuotedStringWithNestedTemplatesAndBraces() {
        val source =
            """
            fun RawTemplate(flag: Boolean) {
                val sql = ""${'"'}
                    SELECT ${'$'}{if (flag) { "a" } else { "b" }}
                    FROM "items"
                ""${'"'}
                TextButton(onClick = {}) {}
            }
            """.trimIndent()

        val masked = KotlinSourceMasking.maskCommentsAndStrings(source)
        assertExactOffsetsAndNewlines(source, masked)
        assertFalse(masked.contains("SELECT"))
        assertFalse(masked.contains("items"))
        assertTrue(masked.contains("TextButton(onClick = {}) {}"))
    }

    @Test
    fun preservesClickableSemanticsWithNestedTemplateLabels() {
        val source =
            """
            package app.linkpoint.viewer.ui
            fun Sample(flag: Boolean) {
                Modifier.audioCombinedClickable(
                    role = Role.Button,
                    onClickLabel = "${'$'}{if (flag) "Open" else "Close"}",
                    onLongClickLabel = "More",
                    onClick = {},
                    onLongClick = {},
                )
            }
            """.trimIndent()

        val violations = ClickableSemanticsScanner.scanSource("Sample.kt", source)
        assertTrue("Nested template in onClickLabel must not cause false positive: $violations", violations.isEmpty())
    }

    private fun assertExactOffsetsAndNewlines(
        source: String,
        masked: String,
    ) {
        assertEquals("Masked length must match source length", source.length, masked.length)
        for (i in source.indices) {
            assertEquals(
                "Newline boundary mismatch at index $i",
                source[i] == '\n',
                masked[i] == '\n',
            )
        }
    }
}

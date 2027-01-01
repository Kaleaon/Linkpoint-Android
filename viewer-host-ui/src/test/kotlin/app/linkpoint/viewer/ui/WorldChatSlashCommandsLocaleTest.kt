package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

class WorldChatSlashCommandsLocaleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun calcAcceptsCommaAndDotDecimalsAndFormatsInActiveLocale() {
        val deResult = parseViewerSlashCommand("/calc 1,5 + 2,5", locale = Locale.GERMANY)
        assertEquals(
            SlashCommandAction.EvaluateMath(expression = "1,5 + 2,5", result = 4.0, formattedResult = "4"),
            deResult,
        )

        val deFractional = parseViewerSlashCommand("/calc 5 / 2", locale = Locale.GERMANY)
        assertEquals(
            SlashCommandAction.EvaluateMath(expression = "5 / 2", result = 2.5, formattedResult = "2,5"),
            deFractional,
        )

        val enFractional = parseViewerSlashCommand("/calc 5 / 2", locale = Locale.US)
        assertEquals(
            SlashCommandAction.EvaluateMath(expression = "5 / 2", result = 2.5, formattedResult = "2.5"),
            enFractional,
        )

        val enCommaInput = parseViewerSlashCommand("/calc 1,25 + 0.75", locale = Locale.US)
        assertEquals(
            SlashCommandAction.EvaluateMath(expression = "1,25 + 0.75", result = 2.0, formattedResult = "2"),
            enCommaInput,
        )

        assertEquals("2,5", SafeMathExpressionEvaluator.formatNumber(2.5, Locale.GERMANY))
        assertEquals("2.5", SafeMathExpressionEvaluator.formatNumber(2.5, Locale.US))

        assertTrue(SafeMathExpressionEvaluator.evaluate("1,2,3", Locale.GERMANY) is MathEvalResult.Error)
        assertTrue(SafeMathExpressionEvaluator.evaluate("1.2,3", Locale.US) is MathEvalResult.Error)
    }

    @Test
    fun gthDdGtpAndTpParseCommaAndDotDecimalsWhilePreservingCommaIntegerTriplets() {
        for (locale in listOf(Locale.GERMANY, Locale.US)) {
            assertEquals(
                SlashCommandAction.TeleportToAltitude(500.5f),
                parseViewerSlashCommand("/gth 500,5", locale = locale),
            )
            assertEquals(
                SlashCommandAction.TeleportToAltitude(500.5f),
                parseViewerSlashCommand("/gth 500.5", locale = locale),
            )
            assertNull(parseViewerSlashCommand("/gth 500,5,1", locale = locale))
            assertNull(parseViewerSlashCommand("/gth NaN", locale = locale))

            assertEquals(
                SlashCommandAction.SetDrawDistance(128.5f),
                parseViewerSlashCommand("/dd 128,5", locale = locale),
            )
            assertEquals(
                SlashCommandAction.SetDrawDistance(128.5f),
                parseViewerSlashCommand("/dd 128.5", locale = locale),
            )
            assertNull(parseViewerSlashCommand("/dd 128,5,0", locale = locale))
            assertNull(parseViewerSlashCommand("/dd Infinity", locale = locale))

            assertEquals(
                SlashCommandAction.TeleportLocalCoords(128.5f, 64.25f, 30.5f),
                parseViewerSlashCommand("/gtp 128,5 64,25 30,5", locale = locale),
            )
            assertEquals(
                SlashCommandAction.TeleportLocalCoords(128.5f, 64.25f, 30.5f),
                parseViewerSlashCommand("/gtp 128.5 64.25 30.5", locale = locale),
            )
            assertEquals(
                SlashCommandAction.TeleportLocalCoords(128.5f, 64.25f, 30.5f),
                parseViewerSlashCommand("/gtp 128,5/64,25/30,5", locale = locale),
            )
            assertEquals(
                SlashCommandAction.TeleportLocalCoords(128f, 128f, 30f),
                parseViewerSlashCommand("/gtp 128,128,30", locale = locale),
            )

            // Legacy comma-delimited integer triplet in /tp must continue to work.
            assertEquals(
                SlashCommandAction.TeleportLocalCoords(128f, 128f, 30f),
                parseViewerSlashCommand("/tp 128,128,30", locale = locale),
            )
            assertEquals(
                SlashCommandAction.TeleportLocalCoords(128.5f, 64.25f, 30.5f),
                parseViewerSlashCommand("/tp 128,5 64,25 30,5", locale = locale),
            )
            assertEquals(
                SlashCommandAction.TeleportDestination("Sandbox", 128.5f, 64.25f, 30.5f),
                parseViewerSlashCommand("/tp Sandbox/128,5/64,25/30,5", locale = locale),
            )
            assertEquals(
                SlashCommandAction.TeleportDestination("Sandbox", 128.5f, 64.25f, 30.5f),
                parseViewerSlashCommand("/tp Sandbox 128,5 64,25 30,5", locale = locale),
            )
            assertNull(parseViewerSlashCommand("/gtp 128,5,1 64 30", locale = locale))
        }
    }

    @Test
    fun formatEventLocalDateTimeUsesExplicitLocaleAndUpdatesWhenLocaleChanges() {
        val epochMs = Instant.parse("2026-07-15T18:30:00Z").toEpochMilli()
        val usFormatted = formatEventLocalDateTime(epochMs, zoneId = ZoneOffset.UTC, locale = Locale.US)
        val deFormatted = formatEventLocalDateTime(epochMs, zoneId = ZoneOffset.UTC, locale = Locale.GERMANY)
        assertNotEquals("Expected en-US and de-DE event date/time formats to differ", usFormatted, deFormatted)
    }
}

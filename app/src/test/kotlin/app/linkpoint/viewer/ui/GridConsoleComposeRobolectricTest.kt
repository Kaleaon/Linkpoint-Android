package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class GridConsoleComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        val _ = app.host
        ShadowLooper.idleMainLooper()
        app.host.errorRecoveryManager.clearTelemetry()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GRID_CONSOLE, "all")
    }

    @Test
    fun severityChipsToggleIndependentlyRestoreAllAndRespectErrorsSubView() {
        val host = app.host
        val _ = host.errorRecoveryManager.logTelemetry("NET", "CONNECTED", "Circuit ready")
        val _ = host.errorRecoveryManager.logTelemetry("NET", "RETRY_UDP", "Retrying packet")
        val _ = host.errorRecoveryManager.logTelemetry("ERROR", "CAPS_FAIL", "Seed cap failed")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    GridConsoleScreen(host = host)
                }
            }
        }

        // All four interactive severity chips meet >= 48dp touch targets and start ON.
        val _ = composeRule.onNodeWithTag("grid_console_entries_counter")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsOn()
            .assertTextContains("ALL: 3")
        val _ = composeRule.onNodeWithTag("grid_console_info_counter")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsOn()
            .assertTextContains("INFO: 1")
        val _ = composeRule.onNodeWithTag("grid_console_warn_counter")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsOn()
            .assertTextContains("WARN: 1")
        val _ = composeRule.onNodeWithTag("grid_console_errors_counter")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsOn()
            .assertTextContains("ERRORS: 1")

        // Toggle INFO off -> INFO row disappears, WARN and ERROR remain visible.
        val _ = composeRule.onNodeWithTag("grid_console_info_counter").performClick()
        val _ = composeRule.onNodeWithTag("grid_console_info_counter").assertIsOff()
        val _ = composeRule.onNodeWithTag("grid_console_entries_counter").assertIsOff()
        composeRule.onNodeWithText("Circuit ready", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Retrying packet", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Seed cap failed", substring = true).assertIsDisplayed()

        // Tap ALL -> restores all three severities.
        val _ = composeRule.onNodeWithTag("grid_console_entries_counter").performClick()
        val _ = composeRule.onNodeWithTag("grid_console_entries_counter").assertIsOn()
        val _ = composeRule.onNodeWithTag("grid_console_info_counter").assertIsOn()
        val _ = composeRule.onNodeWithText("Circuit ready", substring = true).assertIsDisplayed()

        // Switch shell sub-view to errors -> narrows to ERROR entries only.
        host.subViews.select(ScreenSubViewRegistry.SCREEN_GRID_CONSOLE, "errors")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("grid_console_errors_counter").assertIsOn()
        val _ = composeRule.onNodeWithTag("grid_console_info_counter").assertIsOff()
        val _ = composeRule.onNodeWithTag("grid_console_warn_counter").assertIsOff()
        composeRule.onNodeWithText("Circuit ready", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Retrying packet", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Seed cap failed", substring = true).assertIsDisplayed()
    }

    @Test
    fun pauseFreezesSnapshotTracksBufferedCountResumesAndClearResetsPause() {
        val host = app.host
        val _ = host.errorRecoveryManager.logTelemetry("NET", "CONNECTED", "Initial log entry")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    GridConsoleScreen(host = host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("grid_console_pause_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsOff()
            .assertTextContains("PAUSE")

        // Freeze viewport.
        val _ = composeRule.onNodeWithTag("grid_console_pause_button").performClick()
        val _ = composeRule.onNodeWithTag("grid_console_pause_button")
            .assertIsOn()
            .assertTextContains("RESUME")

        // New telemetry arrives while paused -> hidden from frozen list, counted on RESUME.
        val _ = host.errorRecoveryManager.logTelemetry("NET", "PING_1", "Buffered entry one")
        val _ = host.errorRecoveryManager.logTelemetry("NET", "PING_2", "Buffered entry two")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Initial log entry", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Buffered entry one", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Buffered entry two", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("grid_console_pause_button").assertTextContains("RESUME (+2 new)")

        // Tap RESUME -> merges latest telemetry and resets button to PAUSE.
        val _ = composeRule.onNodeWithTag("grid_console_pause_button").performClick()
        val _ = composeRule.onNodeWithTag("grid_console_pause_button")
            .assertIsOff()
            .assertTextContains("PAUSE")
        val _ = composeRule.onNodeWithText("Buffered entry two", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Buffered entry one", substring = true).assertIsDisplayed()

        // Pause again and tap CLEAR -> clears logs and resets pause state.
        val _ = composeRule.onNodeWithTag("grid_console_pause_button").performClick()
        val _ = composeRule.onNodeWithTag("grid_console_pause_button").assertIsOn()
        val _ = composeRule.onNodeWithTag("grid_console_clear_button").performClick()
        val _ = composeRule.onNodeWithTag("grid_console_pause_button")
            .assertIsOff()
            .assertTextContains("PAUSE")
        val _ = composeRule.onNodeWithTag("grid_console_empty").assertIsDisplayed()
        composeRule.onNodeWithTag("grid_console_clear_filter_button").assertDoesNotExist()
    }

    @Test
    fun emptyStateOffersOneTapClearFilterForSeveritiesOffAndQueryMismatch() {
        val host = app.host
        val _ = host.errorRecoveryManager.logTelemetry("NET", "CONNECTED", "Live session started")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    GridConsoleScreen(host = host)
                }
            }
        }

        // Turn off all three severities -> ALL_SEVERITIES_OFF empty state + CLEAR FILTER button.
        val _ = composeRule.onNodeWithTag("grid_console_info_counter").performClick()
        val _ = composeRule.onNodeWithTag("grid_console_warn_counter").performClick()
        val _ = composeRule.onNodeWithTag("grid_console_errors_counter").performClick()

        val _ = composeRule.onNodeWithTag("grid_console_empty")
            .assertIsDisplayed()
            .assertTextContains("All severity filters are off", substring = true)
        val _ = composeRule.onNodeWithText("No Matching Logs").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_console_clear_filter_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        // Buffered log immediately reappears and all severities are restored.
        val _ = composeRule.onNodeWithText("Live session started", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_console_entries_counter").assertIsOn()

        // Enter a non-matching search query -> QUERY_NO_MATCH empty state + CLEAR FILTER button.
        composeRule.onNodeWithTag("grid_console_filter_input").performTextInput("missing-token")
        val _ = composeRule.onNodeWithTag("grid_console_empty")
            .assertIsDisplayed()
            .assertTextContains("missing-token", substring = true)
        val _ = composeRule.onNodeWithText("No Matching Logs").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_console_clear_filter_button")
            .assertIsDisplayed()
            .performClick()

        val _ = composeRule.onNodeWithText("Live session started", substring = true).assertIsDisplayed()
    }

    @Test
    fun formatDisplayTimestampParsesIso8601WithLocaleAndRtlIsolationAndFallsBackOnMalformedInput() {
        val afternoonIso = "2026-04-01T14:22:19Z"
        val afternoonMs = Instant.parse(afternoonIso).toEpochMilli()
        val morningIso = "2026-04-01T09:05:03.456789Z"
        val morningMs = Instant.parse(morningIso).toEpochMilli()
        val offsetIso = "2026-04-01T16:22:19+02:00"

        val expectedUsAfternoon = LocaleFormatters.formatLocalizedTime(afternoonMs, ZoneOffset.UTC, Locale.US)
        val expectedDeAfternoon = LocaleFormatters.formatLocalizedTime(afternoonMs, ZoneOffset.UTC, Locale.GERMANY)
        val expectedUsMorning = LocaleFormatters.formatLocalizedTime(morningMs, ZoneOffset.UTC, Locale.US)
        val arabicLocale = Locale.forLanguageTag("ar")
        val expectedArAfternoon = LocaleFormatters.isolateLtr(
            LocaleFormatters.formatLocalizedTime(afternoonMs, ZoneOffset.UTC, arabicLocale),
            locale = arabicLocale,
        )

        assertNotEquals(expectedUsAfternoon, expectedDeAfternoon)
        assertEquals(
            expectedUsAfternoon,
            GridConsoleLogic.formatDisplayTimestamp(afternoonIso, ZoneOffset.UTC, Locale.US),
        )
        assertEquals(
            expectedDeAfternoon,
            GridConsoleLogic.formatDisplayTimestamp(afternoonIso, ZoneOffset.UTC, Locale.GERMANY),
        )
        assertEquals(
            expectedUsMorning,
            GridConsoleLogic.formatDisplayTimestamp(morningIso, ZoneOffset.UTC, Locale.US),
        )
        assertEquals(
            expectedDeAfternoon,
            GridConsoleLogic.formatDisplayTimestamp(offsetIso, ZoneOffset.UTC, Locale.GERMANY),
        )

        val formattedArabic = GridConsoleLogic.formatDisplayTimestamp(afternoonIso, ZoneOffset.UTC, arabicLocale)
        assertEquals(expectedArAfternoon, formattedArabic)
        assertTrue(
            "Expected LRI/PDI isolation for Arabic Grid Console timestamp: $formattedArabic",
            formattedArabic.startsWith(LocaleFormatters.LRI) && formattedArabic.endsWith(LocaleFormatters.PDI),
        )

        assertEquals(
            "raw-timestamp",
            GridConsoleLogic.formatDisplayTimestamp("  raw-timestamp  ", ZoneOffset.UTC, Locale.GERMANY),
        )
        assertEquals(
            "",
            GridConsoleLogic.formatDisplayTimestamp("   ", ZoneOffset.UTC, Locale.GERMANY),
        )
    }

    @Test
    fun logRowsRenderTimestampSeverityCodeMessageAndRespondToRuntimeLocaleChange() {
        val host = app.host
        host.errorRecoveryManager.clearTelemetry()
        val entry = host.errorRecoveryManager.logTelemetry(
            category = "ERROR",
            code = "CAPS_FAIL",
            message = "Seed cap failed after 3 retries",
            details = mapOf("attempt" to "3"),
        )
        val expectedUsTimestamp = "[${GridConsoleLogic.formatDisplayTimestamp(entry.timestamp, locale = Locale.US)}]"
        val expectedDeTimestamp = "[${GridConsoleLogic.formatDisplayTimestamp(entry.timestamp, locale = Locale.GERMANY)}]"
        val rowMatcher = hasAnyAncestor(hasTestTag("grid_console_log_row_${entry.id}"))
        var activeConfig by mutableStateOf(Configuration(app.resources.configuration).apply { setLocale(Locale.US) })

        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides activeConfig) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.fillMaxSize()) {
                        GridConsoleScreen(host = host)
                    }
                }
            }
        }

        val _ = composeRule.onNode(hasText(expectedUsTimestamp) and rowMatcher).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("ERROR").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("CAPS_FAIL").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Seed cap failed after 3 retries", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("attempt=3", substring = true).assertIsDisplayed()

        activeConfig = Configuration(app.resources.configuration).apply { setLocale(Locale.GERMANY) }
        composeRule.waitForIdle()
        val _ = composeRule.onNode(hasText(expectedDeTimestamp) and rowMatcher).assertIsDisplayed()

        // Clear all logs -> NO_LOGS structured empty state heading & message without CLEAR FILTER CTA.
        val _ = composeRule.onNodeWithTag("grid_console_clear_button").performClick()
        val _ = composeRule.onNodeWithText("No Telemetry Logs").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_console_empty").assertIsDisplayed()
        composeRule.onNodeWithTag("grid_console_clear_filter_button").assertDoesNotExist()
    }

    @Test
    fun swissGridSeverityChipsRenderAsHairlineTabsWithoutBoxedBorders() {
        val host = app.host
        val _ = host.errorRecoveryManager.logTelemetry("NET", "CONNECTED", "Circuit ready")
        val _ = host.errorRecoveryManager.logTelemetry("NET", "RETRY_UDP", "Retrying packet")
        val _ = host.errorRecoveryManager.logTelemetry("ERROR", "CAPS_FAIL", "Seed cap failed")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.SWISS) {
                Box(Modifier.fillMaxSize()) {
                    GridConsoleScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val chipTags = listOf(
            "grid_console_entries_counter",
            "grid_console_info_counter",
            "grid_console_warn_counter",
            "grid_console_errors_counter",
        )
        for (tag in chipTags) {
            val node = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertIsOn()
                .fetchSemanticsNode()
            assertEquals("$tag must expose Role.Checkbox in Swiss Grid", Role.Checkbox, node.config.getOrNull(SemanticsProperties.Role))
            val modifiers = node.layoutInfo.getModifierInfo().map { it.modifier.toString() }
            assertFalse(
                "$tag must not render a 4-sided BorderModifierNodeElement in Swiss Grid: $modifiers",
                modifiers.any { it.contains("BorderModifierNodeElement") },
            )
        }

        val _ = composeRule.onNodeWithTag("grid_console_info_counter").performClick()
        val _ = composeRule.onNodeWithTag("grid_console_info_counter").assertIsOff()
        val _ = composeRule.onNodeWithTag("grid_console_entries_counter").assertIsOff()

        val _ = composeRule.onNodeWithTag("grid_console_entries_counter").performClick()
        val _ = composeRule.onNodeWithTag("grid_console_entries_counter").assertIsOn()
        val _ = composeRule.onNodeWithTag("grid_console_info_counter").assertIsOn()
    }
}

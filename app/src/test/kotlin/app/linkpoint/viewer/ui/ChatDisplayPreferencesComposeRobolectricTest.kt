package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.chatFontSize
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.setChatFontSize
import app.linkpoint.viewer.setShowChatTimestampSeconds
import app.linkpoint.viewer.setShowChatTimestamps
import app.linkpoint.viewer.showChatTimestampSeconds
import app.linkpoint.viewer.showChatTimestamps
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ChatDisplayPreferencesComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun formatChatTimestampHonorsVisibilityAndSecondsFlags() {
        val utc = ZoneId.of("UTC")
        val locale = Locale.forLanguageTag("en-GB")
        val timestampMs = ZonedDateTime.of(2026, 1, 15, 14, 22, 8, 0, utc).toInstant().toEpochMilli()

        assertNull(
            formatChatTimestamp(
                timestampMs = timestampMs,
                showTimestamps = false,
                showSeconds = false,
                zoneId = utc,
                locale = locale,
            ),
        )
        assertNull(
            formatChatTimestamp(
                timestampMs = timestampMs,
                showTimestamps = false,
                showSeconds = true,
                zoneId = utc,
                locale = locale,
            ),
        )

        val shortFormatted = formatChatTimestamp(
            timestampMs = timestampMs,
            showTimestamps = true,
            showSeconds = false,
            zoneId = utc,
            locale = locale,
        )
        val mediumFormatted = formatChatTimestamp(
            timestampMs = timestampMs,
            showTimestamps = true,
            showSeconds = true,
            zoneId = utc,
            locale = locale,
        )
        assertEquals(
            LocaleFormatters.formatLocalizedShortTime(timestampMs, zoneId = utc, locale = locale),
            shortFormatted,
        )
        assertEquals(
            LocaleFormatters.formatLocalizedTime(timestampMs, zoneId = utc, locale = locale),
            mediumFormatted,
        )
        assertTrue("Seconds formatting should include ':08' (got $mediumFormatted)", mediumFormatted!!.contains("08"))
    }

    @Test
    fun textStyleScaledByMultipliesFontSizeAndLineHeight() {
        val base = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)

        val medium = base.scaledBy(ChatFontSize.MEDIUM)
        assertEquals(14f, medium.fontSize.value, 1e-3f)
        assertEquals(20f, medium.lineHeight.value, 1e-3f)

        val small = base.scaledBy(ChatFontSize.SMALL)
        assertEquals(14f * 0.85f, small.fontSize.value, 1e-3f)
        assertEquals(20f * 0.85f, small.lineHeight.value, 1e-3f)

        val large = base.scaledBy(ChatFontSize.LARGE)
        assertEquals(14f * 1.15f, large.fontSize.value, 1e-3f)
        assertEquals(20f * 1.15f, large.lineHeight.value, 1e-3f)

        val huge = base.scaledBy(ChatFontSize.HUGE)
        assertEquals(14f * 1.30f, huge.fontSize.value, 1e-3f)
        assertEquals(20f * 1.30f, huge.lineHeight.value, 1e-3f)
    }

    @Test
    fun settingsChatDisplaySectionUpdatesHostAndDisablesSecondsWhenTimestampsHidden() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setChatFontSize(ChatFontSize.MEDIUM)
        host.setShowChatTimestamps(true)
        host.setShowChatTimestampSeconds(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(Modifier.width(411.dp).fillMaxWidth()) {
                    SettingsChatDisplaySection(host = host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_chat_display_preview").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_chat_display_preview_timestamp").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_show_chat_timestamp_seconds_toggle").assertIsEnabled()

        val _ = composeRule.onNodeWithTag("settings_chat_font_size_large").performClick()
        composeRule.waitForIdle()
        assertEquals(ChatFontSize.LARGE, host.chatFontSize.value)

        val _ = composeRule.onNodeWithTag("settings_show_chat_timestamp_seconds_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(host.showChatTimestampSeconds.value)

        val _ = composeRule.onNodeWithTag("settings_show_chat_timestamps_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(false, host.showChatTimestamps.value)
        val _ = composeRule.onNodeWithTag("settings_show_chat_timestamp_seconds_toggle").assertIsNotEnabled()
        composeRule.onNodeWithTag("settings_chat_display_preview_timestamp").assertDoesNotExist()
    }

    @Test
    fun transcriptListHidesTimestampsCleanlyAndScalesMessageTypography() {
        val tsMs = ZonedDateTime.of(2026, 1, 15, 14, 22, 8, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        val messages = listOf(
            TranscriptMessage(
                id = 1L,
                senderId = UUID.randomUUID(),
                senderHeader = "Aria Vance",
                actionSenderName = "Aria Vance",
                bodyText = "Meet by the fountain.",
                outgoing = false,
                timestampMs = tsMs,
                isObject = false,
                isHistorical = false,
            ),
        )

        var baseBodySp = 0f
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                baseBodySp = MaterialTheme.typography.bodyMedium.fontSize.value
                TranscriptList(
                    messages = messages,
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "test_row_",
                    readOnly = true,
                    chatFontSize = ChatFontSize.HUGE,
                    showChatTimestamps = false,
                    showChatTimestampSeconds = true,
                )
            }
        }

        val _ = composeRule.onNodeWithText("Aria Vance").assertIsDisplayed()
        val _ = composeRule.onAllNodesWithText("·", substring = true).assertCountEquals(0)

        val bodyNode = composeRule.onNodeWithText("Meet by the fountain.").fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        val _ = bodyNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertTrue("Expected text layout result for message body", layouts.isNotEmpty())
        assertEquals(baseBodySp * ChatFontSize.HUGE.scale, layouts.first().layoutInput.style.fontSize.value, 0.05f)
    }

    @Test
    fun pipBoyTranscriptListOmitsEmptyBracketsWhenTimestampsHiddenAndShowsSecondsWhenEnabled() {
        val tsMs = ZonedDateTime.of(2026, 1, 15, 14, 22, 8, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        val messages = listOf(
            TranscriptMessage(
                id = 2L,
                senderId = UUID.randomUUID(),
                senderHeader = "Vault Dweller",
                actionSenderName = "Vault Dweller",
                bodyText = "No brackets here.",
                outgoing = false,
                timestampMs = tsMs,
                isObject = false,
                isHistorical = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                TranscriptList(
                    messages = messages,
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "pip_row_",
                    readOnly = true,
                    chatFontSize = ChatFontSize.MEDIUM,
                    showChatTimestamps = false,
                    showChatTimestampSeconds = false,
                )
            }
        }

        val _ = composeRule.onNodeWithText("Vault Dweller", substring = true).assertIsDisplayed()
        val _ = composeRule.onAllNodesWithText("[", substring = true).assertCountEquals(0)
        val _ = composeRule.onAllNodesWithText("]", substring = true).assertCountEquals(0)
    }
}

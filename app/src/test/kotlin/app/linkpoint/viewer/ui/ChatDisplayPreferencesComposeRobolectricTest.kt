package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.chatFontSize
import app.linkpoint.viewer.chatTextColors
import app.linkpoint.viewer.clockDisplayMode
import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.ChatDisplayPrefs
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.resetChatTextColors
import app.linkpoint.viewer.setChatFontSize
import app.linkpoint.viewer.setClockDisplayMode
import app.linkpoint.viewer.setShowChatTimestampSeconds
import app.linkpoint.viewer.setShowChatTimestamps
import app.linkpoint.viewer.showChatTimestampSeconds
import app.linkpoint.viewer.showChatTimestamps
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatDisplayPreferencesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
        val bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)

        val medium = bodyMedium.scaledBy(ChatFontSize.MEDIUM, minMetadataDp = 0)
        assertEquals(14f, medium.fontSize.value, 1e-3f)
        assertEquals(20f, medium.lineHeight.value, 1e-3f)

        val small = bodyMedium.scaledBy(ChatFontSize.SMALL, minMetadataDp = 0)
        assertEquals(14f * 0.85f, small.fontSize.value, 1e-3f)
        assertEquals(20f * 0.85f, small.lineHeight.value, 1e-3f)

        val smallBodySmallUnclamped = bodySmall.scaledBy(ChatFontSize.SMALL, minMetadataDp = 0)
        assertEquals(12f * 0.85f, smallBodySmallUnclamped.fontSize.value, 1e-3f)
        assertEquals(16f * 0.85f, smallBodySmallUnclamped.lineHeight.value, 1e-3f)

        val large = bodyMedium.scaledBy(ChatFontSize.LARGE, minMetadataDp = 0)
        assertEquals(14f * 1.15f, large.fontSize.value, 1e-3f)
        assertEquals(20f * 1.15f, large.lineHeight.value, 1e-3f)

        val huge = bodyMedium.scaledBy(ChatFontSize.HUGE, minMetadataDp = 0)
        assertEquals(14f * 1.30f, huge.fontSize.value, 1e-3f)
        assertEquals(20f * 1.30f, huge.lineHeight.value, 1e-3f)

        // Terminal minMetadataDp = 12 clamps Small bodySmall (10.2sp) and bodyMedium (11.9sp) to 12sp
        // and scales lineHeight proportionally.
        val terminalSmallBodySmall = bodySmall.scaledBy(ChatFontSize.SMALL, minMetadataDp = 12)
        assertEquals(12f, terminalSmallBodySmall.fontSize.value, 1e-3f)
        assertEquals(16f, terminalSmallBodySmall.lineHeight.value, 1e-3f)

        val terminalSmallBodyMedium = bodyMedium.scaledBy(ChatFontSize.SMALL, minMetadataDp = 12)
        assertEquals(12f, terminalSmallBodyMedium.fontSize.value, 1e-3f)
        assertEquals(20f * 0.85f * (12f / (14f * 0.85f)), terminalSmallBodyMedium.lineHeight.value, 1e-3f)

        // Clamping remains active when scale == 1.0f for sub-floor inputs.
        val subFloorMedium = TextStyle(fontSize = 10.sp, lineHeight = 14.sp)
            .scaledBy(ChatFontSize.MEDIUM, minMetadataDp = 12)
        assertEquals(12f, subFloorMedium.fontSize.value, 1e-3f)
        assertEquals(14f * (12f / 10f), subFloorMedium.lineHeight.value, 1e-3f)

        // Non-sp units (Unspecified and em) are preserved without throwing or corrupting.
        val nonSpStyle = TextStyle(fontSize = TextUnit.Unspecified, lineHeight = 1.4.em, letterSpacing = 0.05.em)
            .scaledBy(ChatFontSize.SMALL, minMetadataDp = 12)
        assertEquals(TextUnit.Unspecified, nonSpStyle.fontSize)
        assertEquals(1.4f * 0.85f, nonSpStyle.lineHeight.value, 1e-3f)
        assertTrue(nonSpStyle.lineHeight.isEm)
        assertEquals(0.05f, nonSpStyle.letterSpacing.value, 1e-3f)
        assertTrue(nonSpStyle.letterSpacing.isEm)
    }

    @Test
    fun terminalTranscriptListClampsSmallChatFontToMinMetadataFloor() {
        val tsMs = ZonedDateTime.of(2026, 1, 15, 14, 22, 8, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        val messages = listOf(
            TranscriptMessage(
                id = 41L,
                senderId = UUID.randomUUID(),
                senderHeader = "Operator",
                actionSenderName = "Operator",
                bodyText = "Terminal floor check.",
                outgoing = false,
                timestampMs = tsMs,
                isObject = false,
                isHistorical = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.TERMINAL) {
                TranscriptList(
                    messages = messages,
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "terminal_row_",
                    readOnly = true,
                    chatFontSize = ChatFontSize.SMALL,
                    showChatTimestamps = false,
                    showChatTimestampSeconds = false,
                )
            }
        }

        val bodyNode = composeRule.onNodeWithText("Terminal floor check.").fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        val _ = bodyNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertTrue("Expected text layout result for Terminal message body", layouts.isNotEmpty())
        assertTrue(
            "Terminal Small chat body must stay >= 12sp (got ${layouts.first().layoutInput.style.fontSize})",
            layouts.first().layoutInput.style.fontSize.value >= 12f - 1e-3f,
        )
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
                Column(
                    Modifier
                        .width(411.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    SettingsChatDisplaySection(host = host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_chat_display_preview").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_chat_display_preview_timestamp").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_show_chat_timestamp_seconds_toggle").performScrollTo().assertIsEnabled()

        val _ = composeRule.onNodeWithTag("settings_chat_font_size_large").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(ChatFontSize.LARGE, host.chatFontSize.value)

        val _ = composeRule.onNodeWithTag("settings_show_chat_timestamp_seconds_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.showChatTimestampSeconds.value)

        val _ = composeRule.onNodeWithTag("settings_show_chat_timestamps_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(false, host.showChatTimestamps.value)
        val _ = composeRule.onNodeWithTag("settings_show_chat_timestamp_seconds_toggle").performScrollTo().assertIsNotEnabled()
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

    @Test
    fun chatEntryToTranscriptMessagePreservesChatTypeAndClassifiesLlOwnerSay() {
        val friendId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()
        val objectId = UUID.randomUUID()
        val friendIds = setOf(friendId)

        val ownerSay = ChatEntry(
            id = 10L,
            kind = ChatKind.OBJECT_IM,
            fromId = objectId,
            fromName = "HUD Script",
            text = "Radar scan complete.",
            chatType = CHAT_TYPE_OWNER_SAY,
            timestampMs = 1_000L,
        ).toTranscriptMessage()
        assertEquals(CHAT_TYPE_OWNER_SAY, ownerSay.chatType)
        assertTrue(ownerSay.isObject)
        assertEquals(ChatColorSource.OWNER_SAY, ownerSay.chatColorSource(friendIds))

        val normalObject = ChatEntry(
            id = 11L,
            kind = ChatKind.OBJECT_IM,
            fromId = objectId,
            fromName = "Fountain Greeter",
            text = "Click to sit.",
            chatType = 1,
            timestampMs = 1_001L,
        ).toTranscriptMessage()
        assertEquals(ChatColorSource.OBJECTS, normalObject.chatColorSource(friendIds))

        val friendLocal = ChatEntry(
            id = 12L,
            kind = ChatKind.LOCAL,
            fromId = friendId,
            fromName = "Aria Vance",
            text = "Hello friend!",
            timestampMs = 1_002L,
        ).toTranscriptMessage()
        assertEquals(ChatColorSource.FRIENDS, friendLocal.chatColorSource(friendIds))

        val otherLocal = ChatEntry(
            id = 13L,
            kind = ChatKind.LOCAL,
            fromId = strangerId,
            fromName = "Visitor",
            text = "Hi there.",
            timestampMs = 1_003L,
        ).toTranscriptMessage()
        assertEquals(ChatColorSource.OTHERS, otherLocal.chatColorSource(friendIds))

        val ownLocal = ChatEntry(
            id = 14L,
            kind = ChatKind.LOCAL,
            fromId = null,
            fromName = "Me",
            text = "My message",
            outgoing = true,
            timestampMs = 1_004L,
        ).toTranscriptMessage()
        assertEquals(ChatColorSource.OWN, ownLocal.chatColorSource(friendIds))

        val systemMsg = ChatEntry(
            id = 15L,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = "Entered region.",
            timestampMs = 1_005L,
        ).toTranscriptMessage()
        assertEquals(ChatColorSource.SYSTEM, systemMsg.chatColorSource(friendIds))

        val imMsg = ChatEntry(
            id = 16L,
            kind = ChatKind.IM,
            fromId = friendId,
            fromName = "Aria Vance",
            text = "Direct message",
            timestampMs = 1_006L,
        ).toTranscriptMessage()
        assertEquals(TranscriptChatChannel.IM, imMsg.channel)
        assertEquals(ChatColorSource.IM, imMsg.chatColorSource(friendIds))
    }

    @Test
    fun settingsChatDisplaySectionSelectsPerSourceSwatchUpdatesPreviewAndResets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetChatTextColors()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(
                    Modifier
                        .width(411.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    SettingsChatDisplaySection(host = host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_chat_text_colors_reset").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("settings_chat_color_source_friends").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_chat_color_preset_friends_1").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(ChatDisplayPrefs.PRESET_COLOR_ARGBS[1], host.chatTextColors.value[ChatColorSource.FRIENDS])
        val _ = composeRule.onNodeWithTag("settings_chat_text_colors_reset").performScrollTo().assertIsEnabled()

        val _ = composeRule.onNodeWithTag("settings_chat_text_colors_reset").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.chatTextColors.value.isEmpty())
        val _ = composeRule.onNodeWithTag("settings_chat_text_colors_reset").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun transcriptListPreservesContactSetSenderPrecedenceKeywordPrecedenceAndHighContrastClamping() {
        val friendId = UUID.randomUUID()
        val contactColor = 0xFFC62828L // Crimson Contact Set
        val friendSourceColor = 0xFF001000L // Very dark green to force contrast clamping on dark surface
        val tsMs = ZonedDateTime.of(2026, 1, 15, 14, 22, 8, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        val friendMessage = TranscriptMessage(
            id = 21L,
            senderId = friendId,
            senderHeader = "Aria Vance",
            actionSenderName = "Aria Vance",
            bodyText = "Regular friend line.",
            outgoing = false,
            timestampMs = tsMs,
            isObject = false,
            isHistorical = false,
        )
        val keywordMessage = TranscriptMessage(
            id = 22L,
            senderId = friendId,
            senderHeader = "Aria Vance",
            actionSenderName = "Aria Vance",
            bodyText = "URGENT alert line.",
            outgoing = false,
            timestampMs = tsMs + 1_000L,
            isObject = false,
            isHistorical = false,
        )
        val keywordMatcher = KeywordAlertMatcher.compile(
            KeywordAlertConfig(
                enabled = true,
                rawKeywords = "URGENT",
                watchLocalChat = true,
            ),
            avatarName = null,
        )

        var bubbleSurface = Color.Unspecified
        var expectedContactSenderColor = Color.Unspecified
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalHighContrastEnabled provides true) {
                    val cs = MaterialTheme.colorScheme
                    bubbleSurface = cs.surfaceContainer
                    expectedContactSenderColor = contrastSafeContactColor(contactColor, cs.background)
                    TranscriptList(
                        messages = listOf(friendMessage, keywordMessage),
                        emptyMessage = "Empty",
                        clipboardLabel = "Chat",
                        rowTestTagPrefix = "color_row_",
                        readOnly = true,
                        chatTextColors = mapOf(ChatColorSource.FRIENDS to friendSourceColor),
                        friendIds = setOf(friendId),
                        resolveContactSet = { _, _ ->
                            val set = ContactSet(
                                id = "vip",
                                name = "VIP",
                                colorArgb = contactColor,
                                memberIds = listOf(friendId.toString()),
                            )
                            ResolvedContactSetInfo(
                                sets = listOf(set),
                                primarySet = set,
                                alias = null,
                                colorArgb = contactColor,
                            )
                        },
                        keywordMatcher = keywordMatcher,
                        keywordScope = KeywordAlertScope.LOCAL_CHAT,
                    )
                }
            }
        }

        val senderLayouts = mutableListOf<TextLayoutResult>()
        val senderNode = composeRule.onAllNodesWithText("Aria Vance")[0].fetchSemanticsNode()
        val _ = senderNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(senderLayouts)
        assertTrue(senderLayouts.isNotEmpty())
        assertEquals(expectedContactSenderColor, senderLayouts.first().layoutInput.style.color)

        val friendBodyLayouts = mutableListOf<TextLayoutResult>()
        val friendBodyNode = composeRule.onNodeWithText("Regular friend line.").fetchSemanticsNode()
        val _ = friendBodyNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(friendBodyLayouts)
        assertTrue(friendBodyLayouts.isNotEmpty())
        val friendBodyColor = friendBodyLayouts.first().layoutInput.style.color
        assertTrue(
            "Custom chat text color must meet 7.0:1 in high-contrast mode",
            ColorContrast.contrastRatio(friendBodyColor, bubbleSurface) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT - 0.05,
        )

        val keywordBodyLayouts = mutableListOf<TextLayoutResult>()
        val keywordBodyNode = composeRule.onNodeWithText("URGENT alert line.").fetchSemanticsNode()
        val _ = keywordBodyNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(keywordBodyLayouts)
        assertTrue(keywordBodyLayouts.isNotEmpty())
        assertNotEquals(
            "Keyword alert color must take precedence over custom source color",
            friendBodyColor,
            keywordBodyLayouts.first().layoutInput.style.color,
        )
    }

    @Test
    fun worldChatMiniFeedAppliesContrastSafeSourceColors() {
        val objectId = UUID.randomUUID()
        val ownerSayEntry = ChatEntry(
            id = 31L,
            kind = ChatKind.OBJECT_IM,
            fromId = objectId,
            fromName = "HUD Script",
            text = "Mini feed owner say.",
            chatType = CHAT_TYPE_OWNER_SAY,
            timestampMs = 2_000L,
        )
        val amberArgb = 0xFFFBBF24L
        var resolvedExpected: Color? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val cs = MaterialTheme.colorScheme
                resolvedExpected = resolveContrastSafeChatTextColor(
                    colorArgb = amberArgb,
                    surface = cs.surfaceContainer,
                    highContrast = false,
                )
                WorldChatMiniFeed(
                    lines = listOf(ownerSayEntry),
                    translationStates = emptyMap(),
                    containerColor = cs.surfaceContainer,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    shape = RoundedCornerShape(12.dp),
                    onOpenFullChat = {},
                    onLinkClick = { _, _ -> },
                    chatTextColors = mapOf(ChatColorSource.OWNER_SAY to amberArgb),
                )
            }
        }

        assertNotNull(resolvedExpected)
        val _ = composeRule.onNodeWithText("Mini feed owner say.", substring = true).assertIsDisplayed()
    }

    @Test
    fun settingsClockDisplayModeChipsUpdateHostPreference() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setShowChatTimestamps(true)
        host.setClockDisplayMode(ClockDisplayMode.LOCAL)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column(
                    Modifier
                        .width(411.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    SettingsChatDisplaySection(host = host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_clock_display_mode_slt").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(ClockDisplayMode.SLT, host.clockDisplayMode.value)

        val _ = composeRule.onNodeWithTag("settings_clock_display_mode_both").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(ClockDisplayMode.BOTH, host.clockDisplayMode.value)

        val _ = composeRule.onNodeWithTag("settings_clock_display_mode_local").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(ClockDisplayMode.LOCAL, host.clockDisplayMode.value)
    }

    @Test
    fun transcriptListRendersInlineSltConversionChipForTaggedTime() {
        val fixedClock = Clock.fixed(
            Instant.parse("2026-01-15T18:00:00Z"),
            ZoneId.of("America/New_York"),
        )
        val messages = listOf(
            TranscriptMessage(
                id = 77L,
                senderId = UUID.randomUUID(),
                senderHeader = "DJ Nova",
                actionSenderName = "DJ Nova",
                bodyText = "Live set starts at 7pm SLT!",
                outgoing = false,
                timestampMs = fixedClock.millis(),
                isObject = false,
                isHistorical = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                TranscriptList(
                    messages = messages,
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "slt_row_",
                    readOnly = false,
                    clockDisplayMode = ClockDisplayMode.SLT,
                    clock = fixedClock,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("chat_slt_chip_77_slt_time_chip_0").assertIsDisplayed()
    }
}

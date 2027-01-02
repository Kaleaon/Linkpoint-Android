package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatRangeTypographyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSocialR.string.social_chat_focus_camera
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun whisperAppliesItalicWhilePreservingMetricsAndColor() {
        val base = TextStyle(
            color = Color(0xFFE3E2E6),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Normal,
            fontStyle = FontStyle.Normal,
            fontFamily = FontFamily.SansSerif,
        )

        val styled = base.withChatRangeTypography(
            chatType = TRANSCRIPT_CHAT_TYPE_WHISPER,
            channel = TranscriptChatChannel.LOCAL,
            isSystem = false,
            dyslexiaReadingModeEnabled = false,
        )

        assertEquals(FontStyle.Italic, styled.fontStyle)
        assertEquals(base.fontWeight, styled.fontWeight)
        assertEquals(base.fontFamily, styled.fontFamily)
        assertEquals(base.fontSize, styled.fontSize)
        assertEquals(base.lineHeight, styled.lineHeight)
        assertEquals(base.color, styled.color)
    }

    @Test
    fun sayLeavesStyleUnchanged() {
        val base = TextStyle(
            color = Color(0xFFE3E2E6),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Normal,
            fontStyle = FontStyle.Normal,
            fontFamily = FontFamily.SansSerif,
        )

        val styled = base.withChatRangeTypography(
            chatType = 1,
            channel = TranscriptChatChannel.LOCAL,
            isSystem = false,
            dyslexiaReadingModeEnabled = false,
        )

        assertEquals(base, styled)
    }

    @Test
    fun shoutAppliesBoldWhilePreservingMetricsAndColor() {
        val base = TextStyle(
            color = Color(0xFFE3E2E6),
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Normal,
            fontStyle = FontStyle.Normal,
            fontFamily = FontFamily.SansSerif,
        )

        val styled = base.withChatRangeTypography(
            chatType = TRANSCRIPT_CHAT_TYPE_SHOUT,
            channel = TranscriptChatChannel.LOCAL,
            isSystem = false,
            dyslexiaReadingModeEnabled = false,
        )

        assertEquals(FontWeight.Bold, styled.fontWeight)
        assertEquals(base.fontStyle, styled.fontStyle)
        assertEquals(base.fontFamily, styled.fontFamily)
        assertEquals(base.fontSize, styled.fontSize)
        assertEquals(base.lineHeight, styled.lineHeight)
        assertEquals(base.color, styled.color)
    }

    @Test
    fun nonLocalChannelsIgnoreWhisperAndShoutRangeTypography() {
        val base = TextStyle(
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal,
            fontStyle = FontStyle.Normal,
        )

        for (channel in listOf(TranscriptChatChannel.IM, TranscriptChatChannel.GROUP)) {
            assertEquals(
                base,
                base.withChatRangeTypography(
                    chatType = TRANSCRIPT_CHAT_TYPE_WHISPER,
                    channel = channel,
                ),
            )
            assertEquals(
                base,
                base.withChatRangeTypography(
                    chatType = TRANSCRIPT_CHAT_TYPE_SHOUT,
                    channel = channel,
                ),
            )
        }
    }

    @Test
    fun systemMessagesAndOwnerSayIgnoreRangeTypography() {
        val base = TextStyle(
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal,
            fontStyle = FontStyle.Normal,
        )

        assertEquals(
            base,
            base.withChatRangeTypography(
                chatType = TRANSCRIPT_CHAT_TYPE_WHISPER,
                channel = TranscriptChatChannel.LOCAL,
                isSystem = true,
            ),
        )
        assertEquals(
            base,
            base.withChatRangeTypography(
                chatType = TRANSCRIPT_CHAT_TYPE_SHOUT,
                channel = TranscriptChatChannel.LOCAL,
                isSystem = true,
            ),
        )
        assertEquals(
            base,
            base.withChatRangeTypography(
                chatType = 8, // OwnerSay
                channel = TranscriptChatChannel.LOCAL,
                isSystem = false,
            ),
        )
    }

    @Test
    fun dyslexiaReadingModeSkipsWhisperItalicsWhileKeepingShoutBold() {
        val base = TextStyle(
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal,
            fontStyle = FontStyle.Normal,
        )

        val whisper = base.withChatRangeTypography(
            chatType = TRANSCRIPT_CHAT_TYPE_WHISPER,
            channel = TranscriptChatChannel.LOCAL,
            dyslexiaReadingModeEnabled = true,
        )
        val shout = base.withChatRangeTypography(
            chatType = TRANSCRIPT_CHAT_TYPE_SHOUT,
            channel = TranscriptChatChannel.LOCAL,
            dyslexiaReadingModeEnabled = true,
        )

        assertEquals(FontStyle.Normal, whisper.fontStyle)
        assertEquals(base, whisper)
        assertEquals(FontWeight.Bold, shout.fontWeight)
    }

    @Test
    fun monospaceFontFamilyIsPreservedForPipBoyWhisperAndShout() {
        val monoBase = TextStyle(
            color = Color(0xFF4EDEA3),
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Normal,
            fontStyle = FontStyle.Normal,
            fontFamily = FontFamily.Monospace,
        )

        val whisper = monoBase.withChatRangeTypography(chatType = TRANSCRIPT_CHAT_TYPE_WHISPER)
        val shout = monoBase.withChatRangeTypography(chatType = TRANSCRIPT_CHAT_TYPE_SHOUT)

        assertEquals(FontFamily.Monospace, whisper.fontFamily)
        assertEquals(FontStyle.Italic, whisper.fontStyle)
        assertEquals(FontFamily.Monospace, shout.fontFamily)
        assertEquals(FontWeight.Bold, shout.fontWeight)
    }

    @Test
    fun accessibleControlsFormatChatBodyTextKeepsTalkBackPrefixesUnchanged() {
        val senderId = UUID(0L, 42L)
        val whisper = ChatEntry(
            id = 1L,
            kind = ChatKind.LOCAL,
            fromId = senderId,
            fromName = "Alice Resident",
            text = "Meet me by the west bridge.",
            chatType = TRANSCRIPT_CHAT_TYPE_WHISPER,
            timestampMs = 1_000L,
        )
        val say = whisper.copy(id = 2L, chatType = 1, text = "Heading toward the plaza.")
        val shout = whisper.copy(id = 3L, chatType = TRANSCRIPT_CHAT_TYPE_SHOUT, text = "Event doors are open!")

        assertEquals("(whispers) Meet me by the west bridge.", AccessibleControlsDefaults.formatChatBodyText(whisper))
        assertEquals("Heading toward the plaza.", AccessibleControlsDefaults.formatChatBodyText(say))
        assertEquals("(shouts) Event doors are open!", AccessibleControlsDefaults.formatChatBodyText(shout))
    }

    @Test
    fun worldChatMiniFeedAppliesItalicWhisperAndBoldShoutToLocalEntries() {
        val senderId = UUID(0L, 100L)
        val lines = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Alice Resident",
                text = "Meet me by the west bridge.",
                chatType = TRANSCRIPT_CHAT_TYPE_WHISPER,
                timestampMs = 1_000L,
            ),
            ChatEntry(
                id = 2L,
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Grid Guide",
                text = "Parcel audio is online.",
                chatType = 1,
                timestampMs = 2_000L,
            ),
            ChatEntry(
                id = 3L,
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Marcus Thorne",
                text = "Event doors are open!",
                chatType = TRANSCRIPT_CHAT_TYPE_SHOUT,
                timestampMs = 3_000L,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldChatMiniFeed(
                    lines = lines,
                    translationStates = emptyMap(),
                    containerColor = Color(0xFF1F1F23),
                    border = null,
                    shape = RoundedCornerShape(12.dp),
                    onOpenFullChat = {},
                    onLinkClick = { _, _ -> },
                )
            }
        }

        val whisperLayouts = mutableListOf<TextLayoutResult>()
        val whisperInvoked = composeRule
            .onNodeWithText("Meet me by the west bridge.", substring = true, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(whisperLayouts) == true
        assertTrue("Expected text layout result for whisper line", whisperInvoked && whisperLayouts.isNotEmpty())
        assertEquals(FontStyle.Italic, whisperLayouts.first().layoutInput.style.fontStyle)

        val sayLayouts = mutableListOf<TextLayoutResult>()
        val sayInvoked = composeRule
            .onNodeWithText("Parcel audio is online.", substring = true, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(sayLayouts) == true
        assertTrue("Expected text layout result for say line", sayInvoked && sayLayouts.isNotEmpty())
        assertNotEquals(FontStyle.Italic, sayLayouts.first().layoutInput.style.fontStyle)
        assertNotEquals(FontWeight.Bold, sayLayouts.first().layoutInput.style.fontWeight)

        val shoutLayouts = mutableListOf<TextLayoutResult>()
        val shoutInvoked = composeRule
            .onNodeWithText("Event doors are open!", substring = true, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(shoutLayouts) == true
        assertTrue("Expected text layout result for shout line", shoutInvoked && shoutLayouts.isNotEmpty())
        assertEquals(FontWeight.Bold, shoutLayouts.first().layoutInput.style.fontWeight)
    }

    @Test
    fun nearbyChatOverlayStripAppliesRangeSpansToLocalToastBodyAndRespectsDyslexiaMode() {
        val senderId = UUID(0L, 200L)
        val whisperEntry = ChatEntry(
            id = 11L,
            kind = ChatKind.LOCAL,
            fromId = senderId,
            fromName = "Alice Resident",
            text = "Quiet note",
            chatType = TRANSCRIPT_CHAT_TYPE_WHISPER,
            timestampMs = 1_000L,
        )
        val shoutEntry = ChatEntry(
            id = 12L,
            kind = ChatKind.LOCAL,
            fromId = senderId,
            fromName = "Marcus Thorne",
            text = "Loud announcement",
            chatType = TRANSCRIPT_CHAT_TYPE_SHOUT,
            timestampMs = 2_000L,
        )
        val toasts = listOf(
            NearbyChatToastItem(entry = whisperEntry, expiresAtMs = 10_000L),
            NearbyChatToastItem(entry = shoutEntry, expiresAtMs = 12_000L),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDyslexiaReadingModeEnabled provides false) {
                    NearbyChatOverlayStrip(
                        toasts = toasts,
                        translationStates = emptyMap(),
                        privacyShieldActive = false,
                        shape = RoundedCornerShape(12.dp),
                        onTapToast = {},
                    )
                }
            }
        }

        val whisperText = composeRule
            .onNodeWithTag("world_chat_toast_item_11")
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .single()
        assertTrue(
            "Whisper toast body span should be italic while sender stays upright",
            whisperText.spanStyles.any { it.item.fontStyle == FontStyle.Italic },
        )
        assertEquals(
            FontWeight.SemiBold,
            whisperText.spanStyles.first().item.fontWeight,
        )
        assertNotEquals(
            FontStyle.Italic,
            whisperText.spanStyles.first().item.fontStyle,
        )

        val shoutText = composeRule
            .onNodeWithTag("world_chat_toast_item_12")
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .single()
        assertTrue(
            "Shout toast body span should be bold",
            shoutText.spanStyles.any { it.item.fontWeight == FontWeight.Bold },
        )
    }

    @Test
    fun nearbyChatOverlayStripOmitsWhisperItalicsUnderDyslexiaModeAndPrivacyShield() {
        val senderId = UUID(0L, 201L)
        val whisperEntry = ChatEntry(
            id = 21L,
            kind = ChatKind.LOCAL,
            fromId = senderId,
            fromName = "Alice Resident",
            text = "Quiet note",
            chatType = TRANSCRIPT_CHAT_TYPE_WHISPER,
            timestampMs = 1_000L,
        )
        val toasts = listOf(NearbyChatToastItem(entry = whisperEntry, expiresAtMs = 10_000L))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDyslexiaReadingModeEnabled provides true) {
                    NearbyChatOverlayStrip(
                        toasts = toasts,
                        translationStates = emptyMap(),
                        privacyShieldActive = false,
                        shape = RoundedCornerShape(12.dp),
                        onTapToast = {},
                    )
                }
            }
        }

        val whisperText = composeRule
            .onNodeWithTag("world_chat_toast_item_21")
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .single()
        assertTrue(
            "Dyslexia reading mode should keep whisper toast upright",
            whisperText.spanStyles.none { it.item.fontStyle == FontStyle.Italic },
        )
    }

    @Test
    fun nearbyChatOverlayStripOmitsShoutBoldWhenPrivacyShieldIsActive() {
        val senderId = UUID(0L, 202L)
        val shoutEntry = ChatEntry(
            id = 22L,
            kind = ChatKind.LOCAL,
            fromId = senderId,
            fromName = "Marcus Thorne",
            text = "Secret shout",
            chatType = TRANSCRIPT_CHAT_TYPE_SHOUT,
            timestampMs = 1_000L,
        )
        val toasts = listOf(NearbyChatToastItem(entry = shoutEntry, expiresAtMs = 10_000L))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NearbyChatOverlayStrip(
                    toasts = toasts,
                    translationStates = emptyMap(),
                    privacyShieldActive = true,
                    shape = RoundedCornerShape(12.dp),
                    onTapToast = {},
                )
            }
        }

        val redactedText = composeRule
            .onNodeWithTag("world_chat_toast_item_22")
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .single()
        assertTrue(
            "Privacy shield redacted toast should not leak shout bold styling",
            redactedText.spanStyles.none { it.item.fontWeight == FontWeight.Bold },
        )
    }
}

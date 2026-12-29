package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chatFontSize
import app.linkpoint.viewer.chatTextColors
import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.ChatDisplayPrefs
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.showChatTimestampSeconds
import app.linkpoint.viewer.showChatTimestamps
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.clampMetadataFontSize
import app.linkpoint.viewer.theme.clampMetadataLineHeight
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

/** Wire `ChatFromSimulator` `ChatType` value for `llOwnerSay` messages. */
internal const val CHAT_TYPE_OWNER_SAY: Int = 8

/** Snapshot of independent chat display preferences collected from [ViewerHost]. */
@Immutable
internal data class ChatDisplayPrefsState(
    val chatFontSize: ChatFontSize = ChatFontSize.MEDIUM,
    val showChatTimestamps: Boolean = true,
    val showChatTimestampSeconds: Boolean = false,
    val chatTextColors: Map<ChatColorSource, Long> = emptyMap(),
)

@Composable
internal fun rememberChatDisplayPrefs(host: ViewerHost): ChatDisplayPrefsState {
    val chatFontSize by host.chatFontSize.collectAsStateWithLifecycle()
    val showChatTimestamps by host.showChatTimestamps.collectAsStateWithLifecycle()
    val showChatTimestampSeconds by host.showChatTimestampSeconds.collectAsStateWithLifecycle()
    val chatTextColors by host.chatTextColors.collectAsStateWithLifecycle()
    return ChatDisplayPrefsState(
        chatFontSize = chatFontSize,
        showChatTimestamps = showChatTimestamps,
        showChatTimestampSeconds = showChatTimestampSeconds,
        chatTextColors = chatTextColors,
    )
}

@Composable
internal fun rememberFriendIds(host: ViewerHost): Set<UUID> {
    val friends by host.session.friends.collectAsStateWithLifecycle()
    return remember(friends) { friends.mapTo(HashSet(friends.size)) { it.id } }
}

/**
 * Classifies a chat message into its [ChatColorSource] bucket:
 * 1. System messages -> [ChatColorSource.SYSTEM]
 * 2. `llOwnerSay` (`chatType == 8`) -> [ChatColorSource.OWNER_SAY]
 * 3. Object chat / object IM -> [ChatColorSource.OBJECTS]
 * 4. Outgoing self messages -> [ChatColorSource.OWN]
 * 5. Group chat -> [ChatColorSource.GROUP]
 * 6. IM / conference chat -> [ChatColorSource.IM]
 * 7. Incoming local chat from a friend -> [ChatColorSource.FRIENDS]
 * 8. All other incoming local chat -> [ChatColorSource.OTHERS]
 */
internal fun classifyChatColorSource(
    outgoing: Boolean,
    isSystem: Boolean,
    isObject: Boolean,
    chatType: Int,
    channel: TranscriptChatChannel,
    senderId: UUID?,
    friendIds: Set<UUID>,
): ChatColorSource = when {
    isSystem -> ChatColorSource.SYSTEM
    chatType == CHAT_TYPE_OWNER_SAY -> ChatColorSource.OWNER_SAY
    isObject -> ChatColorSource.OBJECTS
    outgoing -> ChatColorSource.OWN
    channel == TranscriptChatChannel.GROUP -> ChatColorSource.GROUP
    channel == TranscriptChatChannel.IM -> ChatColorSource.IM
    senderId != null && senderId in friendIds -> ChatColorSource.FRIENDS
    else -> ChatColorSource.OTHERS
}

internal fun TranscriptMessage.chatColorSource(friendIds: Set<UUID>): ChatColorSource = classifyChatColorSource(
    outgoing = outgoing,
    isSystem = isSystem,
    isObject = isObject,
    chatType = chatType,
    channel = channel,
    senderId = senderId,
    friendIds = friendIds,
)

internal fun ChatEntry.chatColorSource(friendIds: Set<UUID>): ChatColorSource = classifyChatColorSource(
    outgoing = outgoing,
    isSystem = kind == ChatKind.SYSTEM,
    isObject = kind == ChatKind.OBJECT_IM,
    chatType = chatType,
    channel = if (kind == ChatKind.IM) TranscriptChatChannel.IM else TranscriptChatChannel.LOCAL,
    senderId = fromId,
    friendIds = friendIds,
)

/**
 * Resolves an optional custom ARGB chat text color against [surface], clamping lightness
 * through [ColorContrast.ensureMinContrast] with [ColorContrast.textFloor] (`4.5:1` AA or
 * `7.0:1` high-contrast). Returns `null` when [colorArgb] is `null` or invalid.
 */
internal fun resolveContrastSafeChatTextColor(
    colorArgb: Long?,
    surface: Color,
    highContrast: Boolean,
): Color? {
    val sanitized = ChatDisplayPrefs.sanitizeColorArgb(colorArgb) ?: return null
    val opaqueSurface = if (surface.alpha < 1f) {
        ColorContrast.compositeOver(surface, ColorContrast.BLACK)
    } else {
        surface
    }
    return ColorContrast.ensureMinContrast(
        fg = Color(sanitized),
        bg = opaqueSurface,
        minRatio = ColorContrast.textFloor(highContrast),
    )
}

/**
 * Formats a chat message timestamp according to the user's timestamp preferences.
 * Returns `null` when timestamps are hidden, `FormatStyle.MEDIUM` (with seconds) when
 * [showSeconds] is enabled, or `FormatStyle.SHORT` otherwise.
 */
internal fun formatChatTimestamp(
    timestampMs: Long,
    showTimestamps: Boolean,
    showSeconds: Boolean,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String? {
    if (!showTimestamps) return null
    return if (showSeconds) {
        LocaleFormatters.formatLocalizedTime(timestampMs, zoneId = zoneId, locale = locale)
    } else {
        LocaleFormatters.formatLocalizedShortTime(timestampMs, zoneId = zoneId, locale = locale)
    }
}

/**
 * Formats an IM or conference inbox row timestamp as a localized short time, respecting
 * [showTimestamps] and omitting invalid or sentinel timestamps (`<= 0L` or
 * `>= Long.MAX_VALUE - 1L` used for lure-only or newly opened empty threads).
 */
internal fun formatInboxRowTimestamp(
    timestampMs: Long?,
    showTimestamps: Boolean,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String? {
    if (timestampMs == null || timestampMs <= 0L || timestampMs >= Long.MAX_VALUE - 1L) return null
    return formatChatTimestamp(
        timestampMs = timestampMs,
        showTimestamps = showTimestamps,
        showSeconds = false,
        zoneId = zoneId,
        locale = locale,
    )
}

/**
 * Scales this [TextStyle]'s font size and line height multiplicatively by [chatFontSize]
 * so global `largeTypeEnabled` and Android system font scaling continue to compose cleanly,
 * then clamps the result against [minMetadataDp] when positive (raising `sp` font sizes and
 * scaling `sp` line heights proportionally while preserving `TextUnit.Unspecified` and `em` units).
 * When [dyslexiaReadingModeEnabled] is `true`, switches to the bundled Atkinson Hyperlegible Next
 * typeface with expanded letter spacing (`+0.09em`) and at least `1.55x` line height derived from
 * the clamped font size.
 */
internal fun TextStyle.scaledBy(
    chatFontSize: ChatFontSize,
    minMetadataDp: Int,
    dyslexiaReadingModeEnabled: Boolean = false,
): TextStyle {
    val factor = chatFontSize.scale
    val scaledFontSize = if (factor != 1.0f && fontSize.isSpecified) fontSize * factor else fontSize
    val scaledLineHeight = if (factor != 1.0f && lineHeight.isSpecified) lineHeight * factor else lineHeight
    val scaledLetterSpacing = if (factor != 1.0f && letterSpacing.isSpecified && letterSpacing.isSp) {
        letterSpacing * factor
    } else {
        letterSpacing
    }
    val clampedFontSize = clampMetadataFontSize(scaledFontSize, minMetadataDp)
    val clampedLineHeight = clampMetadataLineHeight(scaledFontSize, scaledLineHeight, minMetadataDp)
    val scaled = if (
        clampedFontSize == fontSize &&
        clampedLineHeight == lineHeight &&
        scaledLetterSpacing == letterSpacing
    ) {
        this
    } else {
        copy(
            fontSize = clampedFontSize,
            lineHeight = clampedLineHeight,
            letterSpacing = scaledLetterSpacing,
        )
    }
    return if (dyslexiaReadingModeEnabled) {
        LayoutPacks.applyDyslexiaReadingStyle(scaled)
    } else {
        scaled
    }
}

/**
 * Composable overload of [TextStyle.scaledBy] that automatically enforces the active layout
 * pack's [LocalLinkpointPackGeometry.current.minMetadataDp] floor and reads
 * [LocalDyslexiaReadingModeEnabled] by default.
 */
@Composable
@ReadOnlyComposable
internal fun TextStyle.scaledBy(
    chatFontSize: ChatFontSize,
    dyslexiaReadingModeEnabled: Boolean = LocalDyslexiaReadingModeEnabled.current,
): TextStyle = scaledBy(
    chatFontSize = chatFontSize,
    minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
)

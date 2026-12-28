package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.chatFontSize
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.showChatTimestampSeconds
import app.linkpoint.viewer.showChatTimestamps
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.time.ZoneId
import java.util.Locale

/** Snapshot of independent chat display preferences collected from [ViewerHost]. */
@Immutable
internal data class ChatDisplayPrefsState(
    val chatFontSize: ChatFontSize = ChatFontSize.MEDIUM,
    val showChatTimestamps: Boolean = true,
    val showChatTimestampSeconds: Boolean = false,
)

@Composable
internal fun rememberChatDisplayPrefs(host: ViewerHost): ChatDisplayPrefsState {
    val chatFontSize by host.chatFontSize.collectAsStateWithLifecycle()
    val showChatTimestamps by host.showChatTimestamps.collectAsStateWithLifecycle()
    val showChatTimestampSeconds by host.showChatTimestampSeconds.collectAsStateWithLifecycle()
    return ChatDisplayPrefsState(
        chatFontSize = chatFontSize,
        showChatTimestamps = showChatTimestamps,
        showChatTimestampSeconds = showChatTimestampSeconds,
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
 * so global `largeTypeEnabled` and Android system font scaling continue to compose cleanly.
 */
internal fun TextStyle.scaledBy(chatFontSize: ChatFontSize): TextStyle {
    val factor = chatFontSize.scale
    if (factor == 1.0f) return this
    return copy(
        fontSize = if (fontSize.isSpecified) fontSize * factor else fontSize,
        lineHeight = if (lineHeight.isSpecified) lineHeight * factor else lineHeight,
    )
}

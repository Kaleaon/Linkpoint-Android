package app.linkpoint.viewer.data

import androidx.core.content.edit

/**
 * Independent chat text size preset applied to chat transcripts and floating chat overlays
 * without scaling the rest of the viewer UI.
 */
enum class ChatFontSize(
    val storageKey: String,
    val scale: Float,
) {
    SMALL("small", 0.85f),
    MEDIUM("medium", 1.0f),
    LARGE("large", 1.15f),
    HUGE("huge", 1.30f),
    ;

    companion object {
        fun fromKey(raw: String?): ChatFontSize = when (raw?.trim()?.lowercase()) {
            SMALL.storageKey -> SMALL
            MEDIUM.storageKey -> MEDIUM
            LARGE.storageKey -> LARGE
            HUGE.storageKey -> HUGE
            else -> MEDIUM
        }
    }
}

/** Shared preference key constants for independent chat display settings. */
object ChatDisplayPrefs {
    const val KEY_CHAT_FONT_SIZE = "chat_font_size"
    const val KEY_SHOW_CHAT_TIMESTAMPS = "show_chat_timestamps"
    const val KEY_SHOW_CHAT_TIMESTAMP_SECONDS = "show_chat_timestamp_seconds"
}

/** Chat text size multiplier preset (default [ChatFontSize.MEDIUM]). */
var Prefs.chatFontSize: ChatFontSize
    get() = ChatFontSize.fromKey(sp.getString(ChatDisplayPrefs.KEY_CHAT_FONT_SIZE, ChatFontSize.MEDIUM.storageKey))
    set(value) = sp.edit { putString(ChatDisplayPrefs.KEY_CHAT_FONT_SIZE, value.storageKey) }

/** Whether chat transcripts display message timestamps (default `true`). */
var Prefs.showChatTimestamps: Boolean
    get() = sp.getBoolean(ChatDisplayPrefs.KEY_SHOW_CHAT_TIMESTAMPS, true)
    set(value) = sp.edit { putBoolean(ChatDisplayPrefs.KEY_SHOW_CHAT_TIMESTAMPS, value) }

/** Whether chat timestamps include seconds when [showChatTimestamps] is enabled (default `false`). */
var Prefs.showChatTimestampSeconds: Boolean
    get() = sp.getBoolean(ChatDisplayPrefs.KEY_SHOW_CHAT_TIMESTAMP_SECONDS, false)
    set(value) = sp.edit { putBoolean(ChatDisplayPrefs.KEY_SHOW_CHAT_TIMESTAMP_SECONDS, value) }

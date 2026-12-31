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

/**
 * Per-source chat text color categories matching Second Life / Firestorm viewer chat color
 * preferences. A `null` stored value means "use the active theme default".
 */
enum class ChatColorSource(
    val storageKey: String,
    val prefKey: String,
) {
    OWN("own", ChatDisplayPrefs.KEY_CHAT_TEXT_COLOR_OWN),
    OTHERS("others", ChatDisplayPrefs.KEY_CHAT_TEXT_COLOR_OTHERS),
    FRIENDS("friends", ChatDisplayPrefs.KEY_CHAT_TEXT_COLOR_FRIENDS),
    OBJECTS("objects", ChatDisplayPrefs.KEY_CHAT_TEXT_COLOR_OBJECTS),
    OWNER_SAY("owner_say", ChatDisplayPrefs.KEY_CHAT_TEXT_COLOR_OWNER_SAY),
    SYSTEM("system", ChatDisplayPrefs.KEY_CHAT_TEXT_COLOR_SYSTEM),
    IM("im", ChatDisplayPrefs.KEY_CHAT_TEXT_COLOR_IM),
    GROUP("group", ChatDisplayPrefs.KEY_CHAT_TEXT_COLOR_GROUP),
    ;

    companion object {
        fun fromKey(raw: String?): ChatColorSource? = entries.firstOrNull {
            it.storageKey.equals(raw?.trim(), ignoreCase = true)
        }
    }
}

/**
 * Timezone display mode for chat timestamps, inbox rows, and the World HUD clock chip.
 */
enum class ClockDisplayMode(
    val storageKey: String,
) {
    LOCAL("local"),
    SLT("slt"),
    BOTH("both"),
    ;

    fun next(): ClockDisplayMode = when (this) {
        LOCAL -> BOTH
        BOTH -> SLT
        SLT -> LOCAL
    }

    companion object {
        fun fromKey(raw: String?): ClockDisplayMode = when (raw?.trim()?.lowercase()) {
            LOCAL.storageKey -> LOCAL
            SLT.storageKey -> SLT
            BOTH.storageKey -> BOTH
            else -> LOCAL
        }
    }
}

/** Shared preference key constants for independent chat display settings. */
object ChatDisplayPrefs {
    const val KEY_CHAT_FONT_SIZE = "chat_font_size"
    const val KEY_SHOW_CHAT_TIMESTAMPS = "show_chat_timestamps"
    const val KEY_SHOW_CHAT_TIMESTAMP_SECONDS = "show_chat_timestamp_seconds"
    const val KEY_CLOCK_DISPLAY_MODE = "clock_display_mode"
    const val KEY_SHOW_IMS_IN_LOCAL_CHAT = "show_ims_in_local_chat"
    const val KEY_SHOW_GROUP_CHAT_IN_LOCAL_CHAT = "show_group_chat_in_local_chat"
    const val KEY_CHAT_TEXT_COLOR_OWN = "chat_text_color_own"
    const val KEY_CHAT_TEXT_COLOR_OTHERS = "chat_text_color_others"
    const val KEY_CHAT_TEXT_COLOR_FRIENDS = "chat_text_color_friends"
    const val KEY_CHAT_TEXT_COLOR_OBJECTS = "chat_text_color_objects"
    const val KEY_CHAT_TEXT_COLOR_OWNER_SAY = "chat_text_color_owner_say"
    const val KEY_CHAT_TEXT_COLOR_SYSTEM = "chat_text_color_system"
    const val KEY_CHAT_TEXT_COLOR_IM = "chat_text_color_im"
    const val KEY_CHAT_TEXT_COLOR_GROUP = "chat_text_color_group"

    /**
     * Curated swatch ARGB palette for per-source chat text color customization.
     * Rendered colors are always clamped against the effective bubble/card surface via
     * `ColorContrast.ensureMinContrast` so every theme and high-contrast mode stays legible.
     */
    val PRESET_COLOR_ARGBS: List<Long> = listOf(
        0xFF38BDF8L, // Sky blue
        0xFF34D399L, // Emerald green
        0xFFFBBF24L, // Amber gold
        0xFFFB923CL, // Coral orange
        0xFFA78BFAL, // Violet
        0xFFFB7185L, // Rose pink
        0xFF5EEAD4L, // Mint
    )

    /**
     * Sanitizes a stored or user-supplied ARGB value to an opaque `0xFFRRGGBB` color,
     * returning `null` (theme default) for `null` or non-positive sentinel values.
     */
    fun sanitizeColorArgb(raw: Long?): Long? {
        if (raw == null || raw <= 0L) return null
        return 0xFF000000L or (raw and 0x00FFFFFFL)
    }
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

/** Active timezone display mode for chat timestamps, inbox rows, and World HUD clock (default [ClockDisplayMode.LOCAL]). */
var Prefs.clockDisplayMode: ClockDisplayMode
    get() = ClockDisplayMode.fromKey(sp.getString(ChatDisplayPrefs.KEY_CLOCK_DISPLAY_MODE, ClockDisplayMode.LOCAL.storageKey))
    set(value) = sp.edit { putString(ChatDisplayPrefs.KEY_CLOCK_DISPLAY_MODE, value.storageKey) }

/** Whether live 1:1 and conference IMs are mirrored into Local Chat (default `false`). */
var Prefs.showImsInLocalChat: Boolean
    get() = sp.getBoolean(ChatDisplayPrefs.KEY_SHOW_IMS_IN_LOCAL_CHAT, false)
    set(value) = sp.edit { putBoolean(ChatDisplayPrefs.KEY_SHOW_IMS_IN_LOCAL_CHAT, value) }

/** Whether live group chat messages are mirrored into Local Chat (default `false`). */
var Prefs.showGroupChatInLocalChat: Boolean
    get() = sp.getBoolean(ChatDisplayPrefs.KEY_SHOW_GROUP_CHAT_IN_LOCAL_CHAT, false)
    set(value) = sp.edit { putBoolean(ChatDisplayPrefs.KEY_SHOW_GROUP_CHAT_IN_LOCAL_CHAT, value) }

/** Returns the custom opaque ARGB chat text color for [source], or `null` for theme default. */
fun Prefs.chatTextColor(source: ChatColorSource): Long? {
    if (!sp.contains(source.prefKey)) return null
    val raw = runCatching { sp.getLong(source.prefKey, 0L) }.getOrNull()
    return ChatDisplayPrefs.sanitizeColorArgb(raw)
}

/** Persists a custom ARGB chat text color for [source], or clears it when [colorArgb] is `null`. */
fun Prefs.setChatTextColor(source: ChatColorSource, colorArgb: Long?) {
    val sanitized = ChatDisplayPrefs.sanitizeColorArgb(colorArgb)
    sp.edit {
        if (sanitized == null) {
            remove(source.prefKey)
        } else {
            putLong(source.prefKey, sanitized)
        }
    }
}

/** Snapshot of all non-default per-source chat text color overrides. */
val Prefs.chatTextColors: Map<ChatColorSource, Long>
    get() = buildMap {
        for (source in ChatColorSource.entries) {
            val argb = chatTextColor(source)
            if (argb != null) {
                put(source, argb)
            }
        }
    }

/** Clears all per-source chat text color overrides back to theme defaults. */
fun Prefs.resetChatTextColors() {
    sp.edit {
        for (source in ChatColorSource.entries) {
            remove(source.prefKey)
        }
    }
}

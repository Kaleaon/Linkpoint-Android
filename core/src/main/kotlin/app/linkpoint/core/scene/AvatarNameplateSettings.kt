package app.linkpoint.core.scene

/**
 * Visibility mode for 3D projected avatar nameplates, matching Firestorm and Official Second Life
 * Viewer `AvatarNameTagMode` (`Off`, `On`, `Show briefly`).
 */
enum class AvatarNameplateMode(val key: String) {
    OFF("off"),
    ON("on"),
    BRIEFLY("briefly"),
    ;

    val isEnabled: Boolean
        get() = this != OFF

    companion object {
        fun byKey(raw: String?): AvatarNameplateMode = when (raw?.trim()?.lowercase()) {
            OFF.key -> OFF
            BRIEFLY.key -> BRIEFLY
            ON.key -> ON
            else -> ON
        }
    }
}

/**
 * Visibility mode for avatar group titles (`Title` NameValue) above 3D avatar nameplates, matching
 * Firestorm and Official Second Life Viewer `GroupTitlesTagMode`.
 */
enum class AvatarGroupTitleMode(val key: String) {
    OFF("off"),
    OWN_ONLY("own_only"),
    ALL("all"),
    ;

    val isEnabled: Boolean
        get() = this != OFF

    companion object {
        fun byKey(raw: String?): AvatarGroupTitleMode = when (raw?.trim()?.lowercase()) {
            OFF.key -> OFF
            OWN_ONLY.key -> OWN_ONLY
            ALL.key -> ALL
            else -> ALL
        }
    }
}

/**
 * Accent category for a projected 3D avatar nameplate pill, used by the overlay to apply
 * contrast-checked border and name text colors while keeping X-Ray ARC severity highest priority.
 */
enum class NameplateAccentKind {
    NONE,
    SELF,
    FRIEND,
    CONTACT_SET,
}

/** Constants and sanitization helpers for avatar nameplate brief-mode fade durations. */
object AvatarNameplateDefaults {
    const val DEFAULT_BRIEF_SECONDS: Int = 10
    val BRIEF_DURATION_OPTIONS_SECONDS: List<Int> = listOf(5, 10, 15, 30)

    fun sanitizeBriefSeconds(seconds: Int): Int = BRIEF_DURATION_OPTIONS_SECONDS.minByOrNull { option ->
        kotlin.math.abs(option - seconds)
    } ?: DEFAULT_BRIEF_SECONDS
}

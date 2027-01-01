package app.linkpoint.viewer.data

import androidx.annotation.StringRes
import java.util.Locale

/** Movement control style selectable right on the World HUD or inside Quick-Prefs. */
enum class MovementControlStyle(
    val label: String,
    val shortLabel: String,
    private val labelKey: ViewerDataStringKey,
    private val shortLabelKey: ViewerDataStringKey,
) {
    DPAD(
        "D-Pad",
        "D-Pad",
        labelKey = ViewerDataStringKey.ENUM_MOVEMENT_CONTROL_STYLE_DPAD,
        shortLabelKey = ViewerDataStringKey.ENUM_MOVEMENT_CONTROL_STYLE_DPAD_SHORT_LABEL,
    ),
    JOYSTICK(
        "Touch Joystick",
        "Joystick",
        labelKey = ViewerDataStringKey.ENUM_MOVEMENT_CONTROL_STYLE_JOYSTICK,
        shortLabelKey = ViewerDataStringKey.ENUM_MOVEMENT_CONTROL_STYLE_JOYSTICK_SHORT_LABEL,
    ),
    ;

    @get:StringRes
    val labelRes: Int get() = ViewerDataHostBridge.stringRes(labelKey)

    @get:StringRes
    val shortLabelRes: Int get() = ViewerDataHostBridge.stringRes(shortLabelKey)

    companion object {
        fun fromKey(raw: String?): MovementControlStyle = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: DPAD
    }
}

/** Horizontal axis behavior for the on-screen virtual touch joystick. */
enum class JoystickHorizontalMode(
    val label: String,
    private val labelKey: ViewerDataStringKey,
) {
    TURN("Turn Left / Right", labelKey = ViewerDataStringKey.ENUM_JOYSTICK_HORIZONTAL_MODE_TURN),
    STRAFE("Strafe Left / Right", labelKey = ViewerDataStringKey.ENUM_JOYSTICK_HORIZONTAL_MODE_STRAFE),
    ;

    @get:StringRes
    val labelRes: Int get() = ViewerDataHostBridge.stringRes(labelKey)

    companion object {
        fun fromKey(raw: String?): JoystickHorizontalMode = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: TURN
    }
}

/** Bottom-corner placement for the on-screen World movement pad and opposing Cam/Fly cluster. */
enum class ThumbstickPlacement(
    val label: String,
    val shortLabel: String,
    private val labelKey: ViewerDataStringKey,
    private val shortLabelKey: ViewerDataStringKey,
) {
    LEFT(
        "Left",
        "Left",
        labelKey = ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_LEFT,
        shortLabelKey = ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_LEFT_SHORT_LABEL,
    ),
    RIGHT(
        "Right",
        "Right",
        labelKey = ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_RIGHT,
        shortLabelKey = ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_RIGHT_SHORT_LABEL,
    ),
    AUTO_HIDE(
        "Auto-Hide",
        "Auto",
        labelKey = ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_AUTO_HIDE,
        shortLabelKey = ViewerDataStringKey.ENUM_THUMBSTICK_PLACEMENT_AUTO_HIDE_SHORT_LABEL,
    ),
    ;

    @get:StringRes
    val labelRes: Int get() = ViewerDataHostBridge.stringRes(labelKey)

    @get:StringRes
    val shortLabelRes: Int get() = ViewerDataHostBridge.stringRes(shortLabelKey)

    companion object {
        fun fromKey(raw: String?): ThumbstickPlacement = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: LEFT
    }
}

/** Action performed when double-tapping land or non-avatar surfaces in the 3D viewport. */
enum class DoubleTapLandAction(
    val label: String,
    val shortLabel: String,
    private val labelKey: ViewerDataStringKey,
    private val shortLabelKey: ViewerDataStringKey,
) {
    NONE(
        "None",
        "None",
        labelKey = ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_NONE,
        shortLabelKey = ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_NONE_SHORT_LABEL,
    ),
    AUTO_PILOT_WALK(
        "Auto-pilot Walk",
        "Walk",
        labelKey = ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_AUTO_PILOT_WALK,
        shortLabelKey = ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_AUTO_PILOT_WALK_SHORT_LABEL,
    ),
    LOCAL_TELEPORT(
        "Local Teleport",
        "Teleport",
        labelKey = ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_LOCAL_TELEPORT,
        shortLabelKey = ViewerDataStringKey.ENUM_DOUBLE_TAP_LAND_ACTION_LOCAL_TELEPORT_SHORT_LABEL,
    ),
    ;

    @get:StringRes
    val labelRes: Int get() = ViewerDataHostBridge.stringRes(labelKey)

    @get:StringRes
    val shortLabelRes: Int get() = ViewerDataHostBridge.stringRes(shortLabelKey)

    val isEnabled: Boolean get() = this != NONE

    companion object {
        val DEFAULT: DoubleTapLandAction = LOCAL_TELEPORT

        fun fromKey(raw: String?): DoubleTapLandAction = entries.firstOrNull {
            it.name.equals(raw?.trim(), ignoreCase = true)
        } ?: DEFAULT
    }
}

/**
 * Curated per-account identity accent palette.
 *
 * Each preset provides WCAG AA-calibrated dark-surface and light-surface ARGB values, and UI
 * surfaces additionally clamp rendered colors through `ColorContrast.ensureMinContrast` across all
 * Linkpoint theme packs.
 */
enum class AccountAccentColor(
    val key: String,
    val label: String,
    val darkSurfaceArgb: Long,
    val lightSurfaceArgb: Long,
) {
    CYAN(
        key = "cyan",
        label = "Cyan",
        darkSurfaceArgb = 0xFF22D3EE,
        lightSurfaceArgb = 0xFF006877,
    ),
    AMBER(
        key = "amber",
        label = "Amber",
        darkSurfaceArgb = 0xFFFFB95F,
        lightSurfaceArgb = 0xFF8A5000,
    ),
    VIOLET(
        key = "violet",
        label = "Violet",
        darkSurfaceArgb = 0xFFC9B6FF,
        lightSurfaceArgb = 0xFF573AA4,
    ),
    CORAL(
        key = "coral",
        label = "Coral",
        darkSurfaceArgb = 0xFFFF8F85,
        lightSurfaceArgb = 0xFFA62621,
    ),
    TEAL(
        key = "teal",
        label = "Teal",
        darkSurfaceArgb = 0xFF5EEAD4,
        lightSurfaceArgb = 0xFF0F6B60,
    ),
    SLATE(
        key = "slate",
        label = "Slate",
        darkSurfaceArgb = 0xFF94A3B8,
        lightSurfaceArgb = 0xFF475569,
    ),
    ;

    companion object {
        fun fromKey(raw: String?): AccountAccentColor? {
            val normalized = raw?.trim()?.lowercase(Locale.US) ?: return null
            if (normalized.isEmpty()) return null
            return entries.firstOrNull { it.key == normalized || it.name.equals(normalized, ignoreCase = true) }
        }

        /** Deterministic fallback accent color derived from canonical grid + resident identity. */
        fun defaultForIdentity(gridKey: String, residentName: String): AccountAccentColor {
            val canonical = SavedAccountProfile.normalizedIdentity(gridKey, residentName)
            var hash = 0x811C9DC5u
            for (ch in canonical) {
                hash = hash xor ch.code.toUInt()
                hash *= 0x01000193u
            }
            val index = (hash % entries.size.toUInt()).toInt()
            return entries[index]
        }
    }
}

/**
 * Saved resident account profile for Linkpoint's one-tap Alt Switcher.
 * Passwords and MFA hashes are NEVER stored here — they stay strictly inside Keystore-backed [SecretStore].
 */
data class SavedAccountProfile(
    val gridKey: String,
    val gridLabel: String,
    val residentName: String,
    val startLocation: String = "last",
    val lastLoginMs: Long = 0L,
    val accentColorKey: String? = null,
    val roleBadge: String? = null,
    val notificationToneUri: String? = null,
    val useDistinctNotificationGroup: Boolean = true,
) {
    fun normalizedIdentity(): String = normalizedIdentity(gridKey, residentName)

    /** Resolves this profile's curated accent preset, falling back deterministically by account identity. */
    fun resolvedAccentColor(): AccountAccentColor = AccountAccentColor.fromKey(accentColorKey)
        ?: AccountAccentColor.defaultForIdentity(gridKey, residentName)

    /** Trimmed, bounded role badge text or `null` when unset. */
    fun sanitizedRoleBadge(): String? = normalizeRoleBadge(roleBadge)

    companion object {
        const val MAX_ROLE_BADGE_LENGTH = 16

        fun normalizedIdentity(gridKey: String, residentName: String): String = "${gridKey.trim().lowercase(Locale.US)}|${residentName.trim().lowercase(Locale.US)}"

        fun normalizeRoleBadge(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val cleaned = buildString(raw.length) {
                var lastWasSpace = false
                for (ch in raw) {
                    when {
                        ch.isWhitespace() -> {
                            if (!lastWasSpace && isNotEmpty()) {
                                append(' ')
                                lastWasSpace = true
                            }
                        }

                        ch >= ' ' && ch != '\u007F' -> {
                            append(ch)
                            lastWasSpace = false
                        }
                    }
                }
            }.trim()
            if (cleaned.isEmpty()) return null
            return cleaned.take(MAX_ROLE_BADGE_LENGTH).trim().takeIf { it.isNotEmpty() }
        }
    }
}

/** Dependency-free wire codec for persisting [SavedAccountProfile] lists in SharedPreferences. */
object SavedAccountCodec {
    private fun esc(s: String): String = s.replace("\\", "\\\\").replace("|", "\\p").replace("\r", "").replace("\n", "")

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    fun encode(profiles: List<SavedAccountProfile>): String = profiles.joinToString("\n") { p ->
        val accentKey = AccountAccentColor.fromKey(p.accentColorKey)?.key.orEmpty()
        val badge = SavedAccountProfile.normalizeRoleBadge(p.roleBadge).orEmpty()
        val tone = Prefs.normalizeNotificationToneUri(p.notificationToneUri).orEmpty()
        val distinctGroup = if (p.useDistinctNotificationGroup) "1" else "0"
        "${esc(p.gridKey)}|${esc(p.gridLabel)}|${esc(p.residentName)}|${esc(p.startLocation)}|${p.lastLoginMs}|${esc(accentKey)}|${esc(badge)}|${esc(tone)}|$distinctGroup"
    }

    fun decode(raw: String?): List<SavedAccountProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<SavedAccountProfile>()
        val seen = HashSet<String>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('|')
            if (parts.size < 5) continue
            val gridKey = unesc(parts[0]).trim()
            val gridLabel = unesc(parts[1]).trim()
            val name = unesc(parts[2]).trim()
            val start = unesc(parts[3]).trim().ifBlank { "last" }
            val lastMs = parts[4].toLongOrNull() ?: 0L
            if (gridKey.isBlank() || name.isBlank()) continue
            val isLegacyFiveField = parts.size == 5
            val accentColorKey = if (isLegacyFiveField) {
                AccountAccentColor.defaultForIdentity(gridKey, name).key
            } else {
                AccountAccentColor.fromKey(unesc(parts[5]))?.key
            }
            val roleBadge = if (parts.size >= 7) {
                SavedAccountProfile.normalizeRoleBadge(unesc(parts[6]))
            } else {
                null
            }
            val notificationToneUri = if (parts.size >= 8) {
                Prefs.normalizeNotificationToneUri(unesc(parts[7]))
            } else {
                null
            }
            val useDistinctNotificationGroup = if (parts.size >= 9) {
                parts[8].trim() != "0" && !parts[8].trim().equals("false", ignoreCase = true)
            } else {
                true
            }
            val profile = SavedAccountProfile(
                gridKey = gridKey,
                gridLabel = gridLabel.ifBlank { gridKey },
                residentName = name,
                startLocation = start,
                lastLoginMs = lastMs,
                accentColorKey = accentColorKey,
                roleBadge = roleBadge,
                notificationToneUri = notificationToneUri,
                useDistinctNotificationGroup = useDistinctNotificationGroup,
            )
            if (seen.add(profile.normalizedIdentity())) {
                out += profile
            }
        }
        return out.sortedByDescending { it.lastLoginMs }
    }
}

/** Dependency-free wire codec for persisting recent [TeleportHistoryEntry] items per grid. */
object RecentTeleportCodec {
    private fun esc(s: String): String = s.replace("\\", "\\\\").replace("|", "\\p").replace("\n", "")

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    fun encode(entries: List<app.linkpoint.core.model.TeleportHistoryEntry>): String = entries.take(app.linkpoint.core.model.TeleportHistoryFilter.DEFAULT_MAX_RECENT)
        .joinToString("\n") { e ->
            "${esc(e.regionName)}|${e.regionHandle}|${e.x}|${e.y}|${e.z}|${e.timestampMs}"
        }

    fun decode(raw: String?): List<app.linkpoint.core.model.TeleportHistoryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        val parsed = ArrayList<app.linkpoint.core.model.TeleportHistoryEntry>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('|')
            if (parts.size < 6) continue
            val region = unesc(parts[0]).trim()
            val handle = parts[1].toLongOrNull() ?: continue
            val x = parts[2].toFloatOrNull() ?: continue
            val y = parts[3].toFloatOrNull() ?: continue
            val z = parts[4].toFloatOrNull() ?: continue
            val ts = parts[5].toLongOrNull() ?: 0L
            if (region.isBlank()) continue
            parsed += app.linkpoint.core.model.TeleportHistoryEntry(
                regionName = region,
                regionHandle = handle,
                x = x,
                y = y,
                z = z,
                timestampMs = ts,
            )
        }
        return app.linkpoint.core.model.TeleportHistoryFilter.mergeRecent(parsed, emptyList())
    }
}

/**
 * Cached favorite landmark resolved during an active grid session for quick selection on LoginScreen.
 */
data class CachedFavoriteLandmark(
    val name: String,
    val regionName: String,
    val x: Int,
    val y: Int,
    val z: Int,
) {
    /** Login `start` parameter format validated through [app.linkpoint.core.login.LoginClient.normalizeStart]. */
    fun toStartLocationUri(): String = app.linkpoint.core.login.LoginClient.normalizeStart("uri:$regionName&$x&$y&$z")

    fun coordinatesLabel(): String = "$regionName ($x, $y, $z)"
}

/** Dependency-free wire codec for persisting per-account [CachedFavoriteLandmark] lists in SharedPreferences. */
object CachedFavoriteLandmarkCodec {
    const val MAX_CACHED_FAVORITES = 64

    private fun esc(s: String): String = s.replace("\\", "\\\\").replace("|", "\\p").replace("\r", "").replace("\n", "")

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    fun encode(landmarks: List<CachedFavoriteLandmark>): String = landmarks
        .asSequence()
        .mapNotNull(::sanitize)
        .distinctBy { dedupKey(it) }
        .take(MAX_CACHED_FAVORITES)
        .joinToString("\n") { lm ->
            "${esc(lm.name)}|${esc(lm.regionName)}|${lm.x}|${lm.y}|${lm.z}"
        }

    fun decode(raw: String?): List<CachedFavoriteLandmark> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<CachedFavoriteLandmark>()
        val seen = HashSet<String>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('|')
            if (parts.size < 5) continue
            val name = unesc(parts[0]).trim()
            val region = unesc(parts[1]).trim()
            val x = parts[2].toIntOrNull() ?: continue
            val y = parts[3].toIntOrNull() ?: continue
            val z = parts[4].toIntOrNull() ?: continue
            val sanitized = sanitize(CachedFavoriteLandmark(name, region, x, y, z)) ?: continue
            if (seen.add(dedupKey(sanitized))) {
                out += sanitized
                if (out.size >= MAX_CACHED_FAVORITES) break
            }
        }
        return out
    }

    private fun sanitize(entry: CachedFavoriteLandmark): CachedFavoriteLandmark? {
        val name = entry.name.trim()
        val region = entry.regionName.trim()
        if (name.isEmpty() || region.isEmpty()) return null
        val x = entry.x.coerceIn(app.linkpoint.core.tools.SlurlParser.MIN_XY, app.linkpoint.core.tools.SlurlParser.MAX_XY)
        val y = entry.y.coerceIn(app.linkpoint.core.tools.SlurlParser.MIN_XY, app.linkpoint.core.tools.SlurlParser.MAX_XY)
        val z = entry.z.coerceIn(app.linkpoint.core.tools.SlurlParser.MIN_Z, app.linkpoint.core.tools.SlurlParser.MAX_Z)
        val candidate = CachedFavoriteLandmark(name = name, regionName = region, x = x, y = y, z = z)
        if (runCatching { candidate.toStartLocationUri() }.isFailure) return null
        return candidate
    }

    private fun dedupKey(entry: CachedFavoriteLandmark): String = "${entry.name.lowercase(Locale.US)}|${entry.regionName.lowercase(Locale.US)}|${entry.x}|${entry.y}|${entry.z}"
}

package app.linkpoint.viewer.data

import java.util.Locale

/** Movement control style selectable right on the World HUD or inside Quick-Prefs. */
enum class MovementControlStyle(val label: String, val shortLabel: String) {
    DPAD("D-Pad", "D-Pad"),
    JOYSTICK("Touch Joystick", "Joystick"),
    ;

    companion object {
        fun fromKey(raw: String?): MovementControlStyle =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: DPAD
    }
}

/** Horizontal axis behavior for the on-screen virtual touch joystick. */
enum class JoystickHorizontalMode(val label: String) {
    TURN("Turn Left / Right"),
    STRAFE("Strafe Left / Right"),
    ;

    companion object {
        fun fromKey(raw: String?): JoystickHorizontalMode =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: TURN
    }
}

/** Bottom-corner placement for the on-screen World movement pad and opposing Cam/Fly cluster. */
enum class ThumbstickPlacement(val label: String, val shortLabel: String) {
    LEFT("Left", "Left"),
    RIGHT("Right", "Right"),
    AUTO_HIDE("Auto-Hide", "Auto"),
    ;

    companion object {
        fun fromKey(raw: String?): ThumbstickPlacement =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: LEFT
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
) {
    fun normalizedIdentity(): String =
        "${gridKey.trim().lowercase(Locale.US)}|${residentName.trim().lowercase(Locale.US)}"
}

/** Dependency-free wire codec for persisting [SavedAccountProfile] lists in SharedPreferences. */
object SavedAccountCodec {
    private fun esc(s: String): String =
        s.replace("\\", "\\\\").replace("|", "\\p").replace("\n", "")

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

    fun encode(profiles: List<SavedAccountProfile>): String =
        profiles.joinToString("\n") { p ->
            "${esc(p.gridKey)}|${esc(p.gridLabel)}|${esc(p.residentName)}|${esc(p.startLocation)}|${p.lastLoginMs}"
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
            val profile = SavedAccountProfile(gridKey, gridLabel.ifBlank { gridKey }, name, start, lastMs)
            if (seen.add(profile.normalizedIdentity())) {
                out += profile
            }
        }
        return out.sortedByDescending { it.lastLoginMs }
    }
}

/** Dependency-free wire codec for persisting recent [TeleportHistoryEntry] items per grid. */
object RecentTeleportCodec {
    private fun esc(s: String): String =
        s.replace("\\", "\\\\").replace("|", "\\p").replace("\n", "")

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

    fun encode(entries: List<app.linkpoint.core.model.TeleportHistoryEntry>): String =
        entries.take(app.linkpoint.core.model.TeleportHistoryFilter.DEFAULT_MAX_RECENT)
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

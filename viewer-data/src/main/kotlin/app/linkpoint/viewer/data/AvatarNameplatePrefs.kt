package app.linkpoint.viewer.data

import androidx.core.content.edit
import app.linkpoint.core.scene.AvatarGroupTitleMode
import app.linkpoint.core.scene.AvatarNameplateDefaults
import app.linkpoint.core.scene.AvatarNameplateMode

/** SharedPreferences keys and defaults for 3D avatar nameplate modes, group titles, and colorization. */
object AvatarNameplatePrefKeys {
    const val LEGACY_SHOW_AVATAR_NAMEPLATES: String = "show_avatar_nameplates"
    const val AVATAR_NAMEPLATE_MODE: String = "avatar_nameplate_mode"
    const val AVATAR_NAMEPLATE_BRIEF_SECONDS: String = "avatar_nameplate_brief_seconds"
    const val AVATAR_GROUP_TITLE_MODE: String = "avatar_group_title_mode"
    const val SHOW_OWN_NAMEPLATE: String = "show_own_nameplate"
    const val HIGHLIGHT_FRIENDS_NAMEPLATES: String = "highlight_friends_nameplates"
    const val COLORIZE_CONTACT_SET_NAMEPLATES: String = "colorize_contact_set_nameplates"
}

/**
 * Visibility mode for projected 3D avatar nameplates (`OFF`, `ON`, `BRIEFLY`).
 *
 * Migrates legacy boolean `show_avatar_nameplates` cleanly when `avatar_nameplate_mode` is unset:
 * `true` maps to [AvatarNameplateMode.ON] and `false` maps to [AvatarNameplateMode.OFF].
 */
var Prefs.avatarNameplateMode: AvatarNameplateMode
    get() {
        val raw = sp.getString(AvatarNameplatePrefKeys.AVATAR_NAMEPLATE_MODE, null)
        if (!raw.isNullOrBlank()) {
            return AvatarNameplateMode.byKey(raw)
        }
        return if (sp.getBoolean(AvatarNameplatePrefKeys.LEGACY_SHOW_AVATAR_NAMEPLATES, true)) {
            AvatarNameplateMode.ON
        } else {
            AvatarNameplateMode.OFF
        }
    }
    set(v) = sp.edit {
        putString(AvatarNameplatePrefKeys.AVATAR_NAMEPLATE_MODE, v.key)
        putBoolean(AvatarNameplatePrefKeys.LEGACY_SHOW_AVATAR_NAMEPLATES, v.isEnabled)
    }

/** Display duration in seconds (`5`, `10`, `15`, or `30`) for `Show briefly` avatar nameplates. */
var Prefs.avatarNameplateBriefSeconds: Int
    get() = AvatarNameplateDefaults.sanitizeBriefSeconds(
        sp.getInt(
            AvatarNameplatePrefKeys.AVATAR_NAMEPLATE_BRIEF_SECONDS,
            AvatarNameplateDefaults.DEFAULT_BRIEF_SECONDS,
        ),
    )
    set(v) = sp.edit {
        putInt(
            AvatarNameplatePrefKeys.AVATAR_NAMEPLATE_BRIEF_SECONDS,
            AvatarNameplateDefaults.sanitizeBriefSeconds(v),
        )
    }

/** Group title visibility mode (`OFF`, `OWN_ONLY`, `ALL`) above 3D avatar nameplates. */
var Prefs.avatarGroupTitleMode: AvatarGroupTitleMode
    get() = AvatarGroupTitleMode.byKey(
        sp.getString(AvatarNameplatePrefKeys.AVATAR_GROUP_TITLE_MODE, AvatarGroupTitleMode.ALL.key),
    )
    set(v) = sp.edit {
        putString(AvatarNameplatePrefKeys.AVATAR_GROUP_TITLE_MODE, v.key)
    }

/** Whether to project the user's own avatar nameplate above their avatar. */
var Prefs.showOwnNameplate: Boolean
    get() = sp.getBoolean(AvatarNameplatePrefKeys.SHOW_OWN_NAMEPLATE, false)
    set(v) = sp.edit {
        putBoolean(AvatarNameplatePrefKeys.SHOW_OWN_NAMEPLATE, v)
    }

/** Whether friends receive warm gold accent styling on 3D avatar nameplates. */
var Prefs.highlightFriendsNameplates: Boolean
    get() = sp.getBoolean(AvatarNameplatePrefKeys.HIGHLIGHT_FRIENDS_NAMEPLATES, true)
    set(v) = sp.edit {
        putBoolean(AvatarNameplatePrefKeys.HIGHLIGHT_FRIENDS_NAMEPLATES, v)
    }

/** Whether Contact Set members receive their set's accent color on 3D avatar nameplates. */
var Prefs.colorizeContactSetNameplates: Boolean
    get() = sp.getBoolean(AvatarNameplatePrefKeys.COLORIZE_CONTACT_SET_NAMEPLATES, true)
    set(v) = sp.edit {
        putBoolean(AvatarNameplatePrefKeys.COLORIZE_CONTACT_SET_NAMEPLATES, v)
    }

internal fun Prefs.setLegacyShowAvatarNameplates(enabled: Boolean) {
    avatarNameplateMode = if (enabled) AvatarNameplateMode.ON else AvatarNameplateMode.OFF
}

package app.linkpoint.viewer.data

import androidx.core.content.edit

// Multi-edge HUD toolbar button layout preferences (Bottom, Left, Right docks + display modes).
// Extracted into a same-package extension file to keep Prefs.kt within its line ceiling.
// Registered in PrefsKeyRegistry under SettingsCategory.APPEARANCE_UI.

const val KEY_HUD_TOOLBAR_LAYOUT: String = "hud_toolbar_layout_v1"

/**
 * Persisted multi-edge HUD toolbar layout stored as a versioned JSON payload. Always normalized on
 * both read and write so corrupt, unknown, or duplicate entries recover safely.
 */
var Prefs.hudToolbarLayoutSettings: HudToolbarLayoutSettings
    get() = HudToolbarLayoutSettings.decodeJson(sp.getString(KEY_HUD_TOOLBAR_LAYOUT, null))
    set(v) {
        val normalized = v.normalized()
        sp.edit {
            if (normalized.isDefault) {
                remove(KEY_HUD_TOOLBAR_LAYOUT)
            } else {
                putString(KEY_HUD_TOOLBAR_LAYOUT, normalized.encodeJson())
            }
        }
    }

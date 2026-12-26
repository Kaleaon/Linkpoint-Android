package app.linkpoint.viewer.data

import androidx.core.content.edit

// Quick-Prefs drawer layout preferences (pinned catalog controls, section order, hidden sections).
// Extracted into a same-package extension file to keep Prefs.kt within its line ceiling.
// Registered in PrefsKeyRegistry under SettingsCategory.APPEARANCE_UI.

const val KEY_QUICK_PREFS_LAYOUT: String = "quick_prefs_layout_v1"

/**
 * Persisted Quick-Prefs drawer layout (pinned controls, built-in section order, and hidden
 * sections) stored as a versioned JSON payload. Always normalized on both read and write so
 * corrupt, unknown, or excluded entries recover safely.
 */
var Prefs.quickPrefsLayoutSettings: QuickPrefsLayoutSettings
    get() = QuickPrefsLayoutSettings.decodeJson(sp.getString(KEY_QUICK_PREFS_LAYOUT, null))
    set(v) {
        val normalized = v.normalized()
        sp.edit {
            if (normalized.isDefault) {
                remove(KEY_QUICK_PREFS_LAYOUT)
            } else {
                putString(KEY_QUICK_PREFS_LAYOUT, normalized.encodeJson())
            }
        }
    }

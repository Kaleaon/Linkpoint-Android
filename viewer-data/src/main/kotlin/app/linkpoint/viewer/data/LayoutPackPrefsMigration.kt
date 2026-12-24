package app.linkpoint.viewer.data

import android.content.SharedPreferences
import androidx.core.content.edit

internal object LayoutPackPrefsMigration {
    const val KEY_LAYOUT = "layout"
    const val DEFAULT_LAYOUT_KEY = "m3_expressive"
    const val LEGACY_DEFAULT_LAYOUT_KEY = "polished"
    const val KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3 = "default_layout_migrated_to_m3"

    const val KEY_PALETTE = "palette"
    const val DEFAULT_PALETTE_KEY = "material_design_dark"
    const val LEGACY_DEFAULT_PALETTE_KEY = "ink"
    const val KEY_DEFAULT_PALETTE_MIGRATED_TO_M3 = "default_palette_migrated_to_m3"

    private val LEGACY_PREFS_SENTINEL_KEYS = arrayOf(
        KEY_LAYOUT,
        KEY_PALETTE,
        "grid",
        "name",
        "remember",
        "start",
        "mcp_enabled",
        "sound_on",
        "crt_effects_enabled",
        "glass_effects_enabled",
        "large_type_enabled",
    )

    fun hasLegacyPrefs(sp: SharedPreferences): Boolean = LEGACY_PREFS_SENTINEL_KEYS.any { sp.contains(it) }

    fun markFreshInstallMigrated(sp: SharedPreferences) {
        if (hasLegacyPrefs(sp)) return
        val missingLayoutFlag = !sp.contains(KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3)
        val missingPaletteFlag = !sp.contains(KEY_DEFAULT_PALETTE_MIGRATED_TO_M3)
        if (!missingLayoutFlag && !missingPaletteFlag) return
        sp.edit {
            if (missingLayoutFlag) putBoolean(KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3, true)
            if (missingPaletteFlag) putBoolean(KEY_DEFAULT_PALETTE_MIGRATED_TO_M3, true)
        }
    }

    fun putFreshInstallMarkersIfNeeded(
        editor: SharedPreferences.Editor,
        sp: SharedPreferences,
        startedWithEmptyPrefs: Boolean,
    ) {
        if (!startedWithEmptyPrefs || hasLegacyPrefs(sp)) return
        if (!sp.contains(KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3)) {
            editor.putBoolean(KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3, true)
        }
        if (!sp.contains(KEY_DEFAULT_PALETTE_MIGRATED_TO_M3)) {
            editor.putBoolean(KEY_DEFAULT_PALETTE_MIGRATED_TO_M3, true)
        }
    }

    fun readLayoutKey(
        sp: SharedPreferences,
        startedWithEmptyPrefs: Boolean,
    ): String {
        if (sp.contains(KEY_LAYOUT)) {
            return sp.getString(KEY_LAYOUT, DEFAULT_LAYOUT_KEY) ?: DEFAULT_LAYOUT_KEY
        }
        if (sp.contains(KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3)) {
            return DEFAULT_LAYOUT_KEY
        }
        if (startedWithEmptyPrefs) {
            sp.edit { putBoolean(KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3, true) }
            return DEFAULT_LAYOUT_KEY
        }
        if (hasLegacyPrefs(sp)) {
            sp.edit {
                putString(KEY_LAYOUT, LEGACY_DEFAULT_LAYOUT_KEY)
                putBoolean(KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3, true)
            }
            return LEGACY_DEFAULT_LAYOUT_KEY
        }
        return DEFAULT_LAYOUT_KEY
    }

    fun writeLayoutKey(
        sp: SharedPreferences,
        value: String,
    ) {
        sp.edit {
            putString(KEY_LAYOUT, value)
            putBoolean(KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3, true)
        }
    }

    fun readPaletteKey(
        sp: SharedPreferences,
        startedWithEmptyPrefs: Boolean,
    ): String {
        if (sp.contains(KEY_PALETTE)) {
            return sp.getString(KEY_PALETTE, DEFAULT_PALETTE_KEY) ?: DEFAULT_PALETTE_KEY
        }
        if (sp.contains(KEY_DEFAULT_PALETTE_MIGRATED_TO_M3)) {
            return DEFAULT_PALETTE_KEY
        }
        if (startedWithEmptyPrefs) {
            sp.edit { putBoolean(KEY_DEFAULT_PALETTE_MIGRATED_TO_M3, true) }
            return DEFAULT_PALETTE_KEY
        }
        if (hasLegacyPrefs(sp)) {
            sp.edit {
                putString(KEY_PALETTE, LEGACY_DEFAULT_PALETTE_KEY)
                putBoolean(KEY_DEFAULT_PALETTE_MIGRATED_TO_M3, true)
            }
            return LEGACY_DEFAULT_PALETTE_KEY
        }
        return DEFAULT_PALETTE_KEY
    }

    fun writePaletteKey(
        sp: SharedPreferences,
        value: String,
    ) {
        sp.edit {
            putString(KEY_PALETTE, value)
            putBoolean(KEY_DEFAULT_PALETTE_MIGRATED_TO_M3, true)
        }
    }
}

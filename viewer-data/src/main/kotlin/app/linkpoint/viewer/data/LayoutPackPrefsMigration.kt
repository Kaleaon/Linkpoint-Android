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

    private val HIGH_FREQUENCY_LEGACY_KEYS = arrayOf(
        KEY_LAYOUT,
        KEY_PALETTE,
        "grid",
        "name",
        "remember",
        "start",
    )

    private val LEGACY_PREFS_SENTINEL_KEYS: Array<String> =
        (
            HIGH_FREQUENCY_LEGACY_KEYS.asSequence() +
                PrefsKeyRegistry.EXACT_KEYS.asSequence().map { it.key } +
                PrefsKeyRegistry.EXCLUDED_EXACT_KEYS.asSequence()
            )
            .filterNot { it == KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3 || it == KEY_DEFAULT_PALETTE_MIGRATED_TO_M3 }
            .distinct()
            .toList()
            .toTypedArray()

    fun isFullyMigrated(sp: SharedPreferences): Boolean = sp.contains(KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3) && sp.contains(KEY_DEFAULT_PALETTE_MIGRATED_TO_M3)

    fun hasLegacyPrefs(sp: SharedPreferences): Boolean = LEGACY_PREFS_SENTINEL_KEYS.any { sp.contains(it) }

    internal class State(private val sp: SharedPreferences) {
        @Volatile
        private var freshInstallMarkersPersisted: Boolean = isFullyMigrated(sp)
        val startedWithEmptyPrefs: Boolean = !freshInstallMarkersPersisted && !hasLegacyPrefs(sp)

        fun ensureFreshInstallMarkersPersisted() {
            if (startedWithEmptyPrefs && !freshInstallMarkersPersisted) {
                markFreshInstallMigrated(sp)
                freshInstallMarkersPersisted = true
            }
        }

        fun putFreshInstallMarkersIfNeeded(editor: SharedPreferences.Editor): Boolean {
            if (!startedWithEmptyPrefs || freshInstallMarkersPersisted) return false
            putFreshInstallMarkersIfNeeded(editor, sp, startedWithEmptyPrefs)
            return true
        }

        fun markFreshInstallMarkersPersisted() {
            freshInstallMarkersPersisted = true
        }

        fun readPaletteKey(): String {
            ensureFreshInstallMarkersPersisted()
            return readPaletteKey(sp, startedWithEmptyPrefs)
        }

        fun readLayoutKey(): String {
            ensureFreshInstallMarkersPersisted()
            return readLayoutKey(sp, startedWithEmptyPrefs)
        }
    }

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

    fun putLayoutKey(
        editor: SharedPreferences.Editor,
        value: String,
    ) {
        val _ = editor.putString(KEY_LAYOUT, value)
        val _ = editor.putBoolean(KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3, true)
    }

    fun writeLayoutKey(
        sp: SharedPreferences,
        value: String,
    ) {
        sp.edit { putLayoutKey(this, value) }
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

    fun putPaletteKey(
        editor: SharedPreferences.Editor,
        value: String,
    ) {
        val _ = editor.putString(KEY_PALETTE, value)
        val _ = editor.putBoolean(KEY_DEFAULT_PALETTE_MIGRATED_TO_M3, true)
    }

    fun writePaletteKey(
        sp: SharedPreferences,
        value: String,
    ) {
        sp.edit { putPaletteKey(this, value) }
    }
}

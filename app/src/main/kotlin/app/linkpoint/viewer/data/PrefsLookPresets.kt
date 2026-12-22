package app.linkpoint.viewer.data

import android.content.SharedPreferences

interface PrefsLookPresets {
    fun loadCinematicLook(): app.linkpoint.core.scene.CinematicLookSettings = app.linkpoint.core.scene.CinematicLookCodec.decodeSettings((this as Prefs).cinematicLookJson)

    fun saveCinematicLook(settings: app.linkpoint.core.scene.CinematicLookSettings) {
        (this as Prefs).cinematicLookJson = app.linkpoint.core.scene.CinematicLookCodec.encodeSettings(settings)
    }

    fun loadSavedLookPresets(): List<app.linkpoint.core.scene.SavedLookPreset> = app.linkpoint.core.scene.CinematicLookCodec.decodePresets((this as Prefs).savedLookPresetsJson)

    fun saveSavedLookPresets(presets: List<app.linkpoint.core.scene.SavedLookPreset>) {
        (this as Prefs).savedLookPresetsJson = app.linkpoint.core.scene.CinematicLookCodec.encodePresets(presets)
    }

    fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) {
        (this as Prefs).sp.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener,
    ) {
        (this as Prefs).sp.unregisterOnSharedPreferenceChangeListener(listener)
    }
}

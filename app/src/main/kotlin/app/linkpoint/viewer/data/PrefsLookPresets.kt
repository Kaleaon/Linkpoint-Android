package app.linkpoint.viewer.data

import android.content.SharedPreferences

internal fun Prefs.loadCinematicLookPreset(): app.linkpoint.core.scene.CinematicLookSettings = app.linkpoint.core.scene.CinematicLookCodec.decodeSettings(cinematicLookJson)

internal fun Prefs.saveCinematicLookPreset(settings: app.linkpoint.core.scene.CinematicLookSettings) {
    cinematicLookJson = app.linkpoint.core.scene.CinematicLookCodec.encodeSettings(settings)
}

internal fun Prefs.loadSavedLookPresetList(): List<app.linkpoint.core.scene.SavedLookPreset> = app.linkpoint.core.scene.CinematicLookCodec.decodePresets(savedLookPresetsJson)

internal fun Prefs.saveSavedLookPresetList(presets: List<app.linkpoint.core.scene.SavedLookPreset>) {
    savedLookPresetsJson = app.linkpoint.core.scene.CinematicLookCodec.encodePresets(presets)
}

internal fun Prefs.registerPrefsChangeListener(
    listener: SharedPreferences.OnSharedPreferenceChangeListener,
) {
    sp.registerOnSharedPreferenceChangeListener(listener)
}

internal fun Prefs.unregisterPrefsChangeListener(
    listener: SharedPreferences.OnSharedPreferenceChangeListener,
) {
    sp.unregisterOnSharedPreferenceChangeListener(listener)
}

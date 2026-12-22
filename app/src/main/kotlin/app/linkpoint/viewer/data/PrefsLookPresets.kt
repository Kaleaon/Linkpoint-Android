package app.linkpoint.viewer.data

import android.content.SharedPreferences

fun Prefs.loadCinematicLook(): app.linkpoint.core.scene.CinematicLookSettings = app.linkpoint.core.scene.CinematicLookCodec.decodeSettings(cinematicLookJson)

fun Prefs.saveCinematicLook(settings: app.linkpoint.core.scene.CinematicLookSettings) {
    cinematicLookJson = app.linkpoint.core.scene.CinematicLookCodec.encodeSettings(settings)
}

fun Prefs.loadSavedLookPresets(): List<app.linkpoint.core.scene.SavedLookPreset> = app.linkpoint.core.scene.CinematicLookCodec.decodePresets(savedLookPresetsJson)

fun Prefs.saveSavedLookPresets(presets: List<app.linkpoint.core.scene.SavedLookPreset>) {
    savedLookPresetsJson = app.linkpoint.core.scene.CinematicLookCodec.encodePresets(presets)
}

fun Prefs.registerOnSharedPreferenceChangeListener(
    listener: SharedPreferences.OnSharedPreferenceChangeListener,
) {
    sp.registerOnSharedPreferenceChangeListener(listener)
}

fun Prefs.unregisterOnSharedPreferenceChangeListener(
    listener: SharedPreferences.OnSharedPreferenceChangeListener,
) {
    sp.unregisterOnSharedPreferenceChangeListener(listener)
}

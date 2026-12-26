package app.linkpoint.viewer

import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.SavedLookPreset
import java.util.UUID

fun upsertSavedLookPreset(
    existing: List<SavedLookPreset>,
    name: String,
    settings: CinematicLookSettings,
    idFactory: () -> String = { UUID.randomUUID().toString().take(8) },
): List<SavedLookPreset>? {
    val clean = name.trim().take(SavedLookPreset.MAX_NAME_LENGTH)
    if (clean.isEmpty()) return null
    val newPreset = SavedLookPreset(
        id = idFactory(),
        name = clean,
        settings = settings.sanitized(),
    ).sanitized()
    return (existing.filterNot { it.name.equals(clean, ignoreCase = true) } + newPreset)
        .takeLast(SavedLookPreset.MAX_SAVED_LOOK_PRESETS)
}

fun removeSavedLookPreset(
    existing: List<SavedLookPreset>,
    id: String,
): List<SavedLookPreset> = existing.filterNot { it.id == id }

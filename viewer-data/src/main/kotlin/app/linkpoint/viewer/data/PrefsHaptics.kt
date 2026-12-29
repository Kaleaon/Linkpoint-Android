package app.linkpoint.viewer.data

import androidx.core.content.edit

// Beat-reactive parcel music haptic preferences (strictly opt-in, OFF by default).
// All preference keys are registered in PrefsKeyRegistry.

/** Opt-in beat-reactive haptics driven by live parcel music bass onsets (defaults to off). */
var Prefs.musicBeatHapticsEnabled: Boolean
    get() = sp.getBoolean("music_beat_haptics_enabled", false)
    set(v) = sp.edit { putBoolean("music_beat_haptics_enabled", v) }

/** Intensity multiplier (`0.0f..1.0f`) for beat-reactive parcel music haptics. */
var Prefs.musicBeatHapticsIntensity: Float
    get() = sp.getFloat("music_beat_haptics_intensity", 0.7f).coerceIn(0f, 1f)
    set(v) = sp.edit { putFloat("music_beat_haptics_intensity", v.coerceIn(0f, 1f)) }

/** Opt-in haptic spatial compass and proximity guidance for beacons, tracked friends, and tour stops. */
var Prefs.wayfindingHapticsEnabled: Boolean
    get() = sp.getBoolean("wayfinding_haptics_enabled", false)
    set(v) = sp.edit { putBoolean("wayfinding_haptics_enabled", v) }

/** Intensity multiplier (`0.0f..1.0f`) for spatial wayfinding compass and proximity haptics. */
var Prefs.wayfindingHapticsIntensity: Float
    get() = sp.getFloat("wayfinding_haptics_intensity", 0.8f).coerceIn(0f, 1f)
    set(v) = sp.edit { putFloat("wayfinding_haptics_intensity", v.coerceIn(0f, 1f)) }

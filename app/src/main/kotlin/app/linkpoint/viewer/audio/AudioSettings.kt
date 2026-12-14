package app.linkpoint.viewer.audio

import app.linkpoint.viewer.data.Prefs

/**
 * Full Second Life-style audio mixer settings: master gain/mute, 3D in-world object sounds
 * (with Ears at Camera vs Avatar), parcel music stream, parcel media, and local UI sounds.
 */
data class AudioSettings(
    val masterMuted: Boolean = false,
    val masterVolume: Float = 1.0f,
    val soundOn: Boolean = true,
    val soundVolume: Float = 0.8f,
    val musicOn: Boolean = true,
    val musicVolume: Float = 0.6f,
    val mediaOn: Boolean = true,
    val mediaVolume: Float = 0.75f,
    val uiSoundsOn: Boolean = true,
    val uiSoundsVolume: Float = 0.7f,
    val uiInteractionSoundsOn: Boolean = true,
    val uiPackAudioThemeEnabled: Boolean = true,
    val earsAtCamera: Boolean = true,
    val headTrackedSpatialAudio: Boolean = true,
) {
    val effectiveSoundOn: Boolean get() = !masterMuted && soundOn
    val effectiveSoundVolume: Float get() = if (effectiveSoundOn) (masterVolume * soundVolume).coerceIn(0f, 1f) else 0f

    val effectiveMusicOn: Boolean get() = !masterMuted && musicOn
    val effectiveMusicVolume: Float get() = if (effectiveMusicOn) (masterVolume * musicVolume).coerceIn(0f, 1f) else 0f

    val effectiveMediaOn: Boolean get() = !masterMuted && mediaOn
    val effectiveMediaVolume: Float get() = if (effectiveMediaOn) (masterVolume * mediaVolume).coerceIn(0f, 1f) else 0f

    val effectiveUiOn: Boolean get() = !masterMuted && uiSoundsOn
    val effectiveUiVolume: Float get() = if (effectiveUiOn) (masterVolume * uiSoundsVolume).coerceIn(0f, 1f) else 0f

    val effectiveUiInteractionOn: Boolean get() = effectiveUiOn && uiInteractionSoundsOn
    val effectiveUiInteractionVolume: Float
        get() = if (effectiveUiInteractionOn) (masterVolume * uiSoundsVolume).coerceIn(0f, 1f) else 0f

    companion object {
        fun load(p: Prefs) = AudioSettings(
            masterMuted = p.masterMuted,
            masterVolume = p.masterVolume,
            soundOn = p.soundOn,
            soundVolume = p.soundVolume,
            musicOn = p.musicOn,
            musicVolume = p.musicVolume,
            mediaOn = p.mediaOn,
            mediaVolume = p.mediaVolume,
            uiSoundsOn = p.uiSoundsOn,
            uiSoundsVolume = p.uiSoundsVolume,
            uiInteractionSoundsOn = p.uiInteractionSoundsOn,
            uiPackAudioThemeEnabled = p.uiPackAudioThemeEnabled,
            earsAtCamera = p.earsAtCamera,
            headTrackedSpatialAudio = p.headTrackedSpatialAudio,
        )
    }
}

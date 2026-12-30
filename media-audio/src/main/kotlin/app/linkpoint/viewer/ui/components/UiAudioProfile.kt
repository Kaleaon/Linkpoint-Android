package app.linkpoint.viewer.ui.components

import androidx.annotation.StringRes
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.theme.NavChrome

/**
 * Acoustic timbre profiles mapped across all 21 [NavChrome] layout packs, plus [NEUTRAL]
 * when "Layout-pack acoustic themes" is disabled.
 */
enum class UiAudioProfile(
    private val labelKey: MediaAudioStringKey,
) {
    RETRO_CONSOLE(MediaAudioStringKey.SOUND_AUDIO_PROFILE_RETRO_CONSOLE),
    TACTICAL_SCIFI(MediaAudioStringKey.SOUND_AUDIO_PROFILE_TACTICAL_SCIFI),
    GLASS_AND_AQUA(MediaAudioStringKey.SOUND_AUDIO_PROFILE_GLASS_AQUA),
    MINIMAL_EDITORIAL(MediaAudioStringKey.SOUND_AUDIO_PROFILE_MINIMAL_EDITORIAL),
    NEUTRAL(MediaAudioStringKey.SOUND_AUDIO_PROFILE_NEUTRAL),
    ;

    @get:StringRes
    val labelRes: Int
        get() = MediaAudioHostBridge.stringResId(labelKey)
}

/**
 * Exhaustively maps all 21 [NavChrome] layout packs to one of four tonal profiles,
 * or returns [UiAudioProfile.NEUTRAL] when [packThemeEnabled] is `false`.
 */
fun resolveUiAudioProfile(
    navChrome: NavChrome,
    packThemeEnabled: Boolean = true,
): UiAudioProfile {
    if (!packThemeEnabled) return UiAudioProfile.NEUTRAL
    return when (navChrome) {
        NavChrome.PIP_BOY,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        -> UiAudioProfile.RETRO_CONSOLE

        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.STARGATE_COMMAND,
        NavChrome.ORBITAL_HUD,
        NavChrome.CYBERPUNK,
        -> UiAudioProfile.TACTICAL_SCIFI

        NavChrome.LIQUID_GLASS,
        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        NavChrome.PSP_XMB,
        NavChrome.BOTTOM_DOCK,
        NavChrome.SKEUOMORPH,
        NavChrome.M3_EXPRESSIVE,
        -> UiAudioProfile.GLASS_AND_AQUA

        NavChrome.SWISS_GRID,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.LEFT_RAIL,
        NavChrome.TOP_PIVOT,
        NavChrome.COMPACT_DOCK,
        NavChrome.BRUTALIST,
        -> UiAudioProfile.MINIMAL_EDITORIAL
    }
}

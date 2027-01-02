package app.linkpoint.viewer.ui

/**
 * Canonical section keys and progressive-disclosure defaults for Sound Controls screens,
 * mirroring `soundControls` in `declutter-contracts.v1.json`.
 */
object SoundControlsSectionIds {
    const val MASTER_MIXER = "master_mixer"
    const val UI_SOUNDS_PRIMARY = "ui_sounds_primary"
    const val PARCEL_MUSIC_PRIMARY = "parcel_music_primary"
    const val LOCAL_3D_PRIMARY = "local_3d_primary"

    const val UI_SOUNDS_CATEGORIES = "ui_sounds_categories"
    const val UI_SOUNDS_PREVIEWS = "ui_sounds_previews"
    const val PARCEL_MUSIC_CUSTOM_STREAM = "parcel_music_custom_stream"
    const val PARCEL_MUSIC_BOOKMARKS = "parcel_music_bookmarks"
    const val PARCEL_MUSIC_RECENT_TRACKS = "parcel_music_recent_tracks"
    const val LOCAL_3D_SPATIAL_RADAR = "local_3d_spatial_radar"
    const val LOCAL_3D_LIVE_MIXER = "local_3d_live_mixer"
    const val LOCAL_3D_SOUND_EXPLORER = "local_3d_sound_explorer"

    const val SHOW_ACTIVE_OVERRIDE_BADGES = true
    const val UI_SOUND_EVENT_CARDS_USE_ACCORDION_SEMANTICS = true

    val DEFAULT_EXPANDED_SECTIONS: Set<String> = linkedSetOf(
        MASTER_MIXER,
        UI_SOUNDS_PRIMARY,
        PARCEL_MUSIC_PRIMARY,
        LOCAL_3D_PRIMARY,
    )

    val DEFAULT_COLLAPSED_SECTIONS: Set<String> = linkedSetOf(
        UI_SOUNDS_CATEGORIES,
        UI_SOUNDS_PREVIEWS,
        PARCEL_MUSIC_CUSTOM_STREAM,
        PARCEL_MUSIC_BOOKMARKS,
        PARCEL_MUSIC_RECENT_TRACKS,
        LOCAL_3D_SPATIAL_RADAR,
        LOCAL_3D_LIVE_MIXER,
        LOCAL_3D_SOUND_EXPLORER,
    )
}

/**
 * Returns whether [sectionId] should start expanded by default per `declutter-contracts.v1.json`.
 */
fun isSoundControlsSectionDefaultExpanded(sectionId: String): Boolean {
    if (sectionId in SoundControlsSectionIds.DEFAULT_COLLAPSED_SECTIONS) return false
    return sectionId in SoundControlsSectionIds.DEFAULT_EXPANDED_SECTIONS
}

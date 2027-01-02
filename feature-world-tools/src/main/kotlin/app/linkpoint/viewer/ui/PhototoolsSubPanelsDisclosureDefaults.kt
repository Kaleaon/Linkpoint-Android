package app.linkpoint.viewer.ui

/**
 * Canonical section keys and progressive-disclosure defaults for Phototools sub-panels,
 * mirroring `phototoolsSubPanels` in `declutter-contracts.v1.json`.
 */
object PhototoolsSubPanelSectionIds {
    const val VIDEO_PRIMARY = "video_primary"
    const val STUDIO_RIG_PRIMARY = "studio_rig_primary"
    const val DOF_PRIMARY = "dof_primary"

    const val VIDEO_TIMELAPSE_HYPERLAPSE_ADVANCED = "video_timelapse_hyperlapse_advanced"
    const val STUDIO_RIG_COLOR_GEL = "studio_rig_color_gel"
    const val STUDIO_RIG_SLOT_TUNING = "studio_rig_slot_tuning"
    const val DOF_RACK_FOCUS = "dof_rack_focus"

    const val SHOW_ACTIVE_OVERRIDE_BADGES = true

    val DEFAULT_EXPANDED_SECTIONS: Set<String> = linkedSetOf(
        VIDEO_PRIMARY,
        STUDIO_RIG_PRIMARY,
        DOF_PRIMARY,
    )

    val DEFAULT_COLLAPSED_SECTIONS: Set<String> = linkedSetOf(
        VIDEO_TIMELAPSE_HYPERLAPSE_ADVANCED,
        STUDIO_RIG_COLOR_GEL,
        STUDIO_RIG_SLOT_TUNING,
        DOF_RACK_FOCUS,
    )
}

/**
 * Returns whether [sectionId] should start expanded by default per `declutter-contracts.v1.json`.
 */
fun isPhototoolsSubPanelSectionDefaultExpanded(sectionId: String): Boolean {
    if (sectionId in PhototoolsSubPanelSectionIds.DEFAULT_COLLAPSED_SECTIONS) return false
    return sectionId in PhototoolsSubPanelSectionIds.DEFAULT_EXPANDED_SECTIONS
}

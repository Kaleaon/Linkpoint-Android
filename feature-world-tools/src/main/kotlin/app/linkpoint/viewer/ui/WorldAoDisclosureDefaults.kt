package app.linkpoint.viewer.ui

/**
 * Canonical section keys and progressive-disclosure defaults for World AO and Dance Deck,
 * mirroring `worldAo` in `declutter-contracts.v1.json`.
 */
object WorldAoSectionIds {
    const val AO_TRANSPORT = "ao_transport"
    const val AO_MASTER_TOGGLE = "ao_master_toggle"
    const val DANCE_BEAT_CLOCK = "dance_beat_clock"

    const val AO_SET_MANAGEMENT = "ao_set_management"
    const val AO_SLOT_DETAILS = "ao_slot_details"
    const val DANCE_SYNCED_GROUP = "dance_synced_group"
    const val DANCE_QUEUE_DETAILS = "dance_queue_details"

    const val SHOW_ACTIVE_OVERRIDE_BADGES = true

    val ALWAYS_VISIBLE_SECTIONS: Set<String> = linkedSetOf(
        AO_TRANSPORT,
        AO_MASTER_TOGGLE,
        DANCE_BEAT_CLOCK,
    )

    val DEFAULT_COLLAPSED_SECTIONS: Set<String> = linkedSetOf(
        AO_SET_MANAGEMENT,
        AO_SLOT_DETAILS,
        DANCE_SYNCED_GROUP,
        DANCE_QUEUE_DETAILS,
    )
}

/**
 * Returns whether [sectionId] should start expanded by default per `declutter-contracts.v1.json`.
 */
fun isWorldAoSectionDefaultExpanded(sectionId: String): Boolean {
    if (sectionId in WorldAoSectionIds.DEFAULT_COLLAPSED_SECTIONS) return false
    return sectionId in WorldAoSectionIds.ALWAYS_VISIBLE_SECTIONS
}

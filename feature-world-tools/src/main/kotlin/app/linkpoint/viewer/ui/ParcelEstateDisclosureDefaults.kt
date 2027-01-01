package app.linkpoint.viewer.ui

/**
 * Canonical section keys and progressive-disclosure defaults for Parcel and Estate admin
 * screens, mirroring `parcelEstateAdmin` in `declutter-contracts.v1.json`.
 */
object ParcelEstateSectionIds {
    const val PARCEL_HERO = "parcel_hero"
    const val PARCEL_MEDIA_STREAM = "parcel_media_stream"
    const val WATCHDOG_URGENT_LEASES = "watchdog_urgent_leases"

    const val PARCEL_PRIM_CAPACITY = "parcel_prim_capacity"
    const val PARCEL_OWNERSHIP_ACCESS = "parcel_ownership_access"
    const val PARCEL_RIGHTS_FLAGS = "parcel_rights_flags"
    const val PARCEL_LANDING = "parcel_landing"
    const val PARCEL_AVATAR_PRIVACY = "parcel_avatar_privacy"
    const val PARCEL_SHARED_MEDIA = "parcel_shared_media"
    const val PARCEL_ACCESS_PASS = "parcel_access_pass"
    const val PARCEL_ALLOWED_BANNED = "parcel_allowed_banned"
    const val PARCEL_TERRAFORM_BRUSH = "parcel_terraform_brush"

    const val ESTATE_REGION_FLAGS = "estate_region_flags"
    const val ESTATE_FLAGS = "estate_flags"
    const val ESTATE_DEBUG_SWITCHES = "estate_debug_switches"
    const val ESTATE_OBJECT_RETURN = "estate_object_return"
    const val ESTATE_DANGER_ACTIONS = "estate_danger_actions"

    const val PATHFINDING_TERRAIN_WALKABILITY = "pathfinding_terrain_walkability"
    const val WATCHDOG_UPCOMING_LEASES = "watchdog_upcoming_leases"

    val DEFAULT_EXPANDED_SECTIONS: Set<String> = linkedSetOf(
        PARCEL_HERO,
        PARCEL_MEDIA_STREAM,
        WATCHDOG_URGENT_LEASES,
    )

    val DEFAULT_COLLAPSED_SECTIONS: Set<String> = linkedSetOf(
        PARCEL_PRIM_CAPACITY,
        PARCEL_OWNERSHIP_ACCESS,
        PARCEL_RIGHTS_FLAGS,
        PARCEL_LANDING,
        PARCEL_AVATAR_PRIVACY,
        PARCEL_SHARED_MEDIA,
        PARCEL_ACCESS_PASS,
        PARCEL_ALLOWED_BANNED,
        PARCEL_TERRAFORM_BRUSH,
        ESTATE_REGION_FLAGS,
        ESTATE_FLAGS,
        ESTATE_DEBUG_SWITCHES,
        ESTATE_OBJECT_RETURN,
        ESTATE_DANGER_ACTIONS,
        PATHFINDING_TERRAIN_WALKABILITY,
        WATCHDOG_UPCOMING_LEASES,
    )

    val DANGER_SECTIONS: Set<String> = linkedSetOf(
        ESTATE_DEBUG_SWITCHES,
        ESTATE_OBJECT_RETURN,
        ESTATE_DANGER_ACTIONS,
    )
}

/**
 * Returns whether [sectionId] should start expanded by default per `declutter-contracts.v1.json`.
 * Danger sections always start collapsed regardless of other configuration.
 */
fun isParcelEstateSectionDefaultExpanded(sectionId: String): Boolean {
    if (sectionId in ParcelEstateSectionIds.DANGER_SECTIONS) return false
    if (sectionId in ParcelEstateSectionIds.DEFAULT_COLLAPSED_SECTIONS) return false
    return sectionId in ParcelEstateSectionIds.DEFAULT_EXPANDED_SECTIONS
}

/**
 * Returns whether [sectionId] is classified as a danger-zone accordion section.
 */
fun isParcelEstateDangerSection(sectionId: String): Boolean = sectionId in ParcelEstateSectionIds.DANGER_SECTIONS

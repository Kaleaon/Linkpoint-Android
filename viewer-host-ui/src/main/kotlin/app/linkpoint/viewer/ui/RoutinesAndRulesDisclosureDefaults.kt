package app.linkpoint.viewer.ui

/**
 * Canonical section keys and progressive-disclosure defaults for Routines & Rules editors,
 * mirroring `routinesAndRules` in `declutter-contracts.v1.json`.
 */
object RoutinesAndRulesSectionIds {
    const val RULE_CORE = "rule_core"
    const val ROUTINE_CORE = "routine_core"

    const val RULE_GUARD_CONDITIONS = "rule_guard_conditions"
    const val RULE_DEBOUNCE_COOLDOWN = "rule_debounce_cooldown"
    const val ROUTINE_ICON_PICKER = "routine_icon_picker"
    const val ROUTINE_ADVANCED_STEP_OPTIONS = "routine_advanced_step_options"

    const val SHOW_ACTIVE_OVERRIDE_BADGES = true

    val DEFAULT_EXPANDED_SECTIONS: Set<String> = linkedSetOf(
        RULE_CORE,
        ROUTINE_CORE,
    )

    val DEFAULT_COLLAPSED_SECTIONS: Set<String> = linkedSetOf(
        RULE_GUARD_CONDITIONS,
        RULE_DEBOUNCE_COOLDOWN,
        ROUTINE_ICON_PICKER,
        ROUTINE_ADVANCED_STEP_OPTIONS,
    )
}

/**
 * Returns whether [sectionId] should start expanded by default per `declutter-contracts.v1.json`.
 */
fun isRoutinesAndRulesSectionDefaultExpanded(sectionId: String): Boolean {
    if (sectionId in RoutinesAndRulesSectionIds.DEFAULT_COLLAPSED_SECTIONS) return false
    return sectionId in RoutinesAndRulesSectionIds.DEFAULT_EXPANDED_SECTIONS
}

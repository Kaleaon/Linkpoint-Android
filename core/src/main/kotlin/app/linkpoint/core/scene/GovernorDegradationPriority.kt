package app.linkpoint.core.scene

/**
 * User-selectable trade-off controlling how `AdaptiveFrameGovernor` and `SharedCrowdBudgetPolicy`
 * prioritize world geometry versus nearby avatars when stepping down under frame-time load.
 *
 * Hard safety ceilings for thermal throttling, Battery Saver, and [app.linkpoint.core.DeviceTier.CONSTRAINED]
 * remain enforced regardless of the selected priority mode.
 */
enum class GovernorDegradationPriority(val key: String) {
    /** Default balanced degradation of world detail and avatar budgets together. */
    BALANCED("balanced"),

    /** Preserves avatar complexity and nearby avatar draw slots by trimming world detail first. */
    PROTECT_AVATARS("protect_avatars"),

    /** Preserves world draw distance and geometry detail by trimming avatar budgets first. */
    PROTECT_WORLD("protect_world"),
    ;

    companion object {
        val DEFAULT: GovernorDegradationPriority = BALANCED

        fun byKey(key: String?): GovernorDegradationPriority = entries.firstOrNull {
            it.key.equals(key, ignoreCase = true) || it.name.equals(key, ignoreCase = true)
        } ?: DEFAULT
    }
}

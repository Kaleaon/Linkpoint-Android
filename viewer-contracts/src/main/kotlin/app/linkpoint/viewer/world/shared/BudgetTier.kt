package app.linkpoint.viewer.world.shared

/**
 * Adaptive frame-time governor budget tier shared across rendering and UI capability state.
 */
enum class BudgetTier(val level: Int, val label: String) {
    FULL(0, "Full"),
    BALANCED(1, "Balanced"),
    CONSERVE(2, "Conserve"),
}

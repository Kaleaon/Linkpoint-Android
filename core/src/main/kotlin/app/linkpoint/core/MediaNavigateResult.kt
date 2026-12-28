package app.linkpoint.core

/** The outcome of a plugin-reported navigation (design §6, Phase 5). */
sealed interface MediaNavigateResult {
    data object Allowed : MediaNavigateResult
    data class BounceBack(val url: String) : MediaNavigateResult
    data object Failed : MediaNavigateResult
}

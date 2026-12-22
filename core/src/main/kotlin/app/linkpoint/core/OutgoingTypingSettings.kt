package app.linkpoint.core

/**
 * Outgoing typing animation and indicator preferences for [ViewerSession].
 *
 * All three flags default to `true` to match Official Second Life Viewer (`PlayTypingAnim`) and
 * Firestorm Viewer (`PlayTypingAnim`, `FSSendTypingState`) defaults without changing behavior for
 * existing residents on upgrade.
 */
data class OutgoingTypingSettings(
    val playTypingAnimation: Boolean = true,
    val sendLocalTypingIndicators: Boolean = true,
    val sendImTypingIndicators: Boolean = true,
) {
    companion object {
        val DEFAULT = OutgoingTypingSettings()
    }
}

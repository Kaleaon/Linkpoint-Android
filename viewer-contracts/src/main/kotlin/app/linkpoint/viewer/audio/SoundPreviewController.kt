package app.linkpoint.viewer.audio

/**
 * Narrow contract for stopping an active local sound preview when a Compose screen or sheet
 * pauses or leaves composition, decoupling `:viewer-ui-components` from `:media-audio`.
 */
interface SoundPreviewController {
    fun stop()
}

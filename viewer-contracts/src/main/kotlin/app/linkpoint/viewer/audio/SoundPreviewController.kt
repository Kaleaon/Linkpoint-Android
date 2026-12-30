package app.linkpoint.viewer.audio

/**
 * Narrow contract for stopping local sound preview playback when a UI surface pauses or leaves
 * composition, allowing `:viewer-ui-components` to bind lifecycle cleanup without depending on
 * `:media-audio`.
 */
interface SoundPreviewController {
    fun stop()
}

package app.linkpoint.viewer.audio

import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Typed outcome of a local inventory sound preview playback attempt. */
enum class InventorySoundPreviewPlayResult {
    STARTED,
    MUTED,
    APP_BACKGROUNDED,
    VOICE_OR_CALL_ACTIVE,
    SYSTEM_POLICY_BLOCKED,
    AUDIO_FOCUS_DENIED,
    ASSET_UNAVAILABLE,
    PLAYBACK_FAILED,
}

/**
 * Narrow host contract for local-only inventory sound previews, decoupling feature UI modules
 * from `:media-audio`.
 */
interface InventorySoundPreviewContract : SoundPreviewController {
    /** Currently auditioned local inventory sound UUID, or `null` when idle. */
    val playingSoundId: StateFlow<UUID?>

    /**
     * Sound UUID whose most recent local preview failed asynchronously during decode or
     * playback, or `null` when no async failure is active.
     */
    val playbackFailureSoundId: StateFlow<UUID?>

    fun play(soundId: UUID): Boolean

    fun playWithResult(soundId: UUID): InventorySoundPreviewPlayResult

    fun clearPlaybackFailure()

    fun release()
}

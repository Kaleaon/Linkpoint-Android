package app.linkpoint.viewer.ui.components

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus

private fun streamActivityGain(status: StreamStatus): Float = when (status) {
    StreamStatus.PLAYING -> WinampEqMath.PLAYING_STREAM_GAIN
    StreamStatus.PREPARING -> WinampEqMath.PREPARING_STREAM_GAIN
    StreamStatus.IDLE, StreamStatus.PAUSED, StreamStatus.ERROR -> 0f
}

fun WinampEqMath.fromLiveTelemetry(
    parcelAudio: ParcelAudioState,
    audioSettings: AudioSettings,
    connectionState: ConnectionState,
    fps: Int?,
    bars: Int,
): WinampEqTelemetry {
    val musicGain = streamActivityGain(parcelAudio.music) * audioSettings.effectiveMusicVolume.coerceIn(0f, 1f)
    val mediaGain = streamActivityGain(parcelAudio.mediaStatus) * audioSettings.effectiveMediaVolume.coerceIn(0f, 1f)
    return fromLiveTelemetry(
        musicGain = musicGain,
        mediaGain = mediaGain,
        connectionState = connectionState,
        fps = fps,
        bars = bars,
    )
}

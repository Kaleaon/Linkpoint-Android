package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun statusText(
    s: StreamStatus,
    message: String?,
    enabled: Boolean,
): String = when {
    !enabled -> stringResource(FeatureWorldToolsR.string.world_sound_stream_status_off_muted)
    s == StreamStatus.ERROR -> message ?: stringResource(FeatureWorldToolsR.string.world_sound_stream_status_could_not_play)
    s == StreamStatus.PREPARING -> message ?: stringResource(FeatureWorldToolsR.string.world_sound_stream_status_connecting)
    s == StreamStatus.PLAYING -> stringResource(FeatureWorldToolsR.string.world_sound_stream_status_playing)
    s == StreamStatus.PAUSED -> stringResource(FeatureWorldToolsR.string.world_sound_stream_status_paused)
    else -> message?.takeIf { it.isNotBlank() } ?: stringResource(FeatureWorldToolsR.string.world_sound_stream_status_idle)
}

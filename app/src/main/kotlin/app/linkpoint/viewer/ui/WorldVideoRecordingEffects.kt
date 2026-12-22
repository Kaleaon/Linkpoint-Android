package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoRecordingState
import app.linkpoint.viewer.world.VideoStopReason
import app.linkpoint.viewer.world.ViewportVideoMediaStore
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun WorldVideoRecordingSideEffects(
    videoRecordingStateFlow: StateFlow<VideoRecordingSnapshot>,
    context: Context,
    isFreezeFrameEnabled: () -> Boolean,
    onDisableFreezeFrame: () -> Unit,
    getCaptureStatus: () -> String?,
    onCaptureStatusChange: (String?) -> Unit,
    onHaptic: (HapticEffect) -> Unit,
) {
    val currentIsFreezeFrameEnabled by rememberUpdatedState(isFreezeFrameEnabled)
    val currentOnDisableFreezeFrame by rememberUpdatedState(onDisableFreezeFrame)
    val currentGetCaptureStatus by rememberUpdatedState(getCaptureStatus)
    val currentOnCaptureStatusChange by rememberUpdatedState(onCaptureStatusChange)
    val currentOnHaptic by rememberUpdatedState(onHaptic)

    LaunchedEffect(videoRecordingStateFlow, context) {
        var lastObservedVideoState = VideoRecordingState.IDLE
        var lastHandledVideoClipUri: String? = null
        videoRecordingStateFlow.collect { snapshot ->
            if (snapshot.isRecording && currentIsFreezeFrameEnabled()) {
                currentOnDisableFreezeFrame()
            }
            val currentState = snapshot.state
            val clip = snapshot.lastSavedClip
            when {
                currentState == VideoRecordingState.RECORDING && lastObservedVideoState != VideoRecordingState.RECORDING -> {
                    currentOnCaptureStatusChange(
                        context.getString(
                            R.string.phototools_video_status_recording,
                            context.getString(snapshot.resolution.labelRes),
                            ViewportVideoMediaStore.formatDurationLabel(snapshot.elapsedMs),
                        ),
                    )
                }

                currentState == VideoRecordingState.IDLE && lastObservedVideoState != VideoRecordingState.IDLE -> {
                    val clipUriStr = clip?.uri?.toString()
                    val newClipSaved = clip != null && clipUriStr != lastHandledVideoClipUri
                    if (newClipSaved) {
                        lastHandledVideoClipUri = clipUriStr
                        currentOnHaptic(HapticEffect.CONFIRM)
                    }
                    val nextStatus = when (snapshot.lastStopReason) {
                        VideoStopReason.BACKGROUNDED -> context.getString(R.string.phototools_video_status_stopped_background)

                        VideoStopReason.SEVERE_THERMAL -> context.getString(R.string.phototools_video_status_stopped_thermal)

                        VideoStopReason.DURATION_LIMIT -> context.getString(R.string.phototools_video_status_stopped_duration)

                        VideoStopReason.LOW_STORAGE -> context.getString(R.string.phototools_video_status_stopped_storage)

                        VideoStopReason.POWER_OR_THERMAL_POLICY -> context.getString(R.string.phototools_video_status_stopped_policy)

                        else -> if (newClipSaved) {
                            context.getString(
                                R.string.phototools_video_status_saved,
                                LocaleFormatters.isolateBidi(clip.displayName),
                            )
                        } else {
                            currentGetCaptureStatus()
                        }
                    }
                    currentOnCaptureStatusChange(nextStatus)
                }

                currentState == VideoRecordingState.ERROR && lastObservedVideoState != VideoRecordingState.ERROR -> {
                    currentOnHaptic(HapticEffect.REJECT)
                    val reason = resolveVideoRecordingErrorReason(context, snapshot)
                    currentOnCaptureStatusChange(context.getString(R.string.phototools_video_status_failed, reason))
                }
            }
            lastObservedVideoState = currentState
        }
    }
}

internal fun resolveVideoRecordingErrorReason(
    ctx: Context,
    snapshot: VideoRecordingSnapshot,
): String {
    val blockReasonString = when (snapshot.lastBlockReason) {
        VideoPolicyBlockReason.CONSTRAINED_DEVICE ->
            ctx.getString(R.string.phototools_video_block_constrained_device)

        VideoPolicyBlockReason.LOW_GRAPHICS_PRESET ->
            ctx.getString(R.string.phototools_video_block_low_graphics_preset)

        VideoPolicyBlockReason.BATTERY_SAVER ->
            ctx.getString(R.string.phototools_video_block_battery_saver)

        VideoPolicyBlockReason.THERMAL_THROTTLING ->
            ctx.getString(R.string.phototools_video_block_thermal_throttling)

        VideoPolicyBlockReason.CONSERVE_BUDGET ->
            ctx.getString(R.string.phototools_video_block_conserve_budget)

        VideoPolicyBlockReason.GPU_OVERLOADED ->
            ctx.getString(R.string.phototools_video_block_gpu_overloaded)

        VideoPolicyBlockReason.INSUFFICIENT_STORAGE ->
            ctx.getString(R.string.phototools_video_block_insufficient_storage)

        null -> null
    }
    if (blockReasonString != null) return blockReasonString

    val stopReasonString = when (snapshot.lastStopReason) {
        VideoStopReason.BACKGROUNDED -> ctx.getString(R.string.phototools_video_status_stopped_background)
        VideoStopReason.SEVERE_THERMAL -> ctx.getString(R.string.phototools_video_status_stopped_thermal)
        VideoStopReason.DURATION_LIMIT -> ctx.getString(R.string.phototools_video_status_stopped_duration)
        VideoStopReason.LOW_STORAGE -> ctx.getString(R.string.phototools_video_status_stopped_storage)
        VideoStopReason.POWER_OR_THERMAL_POLICY -> ctx.getString(R.string.phototools_video_status_stopped_policy)
        else -> null
    }
    if (stopReasonString != null) return stopReasonString

    return snapshot.errorMessage?.takeIf { it.isNotBlank() }
        ?: ctx.getString(R.string.phototools_error_unknown)
}

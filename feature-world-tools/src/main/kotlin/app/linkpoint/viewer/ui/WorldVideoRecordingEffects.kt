package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoRecordingState
import app.linkpoint.viewer.world.VideoStopReason
import app.linkpoint.viewer.world.ViewportVideoMediaStore
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private fun VideoRecordingState.keepsScreenAwake(): Boolean = this == VideoRecordingState.STARTING || this == VideoRecordingState.RECORDING

@Composable
fun WorldVideoRecordingSideEffects(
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
    val keepScreenAwake by remember(videoRecordingStateFlow) {
        videoRecordingStateFlow
            .map { it.state.keepsScreenAwake() }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = videoRecordingStateFlow.value.state.keepsScreenAwake(),
    )
    val view = LocalView.current

    DisposableEffect(view, keepScreenAwake) {
        if (!keepScreenAwake) {
            onDispose {}
        } else {
            val previousKeepScreenOn = view.keepScreenOn
            view.keepScreenOn = true
            onDispose {
                view.keepScreenOn = previousKeepScreenOn
            }
        }
    }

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
                            FeatureWorldToolsR.string.phototools_video_status_recording,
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
                        VideoStopReason.BACKGROUNDED -> context.getString(FeatureWorldToolsR.string.phototools_video_status_stopped_background)

                        VideoStopReason.SEVERE_THERMAL -> context.getString(FeatureWorldToolsR.string.phototools_video_status_stopped_thermal)

                        VideoStopReason.DURATION_LIMIT -> context.getString(FeatureWorldToolsR.string.phototools_video_status_stopped_duration)

                        VideoStopReason.LOW_STORAGE -> context.getString(FeatureWorldToolsR.string.phototools_video_status_stopped_storage)

                        VideoStopReason.POWER_OR_THERMAL_POLICY -> context.getString(ViewerResourceBridge.stringResByName("phototools_video_status_stopped_policy", "Recording stopped due to power, thermal, or performance policy"))

                        else -> if (newClipSaved) {
                            context.getString(
                                FeatureWorldToolsR.string.phototools_video_status_saved,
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
                    currentOnCaptureStatusChange(context.getString(FeatureWorldToolsR.string.phototools_video_status_failed, reason))
                }
            }
            lastObservedVideoState = currentState
        }
    }
}

fun resolveVideoRecordingErrorReason(
    ctx: Context,
    snapshot: VideoRecordingSnapshot,
): String {
    val blockReasonString = snapshot.lastBlockReason?.let { ctx.getString(it.labelRes()) }
    if (blockReasonString != null) return blockReasonString

    val stopReasonString = when (snapshot.lastStopReason) {
        VideoStopReason.BACKGROUNDED -> ctx.getString(FeatureWorldToolsR.string.phototools_video_status_stopped_background)
        VideoStopReason.SEVERE_THERMAL -> ctx.getString(FeatureWorldToolsR.string.phototools_video_status_stopped_thermal)
        VideoStopReason.DURATION_LIMIT -> ctx.getString(FeatureWorldToolsR.string.phototools_video_status_stopped_duration)
        VideoStopReason.LOW_STORAGE -> ctx.getString(FeatureWorldToolsR.string.phototools_video_status_stopped_storage)
        VideoStopReason.POWER_OR_THERMAL_POLICY -> ctx.getString(ViewerResourceBridge.stringResByName("phototools_video_status_stopped_policy", "Recording stopped due to power, thermal, or performance policy"))
        else -> null
    }
    if (stopReasonString != null) return stopReasonString

    return snapshot.errorMessage?.takeIf { it.isNotBlank() }
        ?: ctx.getString(ViewerResourceBridge.stringResByName("phototools_error_unknown", "Unknown error"))
}

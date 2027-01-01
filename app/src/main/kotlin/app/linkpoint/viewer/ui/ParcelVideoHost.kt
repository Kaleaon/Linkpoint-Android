package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.media.ParcelVideoPlaybackController
import app.linkpoint.viewer.media.ParcelVideoStatus
import app.linkpoint.viewer.media.SharedMediaPowerMode
import app.linkpoint.viewer.media.resolveSharedMediaPowerMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop

/**
 * Mounts the headless [ParcelVideoPlaybackController] for the active 3D world session, binding
 * `ViewerSession.parcelMedia`, `ViewerSession.mediaPlayback`, `host.audioSettings`, foreground
 * lifecycle, streaming cache resets, memory trims, device tier downgrades, power mode gating,
 * and the throttled 15–30 fps off-Main RGBA8 frame-capture loop.
 */
@Composable
internal fun WorldScreenState.ParcelVideoPlaybackEffect() {
    val parcelMedia by host.session.parcelMedia.collectAsStateWithLifecycle()
    val mediaPlayback by host.session.mediaPlayback.collectAsStateWithLifecycle()
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val streamingCacheGeneration by host.streamingCacheGeneration.collectAsStateWithLifecycle()
    val cellularDataSaverActive by host.cellularDataSaverActive.collectAsStateWithLifecycle()
    val popOutVideoUrl by host.parcelVideo.popOutVideoUrl.collectAsStateWithLifecycle()
    val videoState by host.parcelVideo.state.collectAsStateWithLifecycle()

    val powerMode = resolveSharedMediaPowerMode(
        deviceTier = deviceTier,
        effectiveBatterySaver = effectiveBatterySaver,
        thermalProtectionActive = thermalProtectionActive,
        severeThermalActive = severeThermalActive,
        cellularDataSaverActive = cellularDataSaverActive,
    )

    val controller = remember(ctx, host) {
        ParcelVideoPlaybackController(context = ctx, host = host)
    }
    val captureDispatcher = remember { Dispatchers.Default.limitedParallelism(1) }

    DisposableEffect(controller, host) {
        host.parcelVideo.attachController(controller)
        onDispose {
            controller.dispose()
        }
    }

    LaunchedEffect(controller, host) {
        host.sharedMediaTrimEvent.drop(1).collect { event ->
            controller.trimMemory(event.tier)
        }
    }

    LaunchedEffect(controller, deviceTier) {
        controller.onDeviceTierChanged(deviceTier)
    }

    LaunchedEffect(controller, powerMode) {
        controller.onPowerModeChanged(powerMode)
    }

    LaunchedEffect(controller, audioSettings) {
        controller.onAudioSettingsChanged(audioSettings)
    }

    LaunchedEffect(controller, isActive, isLifecycleResumed) {
        controller.onLifecycleForegroundChanged(isActive && isLifecycleResumed)
    }

    LaunchedEffect(controller, popOutVideoUrl) {
        controller.onPopOutDialogStateChanged(popOutVideoUrl != null)
    }

    LaunchedEffect(controller, activeGridCacheKey, streamingCacheGeneration) {
        controller.onCacheReset()
    }

    LaunchedEffect(controller, parcelMedia) {
        controller.onParcelMediaChanged(parcelMedia)
    }

    LaunchedEffect(controller, mediaPlayback) {
        controller.onMediaPlaybackCommand(mediaPlayback)
    }

    val shouldCaptureFrames = isActive &&
        isLifecycleResumed &&
        audioSettings.mediaOn &&
        popOutVideoUrl == null &&
        powerMode != SharedMediaPowerMode.PAUSED &&
        (videoState.status == ParcelVideoStatus.PLAYING || videoState.status == ParcelVideoStatus.BUFFERING)

    LaunchedEffect(controller, shouldCaptureFrames, deviceTier, powerMode) {
        if (!shouldCaptureFrames) return@LaunchedEffect
        while (true) {
            val _ = controller.pollAndSubmitFrameOffMain(captureDispatcher)
            delay(controller.currentFrameIntervalMs())
        }
    }
}

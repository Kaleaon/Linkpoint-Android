package app.linkpoint.viewer.ui

import android.Manifest
import android.content.pm.PackageManager
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughPolicy
import app.linkpoint.viewer.world.VideoStopReason

internal fun WorldScreenState.selectStudioBackdrop(backdrop: StudioBackdropMode) {
    passthroughCameraError = null
    passthroughMemoryTrimPaused = false
    passthroughNoticeOverride = null
    if (!backdrop.isTransparentPassthrough) {
        passthroughPermissionDenied = false
        host.auroraWeather.updateCinematicLook(cinematicLook.copy(studioBackdrop = backdrop))
        return
    }
    if (!renderer.supportsCameraPassthrough) {
        passthroughNoticeOverride = ctx.getString(R.string.world_phototools_passthrough_unavailable_backend)
        performHaptic(HapticEffect.REJECT)
        return
    }
    if (!hasCameraHardware) {
        passthroughNoticeOverride = ctx.getString(R.string.world_phototools_passthrough_unavailable_no_camera)
        performHaptic(HapticEffect.REJECT)
        return
    }
    val granted = ctx.checkSelfPermission(Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    passthroughPermissionGranted = granted
    if (!granted) {
        passthroughPermissionDenied = false
        requestCameraPassthroughPermission()
        return
    }
    selectedPick = null
    host.auroraWeather.updateCinematicLook(
        CameraPassthroughPolicy.resolveBackdropSelection(
            current = cinematicLook,
            backdrop = backdrop,
            hasExplicitObjectIsolation = renderDebugFilter.isolatedLocalId != null,
        ),
    )
}

internal fun WorldScreenState.toggleCameraPassthroughLens() {
    performHaptic(HapticEffect.CHIP_TAP)
    if (renderer.videoRecordingState.value.isRecording) {
        renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
    }
    passthroughCameraError = null
    arCoreSessionFailed = false
    passthroughLens = passthroughLens.toggled()
}

internal fun WorldScreenState.recenterCameraPassthrough() {
    performHaptic(HapticEffect.CHIP_TAP)
    renderer.cameraRig.recenterPassthroughFraming()
    gyroViewfinder.recenter()
}

internal fun WorldScreenState.resetArCoreAnchor() {
    performHaptic(HapticEffect.CHIP_TAP)
    renderer.resetArCoreAnchor()
}

internal fun WorldScreenState.toggleLiveLightMatch() {
    performHaptic(HapticEffect.CHIP_TAP)
    liveLightMatchRequested = !liveLightMatchRequested
}

internal fun WorldScreenState.exitCameraPassthrough() {
    performHaptic(HapticEffect.CHIP_TAP)
    if (renderer.videoRecordingState.value.isRecording) {
        renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
    }
    arCoreSessionFailed = false
    arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
    passthroughMemoryTrimPaused = false
    selectStudioBackdrop(StudioBackdropMode.WORLD)
}

internal fun WorldScreenState.triggerArPassthroughShutter() {
    when (
        resolveArPassthroughShutterAction(
            supportsViewportVideoRecording = renderer.supportsViewportVideoRecording,
            captureMode = phototoolsCaptureMode,
            videoState = renderer.videoRecordingState.value,
        )
    ) {
        ArPassthroughShutterAction.STOP_RECORDING -> {
            performHaptic(HapticEffect.CHIP_TAP)
            renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
        }

        ArPassthroughShutterAction.IGNORE -> Unit

        ArPassthroughShutterAction.CAPTURE_PHOTO -> trigger2dSnapshot()

        ArPassthroughShutterAction.START_RECORDING -> {
            performHaptic(HapticEffect.CHIP_TAP)
            val started = renderer.startVideoRecording(
                resolution = selectedVideoResolution,
                metadata = currentSnapshotMetadata(),
                audioMode = selectedVideoAudioMode,
            )
            if (started) {
                setFreezeFrameEnabled(false)
            } else {
                performHaptic(HapticEffect.REJECT)
            }
        }
    }
}

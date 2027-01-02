package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.SkyArcEndpoints
import app.linkpoint.core.env.SkyArcInterpolator
import app.linkpoint.core.env.SkyHyperlapsePreset
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoStopReason
import app.linkpoint.viewer.world.ViewportVideoMediaStore
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun WorldScreenState.WorldPhototoolsDrawer(
    onOpenVisualLens: () -> Unit,
    onHideHud: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
) {
    val showHudInSnapshot by host.showHudInSnapshot.collectAsStateWithLifecycle()
    val showUiInSnapshot by host.showUiInSnapshot.collectAsStateWithLifecycle()
    PhototoolsDrawer(
        host = host,
        cameraRig = renderer.cameraRig,
        capturing = capturingPhoto,
        captureStatus = captureStatus,
        selectedFormat = selectedSnapshotFormat,
        selectedResolution = selectedSnapshotResolution,
        onSelectFormat = { selectedSnapshotFormat = it },
        onSelectResolution = { selectedSnapshotResolution = it },
        compositionGuideMode = compositionGuideMode,
        onSelectCompositionGuideMode = { compositionGuideMode = it },
        showAspectFrameMask = showAspectFrameMask,
        onToggleAspectFrameMask = { showAspectFrameMask = it },
        customSnapshotSize = customSnapshotSize,
        onCustomSnapshotSizeChange = { customSnapshotSize = it },
        showHudInSnapshot = showHudInSnapshot,
        onShowHudInSnapshotChange = host::setShowHudInSnapshot,
        showUiInSnapshot = showUiInSnapshot,
        onShowUiInSnapshotChange = host::setShowUiInSnapshot,
        onCapture2d = { trigger2dSnapshot() },
        onUploadSnapshotToSl = { triggerUploadSnapshotToSl() },
        onCapture360 = { trigger360Panorama() },
        onOpenEepEditor = {
            if (canOpenEepEditor(rlvaEnabled, host.session.rlva.canSetEnvironment())) {
                activeTool = ActiveWorldTool.EEP_EDITOR
            }
        },
        onOpenVisualLens = onOpenVisualLens,
        onHideHud = onHideHud,
        onCameraChanged = {},
        onClose = onClose,
        embeddedInSheet = true,
        collapsedOverride = collapsedOverride,
        onToggleCollapsedOverride = onToggleCollapsedOverride,
        gyroViewfinderState = gyroViewfinderState,
        onToggleGyroViewfinder = { enabled ->
            performHaptic(HapticEffect.CHIP_TAP)
            gyroViewfinder.setEnabled(enabled)
            if (enabled) {
                renderer.cameraRig.beginGyroViewfinder()
            } else {
                renderer.cameraRig.endGyroViewfinder()
            }
        },
        onRecenterGyroViewfinder = {
            performHaptic(HapticEffect.CHIP_TAP)
            gyroViewfinder.recenter()
        },
        onToggleGyroLock = {
            performHaptic(HapticEffect.CHIP_TAP)
            val nextLocked = !gyroViewfinderState.locked
            if (!nextLocked) {
                renderer.cameraRig.beginGyroViewfinder()
            }
            gyroViewfinder.setLocked(nextLocked)
        },
        onGyroSensitivityChange = { gyroViewfinder.setSensitivity(it) },
        onGyroDutchRollChange = { gyroViewfinder.setDutchRollEnabled(it) },
        captureMode = phototoolsCaptureMode,
        onSelectCaptureMode = { phototoolsCaptureMode = it },
        videoRecordingSupported = renderer.supportsViewportVideoRecording,
        videoRecordingStateFlow = renderer.videoRecordingState,
        studioLightThermalCapActive = studioLightThermalCapActive,
        liveDofFocusDistanceMetersFlow = renderer.liveDofFocusDistanceMeters,
        tapFocusPickMode = dofTapFocusPickMode,
        onToggleTapFocusPickMode = { enabled ->
            performHaptic(HapticEffect.CHIP_TAP)
            dofTapFocusPickMode = enabled
            if (!enabled) {
                dofTapFocusCaptureSlot = DofTapFocusCaptureSlot.ACTIVE
            }
        },
        onSelectTapFocusCaptureSlot = { slot ->
            dofTapFocusCaptureSlot = slot
        },
        freezeFrameEnabled = freezeFrameEnabled,
        onToggleFreezeFrame = { enabled ->
            performHaptic(HapticEffect.CHIP_TAP)
            setFreezeFrameEnabled(enabled)
        },
        cameraPassthroughState = cameraPassthroughState,
        cameraPassthroughNotice = cameraPassthroughNotice,
        onSelectStudioBackdrop = ::selectStudioBackdrop,
        onToggleCameraPassthroughLens = ::toggleCameraPassthroughLens,
        onRecenterCameraPassthrough = ::recenterCameraPassthrough,
        onToggleLiveLightMatch = ::toggleLiveLightMatch,
        onResetArCoreAnchor = ::resetArCoreAnchor,
        selectedVideoResolution = selectedVideoResolution,
        onSelectVideoResolution = { selectedVideoResolution = it },
        selectedVideoAudioMode = selectedVideoAudioMode,
        onSelectVideoAudioMode = { selectedVideoAudioMode = it },
        onStartVideoRecording = {
            performHaptic(HapticEffect.CHIP_TAP)
            val envLocked = rlvaEnabled && !host.session.rlva.canSetEnvironment()
            val started = when (selectedVideoCaptureMode) {
                VideoCaptureMode.VIDEO -> {
                    renderer.startVideoRecording(
                        resolution = selectedVideoResolution,
                        metadata = currentSnapshotMetadata(),
                        audioMode = selectedVideoAudioMode,
                    )
                }

                VideoCaptureMode.TIMELAPSE -> {
                    timelapseDimScreenDismissed = false
                    renderer.startVideoRecording(
                        resolution = selectedVideoResolution,
                        metadata = currentSnapshotMetadata(),
                        audioMode = VideoAudioMode.MUTE,
                        captureMode = VideoCaptureMode.TIMELAPSE,
                        timelapseConfig = TimelapseConfig(
                            intervalMs = selectedTimelapseIntervalMs,
                            outputFps = selectedTimelapseOutputFps,
                            targetFrameCount = 0,
                        ),
                    )
                }

                VideoCaptureMode.SKY_HYPERLAPSE -> {
                    if (envLocked) {
                        captureStatus = ctx.getString(FeatureWorldToolsR.string.phototools_sky_hyperlapse_rlva_locked)
                        false
                    } else {
                        timelapseDimScreenDismissed = false
                        val priorSky = host.phototoolsSkyState.value
                        val targetFrames = (skyHyperlapseDurationSeconds.coerceIn(5, 30) * selectedTimelapseOutputFps)
                            .coerceAtLeast(2)
                        val startAz = if (skyHyperlapseStartPreset == SkyHyperlapsePreset.CUSTOM) {
                            skyHyperlapseCustomStartAzimuthDeg
                        } else {
                            skyHyperlapseStartPreset.azimuthDeg
                        }
                        val startEl = if (skyHyperlapseStartPreset == SkyHyperlapsePreset.CUSTOM) {
                            skyHyperlapseCustomStartElevationDeg
                        } else {
                            skyHyperlapseStartPreset.elevationDeg
                        }
                        val endAz = if (skyHyperlapseEndPreset == SkyHyperlapsePreset.CUSTOM) {
                            skyHyperlapseCustomEndAzimuthDeg
                        } else {
                            skyHyperlapseEndPreset.azimuthDeg
                        }
                        val endEl = if (skyHyperlapseEndPreset == SkyHyperlapsePreset.CUSTOM) {
                            skyHyperlapseCustomEndElevationDeg
                        } else {
                            skyHyperlapseEndPreset.elevationDeg
                        }
                        val endpoints = SkyArcEndpoints(
                            startAzimuthDeg = startAz,
                            startElevationDeg = startEl,
                            endAzimuthDeg = endAz,
                            endElevationDeg = endEl,
                        )
                        val step0 = SkyArcInterpolator.sampleAt(
                            endpoints = endpoints,
                            stepIndex = 0,
                            totalSteps = targetFrames,
                        )
                        skyHyperlapseRestoreState = priorSky
                        host.session.setFixedEnvironment(
                            SkyArcInterpolator.buildSkyForSample(step0),
                            Env.DEFAULT_WATER,
                        )
                        val ok = renderer.startVideoRecording(
                            resolution = selectedVideoResolution,
                            metadata = currentSnapshotMetadata(),
                            audioMode = VideoAudioMode.MUTE,
                            captureMode = VideoCaptureMode.SKY_HYPERLAPSE,
                            timelapseConfig = TimelapseConfig(
                                intervalMs = selectedTimelapseIntervalMs,
                                outputFps = selectedTimelapseOutputFps,
                                targetFrameCount = targetFrames,
                            ),
                            onTimelapseFrameEncoded = { encodedFrames ->
                                if (rlvaEnabled && !host.session.rlva.canSetEnvironment()) {
                                    renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
                                } else if (encodedFrames < targetFrames) {
                                    val nextSample = SkyArcInterpolator.sampleAt(
                                        endpoints = endpoints,
                                        stepIndex = encodedFrames,
                                        totalSteps = targetFrames,
                                    )
                                    host.session.setFixedEnvironment(
                                        SkyArcInterpolator.buildSkyForSample(nextSample),
                                        Env.DEFAULT_WATER,
                                    )
                                }
                            },
                        )
                        if (!ok) {
                            restoreSkyHyperlapseEnvironment()
                        }
                        ok
                    }
                }
            }
            if (started) {
                setFreezeFrameEnabled(false)
            } else {
                performHaptic(HapticEffect.REJECT)
            }
        },
        onStopVideoRecording = {
            performHaptic(HapticEffect.CHIP_TAP)
            renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
        },
        onShareVideoClip = { clip ->
            performHaptic(HapticEffect.CHIP_TAP)
            val launched = ViewportVideoMediaStore.launchVideoShareIntent(
                context = ctx,
                clip = clip,
                chooserTitle = ctx.getString(FeatureWorldToolsR.string.phototools_video_share_chooser),
            )
            if (!launched) {
                performHaptic(HapticEffect.REJECT)
                captureStatus = ctx.getString(FeatureWorldToolsR.string.phototools_video_share_failed)
            }
        },
        selectedReplayWindowSeconds = selectedReplayWindowSeconds,
        onSelectReplayWindowSeconds = { selectedReplayWindowSeconds = it },
        onArmReplayBuffer = armReplayBufferAction,
        onDisarmReplayBuffer = disarmReplayBufferAction,
        onSaveReplayClip = saveReplayClipAction,
        onPreviewCameraRail = previewCameraRailAction,
        onRecordCameraRail = recordCameraRailAction,
        onStopCameraRail = stopCameraRailAction,
        onOpenPoser = { activeTool = ActiveWorldTool.POSER },
        selectedTurnaroundPreset = selectedTurnaroundPreset,
        onSelectTurnaroundPreset = { selectedTurnaroundPreset = it },
        capturingTurnaround = capturingTurnaround,
        onCaptureTurnaround = { triggerTurnaroundCapture() },
        onCancelTurnaround = { cancelTurnaroundCapture() },
        videoCaptureMode = selectedVideoCaptureMode,
        onSelectVideoCaptureMode = { selectedVideoCaptureMode = it },
        selectedTimelapseIntervalMs = selectedTimelapseIntervalMs,
        onSelectTimelapseIntervalMs = { selectedTimelapseIntervalMs = it },
        selectedTimelapseOutputFps = selectedTimelapseOutputFps,
        onSelectTimelapseOutputFps = { selectedTimelapseOutputFps = it },
        dimScreenDuringTimelapse = dimScreenDuringTimelapse,
        onToggleDimScreenDuringTimelapse = { enabled ->
            dimScreenDuringTimelapse = enabled
            if (enabled) {
                timelapseDimScreenDismissed = false
            }
        },
        skyHyperlapseStartPreset = skyHyperlapseStartPreset,
        onSelectSkyHyperlapseStartPreset = { skyHyperlapseStartPreset = it },
        skyHyperlapseEndPreset = skyHyperlapseEndPreset,
        onSelectSkyHyperlapseEndPreset = { skyHyperlapseEndPreset = it },
        skyHyperlapseDurationSeconds = skyHyperlapseDurationSeconds,
        onSelectSkyHyperlapseDurationSeconds = { skyHyperlapseDurationSeconds = it },
        skyHyperlapseCustomStartAzimuthDeg = skyHyperlapseCustomStartAzimuthDeg,
        onSkyHyperlapseCustomStartAzimuthChange = { skyHyperlapseCustomStartAzimuthDeg = it },
        skyHyperlapseCustomStartElevationDeg = skyHyperlapseCustomStartElevationDeg,
        onSkyHyperlapseCustomStartElevationChange = { skyHyperlapseCustomStartElevationDeg = it },
        skyHyperlapseCustomEndAzimuthDeg = skyHyperlapseCustomEndAzimuthDeg,
        onSkyHyperlapseCustomEndAzimuthChange = { skyHyperlapseCustomEndAzimuthDeg = it },
        skyHyperlapseCustomEndElevationDeg = skyHyperlapseCustomEndElevationDeg,
        onSkyHyperlapseCustomEndElevationChange = { skyHyperlapseCustomEndElevationDeg = it },
        modifier = modifier,
    )
}

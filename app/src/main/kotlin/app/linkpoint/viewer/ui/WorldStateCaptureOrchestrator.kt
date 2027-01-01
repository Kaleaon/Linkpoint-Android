package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.ColorSpace
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.setCinematicLookSplitWipeEnabled
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoStopReason
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.captureCubemapFaces
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal fun WorldScreenState.currentSnapshotMetadata(): SnapshotMetadata {
    val region = host.session.region.value
    val pos = host.session.agentPosition.value
    return SnapshotMetadata(
        regionName = region?.name,
        parcelName = host.session.parcel.value?.name,
        x = pos?.x?.roundToInt(),
        y = pos?.y?.roundToInt(),
        z = pos?.z?.roundToInt(),
        gridX = region?.gridX,
        gridY = region?.gridY,
        photographerName = host.session.selfName,
        includeLocation = true,
        includePhotographer = false,
        includeOutfitCredits = false,
        outfitCredits = captureSnapshotOutfitCredits(host.session),
    )
}

internal fun WorldScreenState.armReplayBuffer() {
    performHaptic(HapticEffect.CHIP_TAP)
    val armed = renderer.armReplayBuffer(
        resolution = selectedVideoResolution,
        audioMode = selectedVideoAudioMode,
        windowSeconds = selectedReplayWindowSeconds,
    )
    if (!armed) {
        performHaptic(HapticEffect.REJECT)
    }
}

internal fun WorldScreenState.disarmReplayBuffer() {
    performHaptic(HapticEffect.CHIP_TAP)
    renderer.disarmReplayBuffer(VideoStopReason.USER_STOPPED)
}

internal fun WorldScreenState.saveReplayClip() {
    performHaptic(HapticEffect.CHIP_TAP)
    val saved = renderer.saveReplayClip(metadata = currentSnapshotMetadata())
    if (!saved) {
        performHaptic(HapticEffect.REJECT)
    }
}

internal fun WorldScreenState.previewCameraRail(rail: CameraRail) {
    performHaptic(HapticEffect.CHIP_TAP)
    val started = renderer.cameraRig.startCameraRail(
        rail = rail,
        recordingActive = false,
        restorePoseOnEnd = true,
    )
    if (!started) {
        performHaptic(HapticEffect.REJECT)
    }
}

internal fun WorldScreenState.recordCameraRail(rail: CameraRail) {
    performHaptic(HapticEffect.CHIP_TAP)
    val startedRecording = renderer.startVideoRecording(
        resolution = selectedVideoResolution,
        metadata = currentSnapshotMetadata(),
        audioMode = selectedVideoAudioMode,
    )
    if (!startedRecording) {
        performHaptic(HapticEffect.REJECT)
    } else {
        val startedRail = renderer.cameraRig.startCameraRail(
            rail = rail,
            recordingActive = true,
            onCompleted = {
                renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
            },
        )
        if (!startedRail) {
            renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
            performHaptic(HapticEffect.REJECT)
        }
    }
}

internal fun WorldScreenState.stopCameraRail() {
    performHaptic(HapticEffect.CHIP_TAP)
    renderer.cameraRig.cancelCameraRail()
    if (renderer.videoRecordingState.value.isRecording) {
        renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
    }
}

internal fun WorldScreenState.trigger2dSnapshot() {
    if (capturingPhoto) return
    val sv = surfaceViewRef ?: return
    selectedPick = null
    val format = SnapshotCapture.clampFormatForDevice(
        format = selectedSnapshotFormat,
        deviceTier = deviceTier,
        batterySaverEnabled = effectiveBatterySaver,
        thermalProtectionActive = thermalProtectionActive,
    )
    val resolution = SnapshotCapture.clampResolutionForTier(selectedSnapshotResolution, deviceTier)
    val metadata = currentSnapshotMetadata()
    val preferredColorSpace = if (renderer.isDisplayP3OutputActive) {
        ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
    } else {
        null
    }
    scope.launch {
        val savedComparison = renderer.cinematicLookComparison
        val suppressSplitForCapture = savedComparison.splitWipeEnabled || savedComparison.bypassActive
        val suppressHuds = !host.showHudInSnapshot.value
        val captureViewerUi = host.showUiInSnapshot.value
        var hudSnapshot: app.linkpoint.viewer.world.MultiHudState.HudVisibilitySnapshot? = null
        try {
            if (suppressHuds) {
                isSuppressingHudForSnapshot = true
                hudSnapshot = renderer.suppressAllHudsTemporarily().also {
                    displayedHud = null
                }
            }
            if (captureViewerUi) {
                isHidingCaptureOverlaysForSnapshot = true
            }
            if (suppressSplitForCapture) {
                renderer.cinematicLookComparison = savedComparison.copy(
                    splitWipeEnabled = false,
                    bypassActive = false,
                )
            }
            if (suppressHuds || suppressSplitForCapture || captureViewerUi) {
                delay(80)
            }
            var clampedDimensions: Pair<Int, Int>? = null
            runPhototools2dSnapshot(
                format = format,
                resolution = resolution,
                saveSnapshot = { fmt, res ->
                    SnapshotCapture.save2dSnapshot(
                        context = ctx,
                        surfaceView = sv,
                        format = fmt,
                        resolution = res,
                        metadata = metadata,
                        deviceTier = deviceTier,
                        batterySaverEnabled = effectiveBatterySaver,
                        preferredColorSpace = preferredColorSpace,
                        hdrLinearFrameProvider = if (
                            !captureViewerUi &&
                            fmt == SnapshotFormat.ULTRA_HDR &&
                            renderer.isHdrSnapshotEligible(effectiveBatterySaver, thermalProtectionActive)
                        ) {
                            { renderer.captureHdrLinearFrame() }
                        } else {
                            null
                        },
                        customSize = customSnapshotSize,
                        journalStore = host.snapshotJournalStore,
                        accountScope = host.activeAccountKey(),
                        thermalProtectionActive = thermalProtectionActive,
                        showUiInSnapshot = captureViewerUi,
                        hostWindowView = hostWindowView,
                        offscreenCaptureProvider = if (
                            !captureViewerUi &&
                            renderer.isOffscreenSnapshotEligible(effectiveBatterySaver, thermalProtectionActive)
                        ) {
                            { width, height ->
                                renderer.captureOffscreenSnapshotBitmap(
                                    width = width,
                                    height = height,
                                    preferredColorSpace = preferredColorSpace,
                                )
                            }
                        } else {
                            null
                        },
                        maxOffscreenDimensionPx = renderer.resolveMaxOffscreenSnapshotDimensionPx()
                            .takeIf { it > 0 }
                            ?: SnapshotCapture.MAX_CUSTOM_DIMENSION_STANDARD_PX,
                        onResolutionClamped = { _, _, actualW, actualH ->
                            clampedDimensions = actualW to actualH
                        },
                    )
                },
                onCapturingChanged = { capturingPhoto = it },
                onHaptic = performHaptic,
                onStatus = { captureStatus = it },
                statusCapturing = ctx.getString(R.string.phototools_status_capturing_2d),
                statusSaved = { saved ->
                    val clamped = clampedDimensions
                    if (clamped != null) {
                        ctx.getString(
                            R.string.phototools_status_saved_2d_clamped,
                            saved,
                            clamped.first,
                            clamped.second,
                        )
                    } else {
                        ctx.getString(R.string.phototools_status_saved_2d, saved)
                    }
                },
                statusFailed = ctx.getString(R.string.phototools_status_snapshot_failed),
                onShutterSound = { host.playUiSound(UiSoundEffect.SNAPSHOT_SHUTTER, respectDoNotDisturb = false) },
            )
        } finally {
            if (suppressSplitForCapture) {
                renderer.cinematicLookComparison = host.cinematicLookComparison.value
            }
            if (hudSnapshot != null) {
                renderer.restoreTemporaryHudSuppression(hudSnapshot)
                displayedHud = renderer.displayedHudId
            }
            isSuppressingHudForSnapshot = false
            isHidingCaptureOverlaysForSnapshot = false
        }
    }
}

internal fun WorldScreenState.triggerUploadSnapshotToSl() {
    captureSnapshotPreview(
        setBusy = { capturingPhoto = it },
        onCaptureSuccess = {
            showSnapshotPreview = true
            activeTool = ActiveWorldTool.NONE
        },
    )
}

internal fun WorldScreenState.retakeSnapshotPreview() {
    captureSnapshotPreview(
        setBusy = { retakingSnapshotPreview = it },
    )
}

private fun WorldScreenState.captureSnapshotPreview(
    setBusy: (Boolean) -> Unit,
    onCaptureSuccess: () -> Unit = {},
) {
    if (capturingPhoto || retakingSnapshotPreview) return
    val sv = surfaceViewRef ?: return
    selectedPick = null
    scope.launch {
        setBusy(true)
        val savedComparison = host.cinematicLookComparison.value
        val suppressSplitForCapture = savedComparison.splitWipeEnabled || savedComparison.bypassActive
        val suppressHuds = !host.showHudInSnapshot.value
        val captureViewerUi = host.showUiInSnapshot.value
        var hudSnapshot: app.linkpoint.viewer.world.MultiHudState.HudVisibilitySnapshot? = null
        try {
            if (suppressHuds) {
                isSuppressingHudForSnapshot = true
                hudSnapshot = renderer.suppressAllHudsTemporarily().also {
                    displayedHud = null
                }
            }
            if (captureViewerUi) {
                isHidingCaptureOverlaysForSnapshot = true
            }
            if (suppressSplitForCapture) {
                renderer.cinematicLookComparison = savedComparison.copy(
                    splitWipeEnabled = false,
                    bypassActive = false,
                )
            }
            if (suppressHuds || suppressSplitForCapture || captureViewerUi) {
                delay(80)
            }
            val currentDeviceTier = host.deviceTierState.value
            val passthroughMaxLongEdgePx = if (cameraPassthroughState.isCameraXActive) {
                resolvePassthroughSnapshotMaxLongEdgePx(currentDeviceTier)
            } else {
                0
            }
            val capturePolicy = PixelCopyCapturePolicy.TierAwareViewport(
                deviceTier = currentDeviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                thermalProtectionActive = thermalProtectionActive,
                additionalMaxLongEdgePx = passthroughMaxLongEdgePx,
            )
            val effectiveMaxLongEdgePx = capturePolicy.resolveMaxLongEdgePx(sv.width, sv.height)
            val passthroughBgProvider: (suspend () -> Bitmap?)? = if (cameraPassthroughState.isCameraXActive) {
                {
                    passthroughPreviewViewRef?.let { previewView ->
                        capturePassthroughPreviewBitmap(
                            previewView = previewView,
                            maxLongEdgePx = effectiveMaxLongEdgePx,
                        )
                    }
                }
            } else {
                null
            }
            val bmp = captureViewportSnapshotBitmap(
                sv = sv,
                renderer = renderer,
                requestHdr = !captureViewerUi && renderer.isHdrSnapshotEligible(effectiveBatterySaver, thermalProtectionActive),
                batterySaver = effectiveBatterySaver,
                capturePolicy = capturePolicy,
                passthroughCameraBackgroundProvider = passthroughBgProvider,
                thermalProtectionActive = thermalProtectionActive,
                showUiInSnapshot = captureViewerUi,
                hostWindowView = hostWindowView,
            )
            if (bmp != null) {
                val activeGrade = app.linkpoint.core.scene.CinematicLook.resolve(host.cinematicLook.value)
                val shouldCaptureBefore = shouldCaptureSnapshotBeforeFrame(
                    colorGradingActive = activeGrade.colorGradingActive,
                    hasReferenceLook = savedComparison.referenceLook != null,
                    activeBackend = host.renderBackendStatus.value.activeBackend,
                    deviceTier = currentDeviceTier,
                    batterySaver = effectiveBatterySaver,
                    thermalProtectionActive = thermalProtectionActive,
                )
                val beforeBmp = if (shouldCaptureBefore) {
                    renderer.cinematicLookComparison = savedComparison.copy(
                        splitWipeEnabled = false,
                        bypassActive = true,
                    )
                    delay(64)
                    captureViewportSnapshotBitmap(
                        sv = sv,
                        renderer = renderer,
                        requestHdr = false,
                        batterySaver = effectiveBatterySaver,
                        capturePolicy = capturePolicy,
                        passthroughCameraBackgroundProvider = passthroughBgProvider,
                        thermalProtectionActive = thermalProtectionActive,
                        showUiInSnapshot = captureViewerUi,
                        hostWindowView = hostWindowView,
                    )
                } else {
                    null
                }
                val currentVideoState = renderer.videoRecordingState.value
                val motionClip = if (
                    currentVideoState.isReplayArmed &&
                    currentVideoState.replayBufferedBytes > 0L &&
                    SnapshotCapture.isMotionExportSupported(
                        is360Panorama = false,
                        deviceTier = host.deviceTierState.value,
                        batterySaverEnabled = effectiveBatterySaver,
                        severeThermalActive = host.displayPowerMonitor.telemetry.value.powerState.isSevereThermal,
                    )
                ) {
                    renderer.extractTrailingReplayMp4()
                } else {
                    null
                }
                host.playUiSound(UiSoundEffect.SNAPSHOT_SHUTTER, respectDoNotDisturb = false)
                snapshotPreviewIs360 = false
                snapshotPreviewStudioBackdrop = host.cinematicLook.value.studioBackdrop
                snapshotPreviewMotionClip = motionClip
                snapshotPreviewBeforeBitmap = beforeBmp
                snapshotPreviewBeforeLabel = savedComparison.referenceLabel
                snapshotPreviewBitmap = bmp
                onCaptureSuccess()
            } else {
                performHaptic(HapticEffect.REJECT)
                captureStatus = ctx.getString(R.string.phototools_status_snapshot_failed)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            performHaptic(HapticEffect.REJECT)
            captureStatus = ctx.getString(R.string.phototools_status_snapshot_failed)
        } finally {
            renderer.cinematicLookComparison = host.cinematicLookComparison.value
            if (hudSnapshot != null) {
                renderer.restoreTemporaryHudSuppression(hudSnapshot)
                displayedHud = renderer.displayedHudId
            }
            isSuppressingHudForSnapshot = false
            isHidingCaptureOverlaysForSnapshot = false
            setBusy(false)
        }
    }
}

internal fun WorldScreenState.trigger360Panorama() {
    if (capturingPhoto) return
    val sv = surfaceViewRef ?: return
    selectedPick = null
    if (host.cinematicLookComparison.value.splitWipeEnabled) {
        host.setCinematicLookSplitWipeEnabled(false)
    }
    capturingPhoto = true
    capturing360 = true
    captureStatus = ctx.getString(R.string.world_snapshot_360_capturing)
    val metadata = currentSnapshotMetadata()
    scope.launch {
        val suppressHuds = !host.showHudInSnapshot.value
        var hudSnapshot: app.linkpoint.viewer.world.MultiHudState.HudVisibilitySnapshot? = null
        try {
            if (suppressHuds) {
                isSuppressingHudForSnapshot = true
                hudSnapshot = renderer.suppressAllHudsTemporarily().also {
                    displayedHud = null
                }
                delay(80)
            }
            val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
            val faceSize = tierDefaults.panoramaFaceSizePx
            val faceCapturePolicy = PixelCopyCapturePolicy.PanoramaCubemapFace(faceSizePx = faceSize)
            val outWidth = tierDefaults.panoramaOutputWidth
            val outHeight = tierDefaults.panoramaOutputHeight
            val origin = renderer.currentEyePosition()
            val captured = captureCubemapFaces(
                renderer = renderer,
                origin = origin,
                perFaceTimeoutMs = CubemapCaptureCoordinator.DEFAULT_FACE_READY_TIMEOUT_MS,
                scrimDelayMs = CubemapCaptureCoordinator.SCRIM_COMPOSE_DELAY_MS,
                captureFace = {
                    SnapshotCapture.captureSurfaceBitmap(
                        surfaceView = sv,
                        capturePolicy = faceCapturePolicy,
                        targetWidth = faceSize,
                        targetHeight = faceSize,
                    )
                },
                recycleFace = { bmp ->
                    if (!bmp.isRecycled) bmp.recycle()
                },
            )
            if (captured != null && captured.size == 6) {
                captureStatus = ctx.getString(R.string.world_snapshot_360_stitching)
                val stitched = SnapshotCapture.stitch360PanoramaBitmap(
                    faces = captured.toTypedArray(),
                    outWidth = outWidth,
                    outHeight = outHeight,
                )
                if (stitched != null) {
                    val saved = SnapshotCapture.saveBitmapToDevice(
                        context = ctx,
                        bitmap = stitched,
                        format = SnapshotFormat.JPEG,
                        resolution = SnapshotResolution.NATIVE,
                        metadata = metadata,
                        includePostcardBadge = false,
                        is360Panorama = true,
                        journalStore = host.snapshotJournalStore,
                        accountScope = host.activeAccountKey(),
                    )
                    host.playUiSound(UiSoundEffect.SNAPSHOT_SHUTTER, respectDoNotDisturb = false)
                    performHaptic(if (saved != null) HapticEffect.CONFIRM else HapticEffect.REJECT)
                    captureStatus = if (saved != null) {
                        ctx.getString(R.string.world_snapshot_360_saved, saved)
                    } else {
                        ctx.getString(R.string.world_snapshot_360_stitch_failed)
                    }
                    snapshotPreviewIs360 = true
                    snapshotPreviewStudioBackdrop = StudioBackdropMode.WORLD
                    snapshotPreviewMotionClip = null
                    snapshotPreviewBeforeBitmap = null
                    snapshotPreviewBeforeLabel = null
                    snapshotPreviewBitmap = stitched
                    showSnapshotPreview = true
                    activeTool = ActiveWorldTool.NONE
                } else {
                    performHaptic(HapticEffect.REJECT)
                    captureStatus = ctx.getString(R.string.world_snapshot_360_stitch_failed)
                }
            } else {
                performHaptic(HapticEffect.REJECT)
                captureStatus = ctx.getString(R.string.world_snapshot_360_interrupted)
            }
        } finally {
            renderer.cubemapPoseOverride = null
            if (hudSnapshot != null) {
                renderer.restoreTemporaryHudSuppression(hudSnapshot)
                displayedHud = renderer.displayedHudId
            }
            isSuppressingHudForSnapshot = false
            capturing360 = false
            capturingPhoto = false
        }
    }
}

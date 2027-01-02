package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.MemoryTrimTier
import app.linkpoint.viewer.R
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.setCinematicLookSplitWipeEnabled
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.world.ContactSheetComposer
import app.linkpoint.viewer.world.ContactSheetTile
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.shared.TurnaroundCaptureCoordinator
import app.linkpoint.viewer.world.shared.TurnaroundCaptureResult
import app.linkpoint.viewer.world.shared.TurnaroundRetakeResult
import app.linkpoint.viewer.world.shared.captureTurnaroundSequence
import app.linkpoint.viewer.world.shared.retakeSingleTurnaroundAngle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

internal fun WorldScreenState.clearContactSheetStudio() {
    turnaroundCaptureJob?.cancel()
    turnaroundCaptureJob = null
    val oldTiles = contactSheetTiles
    showContactSheetStudio = false
    contactSheetTiles = emptyList()
    retakingTurnaroundTileIndex = null
    contactSheetCanDismiss = true
    contactSheetTrimPending = false
    ContactSheetComposer.recycleTiles(oldTiles)
}

internal fun WorldScreenState.handleContactSheetMemoryTrim(tier: MemoryTrimTier) {
    val hadStudioState = showContactSheetStudio ||
        contactSheetTiles.isNotEmpty() ||
        capturingTurnaround ||
        turnaroundCaptureJob != null
    if (!hadStudioState) {
        contactSheetTrimPending = false
        return
    }
    applyContactSheetMemoryTrim(
        tier = tier,
        canDismiss = contactSheetCanDismiss && retakingTurnaroundTileIndex == null,
        clearStudio = {
            clearContactSheetStudio()
            captureStatus = ctx.getString(R.string.contact_sheet_status_trimmed_memory)
        },
        markTrimPending = {
            contactSheetTrimPending = true
        },
    )
}

internal fun WorldScreenState.cancelTurnaroundCapture() {
    turnaroundCaptureJob?.cancel()
    turnaroundCaptureJob = null
}

internal fun WorldScreenState.swapContactSheetTiles(indexA: Int, indexB: Int) {
    contactSheetTiles = ContactSheetComposer.swapTiles(contactSheetTiles, indexA, indexB)
}

internal fun WorldScreenState.selectContactSheetGridPreset(preset: TurnaroundPreset) {
    contactSheetPreset = preset
}

private suspend fun WorldScreenState.awaitNextTurnaroundFrame(timeoutMs: Long): Boolean {
    val signal = CompletableDeferred<Boolean>()
    val previousCallback = renderer.onCameraPoseUpdated
    renderer.onCameraPoseUpdated = { pose ->
        previousCallback?.invoke(pose)
        val _ = signal.complete(true)
    }
    return try {
        val ready = withTimeoutOrNull(timeoutMs.coerceAtLeast(1L)) {
            signal.await()
        } == true
        if (ready) {
            delay(TurnaroundCaptureCoordinator.SCRIM_COMPOSE_DELAY_MS)
        }
        ready
    } finally {
        renderer.onCameraPoseUpdated = previousCallback
    }
}

internal fun WorldScreenState.triggerTurnaroundCapture() {
    if (capturingPhoto || capturingTurnaround) return
    val sv = surfaceViewRef ?: return
    val rlvaBlocked = !TurnaroundCapture.canRunTurnaround(
        cameraUnlockAllowed = renderer.cameraRig.cameraUnlockAllowed,
        mouselookForced = renderer.cameraRig.isMouselookForced(),
    ) || (rlvaEnabled && !host.session.rlva.canUnlockCamera())
    if (rlvaBlocked) {
        performHaptic(HapticEffect.REJECT)
        captureStatus = ctx.getString(FeatureWorldToolsR.string.phototools_turnaround_rlva_blocked)
        return
    }
    if (host.cinematicLookComparison.value.splitWipeEnabled) {
        host.setCinematicLookSplitWipeEnabled(false)
    }
    val currentDeviceTier = host.deviceTierState.value
    val effectivePreset = TurnaroundCapture.resolveEffectivePreset(
        requested = selectedTurnaroundPreset,
        deviceTier = currentDeviceTier,
        batterySaverEnabled = effectiveBatterySaver,
        thermalProtectionActive = thermalProtectionActive,
    )
    val tileMaxLongEdgePx = TurnaroundCapture.resolveTileMaxLongEdgePx(
        deviceTier = currentDeviceTier,
        batterySaverEnabled = effectiveBatterySaver,
        thermalProtectionActive = thermalProtectionActive,
        preset = effectivePreset,
    )
    val savedBackdrop = host.cinematicLook.value.studioBackdrop
    val metadata = currentSnapshotMetadata()
    capturingPhoto = true
    capturingTurnaround = true
    turnaroundCaptureJob = scope.launch {
        val savedComparison = host.cinematicLookComparison.value
        val suppressSplitForCapture = savedComparison.splitWipeEnabled || savedComparison.bypassActive
        val suppressHuds = !host.showHudInSnapshot.value
        var hudSnapshot: MultiHudState.HudVisibilitySnapshot? = null
        var succeeded = false
        try {
            if (suppressHuds) {
                isSuppressingHudForSnapshot = true
                hudSnapshot = renderer.suppressAllHudsTemporarily().also {
                    displayedHud = null
                }
            }
            if (suppressSplitForCapture) {
                renderer.cinematicLookComparison = savedComparison.copy(
                    splitWipeEnabled = false,
                    bypassActive = false,
                )
            }
            if (suppressHuds || suppressSplitForCapture) {
                delay(80)
            }
            val result = captureTurnaroundSequence(
                cameraRig = renderer.cameraRig,
                preset = effectivePreset,
                perAngleTimeoutMs = TurnaroundCaptureCoordinator.DEFAULT_ANGLE_READY_TIMEOUT_MS,
                scrimDelayMs = TurnaroundCaptureCoordinator.SCRIM_COMPOSE_DELAY_MS,
                onStepProgress = { step, total, label ->
                    captureStatus = ctx.getString(R.string.phototools_turnaround_status_step, label, step, total)
                },
                awaitFrameReady = { timeoutMs -> awaitNextTurnaroundFrame(timeoutMs) },
                captureFrame = {
                    captureViewportSnapshotBitmap(
                        sv = sv,
                        renderer = renderer,
                        requestHdr = false,
                        batterySaver = effectiveBatterySaver,
                        capturePolicy = PixelCopyCapturePolicy.fromMaxLongEdgePx(tileMaxLongEdgePx),
                        thermalProtectionActive = thermalProtectionActive,
                        showUiInSnapshot = false,
                        hostWindowView = hostWindowView,
                    )
                },
                recycleFrame = { bmp ->
                    if (!bmp.isRecycled) bmp.recycle()
                },
            )
            when (result) {
                is TurnaroundCaptureResult.Success -> {
                    val tiles = result.plan.angles.zip(result.frames).map { (angle, bmp) ->
                        ContactSheetTile(
                            index = angle.index,
                            label = angle.label,
                            pose = angle,
                            bitmap = bmp,
                        )
                    }
                    val oldTiles = contactSheetTiles
                    contactSheetTiles = tiles
                    contactSheetPreset = effectivePreset
                    contactSheetStudioBackdrop = savedBackdrop
                    contactSheetMetadata = metadata
                    contactSheetTrimPending = false
                    showContactSheetStudio = true
                    activeTool = ActiveWorldTool.NONE
                    ContactSheetComposer.recycleTiles(oldTiles)
                    host.playUiSound(UiSoundEffect.SNAPSHOT_SHUTTER, respectDoNotDisturb = false)
                    performHaptic(HapticEffect.CONFIRM)
                    captureStatus = ctx.resources.getQuantityString(
                        R.plurals.phototools_turnaround_status_ready,
                        tiles.size,
                        tiles.size,
                    )
                    succeeded = true
                }

                TurnaroundCaptureResult.BlockedByRlva -> {
                    performHaptic(HapticEffect.REJECT)
                    captureStatus = ctx.getString(FeatureWorldToolsR.string.phototools_turnaround_rlva_blocked)
                }

                TurnaroundCaptureResult.TimedOut -> {
                    performHaptic(HapticEffect.REJECT)
                    captureStatus = ctx.getString(R.string.phototools_turnaround_status_timeout)
                }

                TurnaroundCaptureResult.CaptureFailed -> {
                    performHaptic(HapticEffect.REJECT)
                    captureStatus = ctx.getString(R.string.phototools_turnaround_status_failed)
                }
            }
        } catch (e: CancellationException) {
            captureStatus = ctx.getString(R.string.phototools_turnaround_status_cancelled)
            throw e
        } finally {
            renderer.cinematicLookComparison = host.cinematicLookComparison.value
            if (!succeeded && host.cinematicLook.value.studioBackdrop != savedBackdrop) {
                host.auroraWeather.updateCinematicLook(
                    host.cinematicLook.value.copy(studioBackdrop = savedBackdrop),
                )
            }
            if (hudSnapshot != null) {
                renderer.restoreTemporaryHudSuppression(hudSnapshot)
                displayedHud = renderer.displayedHudId
            }
            isSuppressingHudForSnapshot = false
            capturingTurnaround = false
            capturingPhoto = false
            turnaroundCaptureJob = null
        }
    }
}

internal fun WorldScreenState.retakeTurnaroundTile(tileIndex: Int) {
    if (capturingPhoto || capturingTurnaround || retakingTurnaroundTileIndex != null) return
    val tile = contactSheetTiles.getOrNull(tileIndex) ?: return
    val sv = surfaceViewRef ?: return
    val currentDeviceTier = host.deviceTierState.value
    val tileMaxLongEdgePx = TurnaroundCapture.resolveTileMaxLongEdgePx(
        deviceTier = currentDeviceTier,
        batterySaverEnabled = effectiveBatterySaver,
        thermalProtectionActive = thermalProtectionActive,
        preset = contactSheetPreset,
    )
    retakingTurnaroundTileIndex = tileIndex
    captureStatus = ctx.getString(R.string.phototools_turnaround_retake_step, tile.label)
    turnaroundCaptureJob = scope.launch {
        val savedBackdrop = host.cinematicLook.value.studioBackdrop
        val suppressHuds = !host.showHudInSnapshot.value
        var hudSnapshot: MultiHudState.HudVisibilitySnapshot? = null
        try {
            if (suppressHuds) {
                isSuppressingHudForSnapshot = true
                hudSnapshot = renderer.suppressAllHudsTemporarily().also {
                    displayedHud = null
                }
                delay(80)
            }
            if (savedBackdrop != contactSheetStudioBackdrop) {
                host.auroraWeather.updateCinematicLook(
                    host.cinematicLook.value.copy(studioBackdrop = contactSheetStudioBackdrop),
                )
            }
            val result = retakeSingleTurnaroundAngle(
                cameraRig = renderer.cameraRig,
                angle = tile.pose,
                perAngleTimeoutMs = TurnaroundCaptureCoordinator.DEFAULT_ANGLE_READY_TIMEOUT_MS,
                scrimDelayMs = TurnaroundCaptureCoordinator.SCRIM_COMPOSE_DELAY_MS,
                awaitFrameReady = { timeoutMs -> awaitNextTurnaroundFrame(timeoutMs) },
                captureFrame = {
                    captureViewportSnapshotBitmap(
                        sv = sv,
                        renderer = renderer,
                        requestHdr = false,
                        batterySaver = effectiveBatterySaver,
                        capturePolicy = PixelCopyCapturePolicy.fromMaxLongEdgePx(tileMaxLongEdgePx),
                        thermalProtectionActive = thermalProtectionActive,
                        showUiInSnapshot = false,
                        hostWindowView = hostWindowView,
                    )
                },
            )
            when (result) {
                is TurnaroundRetakeResult.Success -> {
                    contactSheetTiles = ContactSheetComposer.replaceTileBitmap(
                        tiles = contactSheetTiles,
                        tileIndex = tileIndex,
                        newBitmap = result.frame,
                        recycleOld = true,
                    )
                    host.playUiSound(UiSoundEffect.SNAPSHOT_SHUTTER, respectDoNotDisturb = false)
                    performHaptic(HapticEffect.CONFIRM)
                    captureStatus = ctx.getString(R.string.phototools_turnaround_retake_done, tile.label)
                }

                TurnaroundRetakeResult.BlockedByRlva -> {
                    performHaptic(HapticEffect.REJECT)
                    captureStatus = ctx.getString(FeatureWorldToolsR.string.phototools_turnaround_rlva_blocked)
                }

                TurnaroundRetakeResult.TimedOut,
                TurnaroundRetakeResult.CaptureFailed,
                -> {
                    performHaptic(HapticEffect.REJECT)
                    captureStatus = ctx.getString(R.string.phototools_turnaround_retake_failed, tile.label)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            if (host.cinematicLook.value.studioBackdrop != savedBackdrop) {
                host.auroraWeather.updateCinematicLook(
                    host.cinematicLook.value.copy(studioBackdrop = savedBackdrop),
                )
            }
            if (hudSnapshot != null) {
                renderer.restoreTemporaryHudSuppression(hudSnapshot)
                displayedHud = renderer.displayedHudId
            }
            isSuppressingHudForSnapshot = false
            retakingTurnaroundTileIndex = null
            turnaroundCaptureJob = null
        }
    }
}

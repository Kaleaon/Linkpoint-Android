package app.linkpoint.viewer.world

import android.util.Log
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.viewer.world.ArSpatialInspectorRenderer.Companion.TAG
import com.google.android.filament.Renderer
import com.google.android.filament.View

internal fun ArSpatialInspectorRenderer.drainPendingDeviceTier() {
    val nextTier = pendingDeviceTier.consume() ?: return
    if (nextTier == deviceTier) return
    val previousTier = deviceTier
    deviceTier = nextTier
    val previousCoreLitGeneration = materials?.coreLitMaterialGeneration
    materials?.updateDeviceTier(nextTier)
    val coreLitSwapped = materials?.let { mats ->
        previousCoreLitGeneration != null && mats.coreLitMaterialGeneration != previousCoreLitGeneration
    } == true
    val _ = pacingCoordinator.updateDeviceTier(nextTier)
    val _ = pacingCoordinator.resetLoadState()
    viewQualityDirty = true
    vsyncDirty = true
    syncVSyncAndDisplayInfo()
    val evictedTextures = textureBudgetController.enforceTierCap(
        deviceTier = nextTier,
        flushAndWait = {
            flushFilamentEngineBounded(
                timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                flushAndWait = { ns -> engine.flushAndWait(ns) },
                onTimeout = { waitedNanos ->
                    Log.w(
                        TAG,
                        "Filament flushAndWait($waitedNanos ns) timed out during AR inspector tier-cap eviction ($nextTier)",
                    )
                },
            )
        },
        onBeforeDestroyTexture = { tex ->
            materials?.onBeforeDestroyTexture(tex, null)
        },
        destroyTexture = { tex ->
            engine.destroyTexture(tex)
        },
    )
    if (evictedTextures > 0 || coreLitSwapped) {
        reclaimUnusedRetiredMaterials()
    }
    val upgraded = maxOfflineGpuTexturesForTier(nextTier) > maxOfflineGpuTexturesForTier(previousTier) ||
        DressingRoomTextureBudget.forDeviceTier(nextTier).maxDecodedBytes >
        DressingRoomTextureBudget.forDeviceTier(previousTier).maxDecodedBytes
    if (upgraded) {
        textureBudgetController.clearUnresidentAttempts()
    }
    textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)
    subjectGeometryDirty = true
    scheduleExtendedPbrMaterialAttachment()
    if (upgraded && swapChainCoordinator.windowSwapChain != null && started && !paused) {
        enqueueSubjectTextures()
    }
}

internal fun ArSpatialInspectorRenderer.syncViewQuality(
    telemetry: DisplayPowerTelemetry = displayPowerMonitor.telemetry.value,
): Boolean {
    val activeView = view ?: return false
    val powerState = telemetry.powerState
    val nextProfile = resolveArSpatialInspectorRenderProfile(
        deviceTier = deviceTier,
        postProcessingSupported = postProcessingSupported,
        batterySaverEnabled = powerState.effectiveBatterySaver,
        thermalTier = powerState.thermalTier,
        gameMode = powerState.gameMode,
    )
    val previousProfile = appliedRenderProfile
    renderProfile = nextProfile
    val profileChanged = previousProfile != nextProfile
    if (!viewQualityDirty && !profileChanged) return false
    viewQualityDirty = false
    appliedRenderProfile = nextProfile

    val resProfile = nextProfile.resolutionProfile
    val spatialUpscalingActive = resProfile.spatialUpscalingActive
    activeView.isScreenSpaceRefractionEnabled = nextProfile.screenSpaceRefractionEnabled
    activeView.antiAliasing = if (nextProfile.antiAliasingEnabled && !spatialUpscalingActive) {
        View.AntiAliasing.FXAA
    } else {
        View.AntiAliasing.NONE
    }
    applyFilamentViewBufferAndDithering(
        view = activeView,
        hdrColorBufferQuality = nextProfile.hdrColorBufferQuality,
        dithering = if (spatialUpscalingActive) FilamentDithering.NONE else nextProfile.dithering,
    )
    activeView.dynamicResolutionOptions = View.DynamicResolutionOptions().apply {
        enabled = resProfile.enabled
        minScale = resProfile.minScale
        maxScale = resProfile.maxScale
        homogeneousScaling = resProfile.homogeneousScaling
        quality = resProfile.upscalingQuality.toFilamentViewQualityLevel()
        sharpness = resProfile.upscalingSharpness
    }
    applyStudioViewShadowAndSsao(
        view = activeView,
        shadowsEnabled = nextProfile.shadowsEnabled,
        ssaoEnabled = nextProfile.ssaoEnabled,
        ssaoResolution = nextProfile.ssaoResolution,
        ssaoQuality = nextProfile.ssaoQuality,
    )
    syncKeyLightShadows()
    val _ = materials?.setAnisotropy(nextProfile.anisotropyLevel)
    if (
        previousProfile != null &&
        (
            previousProfile.shadowsEnabled != nextProfile.shadowsEnabled ||
                previousProfile.screenSpaceRefractionEnabled != nextProfile.screenSpaceRefractionEnabled ||
                previousProfile.allowLitBlend != nextProfile.allowLitBlend
            )
    ) {
        subjectGeometryDirty = true
    }
    return profileChanged
}

internal fun ArSpatialInspectorRenderer.syncVSyncAndDisplayInfo(
    telemetry: DisplayPowerTelemetry = displayPowerMonitor.telemetry.value,
) {
    val activeRenderer = renderer ?: return
    val telemetryChanged = telemetry != pacingCoordinator.appliedDisplayTelemetry
    if (telemetryChanged || viewQualityDirty) {
        val _ = syncViewQuality(telemetry)
    }
    val settings = currentSettings
    val effectiveFrameRateCap = resolveArInspectorFrameRateCap(
        arModeActive = arModeRequested && arCoreSessionActive,
        profile = renderProfile,
        powerState = telemetry.powerState,
        userFrameRateCap = settings.frameRateCap,
    )
    val forceSync = vsyncDirty
    val sync = pacingCoordinator.syncDisplayTelemetry(
        telemetry = telemetry,
        vsyncMode = settings.vsyncMode,
        frameRateCap = effectiveFrameRateCap,
        batterySaverEnabled = settings.batterySaverEnabled,
        forceSync = forceSync,
    )
    vsyncDirty = false
    if (sync.displayInfoDirty) {
        activeRenderer.displayInfo = Renderer.DisplayInfo(
            telemetry.refreshRateHz,
            telemetry.presentationDeadlineNanos,
            telemetry.appVsyncOffsetNanos,
        )
    }
    if (sync.vsyncDirty) {
        val decision = sync.decision
        activeRenderer.frameRateOptions = Renderer.FrameRateOptions(
            decision.headRoomRatio,
            decision.scaleRate,
            decision.historySize,
            decision.vsyncInterval,
        )
        surfaceFrameRateApplier.apply(surfaceLease.holder?.surface, decision)
        performanceHintController.updateTargetFps(decision.targetFps)
    }
    if (sync.preferPowerEfficiencyChanged || forceSync) {
        performanceHintController.setPreferPowerEfficiency(sync.preferPowerEfficiency)
    }
}

internal fun ArSpatialInspectorRenderer.reclaimUnusedRetiredMaterials() {
    val mats = materials ?: return
    val rm = engine.renderableManager
    val activeNativeObjects = HashSet<Long>((subjectEntities.size + floorGrid.entities.size + 1) * 2)
    collectActiveRenderableMaterialHandles(
        entities = subjectEntities,
        out = activeNativeObjects,
        instanceOf = rm::getInstance,
        primitiveCountOf = rm::getPrimitiveCount,
        materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
    )
    collectActiveRenderableMaterialHandles(
        entities = floorGrid.entities,
        out = activeNativeObjects,
        instanceOf = rm::getInstance,
        primitiveCountOf = rm::getPrimitiveCount,
        materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
    )
    if (boundsBoxEntity3d != 0) {
        collectActiveRenderableMaterialHandles(
            entities = listOf(boundsBoxEntity3d),
            out = activeNativeObjects,
            instanceOf = rm::getInstance,
            primitiveCountOf = rm::getPrimitiveCount,
            materialHandleAt = { ri, idx -> safeMaterialNativeObject(rm.getMaterialInstanceAt(ri, idx)) },
        )
    }
    val _ = mats.reclaimUnusedRetired(activeNativeObjects)
}

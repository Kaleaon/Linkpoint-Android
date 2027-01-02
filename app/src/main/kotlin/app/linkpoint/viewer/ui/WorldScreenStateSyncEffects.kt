package app.linkpoint.viewer.ui

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.util.Log
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.scene.CameraLookPreferences
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.PictureInPicturePolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SpatialPinRenderScope
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeLayoutPack
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.mapTrimMemoryLevel
import app.linkpoint.viewer.resolveEffectiveDrawDistanceMeters
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.poser.rememberWorldLiveFacePuppeteerBinding
import app.linkpoint.viewer.world.ArCoreAvailabilityProber
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughPolicy
import app.linkpoint.viewer.world.CameraPassthroughUnavailableReason
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.StagedMaterialPreloader
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

@Composable
internal fun WorldScreenState.SyncRendererGraphicsAndDeviceSettings() {
    // Synchronize rarely changed graphics, display, XR, and power-user settings into the active WorldRenderEngine.
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, deviceTier) {
        renderer.updateDeviceTier(deviceTier)
        if (renderer is WorldRenderer) {
            val missing = renderer.missingMaterialsForTier(deviceTier)
            if (missing.isNotEmpty()) {
                val activeTargetApi = renderer.activeFilamentApi
                val _ = StagedMaterialPreloader.stageMissingMaterials(
                    engine = renderer,
                    missingNames = missing,
                    prepareMaterial = { name ->
                        MobileMaterialCompiler.prepareOptionalMaterialPayload(ctx, name, targetApi = activeTargetApi)
                    },
                    attachMaterial = { activeRenderer, name, payload ->
                        activeRenderer.attachOptionalMaterial(name, payload)
                    },
                    warmMaterialVariant = { activeRenderer, name ->
                        val _ = activeRenderer.warmOptionalMaterialVariant(name)
                    },
                    cancelPendingWarmups = { activeRenderer ->
                        activeRenderer.cancelPendingMaterialWarmups()
                    },
                    onMaterialFailure = { name, error ->
                        Log.w("WorldScreen", "Deferred material '$name' failed to stage on tier upgrade; continuing without it", error)
                    },
                )
            }
        }
    }
    val skyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, skyIbl) { renderer.dynamicSkyIbl = skyIbl }
    val shadowDetail by host.shadowDetail.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, shadowDetail) { renderer.shadowDetail = shadowDetail }
    val glowOn by host.glowOn.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, glowOn) { renderer.glowOn = glowOn }
    val complexityXRayEnabled by host.complexityXRayEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, complexityXRayEnabled) { renderer.showComplexityXRay = complexityXRayEnabled }
    DisposableEffect(host, renderer) {
        host.residentTextureBytesProvider = renderer::residentBytesForTexture
        onDispose {
            host.residentTextureBytesProvider = null
        }
    }
    SyncObjectBudgetXRayBadges(host = host, renderer = renderer, context = ctx)
    val showLookAtCrosshairs by host.showLookAtCrosshairs.collectAsStateWithLifecycle()
    val showLookAtNames by host.showLookAtNames.collectAsStateWithLifecycle()
    val hideOwnLookAtCrosshair by host.hideOwnLookAtCrosshair.collectAsStateWithLifecycle()
    val showLookAtLines by host.showLookAtLines.collectAsStateWithLifecycle()
    val showSelectionBeam by host.showSelectionBeam.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, showLookAtCrosshairs) { renderer.showLookAtCrosshairs = showLookAtCrosshairs }
    LaunchedEffect(renderer, showLookAtNames) { renderer.showLookAtNames = showLookAtNames }
    LaunchedEffect(renderer, hideOwnLookAtCrosshair) { renderer.hideOwnLookAtCrosshair = hideOwnLookAtCrosshair }
    LaunchedEffect(renderer, showLookAtLines) { renderer.showLookAtLines = showLookAtLines }
    LaunchedEffect(renderer, showSelectionBeam) { renderer.showSelectionBeam = showSelectionBeam }
    val showPropertyLines by host.showPropertyLines.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, showPropertyLines) { renderer.showPropertyLines = showPropertyLines }
    val showLandOwners by host.showLandOwners.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, showLandOwners) { renderer.showLandOwners = showLandOwners }
    val banLineMode by host.banLineMode.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, banLineMode) { renderer.banLineMode = banLineMode }
    val antiAliasingMode by host.antiAliasingMode.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, antiAliasingMode) { renderer.antiAliasingMode = antiAliasingMode }
    val ssaoQuality by host.ssaoQuality.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, ssaoQuality) { renderer.ssaoQuality = ssaoQuality }
    val ssrEnabled by host.ssrEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, ssrEnabled) { renderer.ssrEnabled = ssrEnabled }
    val basePresetLevel by host.basePresetLevel.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, basePresetLevel) { renderer.basePresetLevel = basePresetLevel }
    val anisotropyLevel by host.anisotropyLevel.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, anisotropyLevel) { renderer.anisotropyLevel = anisotropyLevel }
    val terrainTriplanarEnabled by host.terrainTriplanarEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, terrainTriplanarEnabled) { renderer.terrainTriplanarEnabled = terrainTriplanarEnabled }
    val volumetricCloudsEnabled by host.volumetricCloudsEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, volumetricCloudsEnabled) { renderer.volumetricCloudsEnabled = volumetricCloudsEnabled }
    val softShadowPcssEnabled by host.softShadowPcssEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, softShadowPcssEnabled) { renderer.softShadowPcssEnabled = softShadowPcssEnabled }
    val effectsBudgetTier by host.effectsBudgetTier.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, effectsBudgetTier) { renderer.effectsBudgetTier = effectsBudgetTier }
    val renderAttachedLights by host.renderAttachedLights.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, renderAttachedLights) { renderer.renderAttachedLights = renderAttachedLights }
    val maxLocalLights by host.maxLocalLights.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, maxLocalLights) { renderer.maxLocalLights = maxLocalLights }
    val pbrMaterialsEnabled by host.pbrMaterialsEnabled.collectAsStateWithLifecycle()
    val pbrAutoDisabledForVulkan = renderBackendStatus.pbrAutoDisabledForVulkan
    val effectivePbrMaterialsEnabled = renderBackendStatus.effectivePbrEnabled(
        userEnabled = pbrMaterialsEnabled,
        deviceTier = deviceTier,
    )
    LaunchedEffect(renderer, effectivePbrMaterialsEnabled, pbrAutoDisabledForVulkan) {
        renderer.pbrAutoDisabledForVulkan = pbrAutoDisabledForVulkan
        renderer.pbrMaterialsEnabled = effectivePbrMaterialsEnabled
    }
    val bounceLightLevel by host.bounceLightLevel.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, bounceLightLevel) { renderer.bounceLightLevel = bounceLightLevel }
    val adaptiveExposure by host.adaptiveExposure.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, adaptiveExposure) { renderer.adaptiveExposureEnabled = adaptiveExposure }
    val auroraSettings by host.auroraSettings.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, auroraSettings) { renderer.auroraSettings = auroraSettings }
    val weatherSettings by host.weatherSettings.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, weatherSettings) { renderer.weatherSettings = weatherSettings }
    val cinematicLook by host.cinematicLook.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, cinematicLook) { renderer.cinematicLook = cinematicLook }
    val cinematicLookComparison by host.cinematicLookComparison.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, cinematicLookComparison) { renderer.cinematicLookComparison = cinematicLookComparison }
    val pendingCamPreset by host.pendingCameraPreset.collectAsStateWithLifecycle()
    LaunchedEffect(pendingCamPreset, renderer) {
        val req = pendingCamPreset ?: return@LaunchedEffect
        val bodyYaw = host.session.bodyYawRadians
        when (req.second.lowercase(Locale.ROOT)) {
            "behind" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.BEHIND, bodyYaw)
            "shoulder" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.SHOULDER, bodyYaw)
            "front" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.FRONT, bodyYaw)
            "left" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.LEFT, bodyYaw)
            "right" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.RIGHT, bodyYaw)
            "overhead" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.OVERHEAD, bodyYaw)
            "reset" -> renderer.cameraRig.resetToDefault(bodyYaw)
        }
        host.consumeCameraPreset(req.first)
    }
    val pendingSkeletonReset by host.pendingSkeletonReset.collectAsStateWithLifecycle()
    LaunchedEffect(pendingSkeletonReset, renderer) {
        val reqId = pendingSkeletonReset ?: return@LaunchedEffect
        renderer.resetAvatarSkeleton(host.session.selfId)
        host.consumeAvatarSkeletonReset(reqId)
    }
    val vramBudgetMb by host.vramBudgetMb.collectAsStateWithLifecycle()
    val effectiveVramBudgetMb by host.effectiveVramBudgetMb.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, vramBudgetMb, effectiveVramBudgetMb) { renderer.setVramBudgetMb(vramBudgetMb) }
    val assetBlacklist by host.assetBlacklist.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, assetBlacklist) { renderer.setAssetBlacklist(assetBlacklist) }
    val safeArrivalOverride by host.safeArrivalOverrideState.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, safeArrivalOverride.active) {
        renderer.setSafeArrivalOverrideActive(safeArrivalOverride.active)
    }
    val stereoEnabled by host.stereoPreviewEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, stereoEnabled) { renderer.stereoPreviewEnabled = stereoEnabled }
    val gpuSkinning by host.gpuSkinningEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, gpuSkinning) { renderer.gpuSkinningEnabled = gpuSkinning }
    val shadowScale by host.shadowResolutionScale.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, shadowScale) { renderer.shadowResolutionScale = shadowScale }
    val drawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    val progressiveDrawDistance by host.progressiveDrawDistanceState.collectAsStateWithLifecycle()
    LaunchedEffect(
        renderer,
        drawDistanceMeters,
        safeArrivalOverride.active,
        progressiveDrawDistance.active,
        progressiveDrawDistance.currentDrawDistanceMeters,
    ) {
        val effectiveDrawDistance = resolveEffectiveDrawDistanceMeters(
            savedDrawDistanceMeters = drawDistanceMeters,
            safeArrivalState = safeArrivalOverride,
            progressiveState = progressiveDrawDistance,
        )
        renderer.drawDistanceMeters = effectiveDrawDistance
        host.session.updateDrawDistance(effectiveDrawDistance)
    }
    val maxDrawnObjects by host.maxDrawnObjects.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, maxDrawnObjects) { renderer.maxDrawnObjects = maxDrawnObjects }
    val lodFactor by host.lodFactor.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, lodFactor) { renderer.lodFactor = lodFactor }
    val ignoreFovZoomForLods by host.ignoreFovZoomForLods.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, ignoreFovZoomForLods) { renderer.ignoreFovZoomForLods = ignoreFovZoomForLods }
    val avatarPhysicsDetail by host.avatarPhysicsDetail.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, avatarPhysicsDetail) { renderer.avatarPhysicsDetail = avatarPhysicsDetail }
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, dynamicResolution) { renderer.dynamicResolutionEnabled = dynamicResolution }
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, batterySaver) { renderer.batterySaverEnabled = batterySaver }
    val isInPip by host.isInPictureInPictureMode.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, isInPip) { renderer.pictureInPictureMode = isInPip }
    val externalPresentationState by host.externalPresentationState.collectAsStateWithLifecycle()
    DisposableEffect(renderer) {
        host.registerActiveWorldRenderEngine(renderer)
        onDispose {
            host.unregisterActiveWorldRenderEngine(renderer)
        }
    }
    LaunchedEffect(
        renderer,
        externalPresentationState.isPresentingExternally,
        externalPresentationState.externalSurfaceReady,
    ) {
        renderer.externalDisplayOnlyMode = externalPresentationState.isPresentingExternally &&
            externalPresentationState.externalSurfaceReady
    }
    LaunchedEffect(renderer, externalPresentationState.showWornHudsOnExternalDisplay) {
        renderer.showWornHudsOnExternalDisplay = externalPresentationState.showWornHudsOnExternalDisplay
    }
    val vsyncMode by host.vsyncMode.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, vsyncMode) { renderer.vsyncMode = vsyncMode }
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, frameRateCap) { renderer.frameRateCap = frameRateCap }
    val governorDegradationPriority by host.governorDegradationPriority.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, governorDegradationPriority) {
        renderer.governorDegradationPriority = governorDegradationPriority
    }
    val keepWorldInBackground by host.keepWorldSceneInBackground.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, keepWorldInBackground) { renderer.backgroundWarmupEnabled = keepWorldInBackground }
    val pocketModeEnabled by host.pocketModeEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, pocketModeEnabled) { renderer.pocketModeEnabled = pocketModeEnabled }
    val developerMode by host.developerModeEnabled.collectAsStateWithLifecycle()
    val perfMonitorEnabled by host.performanceMonitorEnabled.collectAsStateWithLifecycle()
    val showRenderStats by host.showRenderStats.collectAsStateWithLifecycle()
    val showLagMeter by host.showLagMeter.collectAsStateWithLifecycle()
    val telemetryVerbosity by host.telemetryVerbosity.collectAsStateWithLifecycle()
    val mouselookSelfVisibility by host.mouselookSelfVisibility.collectAsStateWithLifecycle()
    val showHudsInMouselook by host.showHudsInMouselook.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, showHudsInMouselook) {
        renderer.showHudsInMouselook = showHudsInMouselook
    }
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, hapticsEnabled) { renderer.hapticsEnabled = hapticsEnabled }
    LaunchedEffect(renderer, audioSettings.mediaOn) {
        renderer.sharedMediaEnabled = audioSettings.mediaOn
    }
    LaunchedEffect(audioSettings.mediaOn) {
        if (!audioSettings.mediaOn) {
            host.session.clearObjectMediaFocus()
        }
    }
    val doubleTapLandAction by host.doubleTapLandAction.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, doubleTapLandAction) {
        renderer.doubleTapLandEnabled = doubleTapLandAction.isEnabled
    }
    val xrIpdMm by host.xrIpdMm.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, xrIpdMm, stereoEnabled) {
        renderer.cameraRig.stereo = renderer.cameraRig.stereo.copy(
            enabled = stereoEnabled,
            ipdMeters = xrIpdMm / 1000f,
        )
    }
    val xrHeadTracking by host.xrHeadTrackingEnabled.collectAsStateWithLifecycle()
    DisposableEffect(xrManager, renderer, isActive, stereoEnabled, xrHeadTracking, stereoHeadTrackingPaused) {
        xrManager.onHeadPose = { q ->
            renderer.cameraRig.stereo = renderer.cameraRig.stereo.copy(headRotation = q)
        }
        if (isActive && stereoEnabled && xrHeadTracking && !stereoHeadTrackingPaused) {
            xrManager.startTracking()
        } else {
            xrManager.stopTracking()
        }
        onDispose {
            xrManager.stopTracking()
            xrManager.onHeadPose = null
        }
    }
    LaunchedEffect(stereoEnabled) {
        if (!stereoEnabled) stereoHeadTrackingPaused = false
    }
    LaunchedEffect(renderer, stereoHeadTrackingPaused) {
        renderer.stereoHeadTrackingPaused = stereoHeadTrackingPaused
    }
    val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()
    val renderDebugFilter by host.renderDebugFilter.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, activeBeacon) { renderer.activeBeacon = activeBeacon }

    val focusTarget by host.focusCameraTarget.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, focusTarget) {
        val target = focusTarget ?: return@LaunchedEffect
        renderer.cameraRig.focusOn(target)
        host.focusCameraTarget.value = null
    }

    val inputConfig by host.worldInput.config.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, inputConfig.lookSensitivity, inputConfig.invertLookX, inputConfig.invertLookY) {
        renderer.cameraRig.lookPreferences = CameraLookPreferences(
            sensitivity = inputConfig.lookSensitivity,
            invertX = inputConfig.invertLookX,
            invertY = inputConfig.invertLookY,
        )
    }

    this.deviceTier = deviceTier
    this.safeArrivalOverride = safeArrivalOverride
    this.cinematicLook = cinematicLook
    this.effectiveVramBudgetMb = effectiveVramBudgetMb
    this.stereoEnabled = stereoEnabled
    this.batterySaver = batterySaver
    this.isInPip = isInPip
    this.externalPresentationState = externalPresentationState
    this.keepWorldInBackground = keepWorldInBackground
    this.developerMode = developerMode
    this.perfMonitorEnabled = perfMonitorEnabled
    this.showRenderStats = showRenderStats
    this.showLagMeter = showLagMeter
    this.telemetryVerbosity = telemetryVerbosity
    this.mouselookSelfVisibility = mouselookSelfVisibility
    this.showHudsInMouselook = showHudsInMouselook
    this.hapticsEnabled = hapticsEnabled
    this.doubleTapLandAction = doubleTapLandAction
    this.activeBeacon = activeBeacon
    this.renderDebugFilter = renderDebugFilter
    this.complexityXRayEnabled = complexityXRayEnabled
    this.objectBudgetXRayEnabled = objectBudgetXRayEnabled
    this.objectBudgetMetric = objectBudgetMetric
    this.showLookAtCrosshairs = showLookAtCrosshairs
    this.showLookAtLines = showLookAtLines
    this.showSelectionBeam = showSelectionBeam
    this.inputConfig = inputConfig
}

@Composable
internal fun WorldScreenState.SyncCameraPassthroughAndHudLoupeEffects() {
    val cameraPassthroughPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.CAMERA_PASSTHROUGH,
        onGranted = {
            passthroughPermissionGranted = true
            passthroughPermissionDenied = false
            passthroughNoticeOverride = null
            passthroughCameraError = null
            passthroughMemoryTrimPaused = false
            host.auroraWeather.updateCinematicLook(
                CameraPassthroughPolicy.resolveBackdropSelection(
                    current = this.cinematicLook,
                    backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
                    hasExplicitObjectIsolation = this.renderDebugFilter.isolatedLocalId != null,
                ),
            )
        },
        onDenied = {
            passthroughPermissionGranted = false
            passthroughPermissionDenied = true
            passthroughNoticeOverride = ctx.getString(R.string.world_phototools_passthrough_unavailable_permission)
            performHaptic(HapticEffect.REJECT)
            if (this.cinematicLook.studioBackdrop.isTransparentPassthrough) {
                host.auroraWeather.updateCinematicLook(this.cinematicLook.copy(studioBackdrop = StudioBackdropMode.WORLD))
            }
        },
    )
    requestCameraPassthroughPermission = remember(cameraPassthroughPermissionRequester) {
        {
            cameraPassthroughPermissionRequester.request()
        }
    }
    LaunchedEffect(isWorldResumed) {
        if (isWorldResumed) {
            passthroughPermissionGranted = ctx.checkSelfPermission(Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            clearHudLoupeSession()
        }
    }
    DisposableEffect(ctx, host) {
        val trimCallbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                val trimTier = mapTrimMemoryLevel(level, deviceTier)
                if (trimTier != null) {
                    clearHudLoupeSession()
                    handleContactSheetMemoryTrim(trimTier)
                    if (cameraPassthroughState.isCameraXActive) {
                        passthroughMemoryTrimPaused = true
                    }
                    host.emitSharedMediaTrim(trimTier)
                }
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in Android ComponentCallbacks")
            override fun onLowMemory() {
                clearHudLoupeSession()
                handleContactSheetMemoryTrim(MemoryTrimTier.AGGRESSIVE)
                if (cameraPassthroughState.isCameraXActive) {
                    passthroughMemoryTrimPaused = true
                }
                host.emitSharedMediaTrim(MemoryTrimTier.AGGRESSIVE)
            }
        }
        ctx.registerComponentCallbacks(trimCallbacks)
        onDispose {
            ctx.unregisterComponentCallbacks(trimCallbacks)
        }
    }
    LaunchedEffect(cameraPassthroughState.shouldRevertBackdrop, cinematicLook.studioBackdrop) {
        if (cameraPassthroughState.shouldRevertBackdrop && cinematicLook.studioBackdrop.isTransparentPassthrough) {
            passthroughNoticeOverride = when (cameraPassthroughState.unavailableReason) {
                CameraPassthroughUnavailableReason.UNSUPPORTED_BACKEND ->
                    ctx.getString(R.string.world_phototools_passthrough_unavailable_backend)

                CameraPassthroughUnavailableReason.NO_CAMERA_HARDWARE ->
                    ctx.getString(R.string.world_phototools_passthrough_unavailable_no_camera)

                CameraPassthroughUnavailableReason.PERMISSION_DENIED ->
                    ctx.getString(R.string.world_phototools_passthrough_unavailable_permission)

                else -> passthroughNoticeOverride
            }
            host.auroraWeather.updateCinematicLook(cinematicLook.copy(studioBackdrop = StudioBackdropMode.WORLD))
        }
    }
    LaunchedEffect(host, cinematicLook.studioBackdrop.isTransparentPassthrough) {
        if (!cinematicLook.studioBackdrop.isTransparentPassthrough) {
            severeAdaptiveBudgetActive = false
            return@LaunchedEffect
        }
        host.latestWorldStats.collect { stats ->
            severeAdaptiveBudgetActive = isSevereAdaptiveFrameBudget(stats)
        }
    }
    LaunchedEffect(cinematicLook.studioBackdrop.isTransparentPassthrough, isWorldResumed, deviceTier) {
        if (cinematicLook.studioBackdrop.isTransparentPassthrough && isWorldResumed) {
            arCoreAvailability = if (deviceTier == DeviceTier.CONSTRAINED) {
                ArCoreAvailabilityStatus.UNSUPPORTED
            } else {
                ArCoreAvailabilityProber.probe(ctx)
            }
        } else if (!cinematicLook.studioBackdrop.isTransparentPassthrough) {
            arCoreSessionFailed = false
            arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
            passthroughMemoryTrimPaused = false
        }
    }
    LaunchedEffect(
        renderer,
        cameraPassthroughState.isArCoreActive,
        cameraPassthroughState.liveLightMatchEnabled,
        arSpatialInspectorSubject,
    ) {
        val passthroughAllowed = arSpatialInspectorSubject == null
        renderer.setArCorePassthroughConfig(
            enabled = passthroughAllowed && cameraPassthroughState.isArCoreActive,
            liveLightMatchEnabled = passthroughAllowed && cameraPassthroughState.liveLightMatchEnabled,
        )
    }
    LaunchedEffect(
        renderer,
        hudLoupeModeEnabled,
        hudMacroRecordModeEnabled,
        zenMode,
        hud2dEditLayoutMode,
    ) {
        renderer.hudLoupeModeEnabled =
            (hudLoupeModeEnabled || hudMacroRecordModeEnabled) && !zenMode && !hud2dEditLayoutMode
    }
    LaunchedEffect(host) {
        host.hudLoupeTrimSignal.drop(1).collect {
            releaseHudLoupeSnapshotBitmap()
        }
    }
    LaunchedEffect(host) {
        host.cameraPassthroughTrimSignal.drop(1).collect {
            if (cameraPassthroughState.isCameraXActive) {
                passthroughMemoryTrimPaused = true
            }
        }
    }
    LaunchedEffect(host) {
        host.snapshotPreviewTrimEvent.drop(1).collect { event ->
            applySnapshotPreviewMemoryTrim(
                tier = event.tier,
                canDismiss = snapshotPreviewCanDismiss,
                dropBeforeBitmap = {
                    snapshotPreviewBeforeBitmap = null
                    snapshotPreviewBeforeLabel = null
                },
                clearPreview = { clearSnapshotPreview() },
            )
            handleContactSheetMemoryTrim(event.tier)
        }
    }
    LaunchedEffect(contactSheetCanDismiss, retakingTurnaroundTileIndex, contactSheetTrimPending) {
        if (contactSheetCanDismiss && retakingTurnaroundTileIndex == null && contactSheetTrimPending) {
            clearContactSheetStudio()
            captureStatus = ctx.getString(R.string.contact_sheet_status_trimmed_memory)
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                clearHudLoupeSession()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
        }
    }
    DisposableEffect(renderer, surfaceViewRef) {
        renderer.onHudLoupeStart = { x, y ->
            if (!shouldShowHudPrecisionLoupeOverlay(
                    hudLoupeActive = true,
                    isolationState = viewportOverlayIsolationState,
                )
            ) {
                false
            } else {
                hudLoupeX = x
                hudLoupeY = y
                hudLoupePinOnRelease = hudMacroRecordModeEnabled
                hudLoupeActive = true
                performHaptic(HapticEffect.CHIP_TAP)
                hudLoupeSnapshotJob?.cancel()
                val sv = surfaceViewRef
                if (sv != null && sv.width > 0 && sv.height > 0) {
                    val loupeMaxLongEdgePx = resolveHudLoupeMaxLongEdgePx(
                        deviceTier = deviceTier,
                        batterySaver = batterySaver,
                    )
                    hudLoupeSnapshotJob = scope.launch {
                        val bmp = runCatchingCancellable {
                            captureViewportSnapshotBitmap(
                                sv = sv,
                                renderer = renderer,
                                requestHdr = false,
                                batterySaver = batterySaver,
                                capturePolicy = PixelCopyCapturePolicy.FixedMaxLongEdge(loupeMaxLongEdgePx),
                            )
                        }.getOrNull()
                        if (shouldShowHudPrecisionLoupeOverlay(
                                hudLoupeActive = hudLoupeActive,
                                isolationState = viewportOverlayIsolationState,
                            ) && bmp != null
                        ) {
                            val previous = hudLoupeSnapshotBitmap
                            hudLoupeSnapshotBitmap = bmp
                            if (previous != null && previous !== bmp && !previous.isRecycled) {
                                previous.recycle()
                            }
                        } else if (bmp != null && !bmp.isRecycled) {
                            bmp.recycle()
                        }
                    }
                }
                true
            }
        }
        renderer.onHudLoupeMove = { x, y ->
            hudLoupeX = x
            hudLoupeY = y
        }
        renderer.onHudLoupeCommit = { x, y ->
            val shouldPin = hudLoupePinOnRelease || hudMacroRecordModeEnabled
            clearHudLoupeSession()
            val hit = renderer.commitHudLoupeTap(x, y)
            if (hit != null) {
                performHaptic(HapticEffect.CONFIRM)
                if (shouldPin) {
                    pendingMacroDraftHit = hit
                    hudMacroRecordModeEnabled = false
                }
            } else {
                performHaptic(HapticEffect.REJECT)
                if (rlvaEnabled && (!host.session.rlva.canShowHud() || !host.session.rlva.canTouchHud(null))) {
                    val msg = ctx.getString(R.string.world_hud_rlva_touch_locked_notice)
                    val snackbarHost = worldSnackbarHost
                    if (snackbarHost != null) {
                        scope.launch {
                            val _ = snackbarHost.showSnackbar(msg)
                        }
                    }
                }
            }
        }
        renderer.onHudLoupeCancel = {
            clearHudLoupeSession()
        }
        onDispose {
            renderer.onHudLoupeStart = null
            renderer.onHudLoupeMove = null
            renderer.onHudLoupeCommit = null
            renderer.onHudLoupeCancel = null
            clearHudLoupeSession()
        }
    }
    DisposableEffect(renderer, cameraPassthroughState.active) {
        if (cameraPassthroughState.active) {
            selectedPick = null
            renderer.onCameraPassthroughRecenter = {
                gyroViewfinder.recenter()
            }
            renderer.onArCoreTrackingStatusChanged = { status ->
                arCoreTrackingStatus = status
            }
            renderer.onArCoreSessionError = {
                arCoreSessionFailed = true
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
            }
        } else {
            renderer.onCameraPassthroughRecenter = null
            renderer.onArCoreTrackingStatusChanged = null
            renderer.onArCoreSessionError = null
            arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
            renderer.cameraRig.resetPassthroughFraming()
        }
        onDispose {
            renderer.onCameraPassthroughRecenter = null
            renderer.onArCoreTrackingStatusChanged = null
            renderer.onArCoreSessionError = null
            if (!cameraPassthroughState.active) {
                renderer.cameraRig.resetPassthroughFraming()
            }
        }
    }
}

@Composable
internal fun WorldScreenState.SyncPrivacyAndRlvaPolicies() {
    val showHoverText by host.showHoverText.collectAsStateWithLifecycle()
    val showAvatarNameplates by host.showAvatarNameplates.collectAsStateWithLifecycle()
    val showChatBubbles by host.showChatBubbles.collectAsStateWithLifecycle()
    val chatBubbleOpacity by host.chatBubbleOpacity.collectAsStateWithLifecycle()
    val chatBubbleFadeSeconds by host.chatBubbleFadeSeconds.collectAsStateWithLifecycle()
    val showObjectChatBubbles by host.showObjectChatBubbles.collectAsStateWithLifecycle()
    val liveCaptionState by host.voiceLiveCaptions.state.collectAsStateWithLifecycle()
    val voiceParticipants by host.session.voice.participants.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsLocation = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShowLocation()
    }
    val rlvaAllowsWorldHoverText = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShowHoverTextWorld()
    }
    val rlvaAllowsHudHoverText = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShowHoverTextHud()
    }
    val effectiveShowHoverTextWorld = privacyShield.effectiveShowHoverTextWorld(
        savedShowHoverText = showHoverText,
        rlvaAllowsWorldHoverText = rlvaAllowsWorldHoverText,
    )
    val effectiveShowHoverTextHud = privacyShield.effectiveShowHoverTextHud(
        savedShowHoverText = showHoverText,
        rlvaAllowsHudHoverText = rlvaAllowsHudHoverText,
    )
    val effectiveShowSpatialPins = privacyShield.effectiveShowSpatialPins(
        rlvaAllowsLocation = rlvaAllowsLocation,
    )
    LaunchedEffect(renderer, effectiveShowHoverTextWorld) {
        renderer.showWorldHoverTextLabels = effectiveShowHoverTextWorld
    }
    LaunchedEffect(renderer, effectiveShowHoverTextHud) {
        renderer.showHudHoverTextLabels = effectiveShowHoverTextHud
    }
    val spatialPinRevision by host.spatialPinStore.revision.collectAsStateWithLifecycle()
    val activePinRegion by host.session.region.collectAsStateWithLifecycle()
    val activePinGrid by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val activePinConnection by host.session.state.collectAsStateWithLifecycle()
    val activePinAccountEpoch by host.spatialPinAccountEpoch.collectAsStateWithLifecycle()
    val pinScope = remember(activePinRegion, activePinGrid, activePinConnection, activePinAccountEpoch) {
        host.currentSpatialPinRenderScope()
    }
    var publishedPinScope by remember(renderer) { mutableStateOf<SpatialPinRenderScope?>(null) }
    LaunchedEffect(renderer, pinScope, spatialPinRevision, effectiveShowSpatialPins) {
        if (publishedPinScope != pinScope || pinScope == null || !effectiveShowSpatialPins) {
            // Clear the previous account/region immediately, before an off-main disk read.
            activeRegionSpatialPins = emptyList()
            renderer.spatialPins = emptyList()
            host.updateMiniMapRegionPins(emptyList())
            publishedPinScope = null
        }
        if (pinScope == null || !effectiveShowSpatialPins) return@LaunchedEffect
        if (host.currentSpatialPinRenderScope() != pinScope) {
            activeRegionSpatialPins = emptyList()
            renderer.spatialPins = emptyList()
            host.updateMiniMapRegionPins(emptyList())
            publishedPinScope = null
            return@LaunchedEffect
        }
        val pins = withContext(Dispatchers.IO) {
            host.spatialPinStore.loadPinsForRegion(
                accountScope = pinScope.accountScope,
                regionName = pinScope.regionName,
                gridScope = pinScope.gridScope,
            )
        }
        // Login, grid or region may change before Compose observes its latest StateFlow value.
        if (host.currentSpatialPinRenderScope() != pinScope) {
            activeRegionSpatialPins = emptyList()
            renderer.spatialPins = emptyList()
            host.updateMiniMapRegionPins(emptyList())
            publishedPinScope = null
            return@LaunchedEffect
        }
        activeRegionSpatialPins = pins
        renderer.spatialPins = pins
        host.updateMiniMapRegionPins(pins)
        publishedPinScope = pinScope
    }
    LaunchedEffect(renderer, effectiveShowSpatialPins) {
        renderer.showSpatialPinLabels = effectiveShowSpatialPins
    }
    val griefPanicShield by host.griefPanicShieldState.collectAsStateWithLifecycle()
    val visualComfortSettings by host.visualComfortSettings.collectAsStateWithLifecycle()
    LaunchedEffect(renderer) { renderer.setGriefGuard(host.griefGuard) }
    LaunchedEffect(renderer, griefPanicShield.active) { renderer.setGriefPanicShieldActive(griefPanicShield.active) }
    LaunchedEffect(renderer, visualComfortSettings) { renderer.setVisualComfortSettings(visualComfortSettings) }
    val allowAvatarNames = remember(rlvaEnabled, rlvaRestrictions) {
        !(rlvaEnabled && !host.session.rlva.canShowNametags())
    }
    val allowAnyAvatarNameplates = remember(rlvaEnabled, rlvaRestrictions) {
        allowAvatarNames || (rlvaEnabled && host.session.rlva.hasNametagExceptions())
    }
    val canShowAvatarNametag: (UUID?, Boolean) -> Boolean = remember(
        rlvaEnabled,
        rlvaRestrictions,
        privacyShield.isActive,
    ) {
        { avatarId, isSelf ->
            when {
                privacyShield.isActive -> false
                isSelf -> true
                !rlvaEnabled -> true
                else -> host.session.rlva.canShowNametags(avatarId)
            }
        }
    }
    val rlvaCanReceiveChat = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canReceiveChat()
    }
    val effectiveShowAvatarNameplates = privacyShield.effectiveShowAvatarNameplates(
        savedShowAvatarNameplates = showAvatarNameplates,
        rlvaAllowsNames = allowAnyAvatarNameplates,
    )
    val effectiveShowChatBubbles = privacyShield.effectiveShowChatBubbles(
        savedShowChatBubbles = showChatBubbles,
        rlvaCanReceiveChat = rlvaCanReceiveChat,
    )
    val effectiveShowVoiceCaptionBubbles = privacyShield.effectiveShowVoiceCaptionBubbles(
        savedShowVoiceCaptionBubbles = liveCaptionState.supported &&
            liveCaptionState.enabled &&
            liveCaptionState.layoutMode.showsSpatialBubbles,
        rlvaCanReceiveChat = rlvaCanReceiveChat,
    )
    val effectiveShowEdgeVoiceCaptionPills = privacyShield.effectiveShowVoiceCaptionBubbles(
        savedShowVoiceCaptionBubbles = liveCaptionState.supported &&
            liveCaptionState.enabled &&
            liveCaptionState.layoutMode.showsEdgePills,
        rlvaCanReceiveChat = rlvaCanReceiveChat,
    )
    val projectedVoiceCaptionInputs = remember(
        effectiveShowVoiceCaptionBubbles,
        liveCaptionState.activeCaptionsBySpeaker,
        liveCaptionState.translationEnabled,
        liveCaptionState.displayMode,
        voiceParticipants,
    ) {
        if (!effectiveShowVoiceCaptionBubbles) {
            emptyMap()
        } else {
            val active = liveCaptionState.activeSpeakerCaptions(nowMs = System.currentTimeMillis())
            if (active.isEmpty()) {
                emptyMap()
            } else {
                val out = LinkedHashMap<UUID, ProjectedVoiceCaptionInput>(active.size)
                for ((speakerId, segment) in active) {
                    val formatted = segment.formattedCaptionText(
                        translationEnabled = liveCaptionState.translationEnabled,
                        displayMode = liveCaptionState.displayMode,
                    )
                    if (formatted.isEmpty()) continue
                    val participant = voiceParticipants[speakerId]
                    val intensity = participant?.level?.coerceIn(0f, 1f)
                        ?: if (!segment.isFinal) 1f else 0.5f
                    out[speakerId] = ProjectedVoiceCaptionInput(
                        speakerId = speakerId,
                        text = formatted,
                        timestampMs = segment.timestampMs,
                        isFinal = segment.isFinal,
                        intensity = intensity,
                    )
                }
                out
            }
        }
    }
    LaunchedEffect(renderer, effectiveShowAvatarNameplates) {
        renderer.showAvatarNameplateLabels = effectiveShowAvatarNameplates
    }
    SyncAvatarNameplateRenderConfig(
        host = host,
        renderer = renderer,
        privacyShield = privacyShield,
        allowAvatarNames = allowAnyAvatarNameplates,
        nameVisibilityResolver = canShowAvatarNametag,
    )
    LaunchedEffect(
        renderer,
        effectiveShowChatBubbles,
        effectiveShowVoiceCaptionBubbles,
        projectedVoiceCaptionInputs,
        rlvaCanReceiveChat,
        privacyShield.isActive,
        showObjectChatBubbles,
        chatBubbleOpacity,
        chatBubbleFadeSeconds,
    ) {
        renderer.showChatBubbleLabels = effectiveShowChatBubbles
        renderer.allowChatBubbleLabels = rlvaCanReceiveChat && !privacyShield.isActive
        renderer.showObjectChatBubbleLabels = showObjectChatBubbles
        renderer.chatBubbleOpacity = chatBubbleOpacity
        renderer.chatBubbleFadeDurationMs = chatBubbleFadeSeconds * 1_000L
        renderer.showVoiceCaptionBubbles = effectiveShowVoiceCaptionBubbles
        renderer.allowVoiceCaptionBubbles = rlvaCanReceiveChat && !privacyShield.isActive
        renderer.voiceCaptionInputs = projectedVoiceCaptionInputs
    }
    val rlvaCanAlwaysRun = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canAlwaysRun()
    }
    val rlvaCanFly = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canFly()
    }
    val rlvaCanSitGround = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || (host.session.rlva.canSit() && host.session.rlva.canSitGround())
    }
    val rlvaCanUnsit = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canUnsit()
    }
    val rlvaCanShowHud = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShowHud()
    }
    val rlvaMouselookForced = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && (host.session.rlva.maxCameraDistanceMeters()?.let { it <= CameraRig.MOUSELOOK_LOCK_MAX_DISTANCE } == true)
    }
    LaunchedEffect(renderer, allowAnyAvatarNameplates, privacyShield.isActive) {
        renderer.allowAvatarNameplateLabels = allowAnyAvatarNameplates && !privacyShield.isActive
    }
    val rlvaVisionSphere by host.session.rlvaVisionSphere.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, rlvaEnabled, rlvaVisionSphere) {
        renderer.rlvaEnabled = rlvaEnabled
        renderer.rlvaVisionSphere = rlvaVisionSphere
    }

    this.privacyShield = privacyShield
    this.griefPanicShield = griefPanicShield
    this.effectiveShowHoverText = effectiveShowHoverText
    this.rlvaEnabled = rlvaEnabled
    this.rlvaRestrictions = rlvaRestrictions
    this.allowAvatarNames = allowAvatarNames
    this.allowAnyAvatarNameplates = allowAnyAvatarNameplates
    this.effectiveShowAvatarNameplates = effectiveShowAvatarNameplates
    this.effectiveShowChatBubbles = effectiveShowChatBubbles
    this.effectiveShowVoiceCaptionBubbles = effectiveShowVoiceCaptionBubbles
    this.effectiveShowEdgeVoiceCaptionPills = effectiveShowEdgeVoiceCaptionPills
    this.rlvaCanReceiveChat = rlvaCanReceiveChat
    this.chatBubbleOpacity = chatBubbleOpacity
    this.rlvaCanAlwaysRun = rlvaCanAlwaysRun
    this.rlvaCanFly = rlvaCanFly
    this.rlvaCanSitGround = rlvaCanSitGround
    this.rlvaCanUnsit = rlvaCanUnsit
    this.rlvaCanShowHud = rlvaCanShowHud
    this.rlvaMouselookForced = rlvaMouselookForced
    this.rlvaVisionSphere = rlvaVisionSphere
}

@Composable
internal fun WorldScreenState.SyncAvatarLocomotionSessionFlags() {
    val isSeated by host.session.isSeated.collectAsStateWithLifecycle()
    val isGroundSitting by host.session.isGroundSitting.collectAsStateWithLifecycle()
    val scriptControls by host.session.scriptControls.collectAsStateWithLifecycle()
    val regionBorderGuard by host.session.regionBorderGuard.collectAsStateWithLifecycle()
    val regionCrossingFailureCount by host.session.regionCrossingFailureCount.collectAsStateWithLifecycle()
    val agentPosition by host.session.agentPosition.collectAsStateWithLifecycle()
    val headingDegrees by host.session.headingDegrees.collectAsStateWithLifecycle()
    val isFlying by host.session.isFlying.collectAsStateWithLifecycle()
    val alwaysRun by host.session.alwaysRun.collectAsStateWithLifecycle()
    val parcelAllowsFly by host.session.parcelAllowsFly.collectAsStateWithLifecycle()
    val avatarHealth by host.session.avatarHealth.collectAsStateWithLifecycle()
    val parcelAllowsDamage by host.session.parcelAllowsDamage.collectAsStateWithLifecycle()
    val quickTouch by host.quickTouchEnabled.collectAsStateWithLifecycle()

    this.isSeated = isSeated
    this.isGroundSitting = isGroundSitting
    this.scriptControls = scriptControls
    this.regionBorderGuard = regionBorderGuard
    this.regionCrossingFailureCount = regionCrossingFailureCount
    this.agentPosition = agentPosition
    this.headingDegrees = headingDegrees
    this.isFlying = isFlying
    this.alwaysRun = alwaysRun
    this.parcelAllowsFly = parcelAllowsFly
    this.avatarHealth = avatarHealth
    this.parcelAllowsDamage = parcelAllowsDamage
    this.quickTouch = quickTouch
    LaunchedEffect(isFlying, isSeated) {
        if (isFlying || isSeated) {
            postureExpanded = false
        }
    }
}

@Composable
internal fun WorldScreenState.SyncInspectorPromptAndIntegrationFlows() {
    val mcpStatus by host.mcpStatus.collectAsStateWithLifecycle()
    val mcpPendingApprovals by host.mcpPendingApprovals.collectAsStateWithLifecycle()
    val mcpKillSwitchEngaged by host.mcpKillSwitchEngaged.collectAsStateWithLifecycle()
    val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
    val lovenseStatus by host.lovenseStatus.collectAsStateWithLifecycle()
    val pendingTeleportPrompt by host.pendingTeleportPrompt.collectAsStateWithLifecycle()
    val pendingLeasePrompt by host.landWatchdog.pendingLeasePrompt.collectAsStateWithLifecycle()
    val pendingChatCommandPrompt by host.pendingChatCommandPrompt.collectAsStateWithLifecycle()
    val pendingRoutineTrigger by host.pendingRoutineTrigger.collectAsStateWithLifecycle()
    val groupInspectorState by host.groupInspectorState.collectAsStateWithLifecycle()
    val parcelInspectorState by host.parcelInspectorState.collectAsStateWithLifecycle()
    val pendingAgentActionPrompt by host.pendingAgentActionPrompt.collectAsStateWithLifecycle()
    val pendingObjectImInfo by host.pendingObjectImInfo.collectAsStateWithLifecycle()
    val experienceInspectorState by host.experienceInspectorState.collectAsStateWithLifecycle()
    val classifiedInspectorState by host.classifiedInspectorState.collectAsStateWithLifecycle()
    val eventInspectorState by host.eventInspectorState.collectAsStateWithLifecycle()
    val activeTeleport by host.session.teleportSession.collectAsStateWithLifecycle()
    val activeError by host.errorRecoveryManager.activeError.collectAsStateWithLifecycle()

    this.mcpStatus = mcpStatus
    this.mcpPendingApprovals = mcpPendingApprovals
    this.mcpKillSwitchEngaged = mcpKillSwitchEngaged
    this.lovenseConfig = lovenseConfig
    this.lovenseStatus = lovenseStatus
    this.pendingTeleportPrompt = pendingTeleportPrompt
    this.pendingLeasePrompt = pendingLeasePrompt
    this.pendingChatCommandPrompt = pendingChatCommandPrompt
    this.pendingRoutineTrigger = pendingRoutineTrigger
    this.groupInspectorState = groupInspectorState
    this.parcelInspectorState = parcelInspectorState
    this.pendingAgentActionPrompt = pendingAgentActionPrompt
    this.pendingObjectImInfo = pendingObjectImInfo
    this.experienceInspectorState = experienceInspectorState
    this.classifiedInspectorState = classifiedInspectorState
    this.eventInspectorState = eventInspectorState
    this.activeTeleport = activeTeleport
    this.activeError = activeError
}

@Composable
internal fun WorldScreenState.SyncNearbyAvatarComplexity() {
    val nearbyAvatarComplexity by host.nearbyAvatarComplexity.collectAsStateWithLifecycle()
    this.nearbyAvatarComplexity = nearbyAvatarComplexity
}

@Composable
internal fun WorldScreenState.SyncDisplayPowerTelemetry() {
    val displayPowerTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    this.severeThermalActive = displayPowerTelemetry.powerState.isSevereThermal
    this.thermalThrottlingActive = displayPowerTelemetry.powerState.thermalThrottling
    this.thermalProtectionActive = displayPowerTelemetry.powerState.isThermalProtectionActive
    this.effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaver,
        telemetry = displayPowerTelemetry,
    )
}

@Composable
internal fun WorldScreenState.SyncAvatarPoseState() {
    val avatarPoseState by host.avatarPoseState.collectAsStateWithLifecycle()
    val multiAvatarPoseState by host.multiAvatarPoseState.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, avatarPoseState) { renderer.avatarPoseState = avatarPoseState }
    LaunchedEffect(renderer, multiAvatarPoseState) { renderer.multiAvatarPoseState = multiAvatarPoseState }
    this.avatarPoseState = avatarPoseState
}

@Composable
internal fun WorldScreenState.SyncMiniMapState() {
    val miniMapState by host.miniMapState.collectAsStateWithLifecycle()
    this.miniMapState = miniMapState
}

@Composable
internal fun WorldScreenState.SyncAutoPilotState() {
    val autoPilotState by host.session.autoPilot.collectAsStateWithLifecycle()
    this.autoPilotState = autoPilotState
}

@Composable
internal fun WorldScreenState.SyncGriefGuardState() {
    val griefGuardState by host.griefGuardState.collectAsStateWithLifecycle()
    this.griefGuardState = griefGuardState
}

@Composable
internal fun WorldScreenState.SyncAvatarComplexitySettings() {
    val maxArc by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val maxNonImpostorAvatars by host.maxNonImpostorAvatars.collectAsStateWithLifecycle()
    val avatarLodFactor by host.avatarLodFactor.collectAsStateWithLifecycle()
    val avatarPbrMaterialsMode by host.avatarPbrMaterialsMode.collectAsStateWithLifecycle()
    val avatarDrawDistanceMeters by host.avatarDrawDistanceMeters.collectAsStateWithLifecycle()
    val maxAttachmentsPerAvatar by host.maxAttachmentsPerAvatar.collectAsStateWithLifecycle()
    val avatarOverrides by host.avatarOverrides.collectAsStateWithLifecycle()
    val alwaysShowFriends by host.alwaysShowFriends.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val friendIds = remember(friends) { friends.mapTo(HashSet(friends.size)) { it.id } }
    LaunchedEffect(
        renderer,
        maxArc,
        maxNonImpostorAvatars,
        avatarLodFactor,
        avatarPbrMaterialsMode,
        avatarDrawDistanceMeters,
        maxAttachmentsPerAvatar,
        avatarOverrides,
        alwaysShowFriends,
        friendIds,
    ) {
        renderer.maxNonImpostorAvatars = maxNonImpostorAvatars
        renderer.avatarLodFactor = avatarLodFactor
        renderer.avatarPbrMaterialsMode = avatarPbrMaterialsMode
        renderer.avatarDrawDistanceMeters = avatarDrawDistanceMeters
        renderer.maxAttachmentsPerAvatar = maxAttachmentsPerAvatar
        renderer.setAvatarComplexitySettings(
            maxArc = maxArc,
            overrides = avatarOverrides,
            alwaysShowFriends = alwaysShowFriends,
            friendIds = friendIds,
        )
    }
}

@Composable
internal fun SyncEffectivePredictivePreloading(
    host: ViewerHost,
    renderer: WorldRenderEngine,
) {
    val predictivePreloading by host.effectivePredictivePreloading.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, predictivePreloading) {
        renderer.predictiveTexturePreloadingEnabled = predictivePreloading
    }
}

@Composable
internal fun WorldScreenState.SyncSessionAndHudSettings() {
    val currentSplitCockpitDockedState by rememberUpdatedState(isSplitCockpitDocked)
    val currentOnOpenDockedPaneState by rememberUpdatedState(onOpenDockedPane)
    val currentAnyOverlayOpenState by rememberUpdatedState(anyOverlayOpen)
    val latestIsActiveState by rememberUpdatedState(isActive)
    val latestIsInPipState by rememberUpdatedState(isInPip)
    val placesDrawerOpenState by host.placesDrawerOpen.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val mcpWorldToolReqState by host.pendingWorldToolNavigation.collectAsStateWithLifecycle()
    val pendingHud2dEditReqState by host.pendingHud2dEditLayoutRequest.collectAsStateWithLifecycle()
    LaunchedEffect(pendingHud2dEditReqState) {
        val reqId = pendingHud2dEditReqState ?: return@LaunchedEffect
        enterHud2dEditLayoutMode()
        host.consumeHud2dEditLayoutRequest(reqId)
    }
    val currentOnHud2dEditLayoutModeChanged by rememberUpdatedState(onHud2dEditLayoutModeChanged)
    val currentOnSuppressWorldFloatingOverlaysChanged by rememberUpdatedState(
        onSuppressWorldFloatingOverlaysChanged,
    )
    val suppressWorldFloatingOverlays =
        isActive && !viewportOverlayIsolationState.allows(ViewportOverlayTier.SHELL_FLOATING_MEDIA_BAR)
    SideEffect {
        currentOnHud2dEditLayoutModeChanged?.invoke(hud2dEditLayoutMode)
        currentOnSuppressWorldFloatingOverlaysChanged?.invoke(suppressWorldFloatingOverlays)
    }
    DisposableEffect(Unit) {
        onDispose {
            currentOnHud2dEditLayoutModeChanged?.invoke(false)
            currentOnSuppressWorldFloatingOverlaysChanged?.invoke(false)
        }
    }
    val pendingBuildStudioEditState by host.pendingBuildStudioEdit.collectAsStateWithLifecycle()
    val pendingAttachmentFitterState by host.pendingAttachmentFitter.collectAsStateWithLifecycle()
    val pendingDesktopBuildCommandState by host.pendingDesktopBuildCommand.collectAsStateWithLifecycle()
    val connectionStateVal by host.session.state.collectAsStateWithLifecycle()
    val currentRegionVal by host.session.region.collectAsStateWithLifecycle()
    val recentTeleportsVal by host.recentTeleportLocations.collectAsStateWithLifecycle()
    val hudOverlayLayoutVal by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
    val hudToolbarLayoutVal by host.hudToolbarLayoutSettings.collectAsStateWithLifecycle()
    val hudVisibilityVal by host.hudClusterVisibility.collectAsStateWithLifecycle()
    val localHoverHeightVal by host.localHoverHeight.collectAsStateWithLifecycle()
    val movementControlStyleVal by host.movementControlStyle.collectAsStateWithLifecycle()
    val joystickHorizontalModeVal by host.joystickHorizontalMode.collectAsStateWithLifecycle()
    val thumbstickPlacementVal by host.thumbstickPlacement.collectAsStateWithLifecycle()
    val savedCameraBookmarksVal by host.cameraBookmarks.collectAsStateWithLifecycle()
    val doNotDisturbVal by host.session.doNotDisturb.collectAsStateWithLifecycle()
    val aoRuntimeVal by host.aoRuntime.collectAsStateWithLifecycle()
    val pendingOpenEepEditorVal by host.pendingOpenEepEditor.collectAsStateWithLifecycle()
    val windowHasFocusVal by host.worldInput.windowHasFocus.collectAsStateWithLifecycle()
    val pointerCapturedVal by host.worldInput.pointerCaptured.collectAsStateWithLifecycle()
    val textInputFocusedVal by host.worldInput.textInputFocusedState.collectAsStateWithLifecycle()
    val handheldGyroEnabledVal by host.handheldGyroEnabled.collectAsStateWithLifecycle()
    val layoutVal by host.activeLayoutPack.collectAsStateWithLifecycle()
    val layoutStateVal by host.layoutState.collectAsStateWithLifecycle()

    currentSplitCockpitDocked = currentSplitCockpitDockedState
    currentOnOpenDockedPane = currentOnOpenDockedPaneState
    currentAnyOverlayOpen = currentAnyOverlayOpenState
    latestIsActive = latestIsActiveState
    latestIsInPip = latestIsInPipState
    placesDrawerOpen = placesDrawerOpenState
    worldSubView = subViewSelections[app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_WORLD] ?: "cam"
    mcpWorldToolReq = mcpWorldToolReqState
    pendingBuildStudioEdit = pendingBuildStudioEditState
    pendingAttachmentFitter = pendingAttachmentFitterState
    pendingDesktopBuildCommand = pendingDesktopBuildCommandState
    connectionState = connectionStateVal
    currentRegion = currentRegionVal
    recentTeleports = recentTeleportsVal
    hudOverlayLayout = hudOverlayLayoutVal
    hudToolbarLayout = hudToolbarLayoutVal
    hudVisibility = hudVisibilityVal
    localHoverHeight = localHoverHeightVal
    movementControlStyle = movementControlStyleVal
    joystickHorizontalMode = joystickHorizontalModeVal
    thumbstickPlacement = thumbstickPlacementVal
    savedCameraBookmarks = savedCameraBookmarksVal
    doNotDisturb = doNotDisturbVal
    aoRuntime = aoRuntimeVal
    pendingOpenEepEditor = pendingOpenEepEditorVal
    windowHasFocus = windowHasFocusVal
    pointerCaptured = pointerCapturedVal
    textInputFocused = textInputFocusedVal
    handheldGyroEnabled = handheldGyroEnabledVal
    layout = layoutVal
    layoutState = layoutStateVal

    val syncWorldRenderState = remember(
        owner,
        isActive,
        renderer,
        keepWorldInBackground,
        batterySaver,
        arSpatialInspectorSubject,
    ) {
        { resumed: Boolean, started: Boolean, inPip: Boolean ->
            isLifecycleResumed = resumed
            val shouldRenderVisible = arSpatialInspectorSubject == null &&
                PictureInPicturePolicy.shouldRenderWorldViewport(
                    isActive = isActive,
                    isResumed = resumed,
                    isStarted = started,
                    isInPictureInPictureMode = inPip,
                )
            val canAcceptWorldInput = shouldRenderVisible && resumed && !inPip
            host.worldInput.worldActive = canAcceptWorldInput
            if (shouldRenderVisible) {
                if (canAcceptWorldInput) {
                    host.worldInput.viewportFocused = viewportHoldsFocus
                } else {
                    haltWorldInputs()
                    diagnosticPickMode = false
                    renderer.diagnosticPickMode = false
                    dofTapFocusPickMode = false
                    dofTapFocusCaptureSlot = DofTapFocusCaptureSlot.ACTIVE
                    renderer.tapFocusPickMode = false
                }
                renderer.start()
            } else {
                haltWorldInputs()
                diagnosticPickMode = false
                renderer.diagnosticPickMode = false
                dofTapFocusPickMode = false
                dofTapFocusCaptureSlot = DofTapFocusCaptureSlot.ACTIVE
                renderer.tapFocusPickMode = false
                // Pause Choreographer immediately whenever the World viewport is not visible
                // while keeping the mounted WorldRenderEngine parked in memory if keepWorldReady.
                renderer.stop()
            }
        }
    }
    this.syncWorldRenderState = syncWorldRenderState
}

@Composable
internal fun WorldScreenState.SyncCameraRigRuntimeFlows() {
    val camModeState by renderer.cameraRig.modeFlow.collectAsStateWithLifecycle()
    val camFocusTargetState by renderer.cameraRig.focusTargetFlow.collectAsStateWithLifecycle()
    val sitCameraState by host.session.sitCamera.collectAsStateWithLifecycle()
    val followCamState by host.session.followCam.collectAsStateWithLifecycle()
    val cameraConstraintPlaneState by host.session.cameraConstraintPlane.collectAsStateWithLifecycle()
    val disableCameraConstraintsState by host.disableCameraConstraints.collectAsStateWithLifecycle()
    val studioLightThermalCapState by renderer.studioLightThermalCapActive.collectAsStateWithLifecycle()

    camMode = camModeState
    camFocusTarget = camFocusTargetState
    sitCamera = sitCameraState
    followCam = followCamState
    cameraConstraintPlane = cameraConstraintPlaneState
    disableCameraConstraints = disableCameraConstraintsState
    studioLightThermalCapActive = studioLightThermalCapState
}

@Composable
internal fun WorldScreenState.SyncMovementAndCameraButtonPressStates() {
    val fwdPressedVal by fwdInteraction.collectIsPressedAsState()
    val backPressedVal by backInteraction.collectIsPressedAsState()
    val leftPressedVal by leftInteraction.collectIsPressedAsState()
    val rightPressedVal by rightInteraction.collectIsPressedAsState()
    val upPressedVal by upInteraction.collectIsPressedAsState()
    val downPressedVal by downInteraction.collectIsPressedAsState()
    val zoomInPressedVal by zoomInInteraction.collectIsPressedAsState()
    val zoomOutPressedVal by zoomOutInteraction.collectIsPressedAsState()
    val pitchUpPressedVal by pitchUpInteraction.collectIsPressedAsState()
    val pitchDownPressedVal by pitchDownInteraction.collectIsPressedAsState()

    fwdPressed = fwdPressedVal
    backPressed = backPressedVal
    leftPressed = leftPressedVal
    rightPressed = rightPressedVal
    upPressed = upPressedVal
    downPressed = downPressedVal
    zoomInPressed = zoomInPressedVal
    zoomOutPressed = zoomOutPressedVal
    pitchUpPressed = pitchUpPressedVal
    pitchDownPressed = pitchDownPressedVal
}

@Composable
internal fun WorldScreenState.SyncGyroViewfinderState() {
    val gyroViewfinderStateVal by gyroViewfinder.state.collectAsStateWithLifecycle()
    gyroViewfinderState = gyroViewfinderStateVal
}

@Composable
internal fun WorldScreenState.SyncLiveFacePuppeteerBinding() {
    val (liveFaceStateVal, toggleLiveFace) = rememberWorldLiveFacePuppeteerBinding(
        host = host,
        renderer = renderer,
        freezeFrameEnabled = freezeFrameEnabled,
        isLifecycleResumed = isLifecycleResumed,
        connectionState = connectionState,
        snackbarHost = worldSnackbarHost,
    )
    this.liveFaceState = liveFaceStateVal
    this.onToggleLiveFace = toggleLiveFace
}

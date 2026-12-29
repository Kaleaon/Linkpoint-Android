package app.linkpoint.viewer.world

import android.Manifest
import android.content.pm.PackageManager
import android.view.Surface
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.ArSpatialInspectorRenderer.Companion.AR_INDIRECT_LIGHT_INTENSITY
import com.google.android.filament.IndirectLight

internal fun ArSpatialInspectorRenderer.stepArCoreFrame(dt: Float) {
    if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
        arModeRequested = false
        deactivateArCoreSession()
        onArSessionFailed?.invoke("Camera permission is not granted")
        return
    }
    if (arCoreLayerRetirementPending && !retireArCoreSceneLayer()) {
        arModeRequested = false
        onArSessionFailed?.invoke("Previous ARCore camera layer has not been released")
        return
    }
    val sc = scene ?: return

    setFloorGridVisible(false)
    set3dBoundsWireframeVisible(false)
    sc.skybox = null
    applyFramePassPolicy(
        resolveArInspectorFramePassPolicy(
            arModeRequested = true,
            arCoreSessionActive = arCoreSessionActive,
            hasSubmittedCameraFrame = arCoreCameraFrameSubmitted,
        ),
    )

    val bridge = arCoreEglBridge ?: ArCoreEglFrameBridge(
        context = context,
        minScale = ArCoreCoordinateBridge.MIN_SUBJECT_SCALE,
        maxScale = ArCoreCoordinateBridge.MAX_SUBJECT_SCALE,
        defaultAnchorDistanceMeters = ArCoreCoordinateBridge.DEFAULT_TABLETOP_ANCHOR_DISTANCE_METERS,
    ).also {
        it.setSubjectScale(subjectScaleRequested)
        arCoreEglBridge = it
    }
    if (!bridge.isReady) {
        val startResult = bridge.ensureStartedBounded(
            initialWidth = width,
            initialHeight = height,
            lightEstimationEnabled = liveLightMatchRequested,
        )
        if (startResult is ArCoreBridgeStepResult.Failed) {
            deactivateArCoreSession()
            arModeRequested = false
            onArSessionFailed?.invoke(startResult.message)
            return
        }
        if (!bridge.isReady) {
            return
        }
    }

    val layer = arCoreSceneLayer ?: ArCoreFilamentSceneLayer(
        context = context,
        engine = engine,
        scene = sc,
        flatMaterialProvider = { materials?.flat },
    ).also { arCoreSceneLayer = it }

    if (!layer.ensureInitialized(
            cameraTextureId = bridge.cameraTextureId,
            initialWidth = bridge.activeStreamWidth,
            initialHeight = bridge.activeStreamHeight,
        )
    ) {
        deactivateArCoreSession()
        arModeRequested = false
        onArSessionFailed?.invoke("ARCore Filament scene layer unavailable")
        return
    }

    if (!arCoreSessionActive) {
        layer.setVisible(true)
        syncKeyLightShadows()
        arCoreSessionActive = true
        vsyncDirty = true
    }

    val displayRotation = attachedSurface?.display?.rotation ?: Surface.ROTATION_0
    val resetRequested = arResetAnchorRequested
    if (resetRequested) {
        arResetAnchorRequested = false
    }
    val tapX = pendingTapX
    val tapY = pendingTapY
    if (tapX.isFinite() && tapY.isFinite()) {
        pendingTapX = Float.NaN
        pendingTapY = Float.NaN
    }

    val (nearPlane, farPlane) = ArCoreCoordinateBridge.computeSubjectNearFarPlanes(
        subjectScale = subjectScaleRequested,
        subjectRadiusMeters = subject.boundingRadiusMeters,
    )

    val stepResult = bridge.stepFrameBounded(
        displayRotation = displayRotation,
        viewportWidth = width,
        viewportHeight = height,
        near = nearPlane,
        far = farPlane,
        dtSeconds = dt,
        extractLightEstimate = liveLightMatchRequested,
        resetAnchor = resetRequested,
        tapX = tapX,
        tapY = tapY,
        resetScale = subjectScaleRequested,
    )

    val payload = ArCorePassthroughSession.handleBridgeStepResult(
        result = stepResult,
        onTeardownAndDisable = {
            deactivateArCoreSession()
            arModeRequested = false
        },
        onSessionError = { message ->
            onArSessionFailed?.invoke(message)
        },
    ) ?: return

    payload.acquiredBuffer?.let { acquired ->
        if (
            layer.submitCameraHardwareBuffer(
                hardwareBuffer = acquired.hardwareBuffer,
                width = acquired.width,
                height = acquired.height,
                releaseExecutor = bridge.bufferReleaseExecutor,
                onReleased = Runnable { acquired.release() },
            )
        ) {
            arCoreCameraFrameSubmitted = true
        }
    }
    applyFramePassPolicy(
        resolveArInspectorFramePassPolicy(
            arModeRequested = arModeRequested,
            arCoreSessionActive = arCoreSessionActive,
            hasSubmittedCameraFrame = arCoreCameraFrameSubmitted,
        ),
    )

    val snapshot = payload.snapshot
    if (snapshot.trackingStatus != lastReportedTracking) {
        lastReportedTracking = snapshot.trackingStatus
        val statusToReport = snapshot.trackingStatus
        val _ = mainHandler.post { onTrackingStatusChanged?.invoke(statusToReport) }
    }

    layer.updateCameraBackgroundUvs(snapshot.transformedUvCoords)
    layer.updateSubjectAnchorVisuals(
        subjectBasePos = Vec3.ZERO,
        subjectFootprintRadiusMeters = subject.footprintRadiusMeters,
        subjectScale = snapshot.subjectScale,
        isAnchored = snapshot.isAnchored,
        hasDetectedPlane = snapshot.hasDetectedPlane,
    )
    layer.updateBoundingBoxOverlay(
        visible = showBoundsOverlay,
        subjectBasePos = Vec3.ZERO,
        boundsSizeMeters = subject.boundsSizeMeters,
    )

    val modelMatrix = ArCoreCoordinateBridge.computeSubjectCameraModelMatrix(
        cameraMatrixAr = snapshot.cameraPoseMatrixAr,
        anchorMatrixAr = snapshot.anchorMatrixAr,
        subjectBasePos = Vec3.ZERO,
        yawOffsetRad = snapshot.anchorYawOffsetRad,
        subjectScale = snapshot.subjectScale,
    )
    val projMatrix = ArCoreCoordinateBridge.floatMatrixToDouble(snapshot.projectionMatrixAr)
    camera?.setModelMatrix(modelMatrix)
    camera?.setCustomProjection(projMatrix, nearPlane.toDouble(), farPlane.toDouble())

    if (liveLightMatchRequested) {
        val estimate = snapshot.lightEstimate
        if (estimate != null) {
            applyArCoreHdrLightEstimate(estimate)
        }
    } else if (arLightingOverrideActive || lightingDirty) {
        lightingDirty = false
        clearArHdrIndirectLight()
        arLightingOverrideActive = false
        applyStudioLighting()
        sc.skybox = null
        syncKeyLightShadows()
    }
}

/** Never reuse a retired layer's submitted camera frame across AR sessions. */
internal fun ArSpatialInspectorRenderer.retireArCoreSceneLayer(): Boolean {
    val layer = arCoreSceneLayer ?: return true
    if (arCoreLayerRetirementFailed) return false
    arCoreLayerRetirementPending = true
    return try {
        // Do not call native destruction on a backend that cannot drain. A later AR attempt
        // may retry retirement; the layer is never sampled in the meantime.
        val retired = tryRetireArInspectorCameraLayer(
            hideLayer = { layer.setVisible(false) },
            backendDrained = { engine.flushAndWait(SwapChainLifecycleCoordinator.DEFAULT_PROBE_FLUSH_TIMEOUT_NS) },
            destroyLayer = { layer.destroy() },
        )
        if (retired) {
            arCoreSceneLayer = null
            arCoreLayerRetirementPending = false
        }
        retired
    } catch (_: RuntimeException) {
        // A throwing native destroy may have partially released handles; never retry it.
        arCoreLayerRetirementFailed = true
        false
    }
}

internal fun ArSpatialInspectorRenderer.deactivateArCoreSession() {
    val wasActive = arCoreSessionActive
    arCoreCameraFrameSubmitted = false
    arCoreSessionActive = false
    if (wasActive) vsyncDirty = true
    teardownArCorePassthroughLifecycle(
        hasActiveSession = wasActive ||
            arCoreEglBridge != null ||
            lastReportedTracking != ArCoreTrackingStatus.INACTIVE,
        hasSceneLayer = arCoreSceneLayer != null,
        hasLightingOverride = arLightingOverrideActive,
        pauseAndCloseSession = {
            val bridge = arCoreEglBridge
            arCoreEglBridge = null
            bridge?.release()
        },
        destroySceneLayer = {
            val _ = retireArCoreSceneLayer()
        },
        resetTrackingStatus = {
            if (lastReportedTracking != ArCoreTrackingStatus.INACTIVE) {
                lastReportedTracking = ArCoreTrackingStatus.INACTIVE
                val _ = mainHandler.post { onTrackingStatusChanged?.invoke(ArCoreTrackingStatus.INACTIVE) }
            }
        },
        restoreLighting = {
            clearArHdrIndirectLight()
            arLightingOverrideActive = false
            lightingDirty = true
        },
    )
    if (!destroyed) {
        applyFramePassPolicy(
            resolveArInspectorFramePassPolicy(
                arModeRequested = false,
                arCoreSessionActive = false,
                hasSubmittedCameraFrame = false,
            ),
        )
        scene?.skybox = lightingRig.skybox
    }
}

internal fun ArSpatialInspectorRenderer.applyStudioLighting() {
    lightingRig.apply(
        engine = engine,
        scene = scene,
        materials = materials,
        preset = DressingRoomLightingPreset.SOFT_STUDIO,
        castKeyShadows = renderProfile.shadowsEnabled,
        shadowMapSize = renderProfile.shadowMapSize,
        shadowFarMeters = BUILD_STUDIO_SHADOW_FAR_METERS,
    )
}

internal fun ArSpatialInspectorRenderer.syncKeyLightShadows() {
    lightingRig.setKeyLightShadows(
        engine = engine,
        enabled = renderProfile.shadowsEnabled,
        shadowMapSize = renderProfile.shadowMapSize,
        shadowFarMeters = BUILD_STUDIO_SHADOW_FAR_METERS,
    )
}

internal fun ArSpatialInspectorRenderer.applyArCoreHdrLightEstimate(estimate: ArCoreHdrLightEstimate) {
    val sc = scene ?: return
    val keyEntity = lightingRig.keyLightEntity
    if (keyEntity != 0) {
        val lm = engine.lightManager
        val inst = lm.getInstance(keyEntity)
        if (inst != 0) {
            lm.setDirection(inst, estimate.directionX, estimate.directionY, estimate.directionZ)
            lm.setColor(inst, estimate.colorR, estimate.colorG, estimate.colorB)
            lm.setIntensity(inst, estimate.intensityLux)
        }
    }
    syncKeyLightShadows()
    val prev = arHdrIndirectLight
    val builder = IndirectLight.Builder()
        .irradiance(3, estimate.shCoefficients)
        .intensity(AR_INDIRECT_LIGHT_INTENSITY)
    lightingRig.reflectionsCubemap?.let { builder.reflections(it) }
    val next = builder.build(engine)
    sc.indirectLight = next
    arHdrIndirectLight = next
    if (prev != null) {
        engine.destroyIndirectLight(prev)
    }
    materials?.relight(
        Lighting(
            lightDir = floatArrayOf(-estimate.directionX, -estimate.directionY, -estimate.directionZ),
            lightColor = floatArrayOf(estimate.colorR, estimate.colorG, estimate.colorB),
            ambient = estimate.ambientRgb,
        ),
    )
    arLightingOverrideActive = true
}

internal fun ArSpatialInspectorRenderer.clearArHdrIndirectLight() {
    val prev = arHdrIndirectLight ?: return
    arHdrIndirectLight = null
    if (scene?.indirectLight === prev) {
        scene?.indirectLight = lightingRig.indirectLight
    }
    engine.destroyIndirectLight(prev)
}

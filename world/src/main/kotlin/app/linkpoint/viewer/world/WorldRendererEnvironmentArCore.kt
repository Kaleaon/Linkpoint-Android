package app.linkpoint.viewer.world

import android.view.Surface
import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_FAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import com.google.android.filament.*

/**
 * Glow / bloom sync (design §6, E-5): Filament 1.81's built-in bloom
 * (`View.setBloomOptions`, `Options.h:271–383` at v1.81.0), NOT a custom
 * extract/blur/combine chain. The options come from the viewer
 * `RenderGlow*` defaults ([resolveGlowBloom]): strength 0.325,
 * resolution 512, 4 blur levels, ADD blend, threshold on — the 1.0
 * threshold is the mechanism that selects glowing faces, because the
 * trunk's unlit materials already add `uGlow` to the fragment colour
 * (`prim.mat:54`), pushing glowing faces over 1.0. Runs on the ~1/s
 * environment cadence, not per frame: the options only move when the
 * glow flag flips, so the apply is gated on the last applied options.
 * World materials bind `uOutputLinear = 1f` and emit linear HDR radiance,
 * so the main 3D view keeps post-processing enabled under all tone mapper
 * and quality combinations — Filament's `ColorGrading` stage always
 * performs linear-to-sRGB encoding (even under `ToneMapperCurve.LINEAR`
 * with optional bloom, DoF, TAA/SSR, FXAA, dynamic resolution, and
 * temporal dithering disabled).
 */
internal fun WorldRendererEnvironmentDelegate.isArCoreAllowedOnRenderThread(): Boolean = with(host) {
    CameraPassthroughPolicy.isArCoreAllowedForPerformanceBudget(
        deviceTier = deviceTier,
        isSevereAdaptiveBudget = currentBudget.tier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
    )
}

internal fun WorldRendererEnvironmentDelegate.desiredWindowSwapChainFlags(): Long {
    with(host) {
        val backend = when {
            !cinematicLook.studioBackdrop.isTransparentPassthrough -> CameraPassthroughBackend.NONE
            shouldUseArCoreBackdrop -> CameraPassthroughBackend.ARCORE_6DOF
            else -> CameraPassthroughBackend.CAMERAX_2D
        }
        return CameraPassthroughPolicy.resolveSwapChainFlagsForBackend(
            backend = backend,
            translucentBlendSupported = postProcessingSupported,
        )
    }
}

/**
 * Step optional ARCore 6DoF session, Filament camera alignment, ground shadow-catcher plane,
 * placement ring, and Environmental HDR light estimation on the Filament render thread.
 */
internal fun WorldRendererEnvironmentDelegate.syncArCorePassthroughFrame(
    dt: Float,
    avatarFootPos: Vec3,
) {
    with(host) {
        val shouldRunArCore =
            cinematicLook.studioBackdrop.isTransparentPassthrough &&
                shouldUseArCoreBackdrop

        if (!shouldRunArCore) {
            teardownArCorePassthroughResources()
            return
        }

        val bridge = arCoreEglBridge ?: ArCoreEglFrameBridge(context).also { arCoreEglBridge = it }
        if (!bridge.isReady) {
            val startResult = bridge.ensureStartedBounded(
                initialWidth = viewportWidth,
                initialHeight = viewportHeight,
                lightEstimationEnabled = arCoreLiveLightMatchRequested,
            )
            if (startResult is ArCoreBridgeStepResult.Failed) {
                teardownArCorePassthroughResources()
                arCorePassthroughRequested = false
                onArCoreSessionError?.invoke(startResult.message)
                return
            }
            if (!bridge.isReady) {
                return
            }
        }

        val layer = arCoreSceneLayer ?: ArCoreFilamentSceneLayer(
            context = context,
            engine = engine,
            scene = scene,
            flatMaterialProvider = { materials.flat },
        ).also { arCoreSceneLayer = it }

        if (!layer.ensureInitialized(
                cameraTextureId = bridge.cameraTextureId,
                initialWidth = bridge.activeStreamWidth,
                initialHeight = bridge.activeStreamHeight,
            )
        ) {
            teardownArCorePassthroughResources()
            arCorePassthroughRequested = false
            onArCoreSessionError?.invoke("ARCore Filament materials or camera texture unavailable")
            return
        }

        if (!arCoreSessionActive) {
            layer.setVisible(true)
            arCoreSessionActive = true
            arCoreConsecutiveTransferErrors = 0
        }

        val displayRotation = attachedSurface?.display?.rotation ?: android.view.Surface.ROTATION_0
        val resetRequested = arCoreResetAnchorRequested
        if (resetRequested) {
            arCoreResetAnchorRequested = false
        }
        val tapX = pendingArCoreTapX
        val tapY = pendingArCoreTapY
        if (tapX.isFinite() && tapY.isFinite()) {
            pendingArCoreTapX = Float.NaN
            pendingArCoreTapY = Float.NaN
        }

        val stepResult = bridge.stepFrameBounded(
            displayRotation = displayRotation,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            near = CAMERA_NEAR,
            far = CAMERA_FAR,
            dtSeconds = dt,
            extractLightEstimate = arCoreLiveLightMatchRequested,
            resetAnchor = resetRequested,
            tapX = tapX,
            tapY = tapY,
        )

        val payload = ArCorePassthroughSession.handleBridgeStepResult(
            result = stepResult,
            onTeardownAndDisable = {
                teardownArCorePassthroughResources()
                arCorePassthroughRequested = false
            },
            onSessionError = { message ->
                onArCoreSessionError?.invoke(message)
            },
        ) ?: return

        payload.acquiredBuffer?.let { acquired ->
            val submitted = layer.submitCameraHardwareBuffer(
                hardwareBuffer = acquired.hardwareBuffer,
                width = acquired.width,
                height = acquired.height,
                releaseExecutor = bridge.bufferReleaseExecutor,
                onReleased = Runnable { acquired.release() },
            )
            var transferFailedOver = false
            arCoreConsecutiveTransferErrors = ArCorePassthroughSession.recordCameraTransferOutcome(
                submitted = submitted,
                consecutiveErrors = arCoreConsecutiveTransferErrors,
                onFailover = { message ->
                    teardownArCorePassthroughResources()
                    arCorePassthroughRequested = false
                    onArCoreSessionError?.invoke(message)
                    transferFailedOver = true
                },
            )
            if (transferFailedOver) return
        }

        val snapshot = payload.snapshot
        if (snapshot.trackingStatus != lastReportedArCoreTracking) {
            lastReportedArCoreTracking = snapshot.trackingStatus
            onArCoreTrackingStatusChanged?.invoke(snapshot.trackingStatus)
        }

        layer.updateCameraBackgroundUvs(snapshot.transformedUvCoords)
        layer.updateGroundAnchorVisuals(
            avatarFootPos = avatarFootPos,
            avatarScale = snapshot.avatarScale,
            isAnchored = snapshot.isAnchored,
            hasDetectedPlane = snapshot.hasDetectedPlane,
        )

        val modelMatrix = ArCoreCoordinateBridge.computeFilamentCameraModelMatrix(
            cameraMatrixAr = snapshot.cameraPoseMatrixAr,
            anchorMatrixAr = snapshot.anchorMatrixAr,
            avatarFootPos = avatarFootPos,
            yawOffsetRad = snapshot.anchorYawOffsetRad,
            avatarScale = snapshot.avatarScale,
        )
        val projMatrix = ArCoreCoordinateBridge.floatMatrixToDouble(snapshot.projectionMatrixAr)
        arCoreCustomProjection = projMatrix
        camera.setModelMatrix(modelMatrix)
        camera.setCustomProjection(projMatrix, CAMERA_NEAR.toDouble(), CAMERA_FAR.toDouble())
        camPos[0] = modelMatrix[12].toFloat()
        camPos[1] = modelMatrix[13].toFloat()
        camPos[2] = modelMatrix[14].toFloat()

        if (arCoreLiveLightMatchRequested) {
            val estimate = snapshot.lightEstimate
            if (estimate != null) {
                applyArCoreHdrLightEstimate(estimate, dt)
            }
        } else if (arCoreLightingOverrideActive) {
            bridge.resetLightSmoother()
            restoreLightingAfterArCore()
        }
    }
}

internal fun WorldRendererEnvironmentDelegate.teardownArCorePassthroughResources() {
    with(host) {
        teardownArCorePassthroughLifecycle(
            hasActiveSession = arCoreSessionActive ||
                arCoreEglBridge != null ||
                arCoreCustomProjection != null ||
                lastReportedArCoreTracking != ArCoreTrackingStatus.INACTIVE,
            hasSceneLayer = arCoreSceneLayer != null,
            hasLightingOverride = arCoreLightingOverrideActive,
            pauseAndCloseSession = {
                arCoreEglBridge?.release()
                arCoreEglBridge = null
                arCoreSessionActive = false
                arCoreConsecutiveTransferErrors = 0
                arCoreCustomProjection = null
                lastAppliedFov = -1.0
            },
            destroySceneLayer = {
                arCoreSceneLayer?.setVisible(false)
                val _ = arCoreSceneLayer?.destroy()
                arCoreSceneLayer = null
            },
            resetTrackingStatus = {
                if (lastReportedArCoreTracking != ArCoreTrackingStatus.INACTIVE) {
                    lastReportedArCoreTracking = ArCoreTrackingStatus.INACTIVE
                    onArCoreTrackingStatusChanged?.invoke(ArCoreTrackingStatus.INACTIVE)
                }
            },
            restoreLighting = ::restoreLightingAfterArCore,
        )
    }
}

private fun WorldRendererEnvironmentDelegate.applyArCoreHdrLightEstimate(
    estimate: ArCoreHdrLightEstimate,
    dtSeconds: Float,
) {
    with(host) {
        val sunInst = lm.getInstance(sunEntity)
        if (sunInst != 0) {
            val nextShadowCaster = applyArCoreSunLightEstimate(
                estimate = estimate,
                shadowDetail = effectiveShadowDetail,
                gpuOverloaded = framePacing.isGpuOverloaded,
                batterySaver = effectiveBatterySaver,
                cascadeReduction = currentBudget.sunCascadeReduction,
                deviceTier = deviceTier,
                appliedSunShadowCaster = appliedSunShadowCaster,
                setDirection = { dx, dy, dz -> lm.setDirection(sunInst, dx, dy, dz) },
                setColor = { r, g, b -> lm.setColor(sunInst, r, g, b) },
                setIntensity = { lux -> lm.setIntensity(sunInst, lux) },
                setShadowCaster = { enabled -> lm.setShadowCaster(sunInst, enabled) },
            )
            appliedSunShadowCaster = nextShadowCaster
            appliedSunIntensity = estimate.intensityLux
        }
        if (effectiveDynamicSkyIbl && currentPowerLoadPolicy().allowDynamicIblRebuilds) {
            if (ibl.updateThrottledShOverride(
                    engine = engine,
                    scene = scene,
                    reflections = activeLocalProbeTexture ?: reflections.reflections,
                    shOverride = estimate.shCoefficients,
                    dtSeconds = dtSeconds,
                )
            ) {
                stats = stats.copy(iblRebuilds = ibl.rebuilds)
            }
        }
        arCoreLightingOverrideActive = true
    }
}

private fun WorldRendererEnvironmentDelegate.restoreLightingAfterArCore() {
    with(host) {
        arCoreLightingOverrideActive = false
        val _ = ibl.updateReflections(
            engine = engine,
            scene = scene,
            reflections = activeLocalProbeTexture ?: reflections.reflections,
            shOverride = activeLocalProbeSh,
            transitionSeconds = 0f,
        )
        lastEnv = 0L
    }
}

/**
 * Synchronize the client-only 3-point studio portrait lighting rig: up to three
 * non-shadow-casting Filament point lights (Key, Fill, Rim) positioned in spherical
 * coordinates around the subject focus, resolved by [StudioLight] with RGB gel
 * mixing and thermal intensity capping. Entities are local render state only — never
 * sent to the grid — and inactive or budget-trimmed slots are destroyed cleanly.
 *
 * Returns the remaining local-light budget (`maxFilamentLocalLights - activeStudioLightCount`,
 * clamped to `>= 0`) for world prim local lights on this frame.
 */
internal fun WorldRendererEnvironmentDelegate.syncStudioLight(
    state: StudioLightState,
    pose: CameraPose,
    maxFilamentLocalLights: Int,
    powerPolicy: FilamentPowerLoadPolicy,
): Int {
    with(host) {
        val maxAllowedLights = allowedFilamentStudioLightCount(
            maxFilamentLocalLights = maxFilamentLocalLights,
            powerPolicy = powerPolicy,
            deviceTier = deviceTier,
        )
        val resolved = if (maxAllowedLights > 0) {
            StudioLight.resolveAll(
                state = state,
                eye = pose.eye,
                target = pose.center,
                up = pose.up,
                thermalThrottling = powerPolicy.thermalThrottling,
            )
        } else {
            emptyList()
        }
        val partition = partitionFilamentStudioLights(
            resolvedStudioLights = resolved,
            maxFilamentLocalLights = maxFilamentLocalLights,
            powerPolicy = powerPolicy,
            deviceTier = deviceTier,
        )
        _studioLightThermalCapActive.value = syncStudioLightPool(
            pool = studioLightEntities,
            resolvedLights = partition.keptStudioLights,
            createLight = { light ->
                val entity = EntityManager.get().create()
                LightManager.Builder(LightManager.Type.POINT)
                    .position(light.position.x, light.position.y, light.position.z)
                    .color(light.colorR, light.colorG, light.colorB)
                    .intensityCandela(light.intensityCandela)
                    .falloff(light.falloffMeters)
                    .castShadows(false)
                    .build(engine, entity)
                scene.addEntity(entity)
                entity
            },
            updateLight = { entity, light ->
                val instance = lm.getInstance(entity)
                if (instance != 0) {
                    lm.setPosition(instance, light.position.x, light.position.y, light.position.z)
                    lm.setColor(instance, light.colorR, light.colorG, light.colorB)
                    lm.setIntensityCandela(instance, light.intensityCandela)
                    lm.setFalloff(instance, light.falloffMeters)
                }
            },
            destroyLight = { entity ->
                scene.remove(entity)
                lm.destroy(entity)
                engine.destroyEntity(entity)
                EntityManager.get().destroy(entity)
            },
        )
        return partition.remainingWorldLocalLights
    }
}

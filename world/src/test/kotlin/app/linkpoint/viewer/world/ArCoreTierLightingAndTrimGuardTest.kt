package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.image.TextureData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ArCoreTierLightingAndTrimGuardTest {

    private fun sampleEstimate(scale: Float = 1f): ArCoreHdrLightEstimate {
        val sh = FloatArray(DynamicSH.SH_COEFFS) { idx -> (idx + 1) * 0.05f * scale }
        return ArCoreHdrLightEstimate(
            directionX = 0.2f,
            directionY = -0.8f,
            directionZ = -0.5f,
            colorR = 1.0f,
            colorG = 0.96f,
            colorB = 0.90f,
            intensityLux = 45_000f,
            shCoefficients = sh,
            ambientRgb = floatArrayOf(0.4f, 0.4f, 0.4f),
        )
    }

    @Test
    fun applyArCoreSunLightEstimateLeavesShadowCasterFalseWhenShadowDetailOrCascadesZero() {
        val estimate = sampleEstimate()

        // shadowDetail == 0 (e.g., DeviceTierDefaults.CONSTRAINED) leaves setShadowCaster(false) untouched.
        var shadowCasterCalls = 0
        var lastShadowCaster: Boolean? = null
        val constrainedResult = applyArCoreSunLightEstimate(
            estimate = estimate,
            shadowDetail = DeviceTierDefaults.CONSTRAINED.shadowDetail,
            gpuOverloaded = false,
            batterySaver = false,
            cascadeReduction = 0,
            deviceTier = DeviceTier.CONSTRAINED,
            appliedSunShadowCaster = false,
            setDirection = { _, _, _ -> },
            setColor = { _, _, _ -> },
            setIntensity = {},
            setShadowCaster = { enabled ->
                shadowCasterCalls++
                lastShadowCaster = enabled
            },
        )
        assertFalse(constrainedResult)
        assertEquals(0, shadowCasterCalls)
        assertEquals(null, lastShadowCaster)

        // shadowDetail == 0 on STANDARD tier also leaves setShadowCaster(false) untouched.
        val standardZeroDetailResult = applyArCoreSunLightEstimate(
            estimate = estimate,
            shadowDetail = 0,
            gpuOverloaded = false,
            batterySaver = false,
            cascadeReduction = 0,
            deviceTier = DeviceTier.STANDARD,
            appliedSunShadowCaster = false,
            setDirection = { _, _, _ -> },
            setColor = { _, _, _ -> },
            setIntensity = {},
            setShadowCaster = { enabled ->
                shadowCasterCalls++
                lastShadowCaster = enabled
            },
        )
        assertFalse(standardZeroDetailResult)
        assertEquals(0, shadowCasterCalls)

        // Zero resolved cascades (cascades == 0) leaves setShadowCaster(false) untouched even if shadowDetail > 0.
        val zeroCascadeResult = applyArCoreSunLightEstimate(
            estimate = estimate,
            shadowDetail = 2,
            gpuOverloaded = true,
            batterySaver = true,
            cascadeReduction = 4,
            deviceTier = DeviceTier.STANDARD,
            appliedSunShadowCaster = false,
            cascades = 0,
            setDirection = { _, _, _ -> },
            setColor = { _, _, _ -> },
            setIntensity = {},
            setShadowCaster = { enabled ->
                shadowCasterCalls++
                lastShadowCaster = enabled
            },
        )
        assertFalse(zeroCascadeResult)
        assertEquals(0, shadowCasterCalls)

        // Healthy STANDARD tier with shadows enabled turns sun shadow casting on cleanly.
        val standardEnabledResult = applyArCoreSunLightEstimate(
            estimate = estimate,
            shadowDetail = 2,
            gpuOverloaded = false,
            batterySaver = false,
            cascadeReduction = 0,
            deviceTier = DeviceTier.STANDARD,
            appliedSunShadowCaster = false,
            setDirection = { _, _, _ -> },
            setColor = { _, _, _ -> },
            setIntensity = {},
            setShadowCaster = { enabled ->
                shadowCasterCalls++
                lastShadowCaster = enabled
            },
        )
        assertTrue(standardEnabledResult)
        assertEquals(1, shadowCasterCalls)
        assertEquals(true, lastShadowCaster)
    }

    @Test
    fun loadSheddingDisablesSunShadowCastingWithoutManualCascadeOverrideAndRecoversCleanly() {
        val estimate = sampleEstimate()

        assertFalse(
            resolveSunShadowCastingEnabled(
                shadowDetail = 3,
                gpuOverloaded = false,
                batterySaver = true,
                cascadeReduction = 0,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            resolveSunShadowCastingEnabled(
                shadowDetail = 3,
                gpuOverloaded = true,
                batterySaver = false,
                cascadeReduction = 0,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            resolveSunShadowCastingEnabled(
                shadowDetail = 3,
                gpuOverloaded = false,
                batterySaver = false,
                cascadeReduction = 2,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            resolveSunShadowCastingEnabled(
                shadowDetail = 1,
                gpuOverloaded = false,
                batterySaver = false,
                cascadeReduction = 1,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )

        var shadowCasterCalls = 0
        var lastShadowCaster: Boolean? = null
        val shedUnderConserve = applyArCoreSunLightEstimate(
            estimate = estimate,
            shadowDetail = 3,
            gpuOverloaded = false,
            batterySaver = false,
            cascadeReduction = 2,
            deviceTier = DeviceTier.STANDARD,
            appliedSunShadowCaster = true,
            setDirection = { _, _, _ -> },
            setColor = { _, _, _ -> },
            setIntensity = {},
            setShadowCaster = { enabled ->
                shadowCasterCalls++
                lastShadowCaster = enabled
            },
        )
        assertFalse(shedUnderConserve)
        assertEquals(1, shadowCasterCalls)
        assertEquals(false, lastShadowCaster)

        val shedUnderBatterySaver = applyArCoreSunLightEstimate(
            estimate = estimate,
            shadowDetail = 3,
            gpuOverloaded = false,
            batterySaver = true,
            cascadeReduction = 0,
            deviceTier = DeviceTier.HIGH_END,
            appliedSunShadowCaster = false,
            setDirection = { _, _, _ -> },
            setColor = { _, _, _ -> },
            setIntensity = {},
            setShadowCaster = { enabled ->
                shadowCasterCalls++
                lastShadowCaster = enabled
            },
        )
        assertFalse(shedUnderBatterySaver)
        assertEquals(1, shadowCasterCalls)

        val shedUnderGpuOverload = applyArCoreSunLightEstimate(
            estimate = estimate,
            shadowDetail = 2,
            gpuOverloaded = true,
            batterySaver = false,
            cascadeReduction = 0,
            deviceTier = DeviceTier.STANDARD,
            appliedSunShadowCaster = false,
            setDirection = { _, _, _ -> },
            setColor = { _, _, _ -> },
            setIntensity = {},
            setShadowCaster = { enabled ->
                shadowCasterCalls++
                lastShadowCaster = enabled
            },
        )
        assertFalse(shedUnderGpuOverload)
        assertEquals(1, shadowCasterCalls)

        val recovered = applyArCoreSunLightEstimate(
            estimate = estimate,
            shadowDetail = 2,
            gpuOverloaded = false,
            batterySaver = false,
            cascadeReduction = 0,
            deviceTier = DeviceTier.STANDARD,
            appliedSunShadowCaster = false,
            setDirection = { _, _, _ -> },
            setColor = { _, _, _ -> },
            setIntensity = {},
            setShadowCaster = { enabled ->
                shadowCasterCalls++
                lastShadowCaster = enabled
            },
        )
        assertTrue(recovered)
        assertEquals(2, shadowCasterCalls)
        assertEquals(true, lastShadowCaster)
    }

    @Test
    fun indirectLightStateRespectsMinimumShRebuildIntervalForContinuousArCoreHdrUpdates() {
        val state = IndirectLightState<String>()
        val outdoorSh = FloatArray(DynamicSH.SH_COEFFS) { idx -> 0.1f + idx * 0.01f }
        val ambient = floatArrayOf(0.5f, 0.5f, 0.5f)
        val initial = state.planEnvironmentUpdate(
            sh = outdoorSh,
            ambient = ambient,
            reflections = "skyCube",
            probeScale = 1.0,
            localProbeAmbiance = 1.0f,
        ) as IndirectLightState.UpdateDecision.Rebuild
        state.onLightBuilt(initial.shFingerprint, initial.reflections, initial.intensity)

        // Simulate 60 consecutive frames at 60 FPS (dt = 0.016 s) with changing ARCore HDR SH.
        var rebuilds = 0
        var lastRebuildTime = 0f
        var elapsed = 0f
        val dt = 0.016f
        val minInterval = IndirectLightState.MIN_TRANSITION_SH_REBUILD_INTERVAL_SECONDS
        for (frame in 1..60) {
            elapsed += dt
            val arSh = FloatArray(DynamicSH.SH_COEFFS) { idx ->
                0.2f + frame * 0.03f + idx * 0.01f
            }
            val decision = state.planReflectionsUpdate(
                reflections = "skyCube",
                shOverride = arSh,
                transitionSeconds = 0f,
                dtSeconds = dt,
                minRebuildIntervalSeconds = minInterval,
            )
            if (decision is IndirectLightState.UpdateDecision.Rebuild) {
                assertTrue(
                    "Expected rebuild interval >= $minInterval s, got ${elapsed - lastRebuildTime} s",
                    elapsed - lastRebuildTime + 1e-5f >= minInterval,
                )
                state.onLightBuilt(decision.shFingerprint, decision.reflections, decision.intensity)
                rebuilds++
                lastRebuildTime = elapsed
            }
        }

        // At 0.075 s minimum interval over 0.96 s (60 frames), at most 12 rebuilds should occur (never 60).
        assertTrue("Expected at least 10 throttled rebuilds, got $rebuilds", rebuilds >= 10)
        assertTrue("Expected throttled rebuild count <= 13, got $rebuilds", rebuilds <= 13)

        // Immediate restore (minRebuildIntervalSeconds = 0f) bypasses cadence gating so exiting ARCore restores lighting immediately.
        val restore = state.planReflectionsUpdate(
            reflections = "skyCube",
            shOverride = null,
            transitionSeconds = 0f,
        )
        assertTrue("Expected immediate outdoor SH restore on ARCore exit", restore is IndirectLightState.UpdateDecision.Rebuild)
    }

    @Test
    fun deactivationAndAggressiveTrimCloseArCoreSessionAndDestroySceneLayer() {
        val events = mutableListOf<String>()

        // 1. Deactivating passthrough destroys and flushes the Filament scene layer BEFORE closing
        // the ARCore session bridge, resetting tracking, and restoring lighting.
        teardownArCorePassthroughLifecycle(
            hasActiveSession = true,
            hasSceneLayer = true,
            hasLightingOverride = true,
            pauseAndCloseSession = { events.add("close_session") },
            destroySceneLayer = { events.add("destroy_scene_layer") },
            resetTrackingStatus = { events.add("reset_tracking") },
            restoreLighting = { events.add("restore_lighting") },
        )
        assertEquals(
            listOf("destroy_scene_layer", "close_session", "reset_tracking", "restore_lighting"),
            events,
        )

        // 2. Aggressive memory trim runs ARCore teardown even if session was paused while scene layer remained allocated.
        events.clear()
        runAggressiveOffscreenPassTeardown(
            unbindAndReleaseProjectorShadow = { events.add("projector") },
            unbindAndReleaseRefraction = { events.add("refraction") },
            unbindAndReleaseSceneDepth = { events.add("scene_depth") },
            unbindPlanarMirror = { events.add("mirror_unbind") },
            releasePlanarMirrorTarget = { events.add("mirror_release") },
            hasActiveLocalProbe = false,
            restoreOutdoorReflections = {},
            hasAllocatedLocalProbeTargets = false,
            releaseLocalProbeTargets = {},
            teardownArCorePassthrough = {
                teardownArCorePassthroughLifecycle(
                    hasActiveSession = false,
                    hasSceneLayer = true,
                    hasLightingOverride = false,
                    pauseAndCloseSession = { events.add("close_session") },
                    destroySceneLayer = { events.add("destroy_scene_layer") },
                    resetTrackingStatus = { events.add("reset_tracking") },
                    restoreLighting = { events.add("restore_lighting") },
                )
            },
        )
        assertTrue("Expected aggressive trim to destroy arCoreSceneLayer", "destroy_scene_layer" in events)
        assertFalse("Inactive session should not be closed twice", "close_session" in events)
    }

    @Test
    fun pausedArInspectorTrimDispatchesRecoverableAggressiveCleanupAndReloadsTexturesOnResume() {
        val pendingTrim = PendingTrimSignal()
        val uploadedTextures = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = false)
        val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
        val textureLoadQueue = BuildStudioTextureLoadQueue()
        val trimCoordinator = BuildStudioTrimCoordinator(textureBudgetController)
        val immediateQueue = ArrayList<Runnable>()
        val delayedQueue = ArrayList<Pair<Runnable, Long>>()

        val texId = UUID.randomUUID()
        val committed = textureBudgetController.commitDecodedTextures(
            decoded = mapOf(
                texId to TextureData(
                    width = 4,
                    height = 4,
                    hasAlpha = false,
                    levels = listOf(ByteArray(4 * 4 * 4)),
                    isFullyTransparent = false,
                    isTopDown = true,
                ),
            ),
            deviceTier = DeviceTier.STANDARD,
        ) { _, _ -> "gpu-tex-1" }
        assertEquals(1, committed)

        var started = true
        var paused = true
        var frameScheduled = false
        var destroyed = false
        var hasSwapChain = false
        var lightingDirty = false
        var subjectGeometryDirty = false
        var arSessionActive = true
        var arHdrIndirectLightCleared = false
        var frameRequests = 0
        val trimMaterialModes = ArrayList<Boolean>()
        val destroyedTextures = ArrayList<String>()

        val trimHost = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() = textureLoadQueue.clearPendingAndInFlight()
            override fun clearSceneGeometry() = Unit
            override fun flushAndWait(reason: String): Boolean = true
            override fun onBeforeDestroyTexture(texture: String) = Unit
            override fun destroyTexture(texture: String) {
                val _ = destroyedTextures.add(texture)
            }

            override fun trimMaterials(aggressive: Boolean) {
                val _ = trimMaterialModes.add(aggressive)
            }

            override fun reclaimRetiredMaterials() = Unit
            override fun clearStagingPool() = Unit
            override fun markSceneGeometryDirty() {
                subjectGeometryDirty = true
            }

            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) {
                if (!fromStoppedHandler && started && !paused && hasSwapChain) {
                    frameRequests++
                }
            }
        }

        lateinit var trimDispatcher: RenderThreadTrimDispatcher
        fun drainTrim(fromStoppedHandler: Boolean) {
            if (destroyed) return
            val tier = pendingTrim.consumeTier() ?: return
            val _ = trimCoordinator.drainTrim(
                tier = tier,
                host = trimHost,
                textureLoadQueue = textureLoadQueue,
                trimDispatcher = trimDispatcher,
                fromStoppedHandler = fromStoppedHandler,
                onAggressiveTrimCompleted = {
                    arSessionActive = false
                    arHdrIndirectLightCleared = true
                    lightingDirty = true
                },
            )
        }

        trimDispatcher = RenderThreadTrimDispatcher(
            pendingTrim = pendingTrim,
            postToMain = { runnable -> val _ = immediateQueue.add(runnable) },
            removeFromMain = { runnable ->
                val _ = immediateQueue.removeAll { it === runnable }
                val _ = delayedQueue.removeAll { it.first === runnable }
            },
            isStarted = { started && !paused && frameScheduled },
            isDestroyed = { destroyed },
            onDrainStopped = { drainTrim(fromStoppedHandler = true) },
            postDelayedToMain = { runnable, delayMs -> val _ = delayedQueue.add(runnable to delayMs) },
        )

        // Background AGGRESSIVE trim arrives while paused -> dispatches onto main handler immediately.
        trimDispatcher.requestTrim(MemoryTrimTier.AGGRESSIVE)
        assertEquals(1, immediateQueue.size)
        immediateQueue.removeAt(0).run()

        assertFalse("AGGRESSIVE trim must not destroy the AR inspector renderer", destroyed)
        assertEquals(listOf(true), trimMaterialModes)
        assertEquals(listOf("gpu-tex-1"), destroyedTextures)
        assertFalse("ARCore session must be deactivated on AGGRESSIVE trim", arSessionActive)
        assertTrue("AR HDR indirect light must be cleared on AGGRESSIVE trim", arHdrIndirectLightCleared)
        assertTrue("Lighting must be marked dirty for resume", lightingDirty)
        assertTrue("Subject geometry must be marked dirty for resume", subjectGeometryDirty)
        assertTrue("Trim coordinator must flag evicted textures for reload", trimCoordinator.texturesEvictedByTrim)
        assertEquals("Paused background trim must not schedule a Choreographer frame", 0, frameRequests)
        assertTrue(delayedQueue.isEmpty())

        // Foreground resume with valid swap chain triggers one-shot texture reload.
        paused = false
        hasSwapChain = true
        frameScheduled = true
        var reloadCount = 0
        val reloaded = trimCoordinator.reloadEvictedTexturesIfNeeded(
            hasValidSwapChain = hasSwapChain,
            isLoadRunning = false,
            startTextureLoad = { reloadCount++ },
        )
        assertTrue(reloaded)
        assertEquals(1, reloadCount)
        assertFalse(trimCoordinator.texturesEvictedByTrim)
    }

    @Test
    fun arInspectorTrimHandsOffOnPauseRetriesOnFlushTimeoutAndCancelsOnDestroy() {
        val pendingTrim = PendingTrimSignal()
        val uploadedTextures = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = false)
        val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
        val textureLoadQueue = BuildStudioTextureLoadQueue()
        val trimCoordinator = BuildStudioTrimCoordinator(textureBudgetController)
        val immediateQueue = ArrayList<Runnable>()
        val delayedQueue = ArrayList<Pair<Runnable, Long>>()

        var started = true
        var paused = false
        var frameScheduled = true
        var destroyed = false
        var flushSucceeds = false
        var trimAttempts = 0
        var aggressiveCleanupCount = 0

        val trimHost = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() = textureLoadQueue.clearPendingAndInFlight()
            override fun clearSceneGeometry() = Unit
            override fun flushAndWait(reason: String): Boolean = flushSucceeds
            override fun onBeforeDestroyTexture(texture: String) = Unit
            override fun destroyTexture(texture: String) = Unit
            override fun trimMaterials(aggressive: Boolean) = Unit
            override fun reclaimRetiredMaterials() = Unit
            override fun clearStagingPool() = Unit
            override fun markSceneGeometryDirty() = Unit
            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) = Unit
        }

        lateinit var trimDispatcher: RenderThreadTrimDispatcher
        fun drainTrim(fromStoppedHandler: Boolean) {
            if (destroyed) return
            val tier = pendingTrim.consumeTier() ?: return
            trimAttempts++
            val _ = trimCoordinator.drainTrim(
                tier = tier,
                host = trimHost,
                textureLoadQueue = textureLoadQueue,
                trimDispatcher = trimDispatcher,
                fromStoppedHandler = fromStoppedHandler,
                onAggressiveTrimCompleted = { aggressiveCleanupCount++ },
            )
        }

        trimDispatcher = RenderThreadTrimDispatcher(
            pendingTrim = pendingTrim,
            postToMain = { runnable -> val _ = immediateQueue.add(runnable) },
            removeFromMain = { runnable ->
                val _ = immediateQueue.removeAll { it === runnable }
                val _ = delayedQueue.removeAll { it.first === runnable }
            },
            isStarted = { started && !paused && frameScheduled },
            isDestroyed = { destroyed },
            onDrainStopped = { drainTrim(fromStoppedHandler = true) },
            postDelayedToMain = { runnable, delayMs -> val _ = delayedQueue.add(runnable to delayMs) },
            maxRetryAttempts = 3,
            initialRetryDelayMs = 250L,
        )

        // Trim requested just before ON_PAUSE (while frame loop is still running) does not post immediately.
        trimDispatcher.requestTrim(MemoryTrimTier.AGGRESSIVE)
        assertTrue(immediateQueue.isEmpty())

        // setPaused(true) cancels the frame and calls onStopped() -> hands off pending trim to main handler.
        paused = true
        frameScheduled = false
        trimDispatcher.onStopped()
        assertEquals(1, immediateQueue.size)

        // First drain times out on flushAndWait -> defers aggressive GPU cleanup and schedules bounded retry.
        immediateQueue.removeAt(0).run()
        assertEquals(1, trimAttempts)
        assertEquals(0, aggressiveCleanupCount)
        assertEquals(1, trimDispatcher.retryAttemptCount)
        assertEquals(listOf(250L), delayedQueue.map { it.second })

        // Retry succeeds once GPU flush completes -> runs aggressive cleanup and resets retry counter.
        flushSucceeds = true
        delayedQueue.removeAt(0).first.run()
        assertEquals(2, trimAttempts)
        assertEquals(1, aggressiveCleanupCount)
        assertEquals(0, trimDispatcher.retryAttemptCount)
        assertTrue(delayedQueue.isEmpty())

        // Subsequent flush timeout followed by destroy() cancels pending retry callbacks cleanly.
        flushSucceeds = false
        trimDispatcher.requestTrim(MemoryTrimTier.NORMAL)
        immediateQueue.removeAt(0).run()
        assertEquals(1, delayedQueue.size)
        destroyed = true
        started = false
        trimDispatcher.cancel()
        assertTrue(immediateQueue.isEmpty())
        assertTrue(delayedQueue.isEmpty())
        assertFalse(pendingTrim.isPending)
    }

    @Test
    fun arSpatialInspectorDeactivationOnPauseAndArToggleOffFlushesStreamBeforeReleasingBridge() {
        for (trigger in listOf("pause", "ar_toggle_off")) {
            val events = mutableListOf<String>()
            var sceneLayerAlive = true
            var bridgeAlive = true
            var sessionActive = true
            var lightingOverride = true

            teardownArCorePassthroughLifecycle(
                hasActiveSession = sessionActive || bridgeAlive,
                hasSceneLayer = sceneLayerAlive,
                hasLightingOverride = lightingOverride,
                pauseAndCloseSession = {
                    assertFalse(
                        "Scene layer stream must be destroyed and flushed before bridge release on $trigger",
                        sceneLayerAlive,
                    )
                    bridgeAlive = false
                    sessionActive = false
                    events += "$trigger:release_bridge"
                },
                destroySceneLayer = {
                    assertTrue(
                        "Bridge must still be alive while Filament stream flushes on $trigger",
                        bridgeAlive,
                    )
                    sceneLayerAlive = false
                    events += "$trigger:destroy_and_flush_scene_layer"
                },
                resetTrackingStatus = { events += "$trigger:reset_tracking" },
                restoreLighting = {
                    lightingOverride = false
                    events += "$trigger:restore_lighting"
                },
            )

            assertEquals(
                listOf(
                    "$trigger:destroy_and_flush_scene_layer",
                    "$trigger:release_bridge",
                    "$trigger:reset_tracking",
                    "$trigger:restore_lighting",
                ),
                events,
            )
        }
    }

    @Test
    fun arSpatialInspectorBoundedDestroyFlushesStreamBeforeBridgeReleaseAndHandlesStalledBackend() {
        // 1. Healthy backend: initial flush -> destroy & flush ARCore stream -> release bridge -> rest of destroy.
        val healthyEvents = mutableListOf<String>()
        var bridgeReleased = false
        val healthyCompleted = destroyArSpatialInspectorRendererBounded(
            flushAndWait = {
                healthyEvents += "flush"
                true
            },
            hasAnySwapChain = { true },
            onInitialFlushTimeout = { healthyEvents += "initial_timeout" },
            onPostSwapChainFlushTimeout = { healthyEvents += "post_swapchain_timeout" },
            destroyArCoreSceneLayer = {
                assertFalse("Bridge must stay alive during stream teardown flush", bridgeReleased)
                healthyEvents += "destroy_ar_scene_layer"
                true
            },
            releaseArCoreBridge = {
                bridgeReleased = true
                healthyEvents += "release_ar_bridge"
            },
            abandonArCoreSceneLayerCpuOnly = { healthyEvents += "abandon_ar_scene_layer" },
            destroyRemainingSceneResources = {
                healthyEvents += "destroy_remaining_scene"
                true
            },
            abandonRemainingResourcesCpuOnly = { healthyEvents += "abandon_remaining" },
            destroyAllSwapChains = { healthyEvents += "destroy_swapchains" },
            abandonAllSwapChains = { healthyEvents += "abandon_swapchains" },
            destroyEngineAndCoreHandles = { healthyEvents += "destroy_engine" },
            onAbandonStalledBackend = { stage -> healthyEvents += "abandon_backend:$stage" },
        )
        assertTrue(healthyCompleted)
        assertEquals(
            listOf(
                "flush",
                "destroy_ar_scene_layer",
                "release_ar_bridge",
                "destroy_remaining_scene",
                "destroy_swapchains",
                "flush",
                "destroy_engine",
            ),
            healthyEvents,
        )

        // 2. Wedged backend on initial flush: skips native ARCore scene layer destroy, abandons CPU-only and releases bridge.
        val wedgedEvents = mutableListOf<String>()
        val wedgedCompleted = destroyArSpatialInspectorRendererBounded(
            flushAndWait = {
                wedgedEvents += "flush_timeout"
                false
            },
            hasAnySwapChain = { true },
            onInitialFlushTimeout = { wedgedEvents += "initial_timeout" },
            onPostSwapChainFlushTimeout = { wedgedEvents += "post_swapchain_timeout" },
            destroyArCoreSceneLayer = {
                wedgedEvents += "destroy_ar_scene_layer"
                true
            },
            releaseArCoreBridge = { wedgedEvents += "release_ar_bridge" },
            abandonArCoreSceneLayerCpuOnly = { wedgedEvents += "abandon_ar_scene_layer" },
            destroyRemainingSceneResources = {
                wedgedEvents += "destroy_remaining_scene"
                true
            },
            abandonRemainingResourcesCpuOnly = { wedgedEvents += "abandon_remaining" },
            destroyAllSwapChains = { wedgedEvents += "destroy_swapchains" },
            abandonAllSwapChains = { wedgedEvents += "abandon_swapchains" },
            destroyEngineAndCoreHandles = { wedgedEvents += "destroy_engine" },
            onAbandonStalledBackend = { stage -> wedgedEvents += "abandon_backend:$stage" },
        )
        assertFalse(wedgedCompleted)
        assertFalse("Wedged backend must not invoke native ARCore scene layer destroy", "destroy_ar_scene_layer" in wedgedEvents)
        assertFalse("Wedged backend must not invoke engine.destroy()", "destroy_engine" in wedgedEvents)
        assertTrue("Wedged backend must abandon ARCore scene layer CPU-only", "abandon_ar_scene_layer" in wedgedEvents)
        assertTrue("Wedged backend must still release ARCore EGL bridge", "release_ar_bridge" in wedgedEvents)

        // 3. Stream flush timeout mid-teardown: still releases bridge and abandons native engine destroy cleanly.
        val streamTimeoutEvents = mutableListOf<String>()
        val streamTimeoutCompleted = destroyArSpatialInspectorRendererBounded(
            flushAndWait = {
                streamTimeoutEvents += "flush"
                true
            },
            hasAnySwapChain = { true },
            onInitialFlushTimeout = { streamTimeoutEvents += "initial_timeout" },
            onPostSwapChainFlushTimeout = { streamTimeoutEvents += "post_swapchain_timeout" },
            destroyArCoreSceneLayer = {
                streamTimeoutEvents += "destroy_ar_scene_layer_timeout"
                false
            },
            releaseArCoreBridge = { streamTimeoutEvents += "release_ar_bridge" },
            abandonArCoreSceneLayerCpuOnly = { streamTimeoutEvents += "abandon_ar_scene_layer" },
            destroyRemainingSceneResources = {
                streamTimeoutEvents += "destroy_remaining_scene"
                true
            },
            abandonRemainingResourcesCpuOnly = { streamTimeoutEvents += "abandon_remaining" },
            destroyAllSwapChains = { streamTimeoutEvents += "destroy_swapchains" },
            abandonAllSwapChains = { streamTimeoutEvents += "abandon_swapchains" },
            destroyEngineAndCoreHandles = { streamTimeoutEvents += "destroy_engine" },
            onAbandonStalledBackend = { stage -> streamTimeoutEvents += "abandon_backend:$stage" },
        )
        assertFalse(streamTimeoutCompleted)
        assertFalse("Stream flush timeout must skip remaining native scene destroy", "destroy_remaining_scene" in streamTimeoutEvents)
        assertFalse("Stream flush timeout must skip native engine destroy", "destroy_engine" in streamTimeoutEvents)
        assertTrue("Stream flush timeout must release bridge", "release_ar_bridge" in streamTimeoutEvents)
        assertTrue(
            "Stream flush timeout must report scene-teardown-flush-timeout abandonment",
            "abandon_backend:scene-teardown-flush-timeout" in streamTimeoutEvents,
        )
    }
}

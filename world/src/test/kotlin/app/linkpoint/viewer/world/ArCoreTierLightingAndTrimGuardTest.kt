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

        // 1. Deactivating passthrough closes ARCore session, resets tracking, destroys scene layer, and restores lighting.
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
            listOf("close_session", "reset_tracking", "destroy_scene_layer", "restore_lighting"),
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

        lateinit var trimDispatcher: RenderThreadTrimDispatcher
        fun drainTrim(fromStoppedHandler: Boolean) {
            if (destroyed) return
            val tier = pendingTrim.consumeTier() ?: return
            val _ = executeArSpatialInspectorTrim(
                tier = tier,
                fromStoppedHandler = fromStoppedHandler,
                hasVisibleActiveSurface = started && !paused && hasSwapChain,
                trimCoordinator = trimCoordinator,
                textureBudgetController = textureBudgetController,
                textureLoadQueue = textureLoadQueue,
                trimDispatcher = trimDispatcher,
                cancelTextureLoad = { textureLoadQueue.clearPendingAndInFlight() },
                clearSubjectGeometry = {},
                flushAndWait = { true },
                onBeforeDestroyTexture = {},
                destroyTexture = { tex -> val _ = destroyedTextures.add(tex) },
                trimMaterials = { aggressive -> val _ = trimMaterialModes.add(aggressive) },
                reclaimRetiredMaterials = {},
                clearStagingPool = {},
                releaseScratchBuffers = {},
                onAggressiveTrimCompleted = {
                    arSessionActive = false
                    arHdrIndirectLightCleared = true
                    lightingDirty = true
                },
                markSceneGeometryDirty = { subjectGeometryDirty = true },
                requestActiveFrame = { frameRequests++ },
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

        lateinit var trimDispatcher: RenderThreadTrimDispatcher
        fun drainTrim(fromStoppedHandler: Boolean) {
            if (destroyed) return
            val tier = pendingTrim.consumeTier() ?: return
            trimAttempts++
            val _ = executeArSpatialInspectorTrim(
                tier = tier,
                fromStoppedHandler = fromStoppedHandler,
                hasVisibleActiveSurface = started && !paused && true,
                trimCoordinator = trimCoordinator,
                textureBudgetController = textureBudgetController,
                textureLoadQueue = textureLoadQueue,
                trimDispatcher = trimDispatcher,
                cancelTextureLoad = { textureLoadQueue.clearPendingAndInFlight() },
                clearSubjectGeometry = {},
                flushAndWait = { flushSucceeds },
                onBeforeDestroyTexture = {},
                destroyTexture = {},
                trimMaterials = {},
                reclaimRetiredMaterials = {},
                clearStagingPool = {},
                releaseScratchBuffers = {},
                onAggressiveTrimCompleted = { aggressiveCleanupCount++ },
                markSceneGeometryDirty = {},
                requestActiveFrame = {},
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
}

package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.env.DynamicSH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}

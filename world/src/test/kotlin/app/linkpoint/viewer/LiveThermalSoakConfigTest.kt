package app.linkpoint.viewer

import app.linkpoint.core.benchmark.CanonicalWorkloads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral JVM unit tests for [LiveThermalSoakConfig] covering instrumentation argument
 * parsing, region local-ID stride sizing, and live-sensor soak outcome evaluation.
 */
class LiveThermalSoakConfigTest {

    @Test
    fun resolveParsesDefaultsAndClampsOutOfRangeArguments() {
        val defaultSpec = LiveThermalSoakConfig.resolve(enableRaw = null)
        assertFalse(defaultSpec.enabled)
        assertEquals(LiveThermalSoakConfig.DEFAULT_DURATION_SECONDS, defaultSpec.durationSeconds)
        assertEquals(LiveThermalSoakConfig.DEFAULT_TELEPORT_INTERVAL_SECONDS, defaultSpec.teleportIntervalSeconds)
        assertEquals(LiveThermalSoakConfig.DEFAULT_SAMPLE_INTERVAL_MS, defaultSpec.sampleIntervalMs)
        assertEquals(180_000L, defaultSpec.durationMs)
        assertEquals(45_000L, defaultSpec.teleportIntervalMs)
        assertEquals(12, defaultSpec.maxAllowedOscillations)

        val enabledSpec = LiveThermalSoakConfig.resolve(
            enableRaw = "  TRUE ",
            durationSecondsRaw = "240",
            teleportIntervalSecondsRaw = "60",
            sampleIntervalMsRaw = "500",
        )
        assertTrue(enabledSpec.enabled)
        assertEquals(240, enabledSpec.durationSeconds)
        assertEquals(60, enabledSpec.teleportIntervalSeconds)
        assertEquals(500L, enabledSpec.sampleIntervalMs)
        assertEquals(16, enabledSpec.maxAllowedOscillations)

        val clampedLow = LiveThermalSoakConfig.resolve(
            enableRaw = "true",
            durationSecondsRaw = "5",
            teleportIntervalSecondsRaw = "1",
            sampleIntervalMsRaw = "10",
        )
        assertEquals(LiveThermalSoakConfig.MIN_DURATION_SECONDS, clampedLow.durationSeconds)
        assertEquals(LiveThermalSoakConfig.MIN_TELEPORT_INTERVAL_SECONDS, clampedLow.teleportIntervalSeconds)
        assertEquals(LiveThermalSoakConfig.MIN_SAMPLE_INTERVAL_MS, clampedLow.sampleIntervalMs)

        val clampedHigh = LiveThermalSoakConfig.resolve(
            enableRaw = "false",
            durationSecondsRaw = "9999",
            teleportIntervalSecondsRaw = "9999",
            sampleIntervalMsRaw = "99999",
        )
        assertFalse(clampedHigh.enabled)
        assertEquals(LiveThermalSoakConfig.MAX_DURATION_SECONDS, clampedHigh.durationSeconds)
        assertEquals(LiveThermalSoakConfig.MAX_TELEPORT_INTERVAL_SECONDS, clampedHigh.teleportIntervalSeconds)
        assertEquals(LiveThermalSoakConfig.MAX_SAMPLE_INTERVAL_MS, clampedHigh.sampleIntervalMs)

        // Default live thermal soak config matches canonical dense-pbr tier budgets.
        val denseTier = CanonicalWorkloads.tierById(CanonicalWorkloads.DENSE_PBR_ID)
        assertEquals(denseTier.baseTextureDimension, defaultSpec.textureSizePx)
        assertEquals(denseTier.highResTextureDimension, LiveThermalSoakConfig.DEFAULT_HIGH_RES_TEXTURE_SIZE_PX)
        assertEquals(denseTier.textureBudgetPerRegion, defaultSpec.primTexturesPerRegion)
        assertEquals(denseTier.meshCount, defaultSpec.meshesPerRegion)
        assertEquals(denseTier.remoteAvatarCount, defaultSpec.extraAvatarsPerRegion)
        assertEquals(denseTier.totalPrimCount, LiveThermalSoakConfig.DEFAULT_TOTAL_PRIMS_PER_REGION)
        assertEquals(denseTier.linksetCount, LiveThermalSoakConfig.DEFAULT_LINKSET_COUNT)
        assertEquals(denseTier.primsPerLinkset, LiveThermalSoakConfig.DEFAULT_PRIMS_PER_LINKSET)
        assertEquals(denseTier.sculptCount, LiveThermalSoakConfig.DEFAULT_SCULPT_COUNT)
    }

    @Test
    fun computeRegionLocalIdStridePreventsCollisionsForDefaultAndDenseScenes() {
        // Default loopback scene: 16 prims + 4 meshes + 1 fixed + 0 avatars = 21 <= 64
        assertEquals(
            64L,
            LiveThermalSoakConfig.computeRegionLocalIdStride(
                primTexturesPerRegion = 16,
                meshesPerRegion = 4,
                extraAvatarsPerRegion = 0,
            ),
        )

        // Default live soak scene: 18 prim textures + 40 meshes + 40 linkset children + 20 sculpts + 1 fixed = 119 -> 128
        assertEquals(
            128L,
            LiveThermalSoakConfig.computeRegionLocalIdStride(
                primTexturesPerRegion = LiveThermalSoakConfig.DEFAULT_PRIM_TEXTURES_PER_REGION,
                meshesPerRegion = LiveThermalSoakConfig.DEFAULT_MESHES_PER_REGION,
                extraAvatarsPerRegion = LiveThermalSoakConfig.DEFAULT_EXTRA_AVATARS_PER_REGION,
                linksetChildrenPerRegion = LiveThermalSoakConfig.DEFAULT_LINKSET_COUNT *
                    (LiveThermalSoakConfig.DEFAULT_PRIMS_PER_LINKSET - 1),
                sculptsPerRegion = LiveThermalSoakConfig.DEFAULT_SCULPT_COUNT,
            ),
        )

        // High density scene: 48 prims + 16 meshes + 0 animesh + 1 self attachment + 12*2 avatars = 89 > 64 -> aligned to 96
        val denseStride = LiveThermalSoakConfig.computeRegionLocalIdStride(
            primTexturesPerRegion = 48,
            meshesPerRegion = 16,
            extraAvatarsPerRegion = 12,
        )
        assertTrue("Expected dense stride >= 89, got $denseStride", denseStride >= 89L)
        assertEquals(96L, denseStride)
    }

    @Test
    fun computeRegionLocalIdStrideAccountsForZeroAndPositiveAnimeshAcrossCanonicalTiers() {
        // Explicit animeshPerRegion = 0 at the 64-slot boundary: 48 + 15 + 0 + 1 + 0 = 64 -> 64
        assertEquals(
            64L,
            LiveThermalSoakConfig.computeRegionLocalIdStride(
                primTexturesPerRegion = 48,
                meshesPerRegion = 15,
                extraAvatarsPerRegion = 0,
                animeshPerRegion = 0,
            ),
        )
        // Adding 1 Animesh crosses 64 -> 65 -> aligned to 80
        assertEquals(
            80L,
            LiveThermalSoakConfig.computeRegionLocalIdStride(
                primTexturesPerRegion = 48,
                meshesPerRegion = 15,
                extraAvatarsPerRegion = 0,
                animeshPerRegion = 1,
            ),
        )
        // Crowded Animesh expansion above boundary: 48 + 16 + 8 + 1 + 24 = 97 -> aligned to 112
        assertEquals(
            112L,
            LiveThermalSoakConfig.computeRegionLocalIdStride(
                primTexturesPerRegion = 48,
                meshesPerRegion = 16,
                extraAvatarsPerRegion = 12,
                animeshPerRegion = 8,
            ),
        )

        // Verify all 4 canonical tiers produce collision-free strides matching their full canonical slot requirements.
        for (tier in CanonicalWorkloads.tiers) {
            val requiredCanonicalSlots = tier.totalPrimCount.toLong() +
                (tier.remoteAvatarCount.toLong() * LiveThermalSoakConfig.OBJECTS_PER_EXTRA_AVATAR)
            val canonicalStride = LiveThermalSoakConfig.computeCanonicalRegionLocalIdStride(
                totalPrimsPerRegion = tier.totalPrimCount,
                remoteAvatarsPerRegion = tier.remoteAvatarCount,
            )
            assertTrue(
                "Expected canonical stride ($canonicalStride) >= requiredSlots ($requiredCanonicalSlots) for tier ${tier.id}",
                canonicalStride >= requiredCanonicalSlots,
            )
            assertEquals("Expected 16-slot alignment for tier ${tier.id}", 0L, canonicalStride % 16L)
        }
    }

    @Test
    fun evaluateLiveSoakOutcomePassesForCoolDeviceWithoutConserveTransitionOrHeadroom() {
        // Cool physical device: stays FULL/NONE/NORMAL and even with unavailable headroom (0 invalid)
        val decision = LiveThermalSoakConfig.evaluateLiveSoakOutcome(
            backendName = "filament-vulkan",
            thermalOverrideActive = false,
            sampleCount = 180,
            observedBudgetTiers = setOf("FULL"),
            observedThermalPressures = setOf("NONE"),
            observedHeadroomTiers = setOf("NORMAL"),
            invalidHeadroomCount = 0,
            maxOsThermalStatus = 0,
            finalEmaFrameTimeMs = 15.2f,
            maxEmaFrameTimeMs = 21.4f,
            targetFrameTimeMs = 16.67f,
            maxAllowedPacingRatio = 2.00f,
            oscillationCount = 0,
            maxAllowedOscillations = 12,
        )
        assertTrue("Expected cool device live soak to pass: ${decision.violations}", decision.passed)
        assertFalse(decision.shouldFailTest)
    }

    @Test
    fun evaluateLiveSoakOutcomeFailsOnActiveOverridePacingBreachOrExcessOscillation() {
        val decision = LiveThermalSoakConfig.evaluateLiveSoakOutcome(
            backendName = "filament-vulkan",
            thermalOverrideActive = true,
            sampleCount = 5,
            observedBudgetTiers = setOf("FULL", "BALANCED"),
            observedThermalPressures = setOf("NONE", "ELEVATED"),
            observedHeadroomTiers = setOf("NORMAL", "PRE_THROTTLE"),
            invalidHeadroomCount = 1,
            maxOsThermalStatus = -1,
            finalEmaFrameTimeMs = 40.0f,
            maxEmaFrameTimeMs = 42.0f,
            targetFrameTimeMs = 16.67f,
            maxAllowedPacingRatio = 2.00f,
            oscillationCount = 20,
            maxAllowedOscillations = 12,
            baselineCaptureMode = false,
        )
        assertFalse(decision.passed)
        assertTrue(decision.shouldFailTest)
        assertTrue(decision.violations.any { it.contains("thermalOverrideActive=false") })
        assertTrue(decision.violations.any { it.contains("recorded only 5 samples") })
        assertTrue(decision.violations.any { it.contains("Invalid OS thermal status") })
        assertTrue(decision.violations.any { it.contains("non-finite or negative thermal headroom") })
        assertTrue(decision.violations.any { it.contains("pacing ratio") })
        assertTrue(decision.violations.any { it.contains("oscillation count") })

        val captureDecision = LiveThermalSoakConfig.evaluateLiveSoakOutcome(
            backendName = "filament-vulkan",
            thermalOverrideActive = false,
            sampleCount = 180,
            observedBudgetTiers = setOf("FULL"),
            observedThermalPressures = setOf("NONE"),
            observedHeadroomTiers = setOf("NORMAL"),
            invalidHeadroomCount = 0,
            maxOsThermalStatus = 0,
            finalEmaFrameTimeMs = 40.0f,
            maxEmaFrameTimeMs = 45.0f,
            targetFrameTimeMs = 16.67f,
            maxAllowedPacingRatio = 2.00f,
            oscillationCount = 2,
            maxAllowedOscillations = 12,
            baselineCaptureMode = true,
        )
        assertFalse(captureDecision.passed)
        assertFalse("baselineCaptureMode=true should report without failing test", captureDecision.shouldFailTest)
    }

    @Test
    fun evaluateLiveSoakOutcomeFailsOnPeakSpikeTailLatencyJankOrZeroTeleports() {
        val defaultSpec = LiveThermalSoakConfig.resolve(enableRaw = "true")
        assertEquals(LiveThermalSoakConfig.DEFAULT_MAX_PEAK_PACING_RATIO, defaultSpec.maxPeakPacingRatio)
        assertEquals(LiveThermalSoakConfig.DEFAULT_MAX_JANK_PERCENT, defaultSpec.maxJankPercent)
        assertEquals(LiveThermalSoakConfig.DEFAULT_MAX_P95_FRAME_TIME_MS, defaultSpec.maxP95FrameTimeMs)
        assertEquals(LiveThermalSoakConfig.DEFAULT_MAX_P99_FRAME_TIME_MS, defaultSpec.maxP99FrameTimeMs)
        assertEquals(LiveThermalSoakConfig.DEFAULT_MIN_REQUIRED_TELEPORTS, defaultSpec.minRequiredTeleports)

        val decision = LiveThermalSoakConfig.evaluateLiveSoakOutcome(
            backendName = "filament-vulkan",
            thermalOverrideActive = false,
            sampleCount = 180,
            observedBudgetTiers = setOf("FULL"),
            observedThermalPressures = setOf("NONE"),
            observedHeadroomTiers = setOf("NORMAL"),
            invalidHeadroomCount = 0,
            maxOsThermalStatus = 0,
            finalEmaFrameTimeMs = 15.2f,
            maxEmaFrameTimeMs = 50.0f,
            targetFrameTimeMs = 16.67f,
            maxAllowedPacingRatio = defaultSpec.maxAllowedPacingRatio,
            maxPeakPacingRatio = defaultSpec.maxPeakPacingRatio,
            teleportsCompleted = 0,
            minRequiredTeleports = defaultSpec.minRequiredTeleports,
            jankPercent = 32.5f,
            maxJankPercent = defaultSpec.maxJankPercent,
            p95Ms = 68.0f,
            maxP95FrameTimeMs = defaultSpec.maxP95FrameTimeMs,
            p99Ms = 110.0f,
            maxP99FrameTimeMs = defaultSpec.maxP99FrameTimeMs,
            oscillationCount = 1,
            maxAllowedOscillations = defaultSpec.maxAllowedOscillations,
            baselineCaptureMode = false,
        )
        assertFalse(decision.passed)
        assertTrue(decision.shouldFailTest)
        assertTrue(decision.violations.any { it.contains("peak pacing ratio") })
        assertTrue(decision.violations.any { it.contains("completed only 0 teleport") })
        assertTrue(decision.violations.any { it.contains("jankPercent") })
        assertTrue(decision.violations.any { it.contains("p95Ms") })
        assertTrue(decision.violations.any { it.contains("p99Ms") })

        val captureDecision = LiveThermalSoakConfig.evaluateLiveSoakOutcome(
            backendName = "filament-vulkan",
            thermalOverrideActive = false,
            sampleCount = 180,
            observedBudgetTiers = setOf("FULL"),
            observedThermalPressures = setOf("NONE"),
            observedHeadroomTiers = setOf("NORMAL"),
            invalidHeadroomCount = 0,
            maxOsThermalStatus = 0,
            finalEmaFrameTimeMs = 15.2f,
            maxEmaFrameTimeMs = 50.0f,
            targetFrameTimeMs = 16.67f,
            maxAllowedPacingRatio = defaultSpec.maxAllowedPacingRatio,
            maxPeakPacingRatio = defaultSpec.maxPeakPacingRatio,
            teleportsCompleted = 0,
            minRequiredTeleports = defaultSpec.minRequiredTeleports,
            jankPercent = 32.5f,
            maxJankPercent = defaultSpec.maxJankPercent,
            p95Ms = 68.0f,
            maxP95FrameTimeMs = defaultSpec.maxP95FrameTimeMs,
            p99Ms = 110.0f,
            maxP99FrameTimeMs = defaultSpec.maxP99FrameTimeMs,
            oscillationCount = 1,
            maxAllowedOscillations = defaultSpec.maxAllowedOscillations,
            baselineCaptureMode = true,
        )
        assertFalse(captureDecision.passed)
        assertFalse("baselineCaptureMode=true must preserve full diagnostic reporting", captureDecision.shouldFailTest)
        assertTrue(captureDecision.violations.size >= 5)
    }
}

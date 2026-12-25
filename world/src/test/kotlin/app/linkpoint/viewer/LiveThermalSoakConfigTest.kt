package app.linkpoint.viewer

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
    }

    @Test
    fun computeRegionLocalIdStridePreventsCollisionsForDefaultAndDenseScenes() {
        // Default loopback scene: 16 prims + 4 meshes + 2 fixed + 0 avatars = 22 <= 64
        assertEquals(
            64L,
            LiveThermalSoakConfig.computeRegionLocalIdStride(
                primTexturesPerRegion = 16,
                meshesPerRegion = 4,
                extraAvatarsPerRegion = 0,
            ),
        )

        // Default live soak scene: 32 prims + 8 meshes + 2 fixed + 6*2 avatars = 54 <= 64
        assertEquals(
            64L,
            LiveThermalSoakConfig.computeRegionLocalIdStride(
                primTexturesPerRegion = 32,
                meshesPerRegion = 8,
                extraAvatarsPerRegion = 6,
            ),
        )

        // High density scene: 48 prims + 16 meshes + 2 fixed + 12*2 avatars = 90 > 64 -> aligned to 96
        val denseStride = LiveThermalSoakConfig.computeRegionLocalIdStride(
            primTexturesPerRegion = 48,
            meshesPerRegion = 16,
            extraAvatarsPerRegion = 12,
        )
        assertTrue("Expected dense stride >= 90, got $denseStride", denseStride >= 90L)
        assertEquals(96L, denseStride)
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
}

package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM behavioral unit tests for [ThermalSoakExecutionConfig].
 */
class ThermalSoakExecutionConfigTest {

    @Test
    fun emulatorExecutionConfigUsesEmulatorFunctionalClassificationAndWidenedPacing() {
        val standardEmulator = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.STANDARD,
            totalDeviceRamBytes = 4L * 1024L * 1024L * 1024L,
        )
        assertEquals(ThermalSoakExecutionConfig.EXECUTION_PROFILE_SOFTWARE_EMULATOR, standardEmulator.executionProfile)
        assertEquals(ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL, standardEmulator.soakClassification)
        assertEquals(ThermalSoakExecutionConfig.PACING_GATE_EMULATOR_FUNCTIONAL, standardEmulator.pacingGateMode)
        assertTrue(standardEmulator.isSoftwareEmulator)
        assertFalse(standardEmulator.enforceStrictHardwarePacingGate)
        assertFalse(standardEmulator.useFullViewport)
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_SAMPLES_PER_PHASE, standardEmulator.samplesPerPhase)
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_PHASE_SAMPLE_INTERVAL_MS, standardEmulator.phaseSampleIntervalMs)
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_NOMINAL_MAX_PACING_RATIO, standardEmulator.nominalMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_ELEVATED_MAX_PACING_RATIO, standardEmulator.elevatedMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_THROTTLING_MAX_PACING_RATIO, standardEmulator.throttlingMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_RECOVERY_MAX_PACING_RATIO, standardEmulator.recoveryMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_GRID_TEXTURE_SIZE_PX, standardEmulator.textureSizePx)
        assertNull(standardEmulator.textureDimensionsOverride)

        val constrainedEmulator = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.CONSTRAINED,
            totalDeviceRamBytes = 1024L * 1024L * 1024L,
        )
        assertEquals(ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL, constrainedEmulator.soakClassification)
        assertFalse(constrainedEmulator.useFullViewport)
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX, constrainedEmulator.textureSizePx)
        assertEquals(
            listOf(ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX),
            constrainedEmulator.textureDimensionsOverride,
        )
    }

    @Test
    fun textureDimensionsOverrideAppliesOnlyToConstrainedSoftwareEmulators() {
        val lowRamEmulator = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.STANDARD,
            totalDeviceRamBytes = 1536L * 1024L * 1024L,
        )
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX, lowRamEmulator.textureSizePx)
        assertEquals(
            listOf(ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX),
            lowRamEmulator.textureDimensionsOverride,
        )

        val constrainedTierEmulator = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.CONSTRAINED,
            totalDeviceRamBytes = 4L * 1024L * 1024L * 1024L,
        )
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX, constrainedTierEmulator.textureSizePx)
        assertEquals(
            listOf(ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX),
            constrainedTierEmulator.textureDimensionsOverride,
        )

        val unknownRamEmulator = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.STANDARD,
            totalDeviceRamBytes = 0L,
        )
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_GRID_TEXTURE_SIZE_PX, unknownRamEmulator.textureSizePx)
        assertNull(unknownRamEmulator.textureDimensionsOverride)

        val constrainedPhysical = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = false,
            detectedDeviceTier = DeviceTier.CONSTRAINED,
            totalDeviceRamBytes = 1024L * 1024L * 1024L,
        )
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_GRID_TEXTURE_SIZE_PX, constrainedPhysical.textureSizePx)
        assertNull(constrainedPhysical.textureDimensionsOverride)
    }

    @Test
    fun physicalDeviceExecutionConfigEnforcesHardwareSoakFullViewportAndStrictPacing() {
        val physicalDevice = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = false,
            detectedDeviceTier = DeviceTier.HIGH_END,
            totalDeviceRamBytes = 8L * 1024L * 1024L * 1024L,
        )
        assertEquals(ThermalSoakExecutionConfig.EXECUTION_PROFILE_PHYSICAL_DEVICE, physicalDevice.executionProfile)
        assertEquals(ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_HARDWARE, physicalDevice.soakClassification)
        assertEquals(ThermalSoakExecutionConfig.PACING_GATE_PHYSICAL_STRICT, physicalDevice.pacingGateMode)
        assertFalse(physicalDevice.isSoftwareEmulator)
        assertTrue(physicalDevice.enforceStrictHardwarePacingGate)
        assertTrue(physicalDevice.useFullViewport)
        assertEquals(DeviceTier.HIGH_END, physicalDevice.deviceTier)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_GRID_TEXTURE_SIZE_PX, physicalDevice.textureSizePx)
        assertNull(physicalDevice.textureDimensionsOverride)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_SAMPLES_PER_PHASE, physicalDevice.samplesPerPhase)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_PHASE_SAMPLE_INTERVAL_MS, physicalDevice.phaseSampleIntervalMs)
        assertEquals(11_500L, physicalDevice.phaseSamplingWindowMs)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_NOMINAL_MAX_PACING_RATIO, physicalDevice.nominalMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_ELEVATED_MAX_PACING_RATIO, physicalDevice.elevatedMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_THROTTLING_MAX_PACING_RATIO, physicalDevice.throttlingMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_RECOVERY_MAX_PACING_RATIO, physicalDevice.recoveryMaxPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_MAX_PEAK_PACING_RATIO, physicalDevice.maxPeakPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_MAX_JANK_PERCENT, physicalDevice.maxJankPercent)
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_MAX_P95_FRAME_TIME_MS, physicalDevice.maxP95FrameTimeMs)
    }

    @Test
    fun emulatorPeakPacingAndTailLatencyBudgetsAreWiderThanPhysicalDevice() {
        val emulator = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.STANDARD,
        )
        val physical = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = false,
            detectedDeviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_MAX_PEAK_PACING_RATIO, emulator.maxPeakPacingRatio)
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_MAX_JANK_PERCENT, emulator.maxJankPercent)
        assertEquals(ThermalSoakExecutionConfig.EMULATOR_MAX_P95_FRAME_TIME_MS, emulator.maxP95FrameTimeMs)
        assertTrue(emulator.maxPeakPacingRatio > physical.maxPeakPacingRatio)
        assertTrue(emulator.maxJankPercent > physical.maxJankPercent)
        assertTrue(emulator.maxP95FrameTimeMs > physical.maxP95FrameTimeMs)
    }

    @Test
    fun evaluatePhasePacingBudgetFailsOnPeakSpikeJankOrP95EvenWhenFinalEmaRecovers() {
        val physical = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = false,
            detectedDeviceTier = DeviceTier.HIGH_END,
        )

        val healthy = ThermalSoakExecutionConfig.evaluatePhasePacingBudget(
            finalEmaFrameTimeMs = 15.0f,
            maxEmaFrameTimeMs = 24.0f,
            targetFrameTimeMs = 16.67f,
            maxAllowedPacingRatio = physical.nominalMaxPacingRatio,
            maxPeakPacingRatio = physical.maxPeakPacingRatio,
            jankPercent = 5.0f,
            maxJankPercent = physical.maxJankPercent,
            p95Ms = 22.0f,
            maxP95FrameTimeMs = physical.maxP95FrameTimeMs,
        )
        assertTrue("Expected healthy phase to pass: ${healthy.violations}", healthy.passed)

        // Mid-phase EMA spike (48ms / 16.67ms = 2.88x > 2.50x) even though finalEma recovered to 15ms (0.90x).
        val peakSpike = ThermalSoakExecutionConfig.evaluatePhasePacingBudget(
            finalEmaFrameTimeMs = 15.0f,
            maxEmaFrameTimeMs = 48.0f,
            targetFrameTimeMs = 16.67f,
            maxAllowedPacingRatio = physical.nominalMaxPacingRatio,
            maxPeakPacingRatio = physical.maxPeakPacingRatio,
            jankPercent = 5.0f,
            maxJankPercent = physical.maxJankPercent,
            p95Ms = 22.0f,
            maxP95FrameTimeMs = physical.maxP95FrameTimeMs,
        )
        assertFalse(peakSpike.passed)
        assertTrue(peakSpike.violations.any { it.contains("peakPacingRatio") })

        // Excessive jankPercent (> 25%) with healthy final/peak EMA.
        val jankBreach = ThermalSoakExecutionConfig.evaluatePhasePacingBudget(
            finalEmaFrameTimeMs = 15.0f,
            maxEmaFrameTimeMs = 22.0f,
            targetFrameTimeMs = 16.67f,
            maxAllowedPacingRatio = physical.nominalMaxPacingRatio,
            maxPeakPacingRatio = physical.maxPeakPacingRatio,
            jankPercent = 32.0f,
            maxJankPercent = physical.maxJankPercent,
            p95Ms = 22.0f,
            maxP95FrameTimeMs = physical.maxP95FrameTimeMs,
        )
        assertFalse(jankBreach.passed)
        assertTrue(jankBreach.violations.any { it.contains("jankPercent") })

        // Excessive p95Ms (> 55ms) with healthy final/peak EMA.
        val p95Breach = ThermalSoakExecutionConfig.evaluatePhasePacingBudget(
            finalEmaFrameTimeMs = 15.0f,
            maxEmaFrameTimeMs = 22.0f,
            targetFrameTimeMs = 16.67f,
            maxAllowedPacingRatio = physical.nominalMaxPacingRatio,
            maxPeakPacingRatio = physical.maxPeakPacingRatio,
            jankPercent = 5.0f,
            maxJankPercent = physical.maxJankPercent,
            p95Ms = 70.0f,
            maxP95FrameTimeMs = physical.maxP95FrameTimeMs,
        )
        assertFalse(p95Breach.passed)
        assertTrue(p95Breach.violations.any { it.contains("p95Ms") })
    }

    @Test
    fun shouldProactivelyEvictDepartedFilamentAssetsOnlyOnFilamentSoftwareEmulators() {
        assertTrue(
            ThermalSoakExecutionConfig.shouldProactivelyEvictDepartedFilamentAssets(
                useGles = false,
                isSoftwareEmulator = true,
            ),
        )
        assertFalse(
            ThermalSoakExecutionConfig.shouldProactivelyEvictDepartedFilamentAssets(
                useGles = false,
                isSoftwareEmulator = false,
            ),
        )
        assertFalse(
            ThermalSoakExecutionConfig.shouldProactivelyEvictDepartedFilamentAssets(
                useGles = true,
                isSoftwareEmulator = true,
            ),
        )
        assertFalse(
            ThermalSoakExecutionConfig.shouldProactivelyEvictDepartedFilamentAssets(
                useGles = true,
                isSoftwareEmulator = false,
            ),
        )
    }
}

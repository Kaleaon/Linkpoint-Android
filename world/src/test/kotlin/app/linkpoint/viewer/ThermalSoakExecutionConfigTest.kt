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
    fun textureDimensionsOverrideCapsOnlyConstrainedOrLowRamEmulators() {
        val unknownRamEmulator = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.STANDARD,
            totalDeviceRamBytes = 0L,
        )
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_GRID_TEXTURE_SIZE_PX, unknownRamEmulator.textureSizePx)
        assertNull(unknownRamEmulator.textureDimensionsOverride)

        val lowRamStandardTierEmulator = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.STANDARD,
            totalDeviceRamBytes = ThermalSoakExecutionConfig.EMULATOR_FULL_TEXTURE_MIN_RAM_BYTES - 1L,
        )
        assertEquals(
            ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX,
            lowRamStandardTierEmulator.textureSizePx,
        )
        assertEquals(
            listOf(ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX),
            lowRamStandardTierEmulator.textureDimensionsOverride,
        )

        val constrainedTierHighRamEmulator = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = true,
            detectedDeviceTier = DeviceTier.CONSTRAINED,
            totalDeviceRamBytes = 4L * 1024L * 1024L * 1024L,
        )
        assertEquals(
            ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX,
            constrainedTierHighRamEmulator.textureSizePx,
        )
        assertEquals(
            listOf(ThermalSoakExecutionConfig.EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX),
            constrainedTierHighRamEmulator.textureDimensionsOverride,
        )

        val constrainedPhysicalDevice = ThermalSoakExecutionConfig.resolve(
            isSoftwareEmulator = false,
            detectedDeviceTier = DeviceTier.CONSTRAINED,
            totalDeviceRamBytes = 1024L * 1024L * 1024L,
        )
        assertEquals(ThermalSoakExecutionConfig.HARDWARE_GRID_TEXTURE_SIZE_PX, constrainedPhysicalDevice.textureSizePx)
        assertNull(constrainedPhysicalDevice.textureDimensionsOverride)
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
    }
}

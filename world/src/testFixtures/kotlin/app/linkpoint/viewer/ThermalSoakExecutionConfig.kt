package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier

/**
 * Pure-Kotlin execution profile and soak classification resolver shared by
 * `ThermalStabilityInstrumentationTest` and JVM unit tests.
 *
 * Keeps emulator functional shortcuts (`EMULATOR_SAMPLES_PER_PHASE`, widened `2.25x-2.75x`
 * pacing ceilings, and `512x512` surfaces) strictly scoped to `emulator_functional` runs,
 * while enforcing full-viewport `hardware_soak` sampling and `1.25x-1.75x` pacing ceilings on
 * physical devices.
 */
object ThermalSoakExecutionConfig {
    const val SOAK_CLASSIFICATION_HARDWARE: String = "hardware_soak"
    const val SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL: String = "emulator_functional"

    const val EXECUTION_PROFILE_SOFTWARE_EMULATOR: String = "software_emulator"
    const val EXECUTION_PROFILE_PHYSICAL_DEVICE: String = "physical_device"

    const val PACING_GATE_EMULATOR_FUNCTIONAL: String = "emulator_calibrated_functional"
    const val PACING_GATE_PHYSICAL_STRICT: String = "physical_device_strict_pacing"

    const val EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX: Int = 128
    const val HARDWARE_GRID_TEXTURE_SIZE_PX: Int = 256
    const val EMULATOR_FULL_TEXTURE_MIN_RAM_BYTES: Long = 2L * 1024L * 1024L * 1024L

    const val EMULATOR_WARMUP_MIN_DURATION_MS: Long = 1_000L
    const val EMULATOR_WARMUP_MAX_DURATION_MS: Long = 15_000L
    const val HARDWARE_WARMUP_MIN_DURATION_MS: Long = 2_000L
    const val HARDWARE_WARMUP_MAX_DURATION_MS: Long = 10_000L

    const val EMULATOR_SAMPLES_PER_PHASE: Int = 12
    const val EMULATOR_PHASE_SAMPLE_INTERVAL_MS: Long = 350L
    const val HARDWARE_SAMPLES_PER_PHASE: Int = 24
    const val HARDWARE_PHASE_SAMPLE_INTERVAL_MS: Long = 500L

    const val HARDWARE_NOMINAL_MAX_PACING_RATIO: Float = 1.50f
    const val HARDWARE_ELEVATED_MAX_PACING_RATIO: Float = 1.75f
    const val HARDWARE_THROTTLING_MAX_PACING_RATIO: Float = 1.50f
    const val HARDWARE_RECOVERY_MAX_PACING_RATIO: Float = 1.25f

    const val EMULATOR_NOMINAL_MAX_PACING_RATIO: Float = 2.60f
    const val EMULATOR_ELEVATED_MAX_PACING_RATIO: Float = 2.75f
    const val EMULATOR_THROTTLING_MAX_PACING_RATIO: Float = 2.25f
    const val EMULATOR_RECOVERY_MAX_PACING_RATIO: Float = 2.25f

    data class Config(
        val executionProfile: String,
        val soakClassification: String,
        val pacingGateMode: String,
        val enforceStrictHardwarePacingGate: Boolean,
        val isSoftwareEmulator: Boolean,
        val useFullViewport: Boolean,
        val deviceTier: DeviceTier,
        val textureSizePx: Int,
        val textureDimensionsOverride: List<Int>? = null,
        val samplesPerPhase: Int,
        val phaseSampleIntervalMs: Long,
        val warmupMinDurationMs: Long,
        val warmupMaxDurationMs: Long,
        val nominalMaxPacingRatio: Float,
        val elevatedMaxPacingRatio: Float,
        val throttlingMaxPacingRatio: Float,
        val recoveryMaxPacingRatio: Float,
    ) {
        val phaseSamplingWindowMs: Long
            get() = (samplesPerPhase - 1).coerceAtLeast(0).toLong() * phaseSampleIntervalMs
    }

    fun resolve(
        isSoftwareEmulator: Boolean,
        detectedDeviceTier: DeviceTier,
        totalDeviceRamBytes: Long = 0L,
    ): Config = if (isSoftwareEmulator) {
        val memoryAllows256Px = detectedDeviceTier != DeviceTier.CONSTRAINED &&
            (totalDeviceRamBytes <= 0L || totalDeviceRamBytes >= EMULATOR_FULL_TEXTURE_MIN_RAM_BYTES)
        Config(
            executionProfile = EXECUTION_PROFILE_SOFTWARE_EMULATOR,
            soakClassification = SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL,
            pacingGateMode = PACING_GATE_EMULATOR_FUNCTIONAL,
            enforceStrictHardwarePacingGate = false,
            isSoftwareEmulator = true,
            useFullViewport = false,
            deviceTier = DeviceTier.STANDARD,
            textureSizePx = if (memoryAllows256Px) {
                HARDWARE_GRID_TEXTURE_SIZE_PX
            } else {
                EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX
            },
            textureDimensionsOverride = if (memoryAllows256Px) {
                null
            } else {
                listOf(EMULATOR_CONSTRAINED_GRID_TEXTURE_SIZE_PX)
            },
            samplesPerPhase = EMULATOR_SAMPLES_PER_PHASE,
            phaseSampleIntervalMs = EMULATOR_PHASE_SAMPLE_INTERVAL_MS,
            warmupMinDurationMs = EMULATOR_WARMUP_MIN_DURATION_MS,
            warmupMaxDurationMs = EMULATOR_WARMUP_MAX_DURATION_MS,
            nominalMaxPacingRatio = EMULATOR_NOMINAL_MAX_PACING_RATIO,
            elevatedMaxPacingRatio = EMULATOR_ELEVATED_MAX_PACING_RATIO,
            throttlingMaxPacingRatio = EMULATOR_THROTTLING_MAX_PACING_RATIO,
            recoveryMaxPacingRatio = EMULATOR_RECOVERY_MAX_PACING_RATIO,
        )
    } else {
        Config(
            executionProfile = EXECUTION_PROFILE_PHYSICAL_DEVICE,
            soakClassification = SOAK_CLASSIFICATION_HARDWARE,
            pacingGateMode = PACING_GATE_PHYSICAL_STRICT,
            enforceStrictHardwarePacingGate = true,
            isSoftwareEmulator = false,
            useFullViewport = true,
            deviceTier = detectedDeviceTier,
            textureSizePx = HARDWARE_GRID_TEXTURE_SIZE_PX,
            textureDimensionsOverride = null,
            samplesPerPhase = HARDWARE_SAMPLES_PER_PHASE,
            phaseSampleIntervalMs = HARDWARE_PHASE_SAMPLE_INTERVAL_MS,
            warmupMinDurationMs = HARDWARE_WARMUP_MIN_DURATION_MS,
            warmupMaxDurationMs = HARDWARE_WARMUP_MAX_DURATION_MS,
            nominalMaxPacingRatio = HARDWARE_NOMINAL_MAX_PACING_RATIO,
            elevatedMaxPacingRatio = HARDWARE_ELEVATED_MAX_PACING_RATIO,
            throttlingMaxPacingRatio = HARDWARE_THROTTLING_MAX_PACING_RATIO,
            recoveryMaxPacingRatio = HARDWARE_RECOVERY_MAX_PACING_RATIO,
        )
    }
}

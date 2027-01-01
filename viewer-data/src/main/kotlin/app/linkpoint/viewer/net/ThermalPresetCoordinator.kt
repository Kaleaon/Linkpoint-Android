package app.linkpoint.viewer.net

import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry

/**
 * Resident-facing plain-language thermal health summary derived from [ThermalGovernorTelemetry].
 */
enum class ThermalHealthLevel {
    COOL,
    WARM,
    HOT,
    CRITICAL,
    UNKNOWN,
}

/**
 * Reason why opt-in thermal-linked preset step-down is currently engaged.
 */
enum class ThermalStepDownReason {
    NONE,
    THERMAL_PRESSURE,
    GPU_OVERLOAD,
    THERMAL_AND_GPU,
}

/**
 * Immutable snapshot of opt-in thermal-linked preset coordination.
 */
data class ThermalPresetCoordinationState(
    val coordinationEnabled: Boolean = false,
    val thermalStepDownActive: Boolean = false,
    val effectiveSaverActive: Boolean = false,
    val effectivePreset: CellularDataSaverPreset = CellularDataSaverPreset.DEFAULT,
    val reason: ThermalStepDownReason = ThermalStepDownReason.NONE,
    val healthLevel: ThermalHealthLevel = ThermalHealthLevel.UNKNOWN,
)

/**
 * Stateful, pure-Kotlin coordinator for opt-in thermal-linked data saver step-down with
 * hysteresis so brief frame or thermal spikes do not rapidly oscillate runtime presets.
 *
 * Never mutates saved user preferences; only resolves the effective runtime saver state and preset.
 */
class ThermalPresetCoordinator(
    private val stepDownHoldMs: Long = DEFAULT_STEP_DOWN_HOLD_MS,
    private val cooldownHoldMs: Long = DEFAULT_COOLDOWN_HOLD_MS,
) {
    private val lock = Any()
    private var stepDownActive: Boolean = false
    private var activeReason: ThermalStepDownReason = ThermalStepDownReason.NONE
    private var pressureStartedAtMs: Long? = null
    private var coolStartedAtMs: Long? = null

    fun evaluate(
        telemetry: ThermalGovernorTelemetry?,
        nowMs: Long,
        thermalCoordinationEnabled: Boolean,
        userSaverActive: Boolean,
        userPreset: CellularDataSaverPreset,
    ): ThermalPresetCoordinationState = synchronized(lock) {
        val healthLevel = classifyHealthLevel(telemetry)
        if (!thermalCoordinationEnabled) {
            resetInternalLocked()
            return ThermalPresetCoordinationState(
                coordinationEnabled = false,
                thermalStepDownActive = false,
                effectiveSaverActive = userSaverActive,
                effectivePreset = userPreset,
                reason = ThermalStepDownReason.NONE,
                healthLevel = healthLevel,
            )
        }

        val currentReason = detectPressureReason(telemetry)
        if (currentReason != ThermalStepDownReason.NONE) {
            coolStartedAtMs = null
            val startedAt = pressureStartedAtMs ?: nowMs.also { pressureStartedAtMs = it }
            if (!stepDownActive && (nowMs - startedAt) >= stepDownHoldMs) {
                stepDownActive = true
                activeReason = currentReason
            } else if (stepDownActive) {
                activeReason = currentReason
            }
        } else {
            pressureStartedAtMs = null
            if (stepDownActive) {
                val coolStart = coolStartedAtMs ?: nowMs.also { coolStartedAtMs = it }
                if ((nowMs - coolStart) >= cooldownHoldMs) {
                    stepDownActive = false
                    activeReason = ThermalStepDownReason.NONE
                    coolStartedAtMs = null
                }
            }
        }

        val effectiveSaverActive = userSaverActive || stepDownActive
        val effectivePreset = if (stepDownActive) {
            if (userSaverActive) {
                CellularDataSaverPolicy.stepDownPreset(userPreset)
            } else if (healthLevel == ThermalHealthLevel.HOT || healthLevel == ThermalHealthLevel.CRITICAL) {
                maxPreset(userPreset, CellularDataSaverPreset.STRICT)
            } else {
                userPreset
            }
        } else {
            userPreset
        }

        ThermalPresetCoordinationState(
            coordinationEnabled = true,
            thermalStepDownActive = stepDownActive,
            effectiveSaverActive = effectiveSaverActive,
            effectivePreset = effectivePreset,
            reason = if (stepDownActive) activeReason else ThermalStepDownReason.NONE,
            healthLevel = healthLevel,
        )
    }

    fun reset() {
        synchronized(lock) {
            resetInternalLocked()
        }
    }

    private fun resetInternalLocked() {
        stepDownActive = false
        activeReason = ThermalStepDownReason.NONE
        pressureStartedAtMs = null
        coolStartedAtMs = null
    }

    private fun maxPreset(
        a: CellularDataSaverPreset,
        b: CellularDataSaverPreset,
    ): CellularDataSaverPreset = if (a.ordinal >= b.ordinal) a else b

    companion object {
        const val DEFAULT_STEP_DOWN_HOLD_MS: Long = 15_000L
        const val DEFAULT_COOLDOWN_HOLD_MS: Long = 45_000L

        fun classifyHealthLevel(telemetry: ThermalGovernorTelemetry?): ThermalHealthLevel {
            if (telemetry == null) return ThermalHealthLevel.UNKNOWN
            val pressure = telemetry.thermalPressure.trim().uppercase()
            return when {
                pressure == "CRITICAL" || pressure == "EMERGENCY" || pressure == "SHUTDOWN" -> ThermalHealthLevel.CRITICAL
                pressure == "SEVERE" || pressure == "THROTTLING" -> ThermalHealthLevel.HOT
                pressure == "MODERATE" || pressure == "ELEVATED" || telemetry.gpuOverloaded -> ThermalHealthLevel.WARM
                pressure == "LIGHT" || pressure == "NONE" || pressure == "NORMAL" -> ThermalHealthLevel.COOL
                else -> ThermalHealthLevel.UNKNOWN
            }
        }

        internal fun detectPressureReason(telemetry: ThermalGovernorTelemetry?): ThermalStepDownReason {
            if (telemetry == null) return ThermalStepDownReason.NONE
            val pressure = telemetry.thermalPressure.trim().uppercase()
            val thermalHigh = pressure == "ELEVATED" ||
                pressure == "THROTTLING" ||
                pressure == "MODERATE" ||
                pressure == "SEVERE" ||
                pressure == "CRITICAL" ||
                pressure == "EMERGENCY" ||
                pressure == "SHUTDOWN"
            val gpuHigh = telemetry.gpuOverloaded
            return when {
                thermalHigh && gpuHigh -> ThermalStepDownReason.THERMAL_AND_GPU
                thermalHigh -> ThermalStepDownReason.THERMAL_PRESSURE
                gpuHigh -> ThermalStepDownReason.GPU_OVERLOAD
                else -> ThermalStepDownReason.NONE
            }
        }
    }
}

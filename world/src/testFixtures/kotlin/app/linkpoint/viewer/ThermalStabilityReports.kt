package app.linkpoint.viewer

import app.linkpoint.core.benchmark.CanonicalWorkloadContract

/**
 * Pure-Kotlin thermal stability, live-sensor thermal soak, and preset-coordination report
 * models shared between `:app` instrumentation tests (`ThermalStabilityInstrumentationTest`)
 * and `:world` JVM unit tests.
 *
 * Uses direct RFC 8259 JSON serialization without requiring the Kotlin serialization compiler
 * plugin in `:world`, mirroring [MemorySoakReport.toJson].
 */
data class ThermalPhaseSummary(
    val phase: String,
    val budgetTier: String,
    val emaFrameTimeMs: Float,
    val finalEmaFrameTimeMs: Float,
    val maxEmaFrameTimeMs: Float,
    val targetFrameTimeMs: Float,
    val pacingRatio: Float,
    val maxAllowedPacingRatio: Float,
    val peakPacingRatio: Float,
    val maxAllowedPeakPacingRatio: Float,
    val maxAllowedJankPercent: Float,
    val maxAllowedP95FrameTimeMs: Float,
    val pacingBudgetPassed: Boolean,
    val sampleCount: Int,
    val jankPercent: Float,
    val p95Ms: Float,
    val p99Ms: Float,
    val gpuSampleCount: Int,
    val thermalPressure: String,
    val thermalHeadroom: Float?,
    val thermalHeadroomTier: String,
    val effectiveBatterySaver: Boolean,
    val androidGameMode: String,
    val preferPowerEfficiency: Boolean,
    val gpuOverloaded: Boolean,
    val diagnosticsArtifact: String,
    val sampledBudgetTiers: List<String>,
) {
    internal fun appendJson(sb: StringBuilder, indent: String) {
        val inner = "$indent  "
        sb.append("{\n")
        sb.append(inner).append("\"phase\": ").append(jsonString(phase)).append(",\n")
        sb.append(inner).append("\"budgetTier\": ").append(jsonString(budgetTier)).append(",\n")
        sb.append(inner).append("\"emaFrameTimeMs\": ").append(jsonFloat(emaFrameTimeMs)).append(",\n")
        sb.append(inner).append("\"finalEmaFrameTimeMs\": ").append(jsonFloat(finalEmaFrameTimeMs)).append(",\n")
        sb.append(inner).append("\"maxEmaFrameTimeMs\": ").append(jsonFloat(maxEmaFrameTimeMs)).append(",\n")
        sb.append(inner).append("\"targetFrameTimeMs\": ").append(jsonFloat(targetFrameTimeMs)).append(",\n")
        sb.append(inner).append("\"pacingRatio\": ").append(jsonFloat(pacingRatio)).append(",\n")
        sb.append(inner).append("\"maxAllowedPacingRatio\": ").append(jsonFloat(maxAllowedPacingRatio)).append(",\n")
        sb.append(inner).append("\"peakPacingRatio\": ").append(jsonFloat(peakPacingRatio)).append(",\n")
        sb.append(inner).append("\"maxAllowedPeakPacingRatio\": ").append(jsonFloat(maxAllowedPeakPacingRatio)).append(",\n")
        sb.append(inner).append("\"maxAllowedJankPercent\": ").append(jsonFloat(maxAllowedJankPercent)).append(",\n")
        sb.append(inner).append("\"maxAllowedP95FrameTimeMs\": ").append(jsonFloat(maxAllowedP95FrameTimeMs)).append(",\n")
        sb.append(inner).append("\"pacingBudgetPassed\": ").append(pacingBudgetPassed).append(",\n")
        sb.append(inner).append("\"sampleCount\": ").append(sampleCount).append(",\n")
        sb.append(inner).append("\"jankPercent\": ").append(jsonFloat(jankPercent)).append(",\n")
        sb.append(inner).append("\"p95Ms\": ").append(jsonFloat(p95Ms)).append(",\n")
        sb.append(inner).append("\"p99Ms\": ").append(jsonFloat(p99Ms)).append(",\n")
        sb.append(inner).append("\"gpuSampleCount\": ").append(gpuSampleCount).append(",\n")
        sb.append(inner).append("\"thermalPressure\": ").append(jsonString(thermalPressure)).append(",\n")
        sb.append(inner).append("\"thermalHeadroom\": ").append(jsonNullableFloat(thermalHeadroom)).append(",\n")
        sb.append(inner).append("\"thermalHeadroomTier\": ").append(jsonString(thermalHeadroomTier)).append(",\n")
        sb.append(inner).append("\"effectiveBatterySaver\": ").append(effectiveBatterySaver).append(",\n")
        sb.append(inner).append("\"androidGameMode\": ").append(jsonString(androidGameMode)).append(",\n")
        sb.append(inner).append("\"preferPowerEfficiency\": ").append(preferPowerEfficiency).append(",\n")
        sb.append(inner).append("\"gpuOverloaded\": ").append(gpuOverloaded).append(",\n")
        sb.append(inner).append("\"diagnosticsArtifact\": ").append(jsonString(diagnosticsArtifact)).append(",\n")
        sb.append(inner).append("\"sampledBudgetTiers\": ")
        appendStringArray(sb, sampledBudgetTiers)
        sb.append("\n")
        sb.append(indent).append("}")
    }
}

data class GovernorRampSummary(
    val provenance: String,
    val tierTransitions: List<String>,
    val oscillationCount: Int,
    val sawFullToBalanced: Boolean,
    val sawBalancedToConserve: Boolean,
    val sawConserveToBalanced: Boolean,
    val sawBalancedToFull: Boolean,
    val sawPreferPowerEfficiencyTrue: Boolean,
    val sawPreferPowerEfficiencyFalseAfterRecovery: Boolean,
) {
    internal fun appendJson(sb: StringBuilder, indent: String) {
        val inner = "$indent  "
        sb.append("{\n")
        sb.append(inner).append("\"provenance\": ").append(jsonString(provenance)).append(",\n")
        sb.append(inner).append("\"tierTransitions\": ")
        appendStringArray(sb, tierTransitions)
        sb.append(",\n")
        sb.append(inner).append("\"oscillationCount\": ").append(oscillationCount).append(",\n")
        sb.append(inner).append("\"sawFullToBalanced\": ").append(sawFullToBalanced).append(",\n")
        sb.append(inner).append("\"sawBalancedToConserve\": ").append(sawBalancedToConserve).append(",\n")
        sb.append(inner).append("\"sawConserveToBalanced\": ").append(sawConserveToBalanced).append(",\n")
        sb.append(inner).append("\"sawBalancedToFull\": ").append(sawBalancedToFull).append(",\n")
        sb.append(inner).append("\"sawPreferPowerEfficiencyTrue\": ").append(sawPreferPowerEfficiencyTrue).append(",\n")
        sb.append(inner).append("\"sawPreferPowerEfficiencyFalseAfterRecovery\": ")
            .append(sawPreferPowerEfficiencyFalseAfterRecovery).append("\n")
        sb.append(indent).append("}")
    }
}

data class ThermalPresetCoordinationSummary(
    val stepDownHoldMs: Long,
    val cooldownHoldMs: Long,
    val optInGatingVerified: Boolean,
    val briefSpikeRejected: Boolean,
    val balancedToStrictVerified: Boolean,
    val strictToUltraVerified: Boolean,
    val cooldownHoldVerified: Boolean,
    val savedWifiPrefsPreserved: Boolean,
    val presetTransitions: List<String>,
    val oscillationCount: Int,
) {
    fun toJson(): String {
        val sb = StringBuilder(512)
        appendJson(sb, "")
        sb.append("\n")
        return sb.toString()
    }

    internal fun appendJson(sb: StringBuilder, indent: String) {
        val inner = "$indent  "
        sb.append("{\n")
        sb.append(inner).append("\"stepDownHoldMs\": ").append(stepDownHoldMs).append(",\n")
        sb.append(inner).append("\"cooldownHoldMs\": ").append(cooldownHoldMs).append(",\n")
        sb.append(inner).append("\"optInGatingVerified\": ").append(optInGatingVerified).append(",\n")
        sb.append(inner).append("\"briefSpikeRejected\": ").append(briefSpikeRejected).append(",\n")
        sb.append(inner).append("\"balancedToStrictVerified\": ").append(balancedToStrictVerified).append(",\n")
        sb.append(inner).append("\"strictToUltraVerified\": ").append(strictToUltraVerified).append(",\n")
        sb.append(inner).append("\"cooldownHoldVerified\": ").append(cooldownHoldVerified).append(",\n")
        sb.append(inner).append("\"savedWifiPrefsPreserved\": ").append(savedWifiPrefsPreserved).append(",\n")
        sb.append(inner).append("\"presetTransitions\": ")
        appendStringArray(sb, presetTransitions)
        sb.append(",\n")
        sb.append(inner).append("\"oscillationCount\": ").append(oscillationCount).append("\n")
        sb.append(indent).append("}")
    }
}

data class ThermalStabilityReport(
    val schemaVersion: Int,
    val suiteName: String,
    val backend: String,
    val activeGraphicsApi: String,
    val deviceSdkInt: Int,
    val deviceTier: String,
    val executionProfile: String,
    val soakClassification: String,
    val usedSoftwareGlFallback: Boolean,
    val workloadContract: CanonicalWorkloadContract,
    val thermalOverrideActive: Boolean,
    val viewportWidthPx: Int,
    val viewportHeightPx: Int,
    val pacingGateMode: String,
    val enforceStrictHardwarePacingGate: Boolean,
    val isSoftwareEmulator: Boolean,
    val textureSizePx: Int,
    val textureDimensionsPx: List<Int>,
    val phaseSampleCount: Int,
    val phaseSampleIntervalMs: Long,
    val phaseSamplingWindowMs: Long,
    val phases: List<ThermalPhaseSummary>,
    val oscillationCount: Int,
    val maxAllowedOscillations: Int,
    val governorRamp: GovernorRampSummary,
    val thermalPresetCoordination: ThermalPresetCoordinationSummary,
    val passed: Boolean,
    val violations: List<String> = emptyList(),
) {
    fun toJson(): String {
        val sb = StringBuilder(4096)
        sb.append("{\n")
        sb.append("  \"schemaVersion\": ").append(schemaVersion).append(",\n")
        sb.append("  \"suiteName\": ").append(jsonString(suiteName)).append(",\n")
        sb.append("  \"backend\": ").append(jsonString(backend)).append(",\n")
        sb.append("  \"activeGraphicsApi\": ").append(jsonString(activeGraphicsApi)).append(",\n")
        sb.append("  \"deviceSdkInt\": ").append(deviceSdkInt).append(",\n")
        sb.append("  \"deviceTier\": ").append(jsonString(deviceTier)).append(",\n")
        sb.append("  \"executionProfile\": ").append(jsonString(executionProfile)).append(",\n")
        sb.append("  \"soakClassification\": ").append(jsonString(soakClassification)).append(",\n")
        sb.append("  \"usedSoftwareGlFallback\": ").append(usedSoftwareGlFallback).append(",\n")
        sb.append("  \"workloadContract\": ")
        appendWorkloadContractJson(sb, workloadContract, "  ")
        sb.append(",\n")
        sb.append("  \"thermalOverrideActive\": ").append(thermalOverrideActive).append(",\n")
        sb.append("  \"viewportWidthPx\": ").append(viewportWidthPx).append(",\n")
        sb.append("  \"viewportHeightPx\": ").append(viewportHeightPx).append(",\n")
        sb.append("  \"pacingGateMode\": ").append(jsonString(pacingGateMode)).append(",\n")
        sb.append("  \"enforceStrictHardwarePacingGate\": ").append(enforceStrictHardwarePacingGate).append(",\n")
        sb.append("  \"isSoftwareEmulator\": ").append(isSoftwareEmulator).append(",\n")
        sb.append("  \"textureSizePx\": ").append(textureSizePx).append(",\n")
        sb.append("  \"textureDimensionsPx\": ")
        appendIntArray(sb, textureDimensionsPx)
        sb.append(",\n")
        sb.append("  \"phaseSampleCount\": ").append(phaseSampleCount).append(",\n")
        sb.append("  \"phaseSampleIntervalMs\": ").append(phaseSampleIntervalMs).append(",\n")
        sb.append("  \"phaseSamplingWindowMs\": ").append(phaseSamplingWindowMs).append(",\n")
        sb.append("  \"phases\": [\n")
        phases.forEachIndexed { idx, phase ->
            sb.append("    ")
            phase.appendJson(sb, "    ")
            if (idx + 1 < phases.size) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ],\n")
        sb.append("  \"oscillationCount\": ").append(oscillationCount).append(",\n")
        sb.append("  \"maxAllowedOscillations\": ").append(maxAllowedOscillations).append(",\n")
        sb.append("  \"governorRamp\": ")
        governorRamp.appendJson(sb, "  ")
        sb.append(",\n")
        sb.append("  \"thermalPresetCoordination\": ")
        thermalPresetCoordination.appendJson(sb, "  ")
        sb.append(",\n")
        sb.append("  \"passed\": ").append(passed).append(",\n")
        sb.append("  \"violations\": ")
        appendStringArray(sb, violations)
        sb.append("\n")
        sb.append("}\n")
        return sb.toString()
    }
}

data class LiveThermalSoakWorkload(
    val textureSizePx: Int,
    val textureDimensionsPx: List<Int>,
    val primTexturesPerRegion: Int,
    val meshesPerRegion: Int,
    val extraAvatarsPerRegion: Int,
    val regionCount: Int,
) {
    internal fun appendJson(sb: StringBuilder, indent: String) {
        val inner = "$indent  "
        sb.append("{\n")
        sb.append(inner).append("\"textureSizePx\": ").append(textureSizePx).append(",\n")
        sb.append(inner).append("\"textureDimensionsPx\": ")
        appendIntArray(sb, textureDimensionsPx)
        sb.append(",\n")
        sb.append(inner).append("\"primTexturesPerRegion\": ").append(primTexturesPerRegion).append(",\n")
        sb.append(inner).append("\"meshesPerRegion\": ").append(meshesPerRegion).append(",\n")
        sb.append(inner).append("\"extraAvatarsPerRegion\": ").append(extraAvatarsPerRegion).append(",\n")
        sb.append(inner).append("\"regionCount\": ").append(regionCount).append("\n")
        sb.append(indent).append("}")
    }
}

data class LiveThermalSoakThermalTelemetry(
    val initialThermalHeadroom: Float?,
    val finalThermalHeadroom: Float?,
    val minThermalHeadroom: Float?,
    val maxThermalHeadroom: Float?,
    val headroomDelta: Float?,
    val validHeadroomSampleCount: Int,
    val maxOsThermalStatus: Int,
    val observedThermalPressures: List<String>,
    val observedHeadroomTiers: List<String>,
    val sawPreferPowerEfficiencyTrue: Boolean,
) {
    internal fun appendJson(sb: StringBuilder, indent: String) {
        val inner = "$indent  "
        sb.append("{\n")
        sb.append(inner).append("\"initialThermalHeadroom\": ").append(jsonNullableFloat(initialThermalHeadroom)).append(",\n")
        sb.append(inner).append("\"finalThermalHeadroom\": ").append(jsonNullableFloat(finalThermalHeadroom)).append(",\n")
        sb.append(inner).append("\"minThermalHeadroom\": ").append(jsonNullableFloat(minThermalHeadroom)).append(",\n")
        sb.append(inner).append("\"maxThermalHeadroom\": ").append(jsonNullableFloat(maxThermalHeadroom)).append(",\n")
        sb.append(inner).append("\"headroomDelta\": ").append(jsonNullableFloat(headroomDelta)).append(",\n")
        sb.append(inner).append("\"validHeadroomSampleCount\": ").append(validHeadroomSampleCount).append(",\n")
        sb.append(inner).append("\"maxOsThermalStatus\": ").append(maxOsThermalStatus).append(",\n")
        sb.append(inner).append("\"observedThermalPressures\": ")
        appendStringArray(sb, observedThermalPressures)
        sb.append(",\n")
        sb.append(inner).append("\"observedHeadroomTiers\": ")
        appendStringArray(sb, observedHeadroomTiers)
        sb.append(",\n")
        sb.append(inner).append("\"sawPreferPowerEfficiencyTrue\": ").append(sawPreferPowerEfficiencyTrue).append("\n")
        sb.append(indent).append("}")
    }
}

data class LiveThermalSoakFramePacing(
    val finalEmaFrameTimeMs: Float,
    val maxEmaFrameTimeMs: Float,
    val meanEmaFrameTimeMs: Float,
    val targetFrameTimeMs: Float,
    val finalPacingRatio: Float,
    val maxAllowedPacingRatio: Float,
    val peakPacingRatio: Float,
    val maxAllowedPeakPacingRatio: Float,
    val jankPercent: Float,
    val maxAllowedJankPercent: Float,
    val p95Ms: Float,
    val maxAllowedP95FrameTimeMs: Float,
    val p99Ms: Float,
    val maxAllowedP99FrameTimeMs: Float,
    val gpuSampleCount: Int,
) {
    internal fun appendJson(sb: StringBuilder, indent: String) {
        val inner = "$indent  "
        sb.append("{\n")
        sb.append(inner).append("\"finalEmaFrameTimeMs\": ").append(jsonFloat(finalEmaFrameTimeMs)).append(",\n")
        sb.append(inner).append("\"maxEmaFrameTimeMs\": ").append(jsonFloat(maxEmaFrameTimeMs)).append(",\n")
        sb.append(inner).append("\"meanEmaFrameTimeMs\": ").append(jsonFloat(meanEmaFrameTimeMs)).append(",\n")
        sb.append(inner).append("\"targetFrameTimeMs\": ").append(jsonFloat(targetFrameTimeMs)).append(",\n")
        sb.append(inner).append("\"finalPacingRatio\": ").append(jsonFloat(finalPacingRatio)).append(",\n")
        sb.append(inner).append("\"maxAllowedPacingRatio\": ").append(jsonFloat(maxAllowedPacingRatio)).append(",\n")
        sb.append(inner).append("\"peakPacingRatio\": ").append(jsonFloat(peakPacingRatio)).append(",\n")
        sb.append(inner).append("\"maxAllowedPeakPacingRatio\": ").append(jsonFloat(maxAllowedPeakPacingRatio)).append(",\n")
        sb.append(inner).append("\"jankPercent\": ").append(jsonFloat(jankPercent)).append(",\n")
        sb.append(inner).append("\"maxAllowedJankPercent\": ").append(jsonFloat(maxAllowedJankPercent)).append(",\n")
        sb.append(inner).append("\"p95Ms\": ").append(jsonFloat(p95Ms)).append(",\n")
        sb.append(inner).append("\"maxAllowedP95FrameTimeMs\": ").append(jsonFloat(maxAllowedP95FrameTimeMs)).append(",\n")
        sb.append(inner).append("\"p99Ms\": ").append(jsonFloat(p99Ms)).append(",\n")
        sb.append(inner).append("\"maxAllowedP99FrameTimeMs\": ").append(jsonFloat(maxAllowedP99FrameTimeMs)).append(",\n")
        sb.append(inner).append("\"gpuSampleCount\": ").append(gpuSampleCount).append("\n")
        sb.append(indent).append("}")
    }
}

data class LiveThermalSoakReport(
    val schemaVersion: Int,
    val suiteName: String,
    val mode: String,
    val thermalOverrideActive: Boolean,
    val backend: String,
    val activeGraphicsApi: String,
    val deviceSdkInt: Int,
    val deviceTier: String,
    val executionProfile: String,
    val soakClassification: String = ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_HARDWARE,
    val usedSoftwareGlFallback: Boolean,
    val workloadContract: CanonicalWorkloadContract,
    val viewportWidthPx: Int,
    val viewportHeightPx: Int,
    val workload: LiveThermalSoakWorkload,
    val durationMs: Long,
    val sampleCount: Int,
    val teleportsCompleted: Int,
    val cameraOrbitSteps: Int,
    val thermalTelemetry: LiveThermalSoakThermalTelemetry,
    val framePacing: LiveThermalSoakFramePacing,
    val oscillationCount: Int,
    val maxAllowedOscillations: Int,
    val tierTransitions: List<String>,
    val diagnosticsArtifact: String,
    val passed: Boolean,
    val violations: List<String> = emptyList(),
) {
    fun toJson(): String {
        val sb = StringBuilder(2048)
        sb.append("{\n")
        sb.append("  \"schemaVersion\": ").append(schemaVersion).append(",\n")
        sb.append("  \"suiteName\": ").append(jsonString(suiteName)).append(",\n")
        sb.append("  \"mode\": ").append(jsonString(mode)).append(",\n")
        sb.append("  \"thermalOverrideActive\": ").append(thermalOverrideActive).append(",\n")
        sb.append("  \"backend\": ").append(jsonString(backend)).append(",\n")
        sb.append("  \"activeGraphicsApi\": ").append(jsonString(activeGraphicsApi)).append(",\n")
        sb.append("  \"deviceSdkInt\": ").append(deviceSdkInt).append(",\n")
        sb.append("  \"deviceTier\": ").append(jsonString(deviceTier)).append(",\n")
        sb.append("  \"executionProfile\": ").append(jsonString(executionProfile)).append(",\n")
        sb.append("  \"soakClassification\": ").append(jsonString(soakClassification)).append(",\n")
        sb.append("  \"usedSoftwareGlFallback\": ").append(usedSoftwareGlFallback).append(",\n")
        sb.append("  \"workloadContract\": ")
        appendWorkloadContractJson(sb, workloadContract, "  ")
        sb.append(",\n")
        sb.append("  \"viewportWidthPx\": ").append(viewportWidthPx).append(",\n")
        sb.append("  \"viewportHeightPx\": ").append(viewportHeightPx).append(",\n")
        sb.append("  \"workload\": ")
        workload.appendJson(sb, "  ")
        sb.append(",\n")
        sb.append("  \"durationMs\": ").append(durationMs).append(",\n")
        sb.append("  \"sampleCount\": ").append(sampleCount).append(",\n")
        sb.append("  \"teleportsCompleted\": ").append(teleportsCompleted).append(",\n")
        sb.append("  \"cameraOrbitSteps\": ").append(cameraOrbitSteps).append(",\n")
        sb.append("  \"thermalTelemetry\": ")
        thermalTelemetry.appendJson(sb, "  ")
        sb.append(",\n")
        sb.append("  \"framePacing\": ")
        framePacing.appendJson(sb, "  ")
        sb.append(",\n")
        sb.append("  \"oscillationCount\": ").append(oscillationCount).append(",\n")
        sb.append("  \"maxAllowedOscillations\": ").append(maxAllowedOscillations).append(",\n")
        sb.append("  \"tierTransitions\": ")
        appendStringArray(sb, tierTransitions)
        sb.append(",\n")
        sb.append("  \"diagnosticsArtifact\": ").append(jsonString(diagnosticsArtifact)).append(",\n")
        sb.append("  \"passed\": ").append(passed).append(",\n")
        sb.append("  \"violations\": ")
        appendStringArray(sb, violations)
        sb.append("\n")
        sb.append("}\n")
        return sb.toString()
    }
}

private fun appendWorkloadContractJson(
    sb: StringBuilder,
    contract: CanonicalWorkloadContract,
    indent: String,
) {
    val inner = "$indent  "
    sb.append("{\n")
    sb.append(inner).append("\"manifest\": ").append(jsonString(contract.manifest)).append(",\n")
    sb.append(inner).append("\"schemaVersion\": ").append(contract.schemaVersion).append(",\n")
    sb.append(inner).append("\"tierId\": ").append(jsonString(contract.tierId)).append(",\n")
    sb.append(inner).append("\"manifestSha256\": ").append(jsonString(contract.manifestSha256)).append(",\n")
    sb.append(inner).append("\"tierFingerprint\": ").append(jsonString(contract.tierFingerprint)).append("\n")
    sb.append(indent).append("}")
}

private fun appendStringArray(sb: StringBuilder, values: List<String>) {
    sb.append("[")
    values.forEachIndexed { idx, value ->
        if (idx > 0) sb.append(", ")
        sb.append(jsonString(value))
    }
    sb.append("]")
}

private fun appendIntArray(sb: StringBuilder, values: List<Int>) {
    sb.append("[")
    values.forEachIndexed { idx, value ->
        if (idx > 0) sb.append(", ")
        sb.append(value)
    }
    sb.append("]")
}

private fun jsonFloat(value: Float): String = if (value.isFinite()) value.toString() else "0.0"

private fun jsonNullableFloat(value: Float?): String = when {
    value == null -> "null"
    value.isFinite() -> value.toString()
    else -> "null"
}

private fun jsonString(raw: String): String {
    val out = StringBuilder(raw.length + 2)
    out.append('"')
    for (ch in raw) {
        when (ch) {
            '\\' -> out.append("\\\\")

            '"' -> out.append("\\\"")

            '\b' -> out.append("\\b")

            '\u000C' -> out.append("\\f")

            '\n' -> out.append("\\n")

            '\r' -> out.append("\\r")

            '\t' -> out.append("\\t")

            else -> if (ch.code < 0x20) {
                out.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
            } else {
                out.append(ch)
            }
        }
    }
    out.append('"')
    return out.toString()
}

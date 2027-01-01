package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * Single memory sample collected after a region teleport settles or after a trim stage drains.
 *
 * PSS values mirror `android.os.Debug.MemoryInfo`:
 * - [dalvikPssKb] -> `MemoryInfo.dalvikPss`
 * - [nativePssKb] -> `MemoryInfo.nativePss`
 * - [graphicsPssKb] -> `MemoryInfo.getMemoryStat("summary.graphics")`
 * - [totalPssKb] -> `MemoryInfo.totalPss`
 */
data class PssMemorySample(
    val label: String,
    val cycleIndex: Int,
    val dalvikPssKb: Int,
    val nativePssKb: Int,
    val graphicsPssKb: Int,
    val totalPssKb: Int,
    val gpuTextureBytes: Long = 0L,
    val gpuGeometryBytes: Long = 0L,
    val sharedPoolBytes: Long = 0L,
    val activeDrawnCount: Int = 0,
    val timestampMs: Long = 0L,
) {
    val nativeAndGraphicsPssKb: Int
        get() = nativePssKb.coerceAtLeast(0) + graphicsPssKb.coerceAtLeast(0)

    val totalTrackedCacheBytes: Long
        get() = gpuTextureBytes.coerceAtLeast(0L) +
            gpuGeometryBytes.coerceAtLeast(0L) +
            sharedPoolBytes.coerceAtLeast(0L)
}

/**
 * Bounded PSS soak ceilings derived from [MemoryBudgetProfile] with explicit execution-profile
 * differentiation between physical Android devices and SwiftShader software emulators on API 34 ATD.
 */
data class MemorySoakBudgetCeiling(
    val maxTotalPssKb: Long,
    val maxNativeAndGraphicsPssKb: Long,
    val maxPostWarmupSlopeKbPerCycle: Double,
    val maxPostWarmupMedianGrowthKb: Long,
    val warmupCycles: Int = DEFAULT_WARMUP_CYCLES,
    val maxPostWarmupCacheSlopeBytesPerCycle: Double = DEFAULT_MAX_CACHE_SLOPE_BYTES_PER_CYCLE,
    val maxPostWarmupCacheMedianGrowthBytes: Long = DEFAULT_MAX_CACHE_MEDIAN_GROWTH_BYTES,
) {
    companion object {
        const val DEFAULT_WARMUP_CYCLES: Int = 2
        private const val KIB: Long = 1024L

        // Loopback multi-region soak grids exercise ~8 objects per region rather than saturating
        // 100% of every theoretical cache simultaneously. Scaling profile cache ceilings by 50%
        // plus calibrated process/driver overhead keeps standard ceilings well below 800 MiB while
        // giving constrained API 34 ATD SwiftShader emulators a verified 512 MiB floor above
        // observed ~447-480 MiB peak total PSS (with a flat ~55 KiB/cycle post-warmup slope).
        private const val LOOPBACK_CACHE_UTILIZATION_NUMERATOR: Long = 1L
        private const val LOOPBACK_CACHE_UTILIZATION_DENOMINATOR: Long = 2L
        const val LOOPBACK_RUNTIME_OVERHEAD_KB: Long = 416L * KIB
        const val LOOPBACK_NATIVE_GRAPHICS_OVERHEAD_KB: Long = 160L * KIB
        const val MIN_CONSTRAINED_TOTAL_PSS_CEILING_KB: Long = 512L * KIB
        const val EMULATOR_MIN_NATIVE_GRAPHICS_PSS_CEILING_KB: Long = 256L * KIB
        const val EMULATOR_TOTAL_OVER_NATIVE_GRAPHICS_HEADROOM_KB: Long = 128L * KIB

        // Hardware-calibrated overhead and floor constants for physical Android devices where
        // SwiftShader's software GLES/Vulkan pipeline allocations are absent. Keeps constrained
        // and standard physical ceilings strictly below the 512 MiB SwiftShader floor.
        const val PHYSICAL_RUNTIME_OVERHEAD_KB: Long = 192L * KIB
        const val PHYSICAL_NATIVE_GRAPHICS_OVERHEAD_KB: Long = 96L * KIB
        const val PHYSICAL_MIN_NATIVE_GRAPHICS_PSS_CEILING_KB: Long = 160L * KIB
        const val PHYSICAL_MIN_CONSTRAINED_TOTAL_PSS_CEILING_KB: Long = 320L * KIB
        const val PHYSICAL_TOTAL_OVER_NATIVE_GRAPHICS_HEADROOM_KB: Long = 96L * KIB

        // Bounded post-warmup plateau tolerances designed to absorb GC jitter and SwiftShader
        // allocation granularity while failing fast on sustained per-teleport leaks.
        const val DEFAULT_MAX_SLOPE_KB_PER_CYCLE: Double = 1_024.0
        const val DEFAULT_MAX_MEDIAN_GROWTH_KB: Long = 12L * KIB

        // Tracked GPU/shared cache residency plateau tolerances (bytes) so texture, geometry,
        // or shared-pool leaks fail plateau evaluation even when driver pooling masks total PSS.
        const val DEFAULT_MAX_CACHE_SLOPE_BYTES_PER_CYCLE: Double = 512.0 * 1024.0
        const val DEFAULT_MAX_CACHE_MEDIAN_GROWTH_BYTES: Long = 4L * 1024L * 1024L

        fun fromProfile(
            profile: MemoryBudgetProfile,
            warmupCycles: Int = DEFAULT_WARMUP_CYCLES,
            maxPostWarmupSlopeKbPerCycle: Double = DEFAULT_MAX_SLOPE_KB_PER_CYCLE,
            maxPostWarmupMedianGrowthKb: Long = DEFAULT_MAX_MEDIAN_GROWTH_KB,
            maxPostWarmupCacheSlopeBytesPerCycle: Double = DEFAULT_MAX_CACHE_SLOPE_BYTES_PER_CYCLE,
            maxPostWarmupCacheMedianGrowthBytes: Long = DEFAULT_MAX_CACHE_MEDIAN_GROWTH_BYTES,
            isSoftwareEmulator: Boolean = true,
        ): MemorySoakBudgetCeiling {
            val scaledJvmCacheKb =
                (profile.totalJvmHeapCacheBytes / KIB) * LOOPBACK_CACHE_UTILIZATION_NUMERATOR / LOOPBACK_CACHE_UTILIZATION_DENOMINATOR
            val rawNativeAndGpuKb = (
                profile.totalNativeStagingPoolBytes +
                    profile.gpuTextureBudgetBytes +
                    profile.totalGpuGeometryCacheBytes
                ) / KIB
            val scaledNativeAndGpuKb =
                rawNativeAndGpuKb * LOOPBACK_CACHE_UTILIZATION_NUMERATOR / LOOPBACK_CACHE_UTILIZATION_DENOMINATOR

            val runtimeOverheadKb = if (isSoftwareEmulator) {
                LOOPBACK_RUNTIME_OVERHEAD_KB
            } else {
                PHYSICAL_RUNTIME_OVERHEAD_KB
            }
            val nativeGraphicsOverheadKb = if (isSoftwareEmulator) {
                LOOPBACK_NATIVE_GRAPHICS_OVERHEAD_KB
            } else {
                PHYSICAL_NATIVE_GRAPHICS_OVERHEAD_KB
            }
            val minNativeGraphicsCeilingKb = if (isSoftwareEmulator) {
                EMULATOR_MIN_NATIVE_GRAPHICS_PSS_CEILING_KB
            } else {
                PHYSICAL_MIN_NATIVE_GRAPHICS_PSS_CEILING_KB
            }
            val minConstrainedTotalCeilingKb = if (isSoftwareEmulator) {
                MIN_CONSTRAINED_TOTAL_PSS_CEILING_KB
            } else {
                PHYSICAL_MIN_CONSTRAINED_TOTAL_PSS_CEILING_KB
            }
            val totalOverNativeGraphicsHeadroomKb = if (isSoftwareEmulator) {
                EMULATOR_TOTAL_OVER_NATIVE_GRAPHICS_HEADROOM_KB
            } else {
                PHYSICAL_TOTAL_OVER_NATIVE_GRAPHICS_HEADROOM_KB
            }

            val nativeAndGraphicsCeilingKb = (
                scaledNativeAndGpuKb + nativeGraphicsOverheadKb
                ).coerceAtLeast(minNativeGraphicsCeilingKb)

            val totalCeilingFloorKb = maxOf(
                nativeAndGraphicsCeilingKb + totalOverNativeGraphicsHeadroomKb,
                minConstrainedTotalCeilingKb,
            )
            val totalCeilingKb = (
                scaledJvmCacheKb + scaledNativeAndGpuKb + runtimeOverheadKb
                ).coerceAtLeast(totalCeilingFloorKb)

            val effectiveSlope = if (maxPostWarmupSlopeKbPerCycle.isFinite()) {
                maxPostWarmupSlopeKbPerCycle.coerceAtLeast(0.0)
            } else {
                DEFAULT_MAX_SLOPE_KB_PER_CYCLE
            }
            val effectiveCacheSlope = if (maxPostWarmupCacheSlopeBytesPerCycle.isFinite()) {
                maxPostWarmupCacheSlopeBytesPerCycle.coerceAtLeast(0.0)
            } else {
                DEFAULT_MAX_CACHE_SLOPE_BYTES_PER_CYCLE
            }

            return MemorySoakBudgetCeiling(
                maxTotalPssKb = totalCeilingKb,
                maxNativeAndGraphicsPssKb = nativeAndGraphicsCeilingKb,
                maxPostWarmupSlopeKbPerCycle = effectiveSlope,
                maxPostWarmupMedianGrowthKb = maxPostWarmupMedianGrowthKb.coerceAtLeast(0L),
                warmupCycles = warmupCycles.coerceAtLeast(0),
                maxPostWarmupCacheSlopeBytesPerCycle = effectiveCacheSlope,
                maxPostWarmupCacheMedianGrowthBytes = maxPostWarmupCacheMedianGrowthBytes.coerceAtLeast(0L),
            )
        }
    }
}

/** Result of evaluating post-warmup PSS stability across consecutive region teleports. */
data class MemoryPlateauEvaluation(
    val passed: Boolean,
    val totalSamples: Int,
    val warmupCycles: Int,
    val earlyWindowMedianTotalPssKb: Long,
    val lateWindowMedianTotalPssKb: Long,
    val medianGrowthKb: Long,
    val slopeKbPerCycle: Double,
    val peakTotalPssKb: Long,
    val peakNativeAndGraphicsPssKb: Long,
    val violations: List<String>,
    val gpuTextureSlopeBytesPerCycle: Double = 0.0,
    val gpuTextureMedianGrowthBytes: Long = 0L,
    val gpuGeometrySlopeBytesPerCycle: Double = 0.0,
    val gpuGeometryMedianGrowthBytes: Long = 0L,
    val sharedPoolSlopeBytesPerCycle: Double = 0.0,
    val sharedPoolMedianGrowthBytes: Long = 0L,
)

/** Result of evaluating cache residency and PSS reclamation across a memory trim dispatch. */
data class MemoryTrimEvaluation(
    val stageName: String,
    val passed: Boolean,
    val preTrimSample: PssMemorySample,
    val postTrimSample: PssMemorySample,
    val cacheResidencyDeltaBytes: Long,
    val nativeAndGraphicsPssDeltaKb: Int,
    val totalPssDeltaKb: Int,
    val violations: List<String>,
    val usedSoftwareGlFallback: Boolean = false,
    val graphicsPssEvaluationMode: String = MemorySoakEvaluator.EVALUATION_MODE_REAL_GRAPHICS_PSS,
)

/** Canonical workload contract provenance embedded in soak and thermal reports. */
data class WorkloadContractMetadata(
    val manifest: String = "tools/ci/canonical_workloads.json",
    val schemaVersion: Int = 1,
    val tierId: String,
    val manifestSha256: String,
    val tierFingerprint: String,
)

/** Complete structured soak and trim report emitted by instrumentation runs for CI archiving. */
data class MemorySoakReport(
    val suiteName: String,
    val backend: String,
    val regionCount: Int,
    val budgetCeiling: MemorySoakBudgetCeiling,
    val teleportSamples: List<PssMemorySample>,
    val plateauEvaluation: MemoryPlateauEvaluation,
    val trimEvaluations: List<MemoryTrimEvaluation>,
    val activeGraphicsApi: String = "unknown",
    val executionProfile: String = "unknown",
    val usedSoftwareGlFallback: Boolean = trimEvaluations.any { it.usedSoftwareGlFallback },
    val soakClassification: String = defaultSoakClassification(executionProfile),
    val viewportWidthPx: Int = 0,
    val viewportHeightPx: Int = 0,
    val workloadContract: WorkloadContractMetadata? = null,
) {
    fun toJson(): String {
        val sb = StringBuilder(4096)
        sb.append("{\n")
        sb.append("  \"suiteName\": ").append(jsonString(suiteName)).append(",\n")
        sb.append("  \"backend\": ").append(jsonString(backend)).append(",\n")
        sb.append("  \"activeGraphicsApi\": ").append(jsonString(activeGraphicsApi)).append(",\n")
        sb.append("  \"executionProfile\": ").append(jsonString(executionProfile)).append(",\n")
        sb.append("  \"soakClassification\": ").append(jsonString(soakClassification)).append(",\n")
        sb.append("  \"viewportWidthPx\": ").append(viewportWidthPx).append(",\n")
        sb.append("  \"viewportHeightPx\": ").append(viewportHeightPx).append(",\n")
        sb.append("  \"usedSoftwareGlFallback\": ").append(usedSoftwareGlFallback).append(",\n")
        sb.append("  \"regionCount\": ").append(regionCount).append(",\n")
        if (workloadContract != null) {
            sb.append("  \"workloadContract\": {\n")
            sb.append("    \"manifest\": ").append(jsonString(workloadContract.manifest)).append(",\n")
            sb.append("    \"schemaVersion\": ").append(workloadContract.schemaVersion).append(",\n")
            sb.append("    \"tierId\": ").append(jsonString(workloadContract.tierId)).append(",\n")
            sb.append("    \"manifestSha256\": ").append(jsonString(workloadContract.manifestSha256)).append(",\n")
            sb.append("    \"tierFingerprint\": ").append(jsonString(workloadContract.tierFingerprint)).append("\n")
            sb.append("  },\n")
        }
        sb.append("  \"budgetCeiling\": {\n")
        sb.append("    \"maxTotalPssKb\": ").append(budgetCeiling.maxTotalPssKb).append(",\n")
        sb.append("    \"maxNativeAndGraphicsPssKb\": ").append(budgetCeiling.maxNativeAndGraphicsPssKb).append(",\n")
        sb.append("    \"maxPostWarmupSlopeKbPerCycle\": ").append(formatDouble(budgetCeiling.maxPostWarmupSlopeKbPerCycle)).append(",\n")
        sb.append("    \"maxPostWarmupMedianGrowthKb\": ").append(budgetCeiling.maxPostWarmupMedianGrowthKb).append(",\n")
        sb.append("    \"maxPostWarmupCacheSlopeBytesPerCycle\": ").append(formatDouble(budgetCeiling.maxPostWarmupCacheSlopeBytesPerCycle)).append(",\n")
        sb.append("    \"maxPostWarmupCacheMedianGrowthBytes\": ").append(budgetCeiling.maxPostWarmupCacheMedianGrowthBytes).append(",\n")
        sb.append("    \"warmupCycles\": ").append(budgetCeiling.warmupCycles).append("\n")
        sb.append("  },\n")
        sb.append("  \"plateauEvaluation\": {\n")
        sb.append("    \"passed\": ").append(plateauEvaluation.passed).append(",\n")
        sb.append("    \"totalSamples\": ").append(plateauEvaluation.totalSamples).append(",\n")
        sb.append("    \"warmupCycles\": ").append(plateauEvaluation.warmupCycles).append(",\n")
        sb.append("    \"earlyWindowMedianTotalPssKb\": ").append(plateauEvaluation.earlyWindowMedianTotalPssKb).append(",\n")
        sb.append("    \"lateWindowMedianTotalPssKb\": ").append(plateauEvaluation.lateWindowMedianTotalPssKb).append(",\n")
        sb.append("    \"medianGrowthKb\": ").append(plateauEvaluation.medianGrowthKb).append(",\n")
        sb.append("    \"slopeKbPerCycle\": ").append(formatDouble(plateauEvaluation.slopeKbPerCycle)).append(",\n")
        sb.append("    \"peakTotalPssKb\": ").append(plateauEvaluation.peakTotalPssKb).append(",\n")
        sb.append("    \"peakNativeAndGraphicsPssKb\": ").append(plateauEvaluation.peakNativeAndGraphicsPssKb).append(",\n")
        sb.append("    \"gpuTextureSlopeBytesPerCycle\": ").append(formatDouble(plateauEvaluation.gpuTextureSlopeBytesPerCycle)).append(",\n")
        sb.append("    \"gpuTextureMedianGrowthBytes\": ").append(plateauEvaluation.gpuTextureMedianGrowthBytes).append(",\n")
        sb.append("    \"gpuGeometrySlopeBytesPerCycle\": ").append(formatDouble(plateauEvaluation.gpuGeometrySlopeBytesPerCycle)).append(",\n")
        sb.append("    \"gpuGeometryMedianGrowthBytes\": ").append(plateauEvaluation.gpuGeometryMedianGrowthBytes).append(",\n")
        sb.append("    \"sharedPoolSlopeBytesPerCycle\": ").append(formatDouble(plateauEvaluation.sharedPoolSlopeBytesPerCycle)).append(",\n")
        sb.append("    \"sharedPoolMedianGrowthBytes\": ").append(plateauEvaluation.sharedPoolMedianGrowthBytes).append(",\n")
        sb.append("    \"violations\": [")
        plateauEvaluation.violations.forEachIndexed { idx, v ->
            if (idx > 0) sb.append(", ")
            sb.append(jsonString(v))
        }
        sb.append("]\n")
        sb.append("  },\n")
        sb.append("  \"teleportSamples\": [\n")
        teleportSamples.forEachIndexed { idx, sample ->
            sb.append("    ")
            appendSampleJson(sb, sample)
            if (idx + 1 < teleportSamples.size) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ],\n")
        sb.append("  \"trimEvaluations\": [\n")
        trimEvaluations.forEachIndexed { idx, eval ->
            sb.append("    {\n")
            sb.append("      \"stageName\": ").append(jsonString(eval.stageName)).append(",\n")
            sb.append("      \"passed\": ").append(eval.passed).append(",\n")
            sb.append("      \"usedSoftwareGlFallback\": ").append(eval.usedSoftwareGlFallback).append(",\n")
            sb.append("      \"graphicsPssEvaluationMode\": ").append(jsonString(eval.graphicsPssEvaluationMode)).append(",\n")
            sb.append("      \"cacheResidencyDeltaBytes\": ").append(eval.cacheResidencyDeltaBytes).append(",\n")
            sb.append("      \"nativeAndGraphicsPssDeltaKb\": ").append(eval.nativeAndGraphicsPssDeltaKb).append(",\n")
            sb.append("      \"totalPssDeltaKb\": ").append(eval.totalPssDeltaKb).append(",\n")
            sb.append("      \"preTrim\": ")
            appendSampleJson(sb, eval.preTrimSample)
            sb.append(",\n")
            sb.append("      \"postTrim\": ")
            appendSampleJson(sb, eval.postTrimSample)
            sb.append(",\n")
            sb.append("      \"violations\": [")
            eval.violations.forEachIndexed { vIdx, v ->
                if (vIdx > 0) sb.append(", ")
                sb.append(jsonString(v))
            }
            sb.append("]\n")
            sb.append("    }")
            if (idx + 1 < trimEvaluations.size) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ]\n")
        sb.append("}\n")
        return sb.toString()
    }

    private fun appendSampleJson(sb: StringBuilder, sample: PssMemorySample) {
        sb.append("{")
        sb.append("\"label\":").append(jsonString(sample.label)).append(",")
        sb.append("\"cycleIndex\":").append(sample.cycleIndex).append(",")
        sb.append("\"dalvikPssKb\":").append(sample.dalvikPssKb).append(",")
        sb.append("\"nativePssKb\":").append(sample.nativePssKb).append(",")
        sb.append("\"graphicsPssKb\":").append(sample.graphicsPssKb).append(",")
        sb.append("\"totalPssKb\":").append(sample.totalPssKb).append(",")
        sb.append("\"gpuTextureBytes\":").append(sample.gpuTextureBytes).append(",")
        sb.append("\"gpuGeometryBytes\":").append(sample.gpuGeometryBytes).append(",")
        sb.append("\"sharedPoolBytes\":").append(sample.sharedPoolBytes).append(",")
        sb.append("\"activeDrawnCount\":").append(sample.activeDrawnCount).append(",")
        sb.append("\"timestampMs\":").append(sample.timestampMs)
        sb.append("}")
    }

    private fun formatDouble(value: Double): String {
        if (!value.isFinite()) return "0.0"
        val scaled = (value * 100.0).roundToLong()
        val whole = scaled / 100L
        val frac = kotlin.math.abs(scaled % 100L)
        val sign = if (scaled < 0L && whole == 0L) "-" else ""
        return "$sign$whole.${frac.toString().padStart(2, '0')}"
    }

    private fun jsonString(raw: String): String {
        val out = StringBuilder(raw.length + 2)
        out.append('"')
        for (ch in raw) {
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> out.append(ch)
            }
        }
        out.append('"')
        return out.toString()
    }

    companion object {
        const val SOAK_CLASSIFICATION_HARDWARE: String = ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_HARDWARE
        const val SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL: String =
            ThermalSoakExecutionConfig.SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL

        fun defaultSoakClassification(executionProfile: String): String = when (executionProfile) {
            ThermalSoakExecutionConfig.EXECUTION_PROFILE_PHYSICAL_DEVICE -> SOAK_CLASSIFICATION_HARDWARE
            ThermalSoakExecutionConfig.EXECUTION_PROFILE_SOFTWARE_EMULATOR -> SOAK_CLASSIFICATION_EMULATOR_FUNCTIONAL
            else -> "unknown"
        }
    }
}

/**
 * Pure-Kotlin evaluators for post-warmup PSS plateau stability and memory-trim reclamation.
 */
object MemorySoakEvaluator {

    /**
     * Tightened native-heap / Scudo / ART allocator jitter tolerance (KiB) when `graphicsPssKb == 0`
     * on software GLES (e.g., SwiftShader). With multi-megabyte per-region working sets, real trim
     * evictions must keep native PSS growth within 512 KiB while dropping tracked caches
     * proportionally and reducing net `totalPssKb`.
     */
    const val SOFTWARE_GL_NATIVE_JITTER_TOLERANCE_KB: Int = 512

    /** Minimum fractional cache drop required for `TRIM_MEMORY_UI_HIDDEN` under `MemoryTrimTier.MODERATE` (10%). */
    const val DEFAULT_UI_HIDDEN_MODERATE_MIN_CACHE_DROP_FRACTION: Double = 0.10

    /** Minimum fractional cache drop required for `TRIM_MEMORY_UI_HIDDEN` under `MemoryTrimTier.NORMAL` (25%). */
    const val DEFAULT_UI_HIDDEN_NORMAL_MIN_CACHE_DROP_FRACTION: Double = 0.25

    /** Minimum fractional cache drop required for `TRIM_MEMORY_UI_HIDDEN` under `MemoryTrimTier.AGGRESSIVE` (50%). */
    const val DEFAULT_UI_HIDDEN_AGGRESSIVE_MIN_CACHE_DROP_FRACTION: Double = 0.50

    /** Minimum fractional cache drop required for `TRIM_MEMORY_BACKGROUND` (50%). */
    const val DEFAULT_BACKGROUND_MIN_CACHE_DROP_FRACTION: Double = 0.50

    /** Minimum fractional cache drop required for `onLowMemory` (75%). */
    const val DEFAULT_LOW_MEMORY_MIN_CACHE_DROP_FRACTION: Double = 0.75

    const val EVALUATION_MODE_REAL_GRAPHICS_PSS: String = "real_graphics_pss"
    const val EVALUATION_MODE_SOFTWARE_GL_FALLBACK: String = "software_gl_fallback"

    fun defaultMinCacheDropFraction(
        stageName: String,
        trimTier: MemoryTrimTier? = null,
    ): Double = when {
        stageName.equals("onLowMemory", ignoreCase = true) -> DEFAULT_LOW_MEMORY_MIN_CACHE_DROP_FRACTION

        stageName.equals("TRIM_MEMORY_BACKGROUND", ignoreCase = true) -> DEFAULT_BACKGROUND_MIN_CACHE_DROP_FRACTION

        stageName.equals("TRIM_MEMORY_UI_HIDDEN", ignoreCase = true) -> when (trimTier) {
            MemoryTrimTier.AGGRESSIVE -> DEFAULT_UI_HIDDEN_AGGRESSIVE_MIN_CACHE_DROP_FRACTION
            MemoryTrimTier.MODERATE -> DEFAULT_UI_HIDDEN_MODERATE_MIN_CACHE_DROP_FRACTION
            MemoryTrimTier.NORMAL, null -> DEFAULT_UI_HIDDEN_NORMAL_MIN_CACHE_DROP_FRACTION
        }

        else -> 0.0
    }

    fun defaultMinCacheDropFraction(
        stageName: String,
        deviceTier: DeviceTier,
    ): Double {
        val mappedTrimTier = if (stageName.equals("TRIM_MEMORY_UI_HIDDEN", ignoreCase = true)) {
            if (deviceTier == DeviceTier.CONSTRAINED) MemoryTrimTier.AGGRESSIVE else MemoryTrimTier.NORMAL
        } else {
            null
        }
        return defaultMinCacheDropFraction(stageName = stageName, trimTier = mappedTrimTier)
    }

    /**
     * Determines whether a trim stage must enforce native or graphics PSS reclamation.
     *
     * Stage 1 (`TRIM_MEMORY_UI_HIDDEN`) enforces PSS drop on physical hardware across all tiers
     * and on emulators when `TRIM_MEMORY_UI_HIDDEN` escalates to [MemoryTrimTier.AGGRESSIVE].
     */
    fun requireNativeOrGraphicsPssDropForStage(
        stageName: String,
        isSoftwareEmulator: Boolean,
        trimTier: MemoryTrimTier? = null,
    ): Boolean = when {
        stageName.equals("TRIM_MEMORY_UI_HIDDEN", ignoreCase = true) ->
            !isSoftwareEmulator || trimTier == MemoryTrimTier.AGGRESSIVE

        else -> true
    }

    fun evaluatePlateau(
        samples: List<PssMemorySample>,
        ceiling: MemorySoakBudgetCeiling,
    ): MemoryPlateauEvaluation {
        val violations = ArrayList<String>()
        if (samples.isEmpty()) {
            violations += "No PSS samples were recorded"
            return MemoryPlateauEvaluation(
                passed = false,
                totalSamples = 0,
                warmupCycles = ceiling.warmupCycles,
                earlyWindowMedianTotalPssKb = 0L,
                lateWindowMedianTotalPssKb = 0L,
                medianGrowthKb = 0L,
                slopeKbPerCycle = 0.0,
                peakTotalPssKb = 0L,
                peakNativeAndGraphicsPssKb = 0L,
                violations = violations,
            )
        }

        val postWarmup = if (samples.size > ceiling.warmupCycles) {
            samples.drop(ceiling.warmupCycles)
        } else {
            samples
        }
        if (postWarmup.size < 4) {
            violations += "Expected at least 4 post-warmup samples, got ${postWarmup.size}"
        }

        val peakTotal = samples.maxOf { it.totalPssKb.toLong() }
        val peakNativeGraphics = samples.maxOf { it.nativeAndGraphicsPssKb.toLong() }
        if (peakTotal > ceiling.maxTotalPssKb) {
            violations += "Peak totalPss (${peakTotal}KB) exceeded ceiling (${ceiling.maxTotalPssKb}KB)"
        }
        if (peakNativeGraphics > ceiling.maxNativeAndGraphicsPssKb) {
            violations += "Peak native+graphics PSS (${peakNativeGraphics}KB) exceeded ceiling (${ceiling.maxNativeAndGraphicsPssKb}KB)"
        }

        val windowSize = (postWarmup.size / 2).coerceAtLeast(1)
        val earlyWindow = postWarmup.take(windowSize).map { it.totalPssKb.toLong() }
        val lateWindow = postWarmup.takeLast(windowSize).map { it.totalPssKb.toLong() }
        val earlyMedian = median(earlyWindow)
        val lateMedian = median(lateWindow)
        val medianGrowth = lateMedian - earlyMedian
        val slope = linearSlopeKbPerCycle(postWarmup.map { it.totalPssKb.toDouble() })

        if (medianGrowth > ceiling.maxPostWarmupMedianGrowthKb) {
            violations += "Post-warmup median totalPss grew by ${medianGrowth}KB " +
                "(early=${earlyMedian}KB -> late=${lateMedian}KB, limit=${ceiling.maxPostWarmupMedianGrowthKb}KB)"
        }
        if (slope > ceiling.maxPostWarmupSlopeKbPerCycle) {
            violations += "Post-warmup totalPss slope (${slope.roundToLong()}KB/cycle) exceeded limit " +
                "(${ceiling.maxPostWarmupSlopeKbPerCycle.roundToLong()}KB/cycle)"
        }

        val (gpuTextureSlope, gpuTextureGrowth) = evaluateCacheSeriesPlateau(
            metricName = "gpuTextureBytes",
            series = postWarmup.map { it.gpuTextureBytes.coerceAtLeast(0L) },
            windowSize = windowSize,
            ceiling = ceiling,
            violations = violations,
        )
        val (gpuGeometrySlope, gpuGeometryGrowth) = evaluateCacheSeriesPlateau(
            metricName = "gpuGeometryBytes",
            series = postWarmup.map { it.gpuGeometryBytes.coerceAtLeast(0L) },
            windowSize = windowSize,
            ceiling = ceiling,
            violations = violations,
        )
        val (sharedPoolSlope, sharedPoolGrowth) = evaluateCacheSeriesPlateau(
            metricName = "sharedPoolBytes",
            series = postWarmup.map { it.sharedPoolBytes.coerceAtLeast(0L) },
            windowSize = windowSize,
            ceiling = ceiling,
            violations = violations,
        )

        return MemoryPlateauEvaluation(
            passed = violations.isEmpty(),
            totalSamples = samples.size,
            warmupCycles = ceiling.warmupCycles,
            earlyWindowMedianTotalPssKb = earlyMedian,
            lateWindowMedianTotalPssKb = lateMedian,
            medianGrowthKb = medianGrowth,
            slopeKbPerCycle = slope,
            peakTotalPssKb = peakTotal,
            peakNativeAndGraphicsPssKb = peakNativeGraphics,
            violations = violations,
            gpuTextureSlopeBytesPerCycle = gpuTextureSlope,
            gpuTextureMedianGrowthBytes = gpuTextureGrowth,
            gpuGeometrySlopeBytesPerCycle = gpuGeometrySlope,
            gpuGeometryMedianGrowthBytes = gpuGeometryGrowth,
            sharedPoolSlopeBytesPerCycle = sharedPoolSlope,
            sharedPoolMedianGrowthBytes = sharedPoolGrowth,
        )
    }

    private fun evaluateCacheSeriesPlateau(
        metricName: String,
        series: List<Long>,
        windowSize: Int,
        ceiling: MemorySoakBudgetCeiling,
        violations: MutableList<String>,
    ): Pair<Double, Long> {
        val earlyMedian = median(series.take(windowSize))
        val lateMedian = median(series.takeLast(windowSize))
        val medianGrowth = lateMedian - earlyMedian
        val slope = linearSlopeKbPerCycle(series.map { it.toDouble() })
        if (medianGrowth > ceiling.maxPostWarmupCacheMedianGrowthBytes) {
            violations += "Post-warmup $metricName median grew by ${medianGrowth}B " +
                "(early=${earlyMedian}B -> late=${lateMedian}B, limit=${ceiling.maxPostWarmupCacheMedianGrowthBytes}B)"
        }
        if (slope > ceiling.maxPostWarmupCacheSlopeBytesPerCycle) {
            violations += "Post-warmup $metricName slope (${slope.roundToLong()}B/cycle) exceeded limit " +
                "(${ceiling.maxPostWarmupCacheSlopeBytesPerCycle.roundToLong()}B/cycle)"
        }
        return slope to medianGrowth
    }

    /**
     * Evaluates whether a trim dispatch measurably reduced tracked active cache residency and
     * graphics/native PSS.
     */
    fun evaluateTrimReclamation(
        stageName: String,
        preTrimSample: PssMemorySample,
        postTrimSample: PssMemorySample,
        requireCacheResidencyDrop: Boolean = true,
        requireNativeOrGraphicsPssDrop: Boolean = true,
        minCacheDropBytes: Long = 1L,
        minCacheDropFraction: Double = defaultMinCacheDropFraction(stageName),
        allowSoftwareGlFallback: Boolean = true,
    ): MemoryTrimEvaluation {
        val violations = ArrayList<String>()
        val preCacheBytes = preTrimSample.totalTrackedCacheBytes
        val cacheDelta = preCacheBytes - postTrimSample.totalTrackedCacheBytes
        val nativeGraphicsDelta = preTrimSample.nativeAndGraphicsPssKb - postTrimSample.nativeAndGraphicsPssKb
        val totalDelta = preTrimSample.totalPssKb - postTrimSample.totalPssKb
        val clampedFraction = if (minCacheDropFraction.isFinite()) {
            minCacheDropFraction.coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val requiredFractionBytes = if (preCacheBytes > 0L && clampedFraction > 0.0) {
            ceil(preCacheBytes.toDouble() * clampedFraction).toLong()
        } else {
            0L
        }
        val requiredCacheDropBytes = maxOf(minCacheDropBytes, requiredFractionBytes)

        if (requireCacheResidencyDrop && cacheDelta < requiredCacheDropBytes) {
            val actualDropPct = if (preCacheBytes > 0L) {
                (cacheDelta.toDouble() * 100.0) / preCacheBytes.toDouble()
            } else {
                0.0
            }
            violations += "$stageName: active cache residency did not decrease enough " +
                "(pre=${preCacheBytes}B, post=${postTrimSample.totalTrackedCacheBytes}B, " +
                "dropped=${cacheDelta}B / ${actualDropPct.roundToLong()}%, " +
                "required>=${requiredCacheDropBytes}B / ${(clampedFraction * 100.0).roundToLong()}%)"
        }
        val isSoftwareGl = preTrimSample.graphicsPssKb == 0 && postTrimSample.graphicsPssKb == 0
        val graphicsPssEvaluationMode = if (isSoftwareGl) {
            EVALUATION_MODE_SOFTWARE_GL_FALLBACK
        } else {
            EVALUATION_MODE_REAL_GRAPHICS_PSS
        }
        var usedSoftwareGlFallback = false
        if (requireNativeOrGraphicsPssDrop) {
            val nativeDropped = postTrimSample.nativePssKb < preTrimSample.nativePssKb
            val graphicsDropped = postTrimSample.graphicsPssKb < preTrimSample.graphicsPssKb
            val combinedDropped = nativeGraphicsDelta > 0
            val hasEvictableCache = preCacheBytes > 0L
            val softwareGlMinFraction = if (clampedFraction > 0.0) {
                clampedFraction
            } else {
                DEFAULT_BACKGROUND_MIN_CACHE_DROP_FRACTION
            }
            val softwareGlRequiredDropBytes = maxOf(
                minCacheDropBytes.coerceAtLeast(1L),
                ceil(preCacheBytes.toDouble() * softwareGlMinFraction).toLong(),
            )
            val gpuTexturesReclaimed = preTrimSample.gpuTextureBytes <= 0L ||
                postTrimSample.gpuTextureBytes < preTrimSample.gpuTextureBytes
            val gpuGeometryNonGrowing = postTrimSample.gpuGeometryBytes <= preTrimSample.gpuGeometryBytes
            val sharedPoolReclaimed = preTrimSample.sharedPoolBytes <= 0L ||
                postTrimSample.sharedPoolBytes < preTrimSample.sharedPoolBytes
            val proportionalCacheEvicted = hasEvictableCache &&
                cacheDelta >= softwareGlRequiredDropBytes &&
                gpuTexturesReclaimed &&
                gpuGeometryNonGrowing &&
                sharedPoolReclaimed
            val nativeJitterWithinTolerance = (postTrimSample.nativePssKb - preTrimSample.nativePssKb) <=
                SOFTWARE_GL_NATIVE_JITTER_TOLERANCE_KB
            val softwareGlFallbackMatched = isSoftwareGl &&
                proportionalCacheEvicted &&
                totalDelta > 0 &&
                nativeJitterWithinTolerance
            val softwareGlReclaimed = allowSoftwareGlFallback && softwareGlFallbackMatched
            usedSoftwareGlFallback = !nativeDropped && !graphicsDropped && !combinedDropped && softwareGlFallbackMatched
            if (!allowSoftwareGlFallback && isSoftwareGl) {
                violations += "$stageName: real graphics PSS measurement required on physical hardware " +
                    "(pre graphics=${preTrimSample.graphicsPssKb}KB, post graphics=${postTrimSample.graphicsPssKb}KB; " +
                    "software GL fallback disallowed)"
            }
            if (!nativeDropped && !graphicsDropped && !combinedDropped && !softwareGlReclaimed) {
                violations += "$stageName: graphics/native PSS did not decrease " +
                    "(pre native=${preTrimSample.nativePssKb}KB graphics=${preTrimSample.graphicsPssKb}KB total=${preTrimSample.totalPssKb}KB, " +
                    "post native=${postTrimSample.nativePssKb}KB graphics=${postTrimSample.graphicsPssKb}KB total=${postTrimSample.totalPssKb}KB, " +
                    "cacheDelta=${cacheDelta}B)"
            }
        }

        return MemoryTrimEvaluation(
            stageName = stageName,
            passed = violations.isEmpty(),
            preTrimSample = preTrimSample,
            postTrimSample = postTrimSample,
            cacheResidencyDeltaBytes = cacheDelta,
            nativeAndGraphicsPssDeltaKb = nativeGraphicsDelta,
            totalPssDeltaKb = totalDelta,
            violations = violations,
            usedSoftwareGlFallback = usedSoftwareGlFallback,
            graphicsPssEvaluationMode = graphicsPssEvaluationMode,
        )
    }

    internal fun median(values: List<Long>): Long {
        if (values.isEmpty()) return 0L
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2L
        }
    }

    internal fun linearSlopeKbPerCycle(values: List<Double>): Double {
        val n = values.size
        if (n < 2) return 0.0
        val meanX = (n - 1) / 2.0
        val meanY = values.sum() / n.toDouble()
        var num = 0.0
        var den = 0.0
        for (i in 0 until n) {
            val dx = i.toDouble() - meanX
            val dy = values[i] - meanY
            num += dx * dy
            den += dx * dx
        }
        return if (den == 0.0) 0.0 else num / den
    }
}

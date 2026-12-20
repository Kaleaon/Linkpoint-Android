package app.linkpoint.viewer.diagnostics

import app.linkpoint.viewer.MemoryBudgetProfile
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Snapshot of Android process PSS metrics from `android.os.Debug.MemoryInfo`, all in KiB.
 */
data class PssMemorySample(
    val dalvikPssKb: Int,
    val nativePssKb: Int,
    val summaryGraphicsKb: Int,
    val totalPssKb: Int,
) {
    val nativePlusGraphicsKb: Int
        get() = nativePssKb + summaryGraphicsKb
}

/**
 * Snapshot of active CPU/shared-pool and GPU cache residency in the viewer.
 */
data class CacheResidencySample(
    val sharedTexturePoolBytes: Long,
    val sharedGeometryPoolBytes: Long,
    val gpuVramUsedMb: Int,
    val drawnObjects: Int = 0,
    val texturesPending: Int = 0,
    val meshesPending: Int = 0,
) {
    val totalResidentBytes: Long
        get() = sharedTexturePoolBytes + sharedGeometryPoolBytes + gpuVramUsedMb.toLong() * 1024L * 1024L
}

/**
 * Per-teleport PSS and cache residency sample collected after the region settles.
 */
data class TeleportCycleSample(
    val cycleIndex: Int,
    val regionIndex: Int,
    val regionName: String,
    val isWarmup: Boolean,
    val pss: PssMemorySample,
    val cache: CacheResidencySample,
    val texturesDecoded: Int = 0,
    val meshesDecoded: Int = 0,
)

/**
 * Before/after snapshot around `LinkpointApp.onTrimMemory` / `onLowMemory` dispatch.
 */
data class TrimReclamationSample(
    val levelsDispatched: List<String>,
    val beforePss: PssMemorySample,
    val afterPss: PssMemorySample,
    val beforeCache: CacheResidencySample,
    val afterCache: CacheResidencySample,
)

/**
 * Unified PSS ceilings and trend thresholds derived from [MemoryBudgetProfile].
 */
data class PssBudgetCeilings(
    val maxTotalPssKb: Long,
    val maxPostWarmupSlopeKbPerTeleport: Double,
    val maxWindowMedianGrowthKb: Long,
    val maxHeapBytes: Long,
    val totalDeviceRamBytes: Long,
    val totalJvmHeapCacheBytes: Long,
    val totalNativeStagingPoolBytes: Long,
    val gpuTextureBudgetBytes: Long,
    val totalGpuGeometryCacheBytes: Long,
)

/**
 * Result of evaluating post-warmup PSS plateau stability and budget ceilings.
 */
data class SoakPlateauEvaluation(
    val passed: Boolean,
    val postWarmupSampleCount: Int,
    val postWarmupSlopeKbPerTeleport: Double,
    val firstHalfMedianTotalPssKb: Long,
    val secondHalfMedianTotalPssKb: Long,
    val windowMedianGrowthKb: Long,
    val peakTotalPssKb: Long,
    val failureReasons: List<String>,
)

/**
 * Result of evaluating cache residency and PSS reclamation after memory trim callbacks.
 */
data class TrimReclamationEvaluation(
    val passed: Boolean,
    val cacheBytesDelta: Long,
    val gpuVramMbDelta: Int,
    val nativePssDeltaKb: Int,
    val summaryGraphicsDeltaKb: Int,
    val totalPssDeltaKb: Int,
    val failureReasons: List<String>,
)

/**
 * Full structured summary emitted by the multi-teleport PSS soak and trim instrumentation suite.
 */
data class TeleportPssSoakSummary(
    val backend: String,
    val totalTeleports: Int,
    val warmupTeleports: Int,
    val ceilings: PssBudgetCeilings,
    val samples: List<TeleportCycleSample>,
    val plateau: SoakPlateauEvaluation,
    val trimSample: TrimReclamationSample?,
    val trimEvaluation: TrimReclamationEvaluation?,
) {
    val passed: Boolean
        get() = plateau.passed && (trimEvaluation?.passed ?: true)

    fun toJson(): String = buildString {
        append("{\n")
        append("  \"backend\": \"").append(escapeJson(backend)).append("\",\n")
        append("  \"passed\": ").append(passed).append(",\n")
        append("  \"totalTeleports\": ").append(totalTeleports).append(",\n")
        append("  \"warmupTeleports\": ").append(warmupTeleports).append(",\n")
        append("  \"ceilings\": {\n")
        append("    \"maxTotalPssKb\": ").append(ceilings.maxTotalPssKb).append(",\n")
        append("    \"maxPostWarmupSlopeKbPerTeleport\": ")
            .append(formatDecimal(ceilings.maxPostWarmupSlopeKbPerTeleport)).append(",\n")
        append("    \"maxWindowMedianGrowthKb\": ").append(ceilings.maxWindowMedianGrowthKb).append(",\n")
        append("    \"maxHeapBytes\": ").append(ceilings.maxHeapBytes).append(",\n")
        append("    \"totalDeviceRamBytes\": ").append(ceilings.totalDeviceRamBytes).append(",\n")
        append("    \"totalJvmHeapCacheBytes\": ").append(ceilings.totalJvmHeapCacheBytes).append(",\n")
        append("    \"totalNativeStagingPoolBytes\": ").append(ceilings.totalNativeStagingPoolBytes).append(",\n")
        append("    \"gpuTextureBudgetBytes\": ").append(ceilings.gpuTextureBudgetBytes).append(",\n")
        append("    \"totalGpuGeometryCacheBytes\": ").append(ceilings.totalGpuGeometryCacheBytes).append("\n")
        append("  },\n")
        append("  \"plateau\": {\n")
        append("    \"passed\": ").append(plateau.passed).append(",\n")
        append("    \"postWarmupSampleCount\": ").append(plateau.postWarmupSampleCount).append(",\n")
        append("    \"postWarmupSlopeKbPerTeleport\": ")
            .append(formatDecimal(plateau.postWarmupSlopeKbPerTeleport)).append(",\n")
        append("    \"firstHalfMedianTotalPssKb\": ").append(plateau.firstHalfMedianTotalPssKb).append(",\n")
        append("    \"secondHalfMedianTotalPssKb\": ").append(plateau.secondHalfMedianTotalPssKb).append(",\n")
        append("    \"windowMedianGrowthKb\": ").append(plateau.windowMedianGrowthKb).append(",\n")
        append("    \"peakTotalPssKb\": ").append(plateau.peakTotalPssKb).append(",\n")
        append("    \"failureReasons\": ").append(jsonStringArray(plateau.failureReasons)).append("\n")
        append("  },\n")
        append("  \"samples\": [\n")
        samples.forEachIndexed { idx, s ->
            append("    {\n")
            append("      \"cycleIndex\": ").append(s.cycleIndex).append(",\n")
            append("      \"regionIndex\": ").append(s.regionIndex).append(",\n")
            append("      \"regionName\": \"").append(escapeJson(s.regionName)).append("\",\n")
            append("      \"isWarmup\": ").append(s.isWarmup).append(",\n")
            append("      \"dalvikPssKb\": ").append(s.pss.dalvikPssKb).append(",\n")
            append("      \"nativePssKb\": ").append(s.pss.nativePssKb).append(",\n")
            append("      \"summaryGraphicsKb\": ").append(s.pss.summaryGraphicsKb).append(",\n")
            append("      \"totalPssKb\": ").append(s.pss.totalPssKb).append(",\n")
            append("      \"sharedTexturePoolBytes\": ").append(s.cache.sharedTexturePoolBytes).append(",\n")
            append("      \"sharedGeometryPoolBytes\": ").append(s.cache.sharedGeometryPoolBytes).append(",\n")
            append("      \"gpuVramUsedMb\": ").append(s.cache.gpuVramUsedMb).append(",\n")
            append("      \"drawnObjects\": ").append(s.cache.drawnObjects).append(",\n")
            append("      \"texturesDecoded\": ").append(s.texturesDecoded).append(",\n")
            append("      \"meshesDecoded\": ").append(s.meshesDecoded).append("\n")
            append("    }")
            if (idx < samples.lastIndex) append(",")
            append("\n")
        }
        append("  ],\n")
        if (trimSample != null && trimEvaluation != null) {
            append("  \"trim\": {\n")
            append("    \"passed\": ").append(trimEvaluation.passed).append(",\n")
            append("    \"levelsDispatched\": ").append(jsonStringArray(trimSample.levelsDispatched)).append(",\n")
            append("    \"beforePss\": ").append(pssToJson(trimSample.beforePss)).append(",\n")
            append("    \"afterPss\": ").append(pssToJson(trimSample.afterPss)).append(",\n")
            append("    \"beforeCacheResidentBytes\": ").append(trimSample.beforeCache.totalResidentBytes).append(",\n")
            append("    \"afterCacheResidentBytes\": ").append(trimSample.afterCache.totalResidentBytes).append(",\n")
            append("    \"cacheBytesDelta\": ").append(trimEvaluation.cacheBytesDelta).append(",\n")
            append("    \"gpuVramMbDelta\": ").append(trimEvaluation.gpuVramMbDelta).append(",\n")
            append("    \"nativePssDeltaKb\": ").append(trimEvaluation.nativePssDeltaKb).append(",\n")
            append("    \"summaryGraphicsDeltaKb\": ").append(trimEvaluation.summaryGraphicsDeltaKb).append(",\n")
            append("    \"totalPssDeltaKb\": ").append(trimEvaluation.totalPssDeltaKb).append(",\n")
            append("    \"failureReasons\": ").append(jsonStringArray(trimEvaluation.failureReasons)).append("\n")
            append("  }\n")
        } else {
            append("  \"trim\": null\n")
        }
        append("}")
    }
}

object TeleportPssSoakEvaluator {
    /** Fixed runtime/driver overhead allowance for ART, Compose, Filament, and SwiftShader (256 MiB). */
    const val RUNTIME_DRIVER_BASELINE_KB: Long = 256L * 1024L

    /** Default maximum allowable post-warmup linear PSS slope (KiB per teleport). */
    const val DEFAULT_MAX_SLOPE_KB_PER_TELEPORT: Double = 4_096.0

    /** Default maximum allowable growth between first-half and second-half post-warmup medians (KiB). */
    const val DEFAULT_MAX_WINDOW_MEDIAN_GROWTH_KB: Long = 32_768L

    /**
     * Bounded native-heap / Scudo / ART allocator jitter tolerance (KiB) on software GLES
     * (`summaryGraphicsKb == 0`) when caches and total PSS demonstrably drop.
     */
    const val SOFTWARE_GL_NATIVE_JITTER_TOLERANCE_KB: Int = 4_096

    /**
     * Derive unified PSS ceilings from [profile].
     *
     * The unified ceiling sums the profile's JVM heap cache budget, native staging pool budget,
     * GPU texture budget, and GPU geometry cache budget plus [RUNTIME_DRIVER_BASELINE_KB] for
     * ART, Compose, and SwiftShader driver allocations.
     */
    fun deriveBudgetCeilings(
        profile: MemoryBudgetProfile,
        maxSlopeKbPerTeleport: Double = DEFAULT_MAX_SLOPE_KB_PER_TELEPORT,
        maxWindowMedianGrowthKb: Long = DEFAULT_MAX_WINDOW_MEDIAN_GROWTH_KB,
    ): PssBudgetCeilings {
        val unifiedBudgetBytes = profile.totalJvmHeapCacheBytes +
            profile.totalNativeStagingPoolBytes +
            profile.gpuTextureBudgetBytes +
            profile.totalGpuGeometryCacheBytes
        val maxTotalPssKb = (unifiedBudgetBytes / 1024L) + RUNTIME_DRIVER_BASELINE_KB
        return PssBudgetCeilings(
            maxTotalPssKb = maxTotalPssKb,
            maxPostWarmupSlopeKbPerTeleport = maxSlopeKbPerTeleport,
            maxWindowMedianGrowthKb = maxWindowMedianGrowthKb,
            maxHeapBytes = profile.maxHeapBytes,
            totalDeviceRamBytes = profile.totalDeviceRamBytes,
            totalJvmHeapCacheBytes = profile.totalJvmHeapCacheBytes,
            totalNativeStagingPoolBytes = profile.totalNativeStagingPoolBytes,
            gpuTextureBudgetBytes = profile.gpuTextureBudgetBytes,
            totalGpuGeometryCacheBytes = profile.totalGpuGeometryCacheBytes,
        )
    }

    /**
     * Evaluate post-warmup PSS stability using ordinary least-squares slope, windowed median
     * comparison, and peak ceiling checks.
     */
    fun evaluateSoakPlateau(
        samples: List<TeleportCycleSample>,
        ceilings: PssBudgetCeilings,
    ): SoakPlateauEvaluation {
        val postWarmup = samples.filterNot { it.isWarmup }
        val failures = ArrayList<String>()
        if (postWarmup.size < 4) {
            failures += "Expected at least 4 post-warmup samples, got ${postWarmup.size}"
            return SoakPlateauEvaluation(
                passed = false,
                postWarmupSampleCount = postWarmup.size,
                postWarmupSlopeKbPerTeleport = 0.0,
                firstHalfMedianTotalPssKb = 0L,
                secondHalfMedianTotalPssKb = 0L,
                windowMedianGrowthKb = 0L,
                peakTotalPssKb = postWarmup.maxOfOrNull { it.pss.totalPssKb.toLong() } ?: 0L,
                failureReasons = failures,
            )
        }

        val totals = postWarmup.map { it.pss.totalPssKb.toLong() }
        val slope = ordinaryLeastSquaresSlope(totals)
        val mid = totals.size / 2
        val firstHalfMedian = median(totals.subList(0, mid))
        val secondHalfMedian = median(totals.subList(mid, totals.size))
        val windowGrowth = secondHalfMedian - firstHalfMedian
        val peak = totals.max()

        if (peak > ceilings.maxTotalPssKb) {
            failures += "Peak post-warmup totalPss ($peak KiB) exceeded budget ceiling (${ceilings.maxTotalPssKb} KiB)"
        }
        if (slope > ceilings.maxPostWarmupSlopeKbPerTeleport) {
            failures += "Post-warmup totalPss slope (${formatDecimal(slope)} KiB/teleport) exceeded " +
                "ceiling (${formatDecimal(ceilings.maxPostWarmupSlopeKbPerTeleport)} KiB/teleport)"
        }
        if (windowGrowth > ceilings.maxWindowMedianGrowthKb) {
            failures += "Post-warmup median PSS grew by $windowGrowth KiB " +
                "(firstHalf=$firstHalfMedian KiB -> secondHalf=$secondHalfMedian KiB), " +
                "exceeding limit ${ceilings.maxWindowMedianGrowthKb} KiB"
        }

        return SoakPlateauEvaluation(
            passed = failures.isEmpty(),
            postWarmupSampleCount = postWarmup.size,
            postWarmupSlopeKbPerTeleport = slope,
            firstHalfMedianTotalPssKb = firstHalfMedian,
            secondHalfMedianTotalPssKb = secondHalfMedian,
            windowMedianGrowthKb = windowGrowth,
            peakTotalPssKb = peak,
            failureReasons = failures,
        )
    }

    /**
     * Evaluate whether memory trim callbacks measurably reduced active cache residency and
     * graphics or native PSS.
     */
    fun evaluateTrimReclamation(
        beforePss: PssMemorySample,
        afterPss: PssMemorySample,
        beforeCache: CacheResidencySample,
        afterCache: CacheResidencySample,
    ): TrimReclamationEvaluation {
        val cacheBytesDelta = afterCache.totalResidentBytes - beforeCache.totalResidentBytes
        val vramMbDelta = afterCache.gpuVramUsedMb - beforeCache.gpuVramUsedMb
        val nativeDeltaKb = afterPss.nativePssKb - beforePss.nativePssKb
        val graphicsDeltaKb = afterPss.summaryGraphicsKb - beforePss.summaryGraphicsKb
        val totalDeltaKb = afterPss.totalPssKb - beforePss.totalPssKb

        val failures = ArrayList<String>()
        val cacheDropped = cacheBytesDelta < 0L || vramMbDelta < 0
        if (!cacheDropped) {
            failures += "Active cache residency did not decrease after trim " +
                "(before=${beforeCache.totalResidentBytes} B, after=${afterCache.totalResidentBytes} B, " +
                "vramBefore=${beforeCache.gpuVramUsedMb} MiB, vramAfter=${afterCache.gpuVramUsedMb} MiB)"
        }
        val graphicsOrNativeDropped = graphicsDeltaKb < 0 || nativeDeltaKb < 0
        val isSoftwareGl = beforePss.summaryGraphicsKb == 0 && afterPss.summaryGraphicsKb == 0
        val sharedPoolReclaimed = (beforeCache.sharedTexturePoolBytes <= 0L || afterCache.sharedTexturePoolBytes < beforeCache.sharedTexturePoolBytes) &&
            (beforeCache.sharedGeometryPoolBytes <= 0L || afterCache.sharedGeometryPoolBytes < beforeCache.sharedGeometryPoolBytes)
        val vramReclaimed = beforeCache.gpuVramUsedMb <= 0 || afterCache.gpuVramUsedMb < beforeCache.gpuVramUsedMb
        val softwareGlReclaimed = isSoftwareGl &&
            cacheDropped &&
            sharedPoolReclaimed &&
            vramReclaimed &&
            totalDeltaKb < 0 &&
            nativeDeltaKb <= SOFTWARE_GL_NATIVE_JITTER_TOLERANCE_KB
        if (!graphicsOrNativeDropped && !softwareGlReclaimed) {
            failures += "Neither summary.graphics nor nativePss decreased after trim " +
                "(native: ${beforePss.nativePssKb} -> ${afterPss.nativePssKb} KiB, " +
                "graphics: ${beforePss.summaryGraphicsKb} -> ${afterPss.summaryGraphicsKb} KiB, " +
                "total: ${beforePss.totalPssKb} -> ${afterPss.totalPssKb} KiB)"
        }

        return TrimReclamationEvaluation(
            passed = failures.isEmpty(),
            cacheBytesDelta = cacheBytesDelta,
            gpuVramMbDelta = vramMbDelta,
            nativePssDeltaKb = nativeDeltaKb,
            summaryGraphicsDeltaKb = graphicsDeltaKb,
            totalPssDeltaKb = totalDeltaKb,
            failureReasons = failures,
        )
    }

    /** Ordinary least-squares linear regression slope for equally spaced samples `(0, y0), (1, y1), ...`. */
    internal fun ordinaryLeastSquaresSlope(values: List<Long>): Double {
        val n = values.size
        if (n < 2) return 0.0
        val meanX = (n - 1).toDouble() / 2.0
        var meanY = 0.0
        for (v in values) meanY += v.toDouble()
        meanY /= n.toDouble()

        var num = 0.0
        var den = 0.0
        for (i in 0 until n) {
            val dx = i.toDouble() - meanX
            val dy = values[i].toDouble() - meanY
            num += dx * dy
            den += dx * dx
        }
        return if (den == 0.0) 0.0 else num / den
    }

    internal fun median(values: List<Long>): Long {
        require(values.isNotEmpty()) { "median requires a non-empty list" }
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            ((sorted[mid - 1] + sorted[mid]) / 2.0).roundToLong()
        }
    }
}

private fun formatDecimal(value: Double): String = String.format(Locale.ROOT, "%.2f", value)

private fun escapeJson(value: String): String = buildString(value.length) {
    for (ch in value) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(ch)
        }
    }
}

private fun jsonStringArray(items: List<String>): String = items.joinToString(prefix = "[", postfix = "]", separator = ", ") { "\"${escapeJson(it)}\"" }

private fun pssToJson(pss: PssMemorySample): String = "{\"dalvikPssKb\": ${pss.dalvikPssKb}, \"nativePssKb\": ${pss.nativePssKb}, " +
    "\"summaryGraphicsKb\": ${pss.summaryGraphicsKb}, \"totalPssKb\": ${pss.totalPssKb}}"

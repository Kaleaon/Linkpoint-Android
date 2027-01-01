package app.linkpoint.viewer

/**
 * Pure-Kotlin configuration, local-ID stride sizing, and outcome evaluation for the
 * physical-device live-sensor sustained thermal soak path in
 * `ThermalStabilityInstrumentationTest`.
 *
 * Kept in `:world` test fixtures so both `:app` instrumentation tests and `:world`
 * JVM unit tests exercise the exact same parsing, stride, and validation rules.
 */
object LiveThermalSoakConfig {
    const val ARG_ENABLE_LIVE_THERMAL_SOAK: String = "linkpoint.enableLiveThermalSoak"
    const val ARG_LIVE_THERMAL_SOAK_DURATION_SECONDS: String = "linkpoint.liveThermalSoakDurationSeconds"
    const val ARG_LIVE_THERMAL_SOAK_TELEPORT_INTERVAL_SECONDS: String =
        "linkpoint.liveThermalSoakTeleportIntervalSeconds"
    const val ARG_LIVE_THERMAL_SOAK_SAMPLE_INTERVAL_MS: String = "linkpoint.liveThermalSoakSampleIntervalMs"

    const val DEFAULT_DURATION_SECONDS: Int = 180
    const val MIN_DURATION_SECONDS: Int = 30
    const val MAX_DURATION_SECONDS: Int = 600

    const val DEFAULT_TELEPORT_INTERVAL_SECONDS: Int = 45
    const val MIN_TELEPORT_INTERVAL_SECONDS: Int = 15
    const val MAX_TELEPORT_INTERVAL_SECONDS: Int = 180

    const val DEFAULT_SAMPLE_INTERVAL_MS: Long = 1_000L
    const val MIN_SAMPLE_INTERVAL_MS: Long = 250L
    const val MAX_SAMPLE_INTERVAL_MS: Long = 5_000L

    const val DEFAULT_REGION_COUNT: Int = 8
    const val DEFAULT_TEXTURE_SIZE_PX: Int = 256
    const val DEFAULT_HIGH_RES_TEXTURE_SIZE_PX: Int = 512
    const val DEFAULT_PRIM_TEXTURES_PER_REGION: Int = 18
    const val DEFAULT_MESHES_PER_REGION: Int = 40
    const val DEFAULT_EXTRA_AVATARS_PER_REGION: Int = 0
    const val DEFAULT_TOTAL_PRIMS_PER_REGION: Int = 160
    const val DEFAULT_LINKSET_COUNT: Int = 20
    const val DEFAULT_PRIMS_PER_LINKSET: Int = 3
    const val DEFAULT_SCULPT_COUNT: Int = 20
    const val DEFAULT_MAX_PACING_RATIO: Float = 2.00f
    const val DEFAULT_MAX_PEAK_PACING_RATIO: Float = 2.50f
    const val DEFAULT_MAX_JANK_PERCENT: Float = 25.0f
    const val DEFAULT_MAX_P95_FRAME_TIME_MS: Float = 55.0f
    const val DEFAULT_MAX_P99_FRAME_TIME_MS: Float = 85.0f
    const val DEFAULT_MIN_REQUIRED_TELEPORTS: Int = 1
    const val DEFAULT_MIN_LOCAL_ID_STRIDE: Long = 64L
    const val FIXED_REGION_OBJECTS_ABOVE_BASE: Long = 1L
    const val OBJECTS_PER_EXTRA_AVATAR: Long = 2L
    const val MIN_REQUIRED_SAMPLES: Int = 10

    private val VALID_BUDGET_TIERS: Set<String> = setOf("FULL", "BALANCED", "CONSERVE")
    private val VALID_THERMAL_PRESSURES: Set<String> = setOf("NONE", "ELEVATED", "THROTTLING")
    private val VALID_HEADROOM_TIERS: Set<String> = setOf("NORMAL", "PRE_THROTTLE", "THROTTLED")

    data class Spec(
        val enabled: Boolean,
        val durationSeconds: Int,
        val teleportIntervalSeconds: Int,
        val sampleIntervalMs: Long,
        val regionCount: Int = DEFAULT_REGION_COUNT,
        val textureSizePx: Int = DEFAULT_TEXTURE_SIZE_PX,
        val primTexturesPerRegion: Int = DEFAULT_PRIM_TEXTURES_PER_REGION,
        val meshesPerRegion: Int = DEFAULT_MESHES_PER_REGION,
        val extraAvatarsPerRegion: Int = DEFAULT_EXTRA_AVATARS_PER_REGION,
        val maxAllowedPacingRatio: Float = DEFAULT_MAX_PACING_RATIO,
        val maxPeakPacingRatio: Float = DEFAULT_MAX_PEAK_PACING_RATIO,
        val maxJankPercent: Float = DEFAULT_MAX_JANK_PERCENT,
        val maxP95FrameTimeMs: Float = DEFAULT_MAX_P95_FRAME_TIME_MS,
        val maxP99FrameTimeMs: Float = DEFAULT_MAX_P99_FRAME_TIME_MS,
        val minRequiredTeleports: Int = DEFAULT_MIN_REQUIRED_TELEPORTS,
    ) {
        val durationMs: Long
            get() = durationSeconds.toLong() * 1_000L

        val teleportIntervalMs: Long
            get() = teleportIntervalSeconds.toLong() * 1_000L

        val maxAllowedOscillations: Int
            get() = maxOf(6, (durationSeconds / 30) * 2)
    }

    fun parseBooleanArg(rawValue: String?): Boolean = rawValue?.trim().equals("true", ignoreCase = true)

    fun resolve(
        enableRaw: String?,
        durationSecondsRaw: String? = null,
        teleportIntervalSecondsRaw: String? = null,
        sampleIntervalMsRaw: String? = null,
    ): Spec {
        val enabled = parseBooleanArg(enableRaw)
        val durationSeconds = durationSecondsRaw
            ?.trim()
            ?.toIntOrNull()
            ?.coerceIn(MIN_DURATION_SECONDS, MAX_DURATION_SECONDS)
            ?: DEFAULT_DURATION_SECONDS
        val teleportIntervalSeconds = teleportIntervalSecondsRaw
            ?.trim()
            ?.toIntOrNull()
            ?.coerceIn(MIN_TELEPORT_INTERVAL_SECONDS, MAX_TELEPORT_INTERVAL_SECONDS)
            ?: DEFAULT_TELEPORT_INTERVAL_SECONDS
        val sampleIntervalMs = sampleIntervalMsRaw
            ?.trim()
            ?.toLongOrNull()
            ?.coerceIn(MIN_SAMPLE_INTERVAL_MS, MAX_SAMPLE_INTERVAL_MS)
            ?: DEFAULT_SAMPLE_INTERVAL_MS
        return Spec(
            enabled = enabled,
            durationSeconds = durationSeconds,
            teleportIntervalSeconds = teleportIntervalSeconds,
            sampleIntervalMs = sampleIntervalMs,
        )
    }

    /**
     * Computes a collision-free per-region local-ID stride for `AndroidLoopbackMultiRegionGrid`.
     *
     * Accounts for prims, meshes, linkset children, sculpts, animesh objects, fixed per-region
     * objects, and 2 objects (`PCode.AVATAR` + rigged attachment) per extra remote avatar above
     * `localIdBase`.
     */
    fun computeRegionLocalIdStride(
        primTexturesPerRegion: Int,
        meshesPerRegion: Int,
        extraAvatarsPerRegion: Int,
        animeshPerRegion: Int = 0,
        linksetChildrenPerRegion: Int = 0,
        sculptsPerRegion: Int = 0,
        minStride: Long = DEFAULT_MIN_LOCAL_ID_STRIDE,
    ): Long {
        val safePrims = primTexturesPerRegion.coerceAtLeast(1).toLong()
        val safeMeshes = meshesPerRegion.coerceAtLeast(1).toLong()
        val safeAnimesh = animeshPerRegion.coerceAtLeast(0).toLong()
        val safeLinksetChildren = linksetChildrenPerRegion.coerceAtLeast(0).toLong()
        val safeSculpts = sculptsPerRegion.coerceAtLeast(0).toLong()
        val safeAvatars = extraAvatarsPerRegion.coerceAtLeast(0).toLong()
        val requiredSlots = safePrims + safeMeshes + safeAnimesh + safeLinksetChildren + safeSculpts +
            FIXED_REGION_OBJECTS_ABOVE_BASE + (safeAvatars * OBJECTS_PER_EXTRA_AVATAR)
        val safeMin = minStride.coerceAtLeast(1L)
        if (requiredSlots <= safeMin) return safeMin
        val alignment = 16L
        return ((requiredSlots + alignment - 1L) / alignment) * alignment
    }

    /**
     * Computes a collision-free per-region local-ID stride from canonical tier totals
     * (`totalPrimCount`, which already includes root prims, linkset children, meshes, and sculpts,
     * plus `remoteAvatarCount * 2` for remote avatars and their rigged BoM attachments).
     */
    fun computeCanonicalRegionLocalIdStride(
        totalPrimsPerRegion: Int,
        remoteAvatarsPerRegion: Int,
        minStride: Long = DEFAULT_MIN_LOCAL_ID_STRIDE,
    ): Long {
        val requiredSlots = totalPrimsPerRegion.coerceAtLeast(1).toLong() +
            (remoteAvatarsPerRegion.coerceAtLeast(0).toLong() * OBJECTS_PER_EXTRA_AVATAR)
        val safeMin = minStride.coerceAtLeast(1L)
        if (requiredSlots <= safeMin) return safeMin
        val alignment = 16L
        return ((requiredSlots + alignment - 1L) / alignment) * alignment
    }

    /**
     * Evaluates a completed live-sensor thermal soak run.
     *
     * Does NOT require a forced `CONSERVE` transition (a cool physical lab device may stay
     * nominal during a 3-4 minute soak) and accepts `null` thermal headroom when a device's
     * `PowerManager.getThermalHeadroom` returns `NaN`/unavailable, as long as OS thermal
     * status (`>= 0`) and live frame telemetry remain valid and bounded.
     */
    fun evaluateLiveSoakOutcome(
        backendName: String,
        thermalOverrideActive: Boolean,
        sampleCount: Int,
        minRequiredSamples: Int = MIN_REQUIRED_SAMPLES,
        observedBudgetTiers: Collection<String>,
        observedThermalPressures: Collection<String>,
        observedHeadroomTiers: Collection<String>,
        invalidHeadroomCount: Int,
        maxOsThermalStatus: Int,
        finalEmaFrameTimeMs: Float,
        maxEmaFrameTimeMs: Float,
        targetFrameTimeMs: Float,
        maxAllowedPacingRatio: Float,
        maxPeakPacingRatio: Float = DEFAULT_MAX_PEAK_PACING_RATIO,
        teleportsCompleted: Int = DEFAULT_MIN_REQUIRED_TELEPORTS,
        minRequiredTeleports: Int = DEFAULT_MIN_REQUIRED_TELEPORTS,
        jankPercent: Float = 0f,
        maxJankPercent: Float = DEFAULT_MAX_JANK_PERCENT,
        p95Ms: Float = 0f,
        maxP95FrameTimeMs: Float = DEFAULT_MAX_P95_FRAME_TIME_MS,
        p99Ms: Float = 0f,
        maxP99FrameTimeMs: Float = DEFAULT_MAX_P99_FRAME_TIME_MS,
        oscillationCount: Int,
        maxAllowedOscillations: Int,
        baselineCaptureMode: Boolean = false,
    ): BaselineCaptureGate.Decision {
        val violations = ArrayList<String>()
        if (thermalOverrideActive) {
            violations += "[$backendName] Live thermal soak must keep thermalOverrideActive=false"
        }
        if (sampleCount < minRequiredSamples) {
            violations += "[$backendName] Live thermal soak recorded only $sampleCount samples (min=$minRequiredSamples)"
        }
        if (minRequiredTeleports < 0) {
            violations += "[$backendName] Invalid minRequiredTeleports=$minRequiredTeleports"
        } else if (teleportsCompleted < minRequiredTeleports) {
            violations += "[$backendName] Live thermal soak completed only $teleportsCompleted teleport(s) " +
                "(min=$minRequiredTeleports)"
        }
        if (maxOsThermalStatus < 0) {
            violations += "[$backendName] Invalid OS thermal status $maxOsThermalStatus"
        }
        if (invalidHeadroomCount > 0) {
            violations += "[$backendName] Recorded $invalidHeadroomCount non-finite or negative thermal headroom sample(s)"
        }
        val badTiers = observedBudgetTiers.filter { it !in VALID_BUDGET_TIERS }
        if (observedBudgetTiers.isEmpty() || badTiers.isNotEmpty()) {
            violations += "[$backendName] Invalid observed budget tiers: $observedBudgetTiers"
        }
        val badPressures = observedThermalPressures.filter { it !in VALID_THERMAL_PRESSURES }
        if (observedThermalPressures.isEmpty() || badPressures.isNotEmpty()) {
            violations += "[$backendName] Invalid observed thermal pressures: $observedThermalPressures"
        }
        val badHeadroomTiers = observedHeadroomTiers.filter { it !in VALID_HEADROOM_TIERS }
        if (observedHeadroomTiers.isEmpty() || badHeadroomTiers.isNotEmpty()) {
            violations += "[$backendName] Invalid observed thermal headroom tiers: $observedHeadroomTiers"
        }
        if (!finalEmaFrameTimeMs.isFinite() || finalEmaFrameTimeMs <= 0f) {
            violations += "[$backendName] Invalid finalEmaFrameTimeMs=$finalEmaFrameTimeMs"
        }
        if (!maxEmaFrameTimeMs.isFinite() || maxEmaFrameTimeMs < finalEmaFrameTimeMs) {
            violations += "[$backendName] Invalid maxEmaFrameTimeMs=$maxEmaFrameTimeMs (final=$finalEmaFrameTimeMs)"
        }
        if (!targetFrameTimeMs.isFinite() || targetFrameTimeMs <= 0f) {
            violations += "[$backendName] Invalid targetFrameTimeMs=$targetFrameTimeMs"
        } else {
            if (finalEmaFrameTimeMs.isFinite() && finalEmaFrameTimeMs > 0f) {
                val pacingRatio = finalEmaFrameTimeMs / targetFrameTimeMs
                if (pacingRatio > maxAllowedPacingRatio) {
                    violations += "[$backendName] Live soak pacing ratio $pacingRatio exceeded limit $maxAllowedPacingRatio " +
                        "(finalEma=${finalEmaFrameTimeMs}ms, target=${targetFrameTimeMs}ms)"
                }
            }
            if (!maxPeakPacingRatio.isFinite() || maxPeakPacingRatio <= 0f) {
                violations += "[$backendName] Invalid maxPeakPacingRatio=$maxPeakPacingRatio"
            } else if (maxEmaFrameTimeMs.isFinite() && maxEmaFrameTimeMs > 0f) {
                val peakPacingRatio = maxEmaFrameTimeMs / targetFrameTimeMs
                if (peakPacingRatio > maxPeakPacingRatio) {
                    violations += "[$backendName] Live soak peak pacing ratio $peakPacingRatio exceeded limit " +
                        "$maxPeakPacingRatio (maxEma=${maxEmaFrameTimeMs}ms, target=${targetFrameTimeMs}ms)"
                }
            }
        }
        if (!jankPercent.isFinite() || jankPercent < 0f || jankPercent > 100f) {
            violations += "[$backendName] Invalid jankPercent=$jankPercent"
        } else if (!maxJankPercent.isFinite() || maxJankPercent < 0f || maxJankPercent > 100f) {
            violations += "[$backendName] Invalid maxJankPercent=$maxJankPercent"
        } else if (jankPercent > maxJankPercent) {
            violations += "[$backendName] Live soak jankPercent $jankPercent% exceeded limit $maxJankPercent%"
        }
        if (!p95Ms.isFinite() || p95Ms < 0f) {
            violations += "[$backendName] Invalid p95Ms=$p95Ms"
        } else if (!maxP95FrameTimeMs.isFinite() || maxP95FrameTimeMs <= 0f) {
            violations += "[$backendName] Invalid maxP95FrameTimeMs=$maxP95FrameTimeMs"
        } else if (p95Ms > maxP95FrameTimeMs) {
            violations += "[$backendName] Live soak p95Ms ${p95Ms}ms exceeded limit ${maxP95FrameTimeMs}ms"
        }
        if (!p99Ms.isFinite() || p99Ms < 0f) {
            violations += "[$backendName] Invalid p99Ms=$p99Ms"
        } else if (!maxP99FrameTimeMs.isFinite() || maxP99FrameTimeMs <= 0f) {
            violations += "[$backendName] Invalid maxP99FrameTimeMs=$maxP99FrameTimeMs"
        } else if (p99Ms > maxP99FrameTimeMs) {
            violations += "[$backendName] Live soak p99Ms ${p99Ms}ms exceeded limit ${maxP99FrameTimeMs}ms"
        }
        if (oscillationCount < 0 || oscillationCount > maxAllowedOscillations) {
            violations += "[$backendName] Live soak tier oscillation count $oscillationCount exceeded max $maxAllowedOscillations"
        }
        val passed = violations.isEmpty()
        return BaselineCaptureGate.Decision(
            passed = passed,
            violations = violations,
            shouldFailTest = !passed && !baselineCaptureMode,
        )
    }
}

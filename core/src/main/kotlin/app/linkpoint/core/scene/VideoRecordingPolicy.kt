package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier

/**
 * Pure-JVM resolution ceiling mirror for viewport video recording.
 */
enum class VideoRecordingResolutionCap(
    val width: Int,
    val height: Int,
    val defaultBitrateBps: Int,
) {
    HD_720P(
        width = 1280,
        height = 720,
        defaultBitrateBps = 6_000_000,
    ),
    FHD_1080P(
        width = 1920,
        height = 1080,
        defaultBitrateBps = 12_000_000,
    ),
}

/**
 * Pure-JVM mirror of graded thermal pressure for video recording policy decisions.
 */
enum class VideoThermalLevel {
    NONE,
    ELEVATED,
    THROTTLING,
}

/**
 * Pure-JVM mirror of adaptive frame governor budget tiers for video recording policy decisions.
 */
enum class VideoBudgetTier {
    FULL,
    BALANCED,
    CONSERVE,
}

/**
 * Deterministic reason why viewport video recording is blocked by [VideoRecordingPolicy].
 *
 * [statusMessage] is non-UI diagnostic English text for logs and pure-JVM diagnostics only;
 * UI surfaces in `:app` must resolve localized labels via `VideoPolicyBlockReason.labelRes()`.
 */
enum class VideoPolicyBlockReason(
    /** Non-UI diagnostic text; UI surfaces must localize via `VideoPolicyBlockReason.labelRes()`. */
    val statusMessage: String,
) {
    CONSTRAINED_DEVICE("Video recording is disabled on constrained devices"),
    LOW_GRAPHICS_PRESET("Video recording is disabled on the Low graphics preset"),
    BATTERY_SAVER("Video recording is disabled while Battery Saver is active"),
    THERMAL_THROTTLING("Video recording is disabled while the device is thermally throttling"),
    CONSERVE_BUDGET("Video recording is disabled while the renderer is in Conserve mode"),
    GPU_OVERLOADED("Video recording is disabled while the GPU is overloaded"),
    INSUFFICIENT_STORAGE("Not enough free cache storage to start video recording"),
}

/**
 * Deterministic runtime trigger that stops an active viewport video recording session.
 */
enum class VideoPolicyStopTrigger {
    SEVERE_THERMAL,
    POWER_OR_THERMAL_POLICY,
    LOW_STORAGE,
    DURATION_LIMIT,
}

/**
 * Resolved viewport video recording policy decision for the current device, graphics preset,
 * power/thermal state, and adaptive governor tier.
 *
 * Pure-JVM model in `:core` with zero Android framework imports.
 */
data class VideoRecordingDecision(
    val allowed: Boolean,
    val blockReason: VideoPolicyBlockReason? = null,
    val maxResolution: VideoRecordingResolutionCap = VideoRecordingResolutionCap.HD_720P,
    val maxBitrateBps: Int = 0,
    val maxDurationMs: Long = 0L,
    val minFreeStorageBytes: Long = VideoRecordingPolicy.MIN_START_FREE_STORAGE_BYTES,
    val lowStorageStopFloorBytes: Long = VideoRecordingPolicy.MIN_ACTIVE_FREE_STORAGE_BYTES,
) {
    /** Clamp a requested resolution to [maxResolution]. */
    fun resolveResolution(requested: VideoRecordingResolutionCap): VideoRecordingResolutionCap = when {
        maxResolution == VideoRecordingResolutionCap.HD_720P &&
            requested == VideoRecordingResolutionCap.FHD_1080P -> VideoRecordingResolutionCap.HD_720P

        else -> requested
    }

    /** Resolve the effective encoder bitrate (bps) for [requestedResolution], clamped to [maxBitrateBps]. */
    fun resolveBitrateBps(requestedResolution: VideoRecordingResolutionCap): Int {
        if (!allowed || maxBitrateBps <= 0) return 0
        val effectiveRes = resolveResolution(requestedResolution)
        return minOf(effectiveRes.defaultBitrateBps, maxBitrateBps).coerceAtLeast(0)
    }
}

/**
 * Resolved viewport Instant Replay buffer policy decision for the current device, graphics
 * preset, power/thermal state, adaptive governor tier, and cache storage.
 *
 * Pure-JVM model in `:core` with zero Android framework imports.
 */
data class ReplayBufferDecision(
    val allowed: Boolean,
    val blockReason: VideoPolicyBlockReason? = null,
    val maxResolution: VideoRecordingResolutionCap = VideoRecordingResolutionCap.HD_720P,
    val maxBitrateBps: Int = 0,
    val maxBufferBytes: Long = 0L,
    val minWindowSeconds: Int = VideoRecordingPolicy.MIN_REPLAY_WINDOW_SECONDS,
    val maxWindowSeconds: Int = VideoRecordingPolicy.MAX_REPLAY_WINDOW_SECONDS,
    val defaultWindowSeconds: Int = VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS,
    val minFreeStorageBytes: Long = VideoRecordingPolicy.MIN_START_FREE_STORAGE_BYTES,
    val lowStorageStopFloorBytes: Long = VideoRecordingPolicy.MIN_ACTIVE_FREE_STORAGE_BYTES,
) {
    /** Clamp a requested resolution to [maxResolution]. */
    fun resolveResolution(requested: VideoRecordingResolutionCap): VideoRecordingResolutionCap = when {
        maxResolution == VideoRecordingResolutionCap.HD_720P &&
            requested == VideoRecordingResolutionCap.FHD_1080P -> VideoRecordingResolutionCap.HD_720P

        else -> requested
    }

    /** Resolve the effective encoder bitrate (bps) for [requestedResolution], clamped to [maxBitrateBps]. */
    fun resolveBitrateBps(requestedResolution: VideoRecordingResolutionCap): Int {
        if (!allowed || maxBitrateBps <= 0) return 0
        val effectiveRes = resolveResolution(requestedResolution)
        return minOf(effectiveRes.defaultBitrateBps, maxBitrateBps).coerceAtLeast(0)
    }

    /** Clamp a requested replay window duration into `[minWindowSeconds, maxWindowSeconds]`. */
    fun clampWindowSeconds(requestedSeconds: Int): Int = requestedSeconds.coerceIn(minWindowSeconds, maxWindowSeconds)
}

/**
 * Resolved low-duty-cycle time-lapse / sky hyperlapse recording policy decision.
 *
 * Unlike continuous real-time recording, this policy caps **encoded output duration** and
 * **temp file size** rather than capping wall-clock session time at 1 to 3 minutes, enabling
 * multi-minute or multi-hour interval captures within thermal and storage guardrails.
 *
 * Pure-JVM model in `:core` with zero Android framework imports.
 */
data class TimelapseRecordingDecision(
    val allowed: Boolean,
    val blockReason: VideoPolicyBlockReason? = null,
    val maxResolution: VideoRecordingResolutionCap = VideoRecordingResolutionCap.HD_720P,
    val maxBitrateBps: Int = 0,
    val maxEncodedOutputDurationMs: Long = 0L,
    val maxTempFileBytes: Long = 0L,
    val minFreeStorageBytes: Long = VideoRecordingPolicy.MIN_START_FREE_STORAGE_BYTES,
    val lowStorageStopFloorBytes: Long = VideoRecordingPolicy.MIN_ACTIVE_FREE_STORAGE_BYTES,
) {
    /** Clamp a requested resolution to [maxResolution]. */
    fun resolveResolution(requested: VideoRecordingResolutionCap): VideoRecordingResolutionCap = when {
        maxResolution == VideoRecordingResolutionCap.HD_720P &&
            requested == VideoRecordingResolutionCap.FHD_1080P -> VideoRecordingResolutionCap.HD_720P

        else -> requested
    }

    /** Resolve the effective encoder bitrate (bps) for [requestedResolution], clamped to [maxBitrateBps]. */
    fun resolveBitrateBps(requestedResolution: VideoRecordingResolutionCap): Int {
        if (!allowed || maxBitrateBps <= 0) return 0
        val effectiveRes = resolveResolution(requestedResolution)
        return minOf(effectiveRes.defaultBitrateBps, maxBitrateBps).coerceAtLeast(0)
    }
}

/**
 * Shared pure-JVM load, thermal, storage, and duration policy for viewport video recording.
 */
object VideoRecordingPolicy {
    /** Graphics preset level corresponding to `GraphicsPreset.LOW`. */
    const val LOW_GRAPHICS_PRESET_LEVEL: Int = 0

    /** Maximum bitrate (bps) permitted under `FULL` budget and normal thermal headroom. */
    const val FULL_MAX_BITRATE_BPS: Int = 12_000_000

    /** Reduced bitrate ceiling (bps) under `BALANCED` budget or `ELEVATED` thermal pressure. */
    const val CAPPED_MAX_BITRATE_BPS: Int = 4_000_000

    /** Maximum clip duration (ms) under `FULL` budget and normal thermal headroom (3 minutes). */
    const val FULL_MAX_DURATION_MS: Long = 180_000L

    /** Reduced maximum clip duration (ms) under `BALANCED` budget or `ELEVATED` thermal pressure (1 minute). */
    const val CAPPED_MAX_DURATION_MS: Long = 60_000L

    /** Minimum free cache storage (bytes) required before starting a recording (128 MiB). */
    const val MIN_START_FREE_STORAGE_BYTES: Long = 128L * 1024L * 1024L

    /** Minimum free cache storage safety floor (bytes) during active recording (64 MiB). */
    const val MIN_ACTIVE_FREE_STORAGE_BYTES: Long = 64L * 1024L * 1024L

    /** Minimum configurable Instant Replay window duration in seconds. */
    const val MIN_REPLAY_WINDOW_SECONDS: Int = 10

    /** Maximum configurable Instant Replay window duration in seconds. */
    const val MAX_REPLAY_WINDOW_SECONDS: Int = 30

    /** Default Instant Replay window duration in seconds. */
    const val DEFAULT_REPLAY_WINDOW_SECONDS: Int = 15

    /** In-memory GOP ring buffer ceiling (bytes) under `FULL` budget and normal thermal headroom (32 MiB). */
    const val FULL_REPLAY_BUFFER_BYTES: Long = 32L * 1024L * 1024L

    /** In-memory GOP ring buffer ceiling (bytes) under `BALANCED` budget or `ELEVATED` thermal pressure (16 MiB). */
    const val BALANCED_REPLAY_BUFFER_BYTES: Long = 16L * 1024L * 1024L

    /** Minimum configurable interval between sampled time-lapse frames (500 ms). */
    const val MIN_TIMELAPSE_INTERVAL_MS: Long = 500L

    /** Maximum configurable interval between sampled time-lapse frames (60 seconds). */
    const val MAX_TIMELAPSE_INTERVAL_MS: Long = 60_000L

    /** Default interval between sampled time-lapse frames (2 seconds). */
    const val DEFAULT_TIMELAPSE_INTERVAL_MS: Long = 2_000L

    /** Default output playback framerate for time-lapse and sky hyperlapse clips (30 fps). */
    const val DEFAULT_TIMELAPSE_OUTPUT_FPS: Int = 30

    /** Default target output duration in seconds for automated sky hyperlapses. */
    const val DEFAULT_SKY_HYPERLAPSE_DURATION_SECONDS: Int = 10

    /**
     * Maximum encoded output clip duration (ms) for low-duty-cycle time-lapse under `FULL` budget
     * and normal thermal headroom (3 minutes of encoded output = 5,400 frames at 30 fps).
     */
    const val FULL_TIMELAPSE_MAX_OUTPUT_DURATION_MS: Long = 180_000L

    /**
     * Reduced maximum encoded output clip duration (ms) for low-duty-cycle time-lapse under
     * `BALANCED` budget or `ELEVATED` thermal pressure (1 minute of encoded output).
     */
    const val CAPPED_TIMELAPSE_MAX_OUTPUT_DURATION_MS: Long = 60_000L

    /** Maximum temp MP4 file size (bytes) for time-lapse under `FULL` budget (256 MiB). */
    const val FULL_TIMELAPSE_MAX_TEMP_FILE_BYTES: Long = 256L * 1024L * 1024L

    /** Reduced maximum temp MP4 file size (bytes) for time-lapse under `BALANCED`/`ELEVATED` (128 MiB). */
    const val CAPPED_TIMELAPSE_MAX_TEMP_FILE_BYTES: Long = 128L * 1024L * 1024L

    /**
     * Evaluate whether viewport video recording is permitted and compute resolution, bitrate,
     * duration, and storage ceilings.
     */
    fun evaluate(
        deviceTier: DeviceTier,
        graphicsPresetLevel: Int,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        thermalLevel: VideoThermalLevel = VideoThermalLevel.NONE,
        budgetTier: VideoBudgetTier = VideoBudgetTier.FULL,
        availableStorageBytes: Long? = null,
    ): VideoRecordingDecision {
        val blockReason = evaluateBlockReason(
            deviceTier = deviceTier,
            graphicsPresetLevel = graphicsPresetLevel,
            powerPolicy = powerPolicy,
            thermalLevel = thermalLevel,
            budgetTier = budgetTier,
            availableStorageBytes = availableStorageBytes,
        )

        if (blockReason != null) {
            return VideoRecordingDecision(
                allowed = false,
                blockReason = blockReason,
                maxResolution = VideoRecordingResolutionCap.HD_720P,
                maxBitrateBps = 0,
                maxDurationMs = 0L,
                minFreeStorageBytes = MIN_START_FREE_STORAGE_BYTES,
                lowStorageStopFloorBytes = MIN_ACTIVE_FREE_STORAGE_BYTES,
            )
        }

        val capped = budgetTier == VideoBudgetTier.BALANCED || thermalLevel == VideoThermalLevel.ELEVATED
        return if (capped) {
            VideoRecordingDecision(
                allowed = true,
                blockReason = null,
                maxResolution = VideoRecordingResolutionCap.HD_720P,
                maxBitrateBps = CAPPED_MAX_BITRATE_BPS,
                maxDurationMs = CAPPED_MAX_DURATION_MS,
                minFreeStorageBytes = MIN_START_FREE_STORAGE_BYTES,
                lowStorageStopFloorBytes = MIN_ACTIVE_FREE_STORAGE_BYTES,
            )
        } else {
            VideoRecordingDecision(
                allowed = true,
                blockReason = null,
                maxResolution = VideoRecordingResolutionCap.FHD_1080P,
                maxBitrateBps = FULL_MAX_BITRATE_BPS,
                maxDurationMs = FULL_MAX_DURATION_MS,
                minFreeStorageBytes = MIN_START_FREE_STORAGE_BYTES,
                lowStorageStopFloorBytes = MIN_ACTIVE_FREE_STORAGE_BYTES,
            )
        }
    }

    /**
     * Evaluate whether armed Instant Replay buffering is permitted and compute its resolution,
     * bitrate, memory ring-buffer ceiling, and storage gates.
     *
     * Blocks on `CONSTRAINED` devices, `LOW` graphics preset, Battery Saver, `THERMAL_THROTTLING`,
     * `CONSERVE` budget, GPU overload, or insufficient cache storage. Caps armed capture to
     * 720p @ 4 Mbps and 16 MiB RAM under `BALANCED` budget or `ELEVATED` thermal pressure, and
     * allows up to 1080p @ 12 Mbps and 32 MiB RAM under `FULL` budget and normal thermal headroom.
     */
    fun evaluateReplay(
        deviceTier: DeviceTier,
        graphicsPresetLevel: Int,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        thermalLevel: VideoThermalLevel = VideoThermalLevel.NONE,
        budgetTier: VideoBudgetTier = VideoBudgetTier.FULL,
        availableStorageBytes: Long? = null,
    ): ReplayBufferDecision {
        val blockReason = evaluateBlockReason(
            deviceTier = deviceTier,
            graphicsPresetLevel = graphicsPresetLevel,
            powerPolicy = powerPolicy,
            thermalLevel = thermalLevel,
            budgetTier = budgetTier,
            availableStorageBytes = availableStorageBytes,
        )

        if (blockReason != null) {
            return ReplayBufferDecision(
                allowed = false,
                blockReason = blockReason,
                maxResolution = VideoRecordingResolutionCap.HD_720P,
                maxBitrateBps = 0,
                maxBufferBytes = 0L,
                minFreeStorageBytes = MIN_START_FREE_STORAGE_BYTES,
                lowStorageStopFloorBytes = MIN_ACTIVE_FREE_STORAGE_BYTES,
            )
        }

        val capped = budgetTier == VideoBudgetTier.BALANCED || thermalLevel == VideoThermalLevel.ELEVATED
        return if (capped) {
            ReplayBufferDecision(
                allowed = true,
                blockReason = null,
                maxResolution = VideoRecordingResolutionCap.HD_720P,
                maxBitrateBps = CAPPED_MAX_BITRATE_BPS,
                maxBufferBytes = BALANCED_REPLAY_BUFFER_BYTES,
                minFreeStorageBytes = MIN_START_FREE_STORAGE_BYTES,
                lowStorageStopFloorBytes = MIN_ACTIVE_FREE_STORAGE_BYTES,
            )
        } else {
            ReplayBufferDecision(
                allowed = true,
                blockReason = null,
                maxResolution = VideoRecordingResolutionCap.FHD_1080P,
                maxBitrateBps = FULL_MAX_BITRATE_BPS,
                maxBufferBytes = FULL_REPLAY_BUFFER_BYTES,
                minFreeStorageBytes = MIN_START_FREE_STORAGE_BYTES,
                lowStorageStopFloorBytes = MIN_ACTIVE_FREE_STORAGE_BYTES,
            )
        }
    }

    /**
     * Evaluate whether low-duty-cycle interval time-lapse or sky hyperlapse recording is permitted
     * and compute resolution, bitrate, encoded output duration, temp file size, and storage caps.
     *
     * Caps **encoded output duration** and **temp file size** rather than wall-clock session time
     * so long-running interval captures (e.g. 15–120 minutes) are not stopped at the 1 to 3 minute
     * continuous-video ceiling.
     */
    fun evaluateTimelapse(
        deviceTier: DeviceTier,
        graphicsPresetLevel: Int,
        powerPolicy: FilamentPowerLoadPolicy = FilamentPowerLoadPolicy(),
        thermalLevel: VideoThermalLevel = VideoThermalLevel.NONE,
        budgetTier: VideoBudgetTier = VideoBudgetTier.FULL,
        availableStorageBytes: Long? = null,
    ): TimelapseRecordingDecision {
        val blockReason = evaluateBlockReason(
            deviceTier = deviceTier,
            graphicsPresetLevel = graphicsPresetLevel,
            powerPolicy = powerPolicy,
            thermalLevel = thermalLevel,
            budgetTier = budgetTier,
            availableStorageBytes = availableStorageBytes,
        )

        if (blockReason != null) {
            return TimelapseRecordingDecision(
                allowed = false,
                blockReason = blockReason,
                maxResolution = VideoRecordingResolutionCap.HD_720P,
                maxBitrateBps = 0,
                maxEncodedOutputDurationMs = 0L,
                maxTempFileBytes = 0L,
                minFreeStorageBytes = MIN_START_FREE_STORAGE_BYTES,
                lowStorageStopFloorBytes = MIN_ACTIVE_FREE_STORAGE_BYTES,
            )
        }

        val capped = budgetTier == VideoBudgetTier.BALANCED || thermalLevel == VideoThermalLevel.ELEVATED
        return if (capped) {
            TimelapseRecordingDecision(
                allowed = true,
                blockReason = null,
                maxResolution = VideoRecordingResolutionCap.HD_720P,
                maxBitrateBps = CAPPED_MAX_BITRATE_BPS,
                maxEncodedOutputDurationMs = CAPPED_TIMELAPSE_MAX_OUTPUT_DURATION_MS,
                maxTempFileBytes = CAPPED_TIMELAPSE_MAX_TEMP_FILE_BYTES,
                minFreeStorageBytes = MIN_START_FREE_STORAGE_BYTES,
                lowStorageStopFloorBytes = MIN_ACTIVE_FREE_STORAGE_BYTES,
            )
        } else {
            TimelapseRecordingDecision(
                allowed = true,
                blockReason = null,
                maxResolution = VideoRecordingResolutionCap.FHD_1080P,
                maxBitrateBps = FULL_MAX_BITRATE_BPS,
                maxEncodedOutputDurationMs = FULL_TIMELAPSE_MAX_OUTPUT_DURATION_MS,
                maxTempFileBytes = FULL_TIMELAPSE_MAX_TEMP_FILE_BYTES,
                minFreeStorageBytes = MIN_START_FREE_STORAGE_BYTES,
                lowStorageStopFloorBytes = MIN_ACTIVE_FREE_STORAGE_BYTES,
            )
        }
    }

    private fun evaluateBlockReason(
        deviceTier: DeviceTier,
        graphicsPresetLevel: Int,
        powerPolicy: FilamentPowerLoadPolicy,
        thermalLevel: VideoThermalLevel,
        budgetTier: VideoBudgetTier,
        availableStorageBytes: Long?,
    ): VideoPolicyBlockReason? = when {
        deviceTier == DeviceTier.CONSTRAINED -> VideoPolicyBlockReason.CONSTRAINED_DEVICE

        graphicsPresetLevel <= LOW_GRAPHICS_PRESET_LEVEL -> VideoPolicyBlockReason.LOW_GRAPHICS_PRESET

        powerPolicy.batterySaverEnabled -> VideoPolicyBlockReason.BATTERY_SAVER

        thermalLevel == VideoThermalLevel.THROTTLING ||
            (thermalLevel != VideoThermalLevel.ELEVATED && powerPolicy.thermalThrottling) ->
            VideoPolicyBlockReason.THERMAL_THROTTLING

        budgetTier == VideoBudgetTier.CONSERVE || powerPolicy.conserveMode ->
            VideoPolicyBlockReason.CONSERVE_BUDGET

        powerPolicy.gpuOverloaded -> VideoPolicyBlockReason.GPU_OVERLOADED

        availableStorageBytes != null && availableStorageBytes < MIN_START_FREE_STORAGE_BYTES ->
            VideoPolicyBlockReason.INSUFFICIENT_STORAGE

        else -> null
    }

    /**
     * Evaluate whether an armed Instant Replay buffer must disarm automatically due to severe
     * thermal state, disallowed power/thermal/budget policy, live resolution/bitrate/memory caps
     * dropping below active armed settings, or low cache storage.
     */
    fun evaluateActiveReplayDisarmReason(
        decision: ReplayBufferDecision,
        availableStorageBytes: Long? = null,
        isSevereThermal: Boolean = false,
        lowStorageStopFloorBytes: Long = decision.lowStorageStopFloorBytes,
        activeResolution: VideoRecordingResolutionCap? = null,
        activeBitrateBps: Int = 0,
        activeBufferMaxBytes: Long = 0L,
    ): VideoPolicyStopTrigger? {
        if (isSevereThermal) return VideoPolicyStopTrigger.SEVERE_THERMAL
        if (!decision.allowed) {
            return if (decision.blockReason == VideoPolicyBlockReason.INSUFFICIENT_STORAGE) {
                VideoPolicyStopTrigger.LOW_STORAGE
            } else {
                VideoPolicyStopTrigger.POWER_OR_THERMAL_POLICY
            }
        }
        val exceedsResolution = activeResolution != null &&
            (
                activeResolution.width > decision.maxResolution.width ||
                    activeResolution.height > decision.maxResolution.height
                )
        val exceedsBitrate = activeBitrateBps > 0 &&
            decision.maxBitrateBps > 0 &&
            activeBitrateBps > decision.maxBitrateBps
        val exceedsBufferCeiling = activeBufferMaxBytes > 0L &&
            decision.maxBufferBytes > 0L &&
            activeBufferMaxBytes > decision.maxBufferBytes
        if (exceedsResolution || exceedsBitrate || exceedsBufferCeiling) {
            return VideoPolicyStopTrigger.POWER_OR_THERMAL_POLICY
        }
        if (availableStorageBytes != null && availableStorageBytes < lowStorageStopFloorBytes) {
            return VideoPolicyStopTrigger.LOW_STORAGE
        }
        return null
    }

    /**
     * Evaluate whether an in-progress recording must stop automatically due to severe thermal
     * state, disallowed runtime power/thermal/budget policy, live resolution or bitrate caps
     * dropping below active encoder settings, low cache storage, or elapsed clip duration limit.
     */
    fun evaluateActiveStopReason(
        decision: VideoRecordingDecision,
        activeMaxDurationMs: Long,
        elapsedMs: Long,
        availableStorageBytes: Long? = null,
        isSevereThermal: Boolean = false,
        lowStorageStopFloorBytes: Long = decision.lowStorageStopFloorBytes,
        activeResolution: VideoRecordingResolutionCap? = null,
        activeBitrateBps: Int = 0,
    ): VideoPolicyStopTrigger? {
        if (isSevereThermal) return VideoPolicyStopTrigger.SEVERE_THERMAL
        if (!decision.allowed) {
            return if (decision.blockReason == VideoPolicyBlockReason.INSUFFICIENT_STORAGE) {
                VideoPolicyStopTrigger.LOW_STORAGE
            } else {
                VideoPolicyStopTrigger.POWER_OR_THERMAL_POLICY
            }
        }
        val exceedsResolution = activeResolution != null &&
            (
                activeResolution.width > decision.maxResolution.width ||
                    activeResolution.height > decision.maxResolution.height
                )
        val exceedsBitrate = activeBitrateBps > 0 &&
            decision.maxBitrateBps > 0 &&
            activeBitrateBps > decision.maxBitrateBps
        if (exceedsResolution || exceedsBitrate) {
            return VideoPolicyStopTrigger.POWER_OR_THERMAL_POLICY
        }
        if (availableStorageBytes != null && availableStorageBytes < lowStorageStopFloorBytes) {
            return VideoPolicyStopTrigger.LOW_STORAGE
        }
        val effectiveMaxDurationMs = when {
            activeMaxDurationMs > 0L && decision.maxDurationMs > 0L ->
                minOf(activeMaxDurationMs, decision.maxDurationMs)

            activeMaxDurationMs > 0L -> activeMaxDurationMs

            else -> decision.maxDurationMs
        }
        if (effectiveMaxDurationMs > 0L && elapsedMs >= effectiveMaxDurationMs) {
            return VideoPolicyStopTrigger.DURATION_LIMIT
        }
        return null
    }

    /**
     * Evaluate whether an in-progress time-lapse or sky hyperlapse session must stop due to severe
     * thermal state, disallowed power/thermal/budget policy, live resolution or bitrate caps
     * dropping below active settings, low cache storage, or **encoded output duration** / temp file
     * limits. Wall-clock session duration is intentionally not capped here.
     */
    fun evaluateActiveTimelapseStopReason(
        decision: TimelapseRecordingDecision,
        activeMaxEncodedOutputDurationMs: Long,
        encodedOutputDurationMs: Long,
        availableStorageBytes: Long? = null,
        isSevereThermal: Boolean = false,
        lowStorageStopFloorBytes: Long = decision.lowStorageStopFloorBytes,
        activeResolution: VideoRecordingResolutionCap? = null,
        activeBitrateBps: Int = 0,
        writtenTempFileBytes: Long = 0L,
        activeMaxTempFileBytes: Long = decision.maxTempFileBytes,
    ): VideoPolicyStopTrigger? {
        if (isSevereThermal) return VideoPolicyStopTrigger.SEVERE_THERMAL
        if (!decision.allowed) {
            return if (decision.blockReason == VideoPolicyBlockReason.INSUFFICIENT_STORAGE) {
                VideoPolicyStopTrigger.LOW_STORAGE
            } else {
                VideoPolicyStopTrigger.POWER_OR_THERMAL_POLICY
            }
        }
        val exceedsResolution = activeResolution != null &&
            (
                activeResolution.width > decision.maxResolution.width ||
                    activeResolution.height > decision.maxResolution.height
                )
        val exceedsBitrate = activeBitrateBps > 0 &&
            decision.maxBitrateBps > 0 &&
            activeBitrateBps > decision.maxBitrateBps
        if (exceedsResolution || exceedsBitrate) {
            return VideoPolicyStopTrigger.POWER_OR_THERMAL_POLICY
        }
        if (availableStorageBytes != null && availableStorageBytes < lowStorageStopFloorBytes) {
            return VideoPolicyStopTrigger.LOW_STORAGE
        }
        val effectiveMaxTempBytes = when {
            activeMaxTempFileBytes > 0L && decision.maxTempFileBytes > 0L ->
                minOf(activeMaxTempFileBytes, decision.maxTempFileBytes)

            activeMaxTempFileBytes > 0L -> activeMaxTempFileBytes

            else -> decision.maxTempFileBytes
        }
        if (effectiveMaxTempBytes > 0L && writtenTempFileBytes >= effectiveMaxTempBytes) {
            return VideoPolicyStopTrigger.LOW_STORAGE
        }
        val effectiveMaxOutputDurationMs = when {
            activeMaxEncodedOutputDurationMs > 0L && decision.maxEncodedOutputDurationMs > 0L ->
                minOf(activeMaxEncodedOutputDurationMs, decision.maxEncodedOutputDurationMs)

            activeMaxEncodedOutputDurationMs > 0L -> activeMaxEncodedOutputDurationMs

            else -> decision.maxEncodedOutputDurationMs
        }
        if (effectiveMaxOutputDurationMs > 0L && encodedOutputDurationMs >= effectiveMaxOutputDurationMs) {
            return VideoPolicyStopTrigger.DURATION_LIMIT
        }
        return null
    }
}

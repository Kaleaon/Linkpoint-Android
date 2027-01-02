package app.linkpoint.viewer.net

import app.linkpoint.core.image.TextureConcurrencyLimits
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureMemoryTier

/**
 * User-configurable activation policy for Linkpoint's adaptive cellular data saver.
 */
enum class CellularDataSaverMode(
    val key: String,
) {
    /** Never apply automatic cellular texture, preloader, or parcel audio throttling. */
    OFF(key = "off"),

    /** Automatically engage data saving whenever the active Android network is metered. */
    AUTO_ON_METERED(key = "auto_on_metered"),

    /** Keep data saving active even on unmetered Wi-Fi networks. */
    ALWAYS_ON(key = "always_on"),
    ;

    companion object {
        val DEFAULT: CellularDataSaverMode = AUTO_ON_METERED

        fun byKey(key: String?): CellularDataSaverMode = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * Coordinated multi-subsystem preset applied while Cellular Data Saver or thermal step-down is active.
 *
 * Governs texture decode dimensions, predictive texture preloading, mesh streaming concurrency,
 * parcel audio gating, and optional voice outbound bitrate caps without mutating saved Wi-Fi settings.
 */
enum class CellularDataSaverPreset(
    val key: String,
    /** Maximum texture decode dimension (in pixels) while data saver is active. */
    val maxTextureDimension: Int,
    /** Whether predictive texture preloading is suspended under this preset. */
    val suspendPredictivePreloading: Boolean,
    /** Maximum concurrent mesh HTTP slice downloads while this preset is active. */
    val meshMaxConcurrent: Int,
    /** Maximum concurrent mesh decode workers while this preset is active. */
    val meshMaxDecodeConcurrent: Int,
    /** Whether automatic parcel music/audio streams are gated under this preset. */
    val pauseParcelAudio: Boolean,
    /** Optional outbound WebRTC voice audio bitrate cap in bps (`null` = unconstrained). */
    val maxVoiceBitrateBps: Int?,
    /** Maximum concurrent world texture J2K decodes while this preset is active. */
    val textureMaxConcurrent: Int,
    /** Maximum concurrent avatar texture J2K decodes while this preset is active. */
    val textureMaxAvatarConcurrent: Int,
    /** Maximum concurrent predictive preload texture HTTP downloads while this preset is active. */
    val textureMaxPreloadConcurrent: Int,
    /** Maximum concurrent texture HTTP downloads while this preset is active. */
    val textureMaxHttpConcurrent: Int,
    /** Maximum concurrent predictive preload texture J2K decodes while this preset is active. */
    val textureMaxPreloadDecodeConcurrent: Int = TextureFetcher.DEFAULT_MAX_PRELOAD_DECODE_CONCURRENT,
) {
    /** Balanced clarity and cellular savings: 512 px textures, moderate mesh/texture throttling, paused parcel audio. */
    BALANCED(
        key = "balanced",
        maxTextureDimension = 512,
        suspendPredictivePreloading = true,
        meshMaxConcurrent = 4,
        meshMaxDecodeConcurrent = 2,
        pauseParcelAudio = true,
        maxVoiceBitrateBps = null,
        textureMaxConcurrent = 2,
        textureMaxAvatarConcurrent = 2,
        textureMaxPreloadConcurrent = 1,
        textureMaxHttpConcurrent = 5,
        textureMaxPreloadDecodeConcurrent = 1,
    ),

    /** Strict cellular savings: 256 px textures, tighter mesh/texture throttling, paused parcel audio, 24 kbps voice cap. */
    STRICT(
        key = "strict",
        maxTextureDimension = 256,
        suspendPredictivePreloading = true,
        meshMaxConcurrent = 2,
        meshMaxDecodeConcurrent = 1,
        pauseParcelAudio = true,
        maxVoiceBitrateBps = 24_000,
        textureMaxConcurrent = 1,
        textureMaxAvatarConcurrent = 1,
        textureMaxPreloadConcurrent = 1,
        textureMaxHttpConcurrent = 3,
        textureMaxPreloadDecodeConcurrent = 1,
    ),

    /** Ultra / cool savings: 128 px textures, single-stream mesh/texture fetching, paused parcel audio, 16 kbps voice cap. */
    ULTRA(
        key = "ultra",
        maxTextureDimension = 128,
        suspendPredictivePreloading = true,
        meshMaxConcurrent = 1,
        meshMaxDecodeConcurrent = 1,
        pauseParcelAudio = true,
        maxVoiceBitrateBps = 16_000,
        textureMaxConcurrent = 1,
        textureMaxAvatarConcurrent = 1,
        textureMaxPreloadConcurrent = 1,
        textureMaxHttpConcurrent = 2,
        textureMaxPreloadDecodeConcurrent = 1,
    ),
    ;

    /** Returns this preset's texture HTTP and decode concurrency ceilings as [TextureConcurrencyLimits]. */
    fun toTextureConcurrencyLimits(): TextureConcurrencyLimits = TextureConcurrencyLimits(
        maxConcurrent = textureMaxConcurrent,
        maxAvatarConcurrent = textureMaxAvatarConcurrent,
        maxPreloadConcurrent = textureMaxPreloadConcurrent,
        maxHttpConcurrent = textureMaxHttpConcurrent,
        maxPreloadDecodeConcurrent = textureMaxPreloadDecodeConcurrent,
    )

    companion object {
        val DEFAULT: CellularDataSaverPreset = BALANCED

        fun byKey(key: String?): CellularDataSaverPreset = entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}

/**
 * Resolved non-destructive runtime overrides computed from [CellularDataSaverPolicy].
 */
data class ResolvedCellularDataSaverRuntime(
    val saverActive: Boolean,
    val effectivePreset: CellularDataSaverPreset,
    val maxTextureDimension: Int,
    val predictivePreloadingEnabled: Boolean,
    val meshMaxConcurrent: Int,
    val meshMaxDecodeConcurrent: Int,
    val parcelAudioGated: Boolean,
    val maxVoiceBitrateBps: Int?,
    val textureMaxConcurrent: Int = TextureMemoryTier.STANDARD.maxConcurrent,
    val textureMaxAvatarConcurrent: Int = TextureMemoryTier.STANDARD.maxAvatarConcurrent,
    val textureMaxPreloadConcurrent: Int = TextureMemoryTier.STANDARD.maxPreloadConcurrent,
    val textureMaxHttpConcurrent: Int = TextureMemoryTier.STANDARD.maxHttpConcurrent,
    val textureMaxPreloadDecodeConcurrent: Int = TextureFetcher.DEFAULT_MAX_PRELOAD_DECODE_CONCURRENT,
)

/**
 * Subsystems tracked in per-session metered cellular data attribution.
 */
enum class MeteredTrafficSubsystem(
    val key: String,
) {
    TEXTURES("textures"),
    MESHES("meshes"),
    MATERIALS("materials"),
    SCULPTS("sculpts"),
    UDP("udp"),
    PARCEL_AUDIO("parcel_audio"),
    VOICE("voice"),
    OTHER("other"),
}

/**
 * Per-subsystem metered session byte breakdown reconciled against Android UID `TrafficStats`.
 */
data class MeteredTrafficBreakdown(
    val texturesBytes: Long = 0L,
    val meshesBytes: Long = 0L,
    val materialsBytes: Long = 0L,
    val sculptsBytes: Long = 0L,
    val udpBytes: Long = 0L,
    val parcelAudioBytes: Long = 0L,
    val voiceBytes: Long = 0L,
    val otherBytes: Long = 0L,
) {
    val attributedBytes: Long
        get() = texturesBytes + meshesBytes + materialsBytes + sculptsBytes + udpBytes + parcelAudioBytes + voiceBytes

    val totalBytes: Long
        get() = attributedBytes + otherBytes

    fun bytesFor(subsystem: MeteredTrafficSubsystem): Long = when (subsystem) {
        MeteredTrafficSubsystem.TEXTURES -> texturesBytes
        MeteredTrafficSubsystem.MESHES -> meshesBytes
        MeteredTrafficSubsystem.MATERIALS -> materialsBytes
        MeteredTrafficSubsystem.SCULPTS -> sculptsBytes
        MeteredTrafficSubsystem.UDP -> udpBytes
        MeteredTrafficSubsystem.PARCEL_AUDIO -> parcelAudioBytes
        MeteredTrafficSubsystem.VOICE -> voiceBytes
        MeteredTrafficSubsystem.OTHER -> otherBytes
    }

    /** Highest non-zero consuming subsystem, or `null` when no metered bytes have been recorded. */
    val topSubsystem: MeteredTrafficSubsystem?
        get() = MeteredTrafficSubsystem.entries
            .map { it to bytesFor(it) }
            .filter { (_, bytes) -> bytes > 0L }
            .maxByOrNull { (_, bytes) -> bytes }
            ?.first

    companion object {
        val EMPTY = MeteredTrafficBreakdown()
    }
}

/**
 * Rolling hourly burn-rate forecast and time-to-budget projections for active metered sessions.
 */
data class MeteredBurnRateForecast(
    /** Rolling burn rate in MiB/hour, or `null` until sufficient metered observation window elapses. */
    val mbPerHour: Double? = null,
    /** Estimated minutes remaining until the configured session MB warning limit, or `null` if unavailable. */
    val estimatedMinutesToSessionBudget: Int? = null,
    /** Estimated minutes remaining until the configured hourly MB target at the current burn rate, or `null`. */
    val estimatedMinutesToHourlyBudget: Int? = null,
    /** True when the rolling [mbPerHour] meets or exceeds the configured hourly MB target. */
    val projectedHourlyExceedsTarget: Boolean = false,
    /** Total metered seconds accumulated in the rolling forecast window. */
    val activeWindowSeconds: Long = 0L,
) {
    companion object {
        val EMPTY = MeteredBurnRateForecast()
    }
}

/**
 * Combined immutable snapshot of metered session totals, per-subsystem attribution, and hourly forecast.
 */
data class MeteredSessionTrafficSnapshot(
    val sessionBytes: Long = 0L,
    val breakdown: MeteredTrafficBreakdown = MeteredTrafficBreakdown.EMPTY,
    val forecast: MeteredBurnRateForecast = MeteredBurnRateForecast.EMPTY,
) {
    companion object {
        val EMPTY = MeteredSessionTrafficSnapshot()
    }
}

/**
 * Pure, JVM-testable policy rules for resolving effective Cellular Data Saver runtime overrides
 * without mutating saved user Wi-Fi preferences.
 */
object CellularDataSaverPolicy {
    const val BYTES_PER_MIB: Long = 1024L * 1024L
    const val MAX_BUDGET_MB: Int = 10_000
    const val MAX_HOURLY_BUDGET_MB: Int = 5_000
    const val DEFAULT_FOREGROUND_POLL_INTERVAL_MS: Long = 15_000L
    const val DEFAULT_BACKGROUND_POLL_INTERVAL_MS: Long = 60_000L

    /** Quick-pick session budget thresholds in MB (`0` disables budget warnings). */
    val BUDGET_OPTIONS_MB: List<Int> = listOf(0, 100, 250, 500, 1000)

    /** Quick-pick hourly burn-rate targets in MB/hr (`0` disables hourly target warnings). */
    val HOURLY_BUDGET_OPTIONS_MB: List<Int> = listOf(0, 50, 100, 250, 500)

    fun isActive(
        mode: CellularDataSaverMode,
        isMeteredNetwork: Boolean,
    ): Boolean = when (mode) {
        CellularDataSaverMode.OFF -> false
        CellularDataSaverMode.AUTO_ON_METERED -> isMeteredNetwork
        CellularDataSaverMode.ALWAYS_ON -> true
    }

    /**
     * Resolves the runtime texture decode ceiling without overwriting [savedDimension].
     * Never raises the user's saved Wi-Fi cap above what they already configured.
     */
    fun effectiveMaxTextureDimension(
        savedDimension: Int,
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Int = if (saverActive) {
        minOf(savedDimension, preset.maxTextureDimension)
    } else {
        savedDimension
    }

    /**
     * Suspends predictive texture preloading while Cellular Data Saver is active and restores
     * [savedEnabled] when returning to an unmetered network or disabling data saver.
     */
    fun effectivePredictivePreloading(
        savedEnabled: Boolean,
        saverActive: Boolean,
    ): Boolean = effectivePredictivePreloading(
        savedEnabled = savedEnabled,
        saverActive = saverActive,
        preset = CellularDataSaverPreset.DEFAULT,
    )

    fun effectivePredictivePreloading(
        savedEnabled: Boolean,
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Boolean = savedEnabled && !(saverActive && preset.suspendPredictivePreloading)

    /**
     * Clamps mesh download concurrency while data saver is active without ever raising
     * above [baseTierMaxConcurrent], and restores [baseTierMaxConcurrent] when inactive.
     */
    fun effectiveMeshMaxConcurrent(
        baseTierMaxConcurrent: Int,
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Int = if (saverActive) {
        minOf(baseTierMaxConcurrent.coerceAtLeast(1), preset.meshMaxConcurrent)
    } else {
        baseTierMaxConcurrent.coerceAtLeast(1)
    }

    /**
     * Clamps mesh decode concurrency while data saver is active without ever raising
     * above [baseTierMaxDecodeConcurrent], and restores [baseTierMaxDecodeConcurrent] when inactive.
     */
    fun effectiveMeshMaxDecodeConcurrent(
        baseTierMaxDecodeConcurrent: Int,
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Int = if (saverActive) {
        minOf(baseTierMaxDecodeConcurrent.coerceAtLeast(1), preset.meshMaxDecodeConcurrent)
    } else {
        baseTierMaxDecodeConcurrent.coerceAtLeast(1)
    }

    /** Whether automatic parcel audio playback should be held by the active data saver preset. */
    fun effectiveParcelAudioGated(
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Boolean = saverActive && preset.pauseParcelAudio

    /** Optional runtime outbound voice audio bitrate cap in bps (`null` when unconstrained/inactive). */
    fun effectiveVoiceMaxBitrateBps(
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Int? = if (saverActive) preset.maxVoiceBitrateBps else null

    /** Returns the next stricter preset for thermal-linked step-down. */
    fun stepDownPreset(current: CellularDataSaverPreset): CellularDataSaverPreset = when (current) {
        CellularDataSaverPreset.BALANCED -> CellularDataSaverPreset.STRICT
        CellularDataSaverPreset.STRICT -> CellularDataSaverPreset.ULTRA
        CellularDataSaverPreset.ULTRA -> CellularDataSaverPreset.ULTRA
    }

    /**
     * Clamps world texture decode concurrency while data saver is active without ever raising
     * above [baseTierMaxConcurrent], and restores [baseTierMaxConcurrent] when inactive.
     */
    fun effectiveTextureMaxConcurrent(
        baseTierMaxConcurrent: Int,
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Int = if (saverActive) {
        minOf(baseTierMaxConcurrent.coerceAtLeast(1), preset.textureMaxConcurrent)
    } else {
        baseTierMaxConcurrent.coerceAtLeast(1)
    }

    /**
     * Clamps avatar texture decode concurrency while data saver is active without ever raising
     * above [baseTierMaxAvatarConcurrent], and restores [baseTierMaxAvatarConcurrent] when inactive.
     */
    fun effectiveTextureMaxAvatarConcurrent(
        baseTierMaxAvatarConcurrent: Int,
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Int = if (saverActive) {
        minOf(baseTierMaxAvatarConcurrent.coerceAtLeast(1), preset.textureMaxAvatarConcurrent)
    } else {
        baseTierMaxAvatarConcurrent.coerceAtLeast(1)
    }

    /**
     * Clamps predictive preload texture HTTP concurrency while data saver is active without ever
     * raising above [baseTierMaxPreloadConcurrent], and restores [baseTierMaxPreloadConcurrent]
     * when inactive.
     */
    fun effectiveTextureMaxPreloadConcurrent(
        baseTierMaxPreloadConcurrent: Int,
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Int = if (saverActive) {
        minOf(baseTierMaxPreloadConcurrent.coerceAtLeast(1), preset.textureMaxPreloadConcurrent)
    } else {
        baseTierMaxPreloadConcurrent.coerceAtLeast(1)
    }

    /**
     * Clamps texture HTTP concurrency while data saver is active without ever raising above
     * [baseTierMaxHttpConcurrent], and restores [baseTierMaxHttpConcurrent] when inactive.
     */
    fun effectiveTextureMaxHttpConcurrent(
        baseTierMaxHttpConcurrent: Int,
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Int = if (saverActive) {
        minOf(baseTierMaxHttpConcurrent.coerceAtLeast(1), preset.textureMaxHttpConcurrent)
    } else {
        baseTierMaxHttpConcurrent.coerceAtLeast(1)
    }

    /**
     * Clamps predictive preload texture decode concurrency while data saver is active without ever
     * raising above [baseTierMaxPreloadDecodeConcurrent], and restores
     * [baseTierMaxPreloadDecodeConcurrent] when inactive.
     */
    fun effectiveTextureMaxPreloadDecodeConcurrent(
        baseTierMaxPreloadDecodeConcurrent: Int,
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
    ): Int = if (saverActive) {
        minOf(baseTierMaxPreloadDecodeConcurrent.coerceAtLeast(1), preset.textureMaxPreloadDecodeConcurrent)
    } else {
        baseTierMaxPreloadDecodeConcurrent.coerceAtLeast(1)
    }

    /** Resolves all coordinated runtime limits in a single pure call without mutating saved prefs. */
    fun resolveRuntime(
        savedMaxTextureDimension: Int,
        savedPredictivePreloading: Boolean,
        baseMeshMaxConcurrent: Int,
        baseMeshMaxDecodeConcurrent: Int,
        saverActive: Boolean,
        preset: CellularDataSaverPreset,
        baseTextureMaxConcurrent: Int = TextureMemoryTier.STANDARD.maxConcurrent,
        baseTextureMaxAvatarConcurrent: Int = TextureMemoryTier.STANDARD.maxAvatarConcurrent,
        baseTextureMaxPreloadConcurrent: Int = TextureMemoryTier.STANDARD.maxPreloadConcurrent,
        baseTextureMaxHttpConcurrent: Int = TextureMemoryTier.STANDARD.maxHttpConcurrent,
        baseTextureMaxPreloadDecodeConcurrent: Int = TextureFetcher.DEFAULT_MAX_PRELOAD_DECODE_CONCURRENT,
    ): ResolvedCellularDataSaverRuntime = ResolvedCellularDataSaverRuntime(
        saverActive = saverActive,
        effectivePreset = preset,
        maxTextureDimension = effectiveMaxTextureDimension(
            savedDimension = savedMaxTextureDimension,
            saverActive = saverActive,
            preset = preset,
        ),
        predictivePreloadingEnabled = effectivePredictivePreloading(
            savedEnabled = savedPredictivePreloading,
            saverActive = saverActive,
            preset = preset,
        ),
        meshMaxConcurrent = effectiveMeshMaxConcurrent(
            baseTierMaxConcurrent = baseMeshMaxConcurrent,
            saverActive = saverActive,
            preset = preset,
        ),
        meshMaxDecodeConcurrent = effectiveMeshMaxDecodeConcurrent(
            baseTierMaxDecodeConcurrent = baseMeshMaxDecodeConcurrent,
            saverActive = saverActive,
            preset = preset,
        ),
        parcelAudioGated = effectiveParcelAudioGated(
            saverActive = saverActive,
            preset = preset,
        ),
        maxVoiceBitrateBps = effectiveVoiceMaxBitrateBps(
            saverActive = saverActive,
            preset = preset,
        ),
        textureMaxConcurrent = effectiveTextureMaxConcurrent(
            baseTierMaxConcurrent = baseTextureMaxConcurrent,
            saverActive = saverActive,
            preset = preset,
        ),
        textureMaxAvatarConcurrent = effectiveTextureMaxAvatarConcurrent(
            baseTierMaxAvatarConcurrent = baseTextureMaxAvatarConcurrent,
            saverActive = saverActive,
            preset = preset,
        ),
        textureMaxPreloadConcurrent = effectiveTextureMaxPreloadConcurrent(
            baseTierMaxPreloadConcurrent = baseTextureMaxPreloadConcurrent,
            saverActive = saverActive,
            preset = preset,
        ),
        textureMaxHttpConcurrent = effectiveTextureMaxHttpConcurrent(
            baseTierMaxHttpConcurrent = baseTextureMaxHttpConcurrent,
            saverActive = saverActive,
            preset = preset,
        ),
        textureMaxPreloadDecodeConcurrent = effectiveTextureMaxPreloadDecodeConcurrent(
            baseTierMaxPreloadDecodeConcurrent = baseTextureMaxPreloadDecodeConcurrent,
            saverActive = saverActive,
            preset = preset,
        ),
    )

    fun clampBudgetMb(budgetMb: Int): Int = budgetMb.coerceIn(0, MAX_BUDGET_MB)

    fun clampHourlyBudgetMb(budgetMb: Int): Int = budgetMb.coerceIn(0, MAX_HOURLY_BUDGET_MB)

    fun bytesToMegabytes(bytes: Long): Double = bytes.coerceAtLeast(0L).toDouble() / BYTES_PER_MIB.toDouble()

    fun isBudgetExceeded(
        meteredSessionBytes: Long,
        budgetMb: Int,
    ): Boolean {
        if (budgetMb <= 0) return false
        return meteredSessionBytes >= budgetMb.toLong() * BYTES_PER_MIB
    }

    /**
     * Resolves the periodic metered traffic polling interval in milliseconds, or `null` when
     * periodic polling should be suspended (unmetered network, inactive session, or backgrounded
     * with no cellular data budget).
     */
    fun resolveTrafficPollIntervalMs(
        isMetered: Boolean,
        isSessionActive: Boolean,
        isForeground: Boolean,
        budgetMb: Int,
        foregroundIntervalMs: Long = DEFAULT_FOREGROUND_POLL_INTERVAL_MS,
        backgroundIntervalMs: Long = DEFAULT_BACKGROUND_POLL_INTERVAL_MS,
    ): Long? {
        if (!isMetered || !isSessionActive) return null
        if (isForeground) return foregroundIntervalMs
        return if (budgetMb > 0) backgroundIntervalMs else null
    }
}

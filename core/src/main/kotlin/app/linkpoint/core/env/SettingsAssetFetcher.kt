package app.linkpoint.core.env

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.net.CapabilityAssetCache
import app.linkpoint.core.net.Http
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow
import java.io.IOException
import java.util.UUID

/**
 * Downloads EEP Settings assets (`AssetType = 56`) from the region's `ViewerAsset` capability
 * (`/?settings_id=<uuid>`) and parses the LLSD XML into [ParsedEnvironmentSettings]. Results are
 * cached in RAM and optionally persisted in [diskCache] so repeated applications avoid redundant
 * `ViewerAsset` HTTP downloads.
 */
class SettingsAssetFetcher(
    http: Http,
    scope: CoroutineScope,
    capability: () -> String?,
    maxConcurrent: Int = 4,
    diskCache: DiskByteCache? = null,
    maxCachedBytes: Long = DEFAULT_MAX_SETTINGS_CACHE_BYTES,
    retryAfterMs: Long = 30_000L,
    clock: () -> Long = System::currentTimeMillis,
) {
    private val cache = CapabilityAssetCache(
        http = http,
        scope = scope,
        capability = capability,
        queryParam = "settings_id",
        label = "Settings",
        maxConcurrent = maxConcurrent,
        headers = mapOf("Accept" to "application/llsd+xml"),
        timeoutMs = 30_000,
        diskCache = diskCache,
        cacheKeyPrefix = "settings",
        maxCachedBytes = maxCachedBytes,
        sizeOf = ::estimateSettingsBytes,
        retryAfterMs = retryAfterMs,
        clock = clock,
        decode = EnvironmentSettingsParser::parse,
    )

    /** Monotonic version incremented whenever a settings asset finishes downloading or is cleared. */
    val completionVersion: Long get() = cache.completionVersion

    /** Reactive stream of [completionVersion] for UI observers. */
    val completionRevision: StateFlow<Long> get() = cache.completionRevision

    // The null UUID and the blank/invisible/default-avatar/BoM texture
    // sentinels can never name a settings asset (CapabilityAssetCache
    // already fails closed on
    // the null UUID alone): a settings slot carrying one (corrupt or
    // hand-edited data) has no asset to fetch, so never download, cache, or
    // record a failure for it, and never serve a poisoned entry.
    private fun isSentinelSettingsId(id: UUID): Boolean = (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) ||
        id == FaceAppearance.BLANK_ID ||
        AvatarTextureSlots.isInvisibleTexture(id) ||
        id == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
        AvatarTextureSlots.isBomSentinel(id)

    /** The parsed settings asset if already cached in memory, null while pending, failed, or unavailable. */
    fun peek(id: UUID): ParsedEnvironmentSettings? = if (isSentinelSettingsId(id)) null else cache.peek(id)

    /** Start (or join) the download and LLSD XML parse. Returns null when neither capability nor disk cache is available. */
    fun request(id: UUID, forceRetry: Boolean = false): Deferred<Result<ParsedEnvironmentSettings>>? = if (isSentinelSettingsId(id)) null else cache.request(id, forceRetry = forceRetry)

    /** Fetch (or return cached) parsed settings asset, throwing [IOException] or [IllegalArgumentException] on failure. */
    suspend fun fetch(id: UUID, forceRetry: Boolean = false): ParsedEnvironmentSettings {
        if (isSentinelSettingsId(id)) throw IOException("Sentinel texture id names no settings asset")
        val deferred = request(id, forceRetry = forceRetry)
            ?: throw IOException("This region does not advertise ViewerAsset")
        return deferred.await().getOrThrow()
    }

    fun failure(id: UUID): Throwable? = if (isSentinelSettingsId(id)) null else cache.failure(id)

    /** Current in-memory settings asset cache ceiling in bytes. */
    val maxCachedBytes: Long get() = cache.maxCachedBytes

    /** Update the in-memory settings cache ceiling and immediately evict oldest completed entries. */
    fun updateCacheLimits(maxCachedBytes: Long) = cache.updateMaxCachedBytes(maxCachedBytes)

    fun trimMemory() = trimMemory(MemoryTrimTier.AGGRESSIVE)

    fun trimMemory(tier: MemoryTrimTier) = cache.trimMemory(tier)

    fun clear() = cache.clear()

    companion object {
        const val DEFAULT_MAX_SETTINGS_CACHE_BYTES: Long = 2L * 1024 * 1024

        internal fun estimateSettingsBytes(settings: ParsedEnvironmentSettings): Long = when (settings) {
            is ParsedEnvironmentSettings.SkySettings -> 2_048L

            is ParsedEnvironmentSettings.WaterSettings -> 1_024L

            is ParsedEnvironmentSettings.DayCycleSettings -> {
                val frameCount = (settings.dayCycle["frames"] as? Map<*, *>)?.size ?: 1
                1_024L + frameCount.coerceAtLeast(1) * 2_048L
            }
        }
    }
}

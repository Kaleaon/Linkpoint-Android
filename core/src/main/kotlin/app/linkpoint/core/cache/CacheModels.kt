package app.linkpoint.core.cache

/**
 * Named persistent disk cache buckets managed by [AssetCacheManager].
 *
 * Total capacity across all buckets can scale all the way up to 100 GiB ([MAX_TOTAL_CACHE_BYTES])
 * using 64-bit [Long] arithmetic.
 */
enum class CacheBucket(
    val dirName: String,
    val label: String,
    val description: String,
    val weight: Float,
    /** Lower numbers are purged first when disk space is tight so avatar glTF/meshes/textures survive longer. */
    val purgePriority: Int,
) {
    SOUNDS(
        dirName = "sounds",
        label = "Local Sounds",
        description = "Ogg Vorbis 3D object, gesture, trigger & ambient loop sounds",
        weight = 0.08f,
        purgePriority = 1,
    ),
    STREAMING(
        dirName = "streaming",
        label = "Streaming Media",
        description = "Media3 parcel audio/video streams, HLS segments & media buffers",
        weight = 0.20f,
        purgePriority = 2,
    ),
    TEXTURES(
        dirName = "textures",
        label = "Textures",
        description = "Compressed J2C/JP2 scene, avatar, sky & UI textures",
        weight = 0.30f,
        purgePriority = 4,
    ),
    MESHES_ASSETS(
        dirName = "meshes_assets",
        label = "Meshes, Anims & Assets",
        description = "Rigged meshes, sculpt maps, animations, notecards & gestures",
        weight = 0.20f,
        purgePriority = 3,
    ),
    GLTF_ASSETS(
        dirName = "gltf_assets",
        label = "glTF & PBR Assets",
        description = "glTF 2.0 PBR materials, converted .glb/.gltf models & avatar PBR data",
        weight = 0.15f,
        purgePriority = 5,
    ),
    DOWNLOADS(
        dirName = "downloads",
        label = "Additional Downloads",
        description = "Map tiles, playlists, web images & general HTTP asset downloads",
        weight = 0.07f,
        purgePriority = 0,
    ),
}

data class BucketStats(
    val bucket: CacheBucket,
    val bytesUsed: Long,
    val limitBytes: Long,
    val entryCount: Int,
    val hits: Long,
    val misses: Long,
    val enabled: Boolean,
)

data class PurgeResult(
    val filesRemoved: Int = 0,
    val bytesFreed: Long = 0L,
) {
    operator fun plus(other: PurgeResult): PurgeResult = PurgeResult(filesRemoved + other.filesRemoved, bytesFreed + other.bytesFreed)
}

/**
 * Threshold policy controlling automatic background eviction of older cached assets.
 */
data class DiskSpacePolicy(
    /** Minimum free disk headroom to preserve; dropping below triggers automatic oldest-first purging. */
    val minFreeDiskBytes: Long = DEFAULT_MIN_FREE_DISK_MB.toLong() * AssetCacheManager.BYTES_PER_MIB,
    /** Cache utilization ratio (0..1) that triggers proactive trimming down to [lowWaterRatio]. */
    val highWaterRatio: Float = 0.90f,
    /** Target utilization ratio (0..1) after a high-water purge sweep. */
    val lowWaterRatio: Float = 0.75f,
    /** Maximum untouched age before an asset becomes eligible for periodic stale eviction (0 disables). */
    val maxAssetAgeMs: Long = DEFAULT_MAX_ASSET_AGE_MS,
    /** Master switch for automatic threshold-based purging. */
    val autoPurgeEnabled: Boolean = true,
) {
    companion object {
        const val MIN_FREE_DISK_MB: Int = 128
        const val DEFAULT_MIN_FREE_DISK_MB: Int = 512
        const val MAX_FREE_DISK_MB: Int = 4096
        const val DEFAULT_MAX_ASSET_AGE_MS: Long = 14L * 24L * 60L * 60L * 1000L // 14 days
    }
}

enum class PurgeReason {
    NONE,
    LOW_DISK_SPACE,
    CACHE_HIGH_WATER,
    STALE_AGE,
    MANUAL_MAINTENANCE,
}

data class AutoPurgeSummary(
    val filesRemoved: Int = 0,
    val bytesFreed: Long = 0L,
    val reason: PurgeReason = PurgeReason.NONE,
    val timestampMs: Long = 0L,
    val diskPressureActive: Boolean = false,
)

data class GridCacheSummary(
    val gridKey: String,
    val bytesUsed: Long,
    val isActive: Boolean,
    val reclaimableBytes: Long = bytesUsed,
    val preservedBytes: Long = (bytesUsed - reclaimableBytes).coerceAtLeast(0L),
)

/**
 * Classifies whether an [ExternalStorageContributor] is deleted during manual cache clears
 * initiated from Cache Settings and whether routine automatic sweeps may reclaim it.
 *
 * Contributors marked [PRESERVED_ON_MANUAL_CLEAR] are never deleted by manual clears, routine
 * high-water sweeps, manual maintenance sweeps, or [AssetCacheManager.enforceGlobalBudget];
 * their [ExternalStorageContributor.reclaimer] is invoked only as a last-resort Tier 4 fallback
 * during [PurgeReason.LOW_DISK_SPACE] emergencies after all expendable caches are exhausted.
 */
enum class ExternalStorageClearLifecycle {
    /** Reclaimed when clearing a single grid (and when clearing all grids). */
    CLEARED_ON_GRID_CLEAR,

    /** Reclaimed only when clearing all grids (not during a single-grid clear). */
    CLEARED_ON_ALL_GRIDS_CLEAR,

    /**
     * Preserved across manual single-grid/all-grid cache clears and routine budget/high-water
     * sweeps; eligible only for Tier 4 [PurgeReason.LOW_DISK_SPACE] emergency reclamation.
     */
    PRESERVED_ON_MANUAL_CLEAR,
}

/**
 * Immutable point-in-time storage breakdown returned by an [ExternalStorageContributor] so
 * [AssetCacheManager] reads shared and per-grid bytes from a single consistent snapshot.
 *
 * When [sharedReclaimableBytes] is non-null, [AssetCacheManager.overview] uses it (clamped to
 * `0..sharedBytes`) as the portion of [sharedBytes] reclaimable during Clear All Grids and
 * attributes the remainder to preserved shared bytes; when null, [ExternalStorageContributor.clearLifecycle]
 * determines whether all of [sharedBytes] is reclaimable or preserved.
 */
data class ExternalStorageSnapshot(
    val sharedBytes: Long = 0L,
    val perGridBytes: Map<String, Long> = emptyMap(),
    val sharedReclaimableBytes: Long? = null,
)

/**
 * Explicit reclamation contract for an [ExternalStorageContributor].
 *
 * Every registered contributor must pass either a real [Reclaimable] callback or a documented
 * [Exempt] reason so silent no-op registrations are rejected at compile time.
 */
sealed interface ExternalStorageReclaimPolicy {
    /** Contributor frees bytes during tiered sweeps via [reclaimer]. */
    data class Reclaimable(
        val reclaimer: (bytesToFree: Long) -> PurgeResult,
    ) : ExternalStorageReclaimPolicy

    /**
     * Contributor is explicitly exempt from automatic byte reclamation (for example, a small
     * structural metadata index whose blob payload is reclaimed separately).
     */
    data class Exempt(
        val reason: String,
    ) : ExternalStorageReclaimPolicy {
        init {
            require(reason.isNotBlank()) { "Exemption reason must not be blank" }
        }
    }
}

/**
 * Pure-JVM hook for app-private storage outside [CacheBucket] directories (such as AndroidX
 * WebKit per-grid profiles and ML Kit offline translation packs) so [AssetCacheManager] can
 * include them in [CacheOverview] and reclaim unused storage during low-disk or high-water sweeps
 * without adding Android dependencies to `:core`.
 */
data class ExternalStorageContributor(
    val id: String,
    /** Lower values are reclaimed first during low-disk and high-water sweeps. */
    val purgePriority: Int = 0,
    /** App-wide / shared storage bytes that cannot be attributed to a single grid. */
    val bytesUsedProvider: () -> Long = { 0L },
    /** Explicit reclamation policy ([ExternalStorageReclaimPolicy.Reclaimable] or [ExternalStorageReclaimPolicy.Exempt]). */
    val reclaimPolicy: ExternalStorageReclaimPolicy,
    /** Optional per-grid storage bytes keyed by [GridCacheKey]; merged into [CacheOverview.gridEntries]. */
    val perGridBytesProvider: () -> Map<String, Long> = { emptyMap() },
    /**
     * Optional atomic snapshot provider returning shared and per-grid bytes from a single
     * immutable snapshot. When provided, [readSnapshot] invokes this once instead of calling
     * [bytesUsedProvider] and [perGridBytesProvider] separately.
     */
    val snapshotProvider: (() -> ExternalStorageSnapshot)? = null,
    /** Classifies whether manual single-grid or all-grid cache clears delete this contributor. */
    val clearLifecycle: ExternalStorageClearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
) {
    /**
     * Convenience constructor for reclaimable contributors that supply an explicit [reclaimer]
     * callback without a silent no-op default.
     */
    constructor(
        id: String,
        purgePriority: Int = 0,
        bytesUsedProvider: () -> Long = { 0L },
        reclaimer: (bytesToFree: Long) -> PurgeResult,
        perGridBytesProvider: () -> Map<String, Long> = { emptyMap() },
        snapshotProvider: (() -> ExternalStorageSnapshot)? = null,
        clearLifecycle: ExternalStorageClearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
    ) : this(
        id = id,
        purgePriority = purgePriority,
        bytesUsedProvider = bytesUsedProvider,
        reclaimPolicy = ExternalStorageReclaimPolicy.Reclaimable(reclaimer),
        perGridBytesProvider = perGridBytesProvider,
        snapshotProvider = snapshotProvider,
        clearLifecycle = clearLifecycle,
    )

    /** Invokes [ExternalStorageReclaimPolicy.Reclaimable.reclaimer] or returns an empty [PurgeResult] when explicitly [ExternalStorageReclaimPolicy.Exempt]. */
    val reclaimer: (bytesToFree: Long) -> PurgeResult
        get() = when (val policy = reclaimPolicy) {
            is ExternalStorageReclaimPolicy.Reclaimable -> policy.reclaimer
            is ExternalStorageReclaimPolicy.Exempt -> { _ -> PurgeResult() }
        }

    /**
     * Reads shared and per-grid bytes from [snapshotProvider] when present, falling back to
     * [bytesUsedProvider] and [perGridBytesProvider] for legacy single- or split-callback
     * contributors. Failures degrade safely to zero bytes.
     */
    fun readSnapshot(): ExternalStorageSnapshot {
        val atomicProvider = snapshotProvider
        if (atomicProvider != null) {
            return runCatching { atomicProvider() }.getOrDefault(ExternalStorageSnapshot())
        }
        val sharedBytes = runCatching { bytesUsedProvider() }.getOrDefault(0L)
        val perGridBytes = runCatching { perGridBytesProvider() }.getOrDefault(emptyMap())
        return ExternalStorageSnapshot(
            sharedBytes = sharedBytes,
            perGridBytes = perGridBytes,
        )
    }
}

data class CacheLocationChangeResult(
    val changed: Boolean,
    val cleanupWarnings: List<String> = emptyList(),
)

data class CacheOverview(
    val totalBytesUsed: Long,
    val totalLimitBytes: Long,
    val freeDiskBytes: Long,
    val externalLocation: Boolean,
    val rootPath: String,
    val buckets: List<BucketStats>,
    val minFreeDiskBytes: Long = DiskSpacePolicy.DEFAULT_MIN_FREE_DISK_MB.toLong() * AssetCacheManager.BYTES_PER_MIB,
    val autoPurgeEnabled: Boolean = true,
    val diskPressureActive: Boolean = false,
    val totalAutoPurgedFiles: Int = 0,
    val totalAutoPurgedBytes: Long = 0L,
    val lastAutoPurgeMs: Long = 0L,
    val lastPurgeReason: PurgeReason = PurgeReason.NONE,
    val activeGridKey: String = GridCacheKey.DEFAULT,
    val allGridsBytesUsed: Long = totalBytesUsed,
    val cachedGridCount: Int = 1,
    val gridEntries: List<GridCacheSummary> = emptyList(),
    val externalContributorBytes: Map<String, Long> = emptyMap(),
    val externalContributorsTotalBytes: Long = externalContributorBytes.values.sum(),
    val activeGridBytesUsed: Long = totalBytesUsed,
    val sharedExternalBytesUsed: Long = 0L,
    val sharedExternalContributorBytes: Map<String, Long> = emptyMap(),
    val activeGridReclaimableBytes: Long = activeGridBytesUsed,
    val activeGridPreservedBytes: Long = (activeGridBytesUsed - activeGridReclaimableBytes).coerceAtLeast(0L),
    val allGridsReclaimableBytes: Long = allGridsBytesUsed,
    val allGridsPreservedBytes: Long = (allGridsBytesUsed - allGridsReclaimableBytes).coerceAtLeast(0L),
    val sharedReclaimableExternalBytes: Long = sharedExternalBytesUsed,
    val sharedPreservedExternalBytes: Long = (sharedExternalBytesUsed - sharedReclaimableExternalBytes).coerceAtLeast(0L),
    val clearAllReclaimableBytes: Long = allGridsReclaimableBytes + sharedReclaimableExternalBytes,
) {
    /**
     * Total bytes counted against [totalLimitBytes] across all grids and shared external storage.
     * Matches [AssetCacheManager.allGridsTotalBytesUsed] for the same snapshot.
     */
    val enforcedGlobalBytesUsed: Long
        get() = allGridsBytesUsed.coerceAtLeast(0L) + sharedExternalBytesUsed.coerceAtLeast(0L)
}

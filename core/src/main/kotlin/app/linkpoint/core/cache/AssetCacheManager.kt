package app.linkpoint.core.cache

import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong

/**
 * Coordinates all persistent disk cache buckets (up to 100 GiB total) across:
 *  - [sounds]: local Ogg Vorbis 3D/gesture/ambient sound files
 *  - [textures]: compressed J2C/JP2 texture downloads
 *  - [meshesAssets]: rigged meshes, sculpt maps, `.anim` keyframes, notecards, & gestures
 *  - [gltfAssets]: glTF 2.0 PBR materials, converted `.glb`/`.gltf` models & avatar PBR data
 *  - [downloads]: general cacheable HTTP downloads (`CachingHttp`) + external download/image caches
 *  - streaming media: tracked & cleared via [externalBytesProvider]/[externalClearer] (Media3 cache)
 */
class AssetCacheManager(
    initialRootDir: File,
    initialTotalLimitBytes: Long = DEFAULT_TOTAL_CACHE_MB.toLong() * BYTES_PER_MIB,
    initialPolicy: DiskSpacePolicy = DiskSpacePolicy(),
    internal val externalBytesProvider: (CacheBucket) -> Long = { 0L },
    private val externalEntryCountProvider: (CacheBucket) -> Int = { 0 },
    internal val externalClearer: (CacheBucket) -> Unit = {},
    internal val externalReclaimer: (CacheBucket, Long) -> PurgeResult = { _, _ -> PurgeResult() },
    internal val externalAgePurger: (CacheBucket, Long) -> PurgeResult = { _, _ -> PurgeResult() },
    internal val freeSpaceProvider: (File) -> Long = { dir ->
        var probe: File? = dir
        while (probe != null && !probe.exists()) probe = probe.parentFile
        probe?.usableSpace ?: 0L
    },
    initialGridKey: String = GridCacheKey.DEFAULT,
    initialBucketEnabled: Map<CacheBucket, Boolean> = emptyMap(),
    eagerScan: Boolean = true,
    internal val externalStorageContributors: List<ExternalStorageContributor> = emptyList(),
    internal val onStreamingDirDeleted: (File) -> Unit = {},
    initialExternalLocation: Boolean = false,
) {
    private data class BucketOverviewSnapshot(
        val bucket: CacheBucket,
        val disk: DiskByteCache.StatsSnapshot?,
        val limitBytes: Long,
        val enabled: Boolean,
    )

    private data class OverviewSnapshot(
        val buckets: List<BucketOverviewSnapshot>,
        val totalLimitBytes: Long,
        val externalLocation: Boolean,
        val rootDir: File,
        val gridsRoot: File,
        val policy: DiskSpacePolicy,
        val totalAutoPurgedFiles: Int,
        val totalAutoPurgedBytes: Long,
        val lastAutoPurgeMs: Long,
        val lastPurgeReason: PurgeReason,
        val activeGridKey: String,
        val topologyGeneration: Long,
        val cachedInactiveSummary: InactiveGridSummary?,
    )

    internal data class BucketLimits(
        val sounds: Long,
        val textures: Long,
        val meshesAssets: Long,
        val gltfAssets: Long,
        val downloads: Long,
        val mapTiles: Long,
    )

    internal data class ManagedDiskCache(
        val bucket: CacheBucket,
        val dirName: String,
        val label: String,
        val cache: DiskByteCache,
    )

    // Lock ordering: `purgeLock` -> `mutationLock` -> `lock`.
    // `mutationLock` must never acquire `purgeLock`, and `lock` is strictly scoped to O(1)
    // in-memory state reads/updates so metadata readers never block on disk I/O.
    internal val lock = Any()
    internal val purgeLock = Any()
    internal val mutationLock = Any()
    internal var baseRootDir: File = if (eagerScan) initialRootDir.apply { mkdirs() } else initialRootDir
    internal var activeGridKey: String = GridCacheKey.sanitize(initialGridKey)
    internal var rootDir: File = if (eagerScan) {
        gridDirectoryLocked(activeGridKey).apply { mkdirs() }
    } else {
        gridDirectoryLocked(activeGridKey)
    }
    private var externalLocation: Boolean = initialExternalLocation

    /** Returns an immutable snapshot of all registered [ExternalStorageContributor] descriptors. */
    fun registeredExternalStorageContributors(): List<ExternalStorageContributor> = externalStorageContributors.toList()
    internal var totalLimitBytes: Long = initialTotalLimitBytes.coerceIn(0L, MAX_TOTAL_CACHE_BYTES)
    internal var policy: DiskSpacePolicy = initialPolicy
    private val bucketEnabled = CacheBucket.entries.associateWith { bucket ->
        initialBucketEnabled[bucket] ?: true
    }.toMutableMap()
    internal var totalAutoPurgedFiles: Int = 0
    internal var totalAutoPurgedBytes: Long = 0L
    internal var lastAutoPurgeMs: Long = 0L
    internal var lastPurgeReason: PurgeReason = PurgeReason.NONE
    internal var gridTopologyGeneration: Long = 0L
    internal var cachedInactiveGridSummary: InactiveGridSummary? = null
    internal val mutationGeneration: AtomicLong = AtomicLong(0L)

    @Volatile
    internal var diskPressureState: Boolean = false

    @Volatile
    internal var inactiveGridDirectorySizeProvider: (File) -> Long = ::directorySizeBytes

    @Volatile
    internal var beforeInactiveGridDeleteHook: ((gridKey: String, target: File) -> Unit)? = null

    @Volatile
    internal var beforeCollectInactiveUnitsHook: (() -> Unit)? = null

    @Volatile
    internal var onCollectInactiveFileHook: ((gridKey: String, file: File) -> Unit)? = null

    @Volatile
    internal var deleteTreeAction: (File) -> Boolean = { it.deleteRecursively() }

    fun setDeleteTreeActionForTesting(action: (File) -> Boolean): (File) -> Boolean {
        val previous = deleteTreeAction
        deleteTreeAction = action
        return previous
    }

    // Initialize each bucket with its real computed budget so cold launch never trims existing files to 1 byte.
    val sounds = DiskByteCache(
        initialDir = File(rootDir, CacheBucket.SOUNDS.dirName),
        initialMaxBytes = bucketLimitBytesLocked(CacheBucket.SOUNDS),
        initialEnabled = bucketEnabled[CacheBucket.SOUNDS] != false,
        eagerScan = eagerScan,
    )
    val textures = DiskByteCache(
        initialDir = File(rootDir, CacheBucket.TEXTURES.dirName),
        initialMaxBytes = bucketLimitBytesLocked(CacheBucket.TEXTURES),
        initialEnabled = bucketEnabled[CacheBucket.TEXTURES] != false,
        eagerScan = eagerScan,
    )
    val meshesAssets = DiskByteCache(
        initialDir = File(rootDir, CacheBucket.MESHES_ASSETS.dirName),
        initialMaxBytes = bucketLimitBytesLocked(CacheBucket.MESHES_ASSETS),
        initialEnabled = bucketEnabled[CacheBucket.MESHES_ASSETS] != false,
        eagerScan = eagerScan,
    )
    val gltfAssets = DiskByteCache(
        initialDir = File(rootDir, CacheBucket.GLTF_ASSETS.dirName),
        initialMaxBytes = bucketLimitBytesLocked(CacheBucket.GLTF_ASSETS),
        initialEnabled = bucketEnabled[CacheBucket.GLTF_ASSETS] != false,
        eagerScan = eagerScan,
    )
    val downloads = DiskByteCache(
        initialDir = File(rootDir, CacheBucket.DOWNLOADS.dirName),
        initialMaxBytes = downloadsDiskLimitBytesLocked(),
        initialEnabled = bucketEnabled[CacheBucket.DOWNLOADS] != false,
        eagerScan = eagerScan,
    )
    val mapTiles = DiskByteCache(
        initialDir = File(rootDir, MAP_TILES_DIR_NAME),
        initialMaxBytes = mapTilesDiskLimitBytesLocked(),
        initialEnabled = bucketEnabled[CacheBucket.DOWNLOADS] != false,
        eagerScan = eagerScan,
    )

    init {
        val pressureCheck: () -> Boolean = { diskPressureState }
        sounds.isDiskPressureActive = pressureCheck
        textures.isDiskPressureActive = pressureCheck
        meshesAssets.isDiskPressureActive = pressureCheck
        gltfAssets.isDiskPressureActive = pressureCheck
        downloads.isDiskPressureActive = pressureCheck
        mapTiles.isDiskPressureActive = pressureCheck
    }

    /** Active persistent disk cache for map tiles, or `null` when disabled or below [MIN_DOWNLOAD_CACHE_BYTES]. */
    fun activeMapTileDiskCache(): DiskByteCache? = mapTiles.takeIf { it.enabled && it.maxBytes() >= MIN_DOWNLOAD_CACHE_BYTES }

    /** True while free disk headroom is in the low-space hysteresis band and new cache writes are paused. */
    fun isDiskPressureActive(): Boolean = diskPressureState

    /** Ensures every managed disk cache bucket has completed directory indexing and limit enforcement. */
    fun ensureIndexed() {
        for (managed in allManagedDiskCaches()) {
            managed.cache.ensureIndexed()
        }
    }

    fun allDiskCaches(): List<Pair<CacheBucket, DiskByteCache>> = listOf(
        CacheBucket.DOWNLOADS to downloads,
        CacheBucket.SOUNDS to sounds,
        CacheBucket.MESHES_ASSETS to meshesAssets,
        CacheBucket.TEXTURES to textures,
        CacheBucket.GLTF_ASSETS to gltfAssets,
    )

    internal fun allManagedDiskCaches(): List<ManagedDiskCache> = listOf(
        ManagedDiskCache(CacheBucket.DOWNLOADS, CacheBucket.DOWNLOADS.dirName, CacheBucket.DOWNLOADS.label, downloads),
        ManagedDiskCache(CacheBucket.DOWNLOADS, MAP_TILES_DIR_NAME, "Map Tiles", mapTiles),
        ManagedDiskCache(CacheBucket.SOUNDS, CacheBucket.SOUNDS.dirName, CacheBucket.SOUNDS.label, sounds),
        ManagedDiskCache(CacheBucket.MESHES_ASSETS, CacheBucket.MESHES_ASSETS.dirName, CacheBucket.MESHES_ASSETS.label, meshesAssets),
        ManagedDiskCache(CacheBucket.TEXTURES, CacheBucket.TEXTURES.dirName, CacheBucket.TEXTURES.label, textures),
        ManagedDiskCache(CacheBucket.GLTF_ASSETS, CacheBucket.GLTF_ASSETS.dirName, CacheBucket.GLTF_ASSETS.label, gltfAssets),
    )

    /** Active per-grid cache namespace key (`<baseRoot>/grids/<activeGridKey>`). */
    fun activeGridKey(): String = synchronized(lock) { activeGridKey }

    /** Base cache root directory containing the `grids/` namespace tree. */
    fun baseRootDirectory(): File = synchronized(lock) { baseRootDir }

    /** Active grid's cache root directory (`<baseRoot>/grids/<activeGridKey>`). */
    fun rootDirectory(): File = synchronized(lock) { rootDir }

    /** Directory for a specific grid cache key under `<baseRoot>/grids/`. */
    fun gridDirectory(gridKey: String): File = synchronized(lock) {
        gridDirectoryLocked(GridCacheKey.sanitize(gridKey))
    }

    /**
     * Read-only lookup for a cached asset entry under [gridKey] and [bucket] without switching the
     * active grid, modifying timestamps, or performing any network I/O.
     */
    fun readCachedBytesForGrid(
        gridKey: String,
        bucket: CacheBucket,
        key: String,
    ): ByteArray? {
        if (bucket == CacheBucket.STREAMING || key.isBlank()) return null
        val sanitizedGrid = GridCacheKey.sanitize(gridKey)
        val activeGrid = synchronized(lock) { activeGridKey }
        if (sanitizedGrid == activeGrid) {
            diskCacheFor(bucket)?.let { cache ->
                return cache.get(key)
            }
        }
        val bucketDir = File(gridDirectory(sanitizedGrid), bucket.dirName)
        if (!bucketDir.isDirectory) return null
        val file = File(bucketDir, DiskByteCache.hashedFileName(key))
        if (!file.isFile) return null
        return runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Read-only presence check for a cached asset entry under [gridKey] and [bucket] without
     * switching the active grid or opening any network sockets.
     */
    fun hasCachedEntryForGrid(
        gridKey: String,
        bucket: CacheBucket,
        key: String,
    ): Boolean {
        if (bucket == CacheBucket.STREAMING || key.isBlank()) return false
        val bucketDir = File(gridDirectory(gridKey), bucket.dirName)
        if (!bucketDir.isDirectory) return false
        val file = File(bucketDir, DiskByteCache.hashedFileName(key))
        return file.isFile && file.length() > 0L
    }

    /**
     * Switch all managed disk cache buckets to [gridKey]'s isolated subdirectory without deleting
     * the previous grid's cached files. Returns `true` if the active grid actually changed.
     */
    fun switchGrid(gridKey: String): Boolean {
        val nextKey = GridCacheKey.sanitize(gridKey)
        if (synchronized(lock) { activeGridKey == nextKey }) return false
        val _ = mutationGeneration.incrementAndGet()
        synchronized(mutationLock) {
            val nextDir = synchronized(lock) {
                if (activeGridKey == nextKey) return false
                activeGridKey = nextKey
                val dir = gridDirectoryLocked(nextKey)
                rootDir = dir
                invalidateInactiveGridSummaryLocked()
                dir
            }
            nextDir.mkdirs()
            for (managed in allManagedDiskCaches()) {
                managed.cache.switchDirectory(File(nextDir, managed.dirName), clearPreviousDir = false)
            }
            val limits = synchronized(lock) {
                invalidateInactiveGridSummaryLocked()
                computeBucketLimitsLocked()
            }
            applyBucketLimits(limits)
            return true
        }
    }

    /** List all grid cache keys that currently have a directory on disk under `<baseRoot>/grids/`. */
    fun cachedGridKeys(): List<String> {
        val (gridsRoot, currentActiveKey) = synchronized(lock) {
            File(baseRootDir, GRIDS_DIR_NAME) to activeGridKey
        }
        val dirs = gridsRoot.listFiles()?.filter { it.isDirectory }?.map { it.name }?.sorted().orEmpty()
        return if (currentActiveKey in dirs) dirs else (dirs + currentActiveKey).sorted()
    }

    /** Total cached bytes across all grids on disk (active grid + inactive grid directories). */
    fun allGridsTotalBytesUsed(): Long = allGridsTotalBytesUsed(shouldAbort = { false })

    internal fun allGridsTotalBytesUsed(shouldAbort: () -> Boolean): Long {
        if (shouldAbort()) return 0L
        val (gridsRoot, currentActiveKey, generation, cachedSummary) = synchronized(lock) {
            InactiveScanRequest(
                gridsRoot = File(baseRootDir, GRIDS_DIR_NAME),
                activeGridKey = activeGridKey,
                topologyGeneration = gridTopologyGeneration,
                cachedSummary = cachedInactiveGridSummary,
            )
        }
        val activeGridBytes = totalBytesUsedOffLock().coerceAtLeast(0L)
        if (shouldAbort()) return activeGridBytes
        val contributorsBytes = externalContributorsBytesUsedOffLock()
        if (shouldAbort()) return activeGridBytes + contributorsBytes
        val inactiveSummary = resolveInactiveGridSummary(
            gridsRoot = gridsRoot,
            currentActiveGridKey = currentActiveKey,
            topologyGeneration = generation,
            cachedSummary = cachedSummary,
            shouldAbort = shouldAbort,
        )
        return activeGridBytes + contributorsBytes + inactiveSummary.bytesUsed
    }

    fun totalLimitBytes(): Long = synchronized(lock) { totalLimitBytes }

    fun diskSpacePolicy(): DiskSpacePolicy = synchronized(lock) { policy }

    fun setDiskSpacePolicy(newPolicy: DiskSpacePolicy) {
        synchronized(lock) {
            policy = newPolicy.copy(
                minFreeDiskBytes = newPolicy.minFreeDiskBytes.coerceAtLeast(0L),
                highWaterRatio = newPolicy.highWaterRatio.coerceIn(0.50f, 0.99f),
                lowWaterRatio = newPolicy.lowWaterRatio.coerceIn(0.25f, newPolicy.highWaterRatio.coerceIn(0.50f, 0.99f)),
                maxAssetAgeMs = newPolicy.maxAssetAgeMs.coerceAtLeast(0L),
            )
            if (policy.minFreeDiskBytes <= 0L) {
                diskPressureState = false
            }
        }
    }

    fun setTotalLimitMb(limitMb: Int) {
        setTotalLimitBytes(limitMb.coerceIn(0, MAX_TOTAL_CACHE_MB).toLong() * BYTES_PER_MIB)
    }

    fun setTotalLimitBytes(bytes: Long) {
        val limits = synchronized(lock) {
            totalLimitBytes = bytes.coerceIn(0L, MAX_TOTAL_CACHE_BYTES)
            computeBucketLimitsLocked()
        }
        applyBucketLimits(limits)
    }

    fun isBucketEnabled(bucket: CacheBucket): Boolean = synchronized(lock) { bucketEnabled[bucket] ?: true }

    fun setBucketEnabled(bucket: CacheBucket, enabled: Boolean) {
        val limits = synchronized(lock) {
            bucketEnabled[bucket] = enabled
            for (cache in diskCachesFor(bucket)) {
                cache.enabled = enabled
            }
            computeBucketLimitsLocked()
        }
        applyBucketLimits(limits)
    }

    fun configureLocation(
        newRootDir: File,
        isExternal: Boolean,
        clearOldLocation: Boolean = true,
        onTargetPrepared: () -> Unit = {},
        onBeforeDeleteOldRoot: (nextGridRoot: File) -> Unit = {},
    ): CacheLocationChangeResult {
        if (synchronized(lock) { baseRootDir.absolutePath != newRootDir.absolutePath }) {
            val _ = mutationGeneration.incrementAndGet()
        }
        synchronized(mutationLock) {
            val (samePath, activeKeySnapshot) = synchronized(lock) {
                if (baseRootDir.absolutePath == newRootDir.absolutePath) {
                    externalLocation = isExternal
                    true to activeGridKey
                } else {
                    false to activeGridKey
                }
            }
            if (samePath) {
                return CacheLocationChangeResult(changed = false)
            }

            // Phase 1: Validate and prepare target directories before mutating any root state.
            ensureWritableDirectory(newRootDir, "cache directory")
            val nextGridRoot = File(File(newRootDir, GRIDS_DIR_NAME), activeKeySnapshot)
            ensureWritableDirectory(nextGridRoot, "grid cache directory")
            for (managed in allManagedDiskCaches()) {
                ensureWritableDirectory(File(nextGridRoot, managed.dirName), "${managed.label} cache directory")
            }

            onTargetPrepared()

            // Phase 2: Commit new root state and switch all managed caches atomically without old-dir deletion.
            val oldBaseRoot = synchronized(lock) {
                val previousBase = baseRootDir
                baseRootDir = newRootDir
                rootDir = nextGridRoot
                externalLocation = isExternal
                invalidateInactiveGridSummaryLocked()
                previousBase
            }
            for (managed in allManagedDiskCaches()) {
                managed.cache.switchDirectory(File(nextGridRoot, managed.dirName), clearPreviousDir = false)
            }

            onBeforeDeleteOldRoot(nextGridRoot)

            // Phase 3: Best-effort cleanup of old root after cutover.
            val cleanupWarnings = mutableListOf<String>()
            if (clearOldLocation && oldBaseRoot.exists()) {
                notifyStreamingDirsUnderBaseRoot(oldBaseRoot)
                if (!deleteTreeChecked(oldBaseRoot)) {
                    cleanupWarnings += "Failed to remove previous cache directory (${oldBaseRoot.name})"
                }
            }
            val limits = synchronized(lock) {
                invalidateInactiveGridSummaryLocked()
                computeBucketLimitsLocked()
            }
            applyBucketLimits(limits)
            return CacheLocationChangeResult(
                changed = true,
                cleanupWarnings = cleanupWarnings,
            )
        }
    }

    private fun ensureWritableDirectory(dir: File, description: String) {
        if (dir.exists()) {
            if (!dir.isDirectory) {
                throw IOException("Could not create $description: ${dir.absolutePath}")
            }
        } else if (!dir.mkdirs() && !dir.isDirectory) {
            throw IOException("Could not create $description: ${dir.absolutePath}")
        }
        if (!dir.canWrite()) {
            throw IOException("Cache directory is not writable: ${dir.absolutePath}")
        }
    }

    fun bucketLimitBytes(bucket: CacheBucket): Long = synchronized(lock) { bucketLimitBytesLocked(bucket) }

    fun clearBucket(bucket: CacheBucket) {
        val _ = mutationGeneration.incrementAndGet()
        synchronized(mutationLock) {
            val errors = mutableListOf<String>()
            for (cache in diskCachesFor(bucket)) {
                try {
                    cache.clear()
                } catch (e: IOException) {
                    errors += e.message ?: "Failed to clear ${bucket.label} cache"
                }
            }
            try {
                externalClearer(bucket)
            } catch (e: Exception) {
                errors += e.message?.takeIf { it.isNotBlank() } ?: "Failed to clear external ${bucket.label} cache"
            }
            val limits = synchronized(lock) { computeBucketLimitsLocked() }
            applyBucketLimits(limits)
            if (errors.isNotEmpty()) {
                throw IOException(errors.first())
            }
        }
    }

    /** Clear all cache buckets for the currently active grid only, leaving other grids intact. */
    fun clearAll() {
        val _ = mutationGeneration.incrementAndGet()
        synchronized(mutationLock) {
            clearActiveGridBucketsOffLock()
        }
    }

    /** Clear cached files for a specific [gridKey] without affecting other grids. */
    fun clearGrid(gridKey: String) {
        val targetKey = GridCacheKey.sanitize(gridKey)
        val _ = mutationGeneration.incrementAndGet()
        synchronized(mutationLock) {
            val inactiveTargetDir = synchronized(lock) {
                if (targetKey == activeGridKey) null else gridDirectoryLocked(targetKey)
            }
            var failureMessage: String? = null
            try {
                if (inactiveTargetDir == null) {
                    clearActiveGridBucketsOffLock()
                } else if (inactiveTargetDir.exists()) {
                    notifyStreamingDirDeleted(File(inactiveTargetDir, CacheBucket.STREAMING.dirName))
                    if (!deleteTreeChecked(inactiveTargetDir)) {
                        failureMessage = "Failed to delete cached files for grid \"$targetKey\"."
                    }
                }
            } finally {
                synchronized(lock) {
                    invalidateInactiveGridSummaryLocked()
                }
            }
            if (failureMessage != null) {
                throw IOException(failureMessage)
            }
        }
    }

    /**
     * Clear caches for the active grid, delete all other per-grid cache directories under
     * `<baseRoot>/grids/`, and remove any legacy un-namespaced bucket directories under `<baseRoot>`.
     */
    fun clearAllGrids() {
        val _ = mutationGeneration.incrementAndGet()
        synchronized(mutationLock) {
            val errors = mutableListOf<String>()
            try {
                clearActiveGridBucketsOffLock()
            } catch (e: IOException) {
                errors += e.message ?: "Failed to clear active grid cache"
            }
            val (baseRoot, currentActiveKey) = synchronized(lock) {
                baseRootDir to activeGridKey
            }
            val gridsRoot = File(baseRoot, GRIDS_DIR_NAME)
            gridsRoot.listFiles()?.forEach { child ->
                if (child.isDirectory && child.name != currentActiveKey) {
                    notifyStreamingDirDeleted(File(child, CacheBucket.STREAMING.dirName))
                    if (!deleteTreeChecked(child)) {
                        errors += "Failed to delete cached grid \"${child.name}\""
                    }
                }
            }
            val legacyFailures = cleanupLegacyUnnamespacedOffLock(baseRoot)
            if (legacyFailures > 0) {
                errors += "Failed to delete $legacyFailures legacy cache directorie(s)"
            }
            synchronized(lock) {
                invalidateInactiveGridSummaryLocked()
            }
            if (errors.isNotEmpty()) {
                throw IOException("Failed to clear all grid caches (${errors.size} error(s)): ${errors.first()}")
            }
        }
    }

    /** Remove any legacy un-namespaced bucket directories directly under `<baseRoot>`. */
    fun cleanupLegacyUnnamespacedCaches() {
        val _ = mutationGeneration.incrementAndGet()
        synchronized(mutationLock) {
            val baseRoot = synchronized(lock) { baseRootDir }
            val _ = cleanupLegacyUnnamespacedOffLock(baseRoot)
        }
    }

    /**
     * Zero-I/O startup snapshot reading only in-memory configuration, limits, and current bucket
     * stats without invoking [externalBytesProvider], [freeSpaceProvider], or scanning `gridsRoot`.
     */
    fun initialOverview(): CacheOverview = synchronized(lock) {
        val buckets = CacheBucket.entries.map { bucket ->
            val disk = aggregateDiskStats(bucket)
            BucketStats(
                bucket = bucket,
                bytesUsed = disk?.bytesUsed ?: 0L,
                limitBytes = bucketLimitBytesLocked(bucket),
                entryCount = disk?.entryCount ?: 0,
                hits = disk?.hits ?: 0L,
                misses = disk?.misses ?: 0L,
                enabled = bucketEnabled[bucket] ?: true,
            )
        }
        val totalUsed = buckets.sumOf { it.bytesUsed }
        val inactiveSummary = cachedInactiveGridSummary
        val allGridsBytes = totalUsed.coerceAtLeast(0L) + (inactiveSummary?.bytesUsed ?: 0L)
        val gridCount = ((if (totalUsed > 0L) 1 else 0) + (inactiveSummary?.populatedCount ?: 0)).coerceAtLeast(1)
        val gridEntries = buildList(1 + (inactiveSummary?.entries?.size ?: 0)) {
            add(
                GridCacheSummary(
                    gridKey = activeGridKey,
                    bytesUsed = totalUsed.coerceAtLeast(0L),
                    isActive = true,
                ),
            )
            if (inactiveSummary != null) {
                addAll(inactiveSummary.entries)
            }
        }
        CacheOverview(
            totalBytesUsed = totalUsed.coerceAtLeast(0L),
            totalLimitBytes = totalLimitBytes,
            freeDiskBytes = 0L,
            externalLocation = externalLocation,
            rootPath = rootDir.absolutePath,
            buckets = buckets,
            minFreeDiskBytes = policy.minFreeDiskBytes,
            autoPurgeEnabled = policy.autoPurgeEnabled,
            diskPressureActive = diskPressureState,
            totalAutoPurgedFiles = totalAutoPurgedFiles,
            totalAutoPurgedBytes = totalAutoPurgedBytes,
            lastAutoPurgeMs = lastAutoPurgeMs,
            lastPurgeReason = lastPurgeReason,
            activeGridKey = activeGridKey,
            allGridsBytesUsed = allGridsBytes,
            cachedGridCount = gridCount,
            gridEntries = gridEntries,
            activeGridBytesUsed = totalUsed.coerceAtLeast(0L),
            sharedExternalBytesUsed = 0L,
            sharedExternalContributorBytes = emptyMap(),
        )
    }

    fun overview(): CacheOverview {
        val snapshot = synchronized(lock) {
            val bucketSnapshots = CacheBucket.entries.map { bucket ->
                BucketOverviewSnapshot(
                    bucket = bucket,
                    disk = aggregateDiskStats(bucket),
                    limitBytes = bucketLimitBytesLocked(bucket),
                    enabled = bucketEnabled[bucket] ?: true,
                )
            }
            OverviewSnapshot(
                buckets = bucketSnapshots,
                totalLimitBytes = totalLimitBytes,
                externalLocation = externalLocation,
                rootDir = rootDir,
                gridsRoot = File(baseRootDir, GRIDS_DIR_NAME),
                policy = policy,
                totalAutoPurgedFiles = totalAutoPurgedFiles,
                totalAutoPurgedBytes = totalAutoPurgedBytes,
                lastAutoPurgeMs = lastAutoPurgeMs,
                lastPurgeReason = lastPurgeReason,
                activeGridKey = activeGridKey,
                topologyGeneration = gridTopologyGeneration,
                cachedInactiveSummary = cachedInactiveGridSummary,
            )
        }

        val buckets = snapshot.buckets.map { item ->
            val extBytes = externalBytesProvider(item.bucket).coerceAtLeast(0L)
            val extCount = externalEntryCountProvider(item.bucket).coerceAtLeast(0)
            BucketStats(
                bucket = item.bucket,
                bytesUsed = (item.disk?.bytesUsed ?: 0L) + extBytes,
                limitBytes = item.limitBytes,
                entryCount = (item.disk?.entryCount ?: 0) + extCount,
                hits = item.disk?.hits ?: 0L,
                misses = item.disk?.misses ?: 0L,
                enabled = item.enabled,
            )
        }
        val bucketTotalUsed = buckets.sumOf { it.bytesUsed }.coerceAtLeast(0L)
        val sharedContributorBytes = LinkedHashMap<String, Long>(externalStorageContributors.size)
        val totalContributorBytes = LinkedHashMap<String, Long>(externalStorageContributors.size)
        val perGridExternalBytes = LinkedHashMap<String, Long>()
        val perGridSingleClearReclaimableBytes = LinkedHashMap<String, Long>()
        val perGridAllClearReclaimableBytes = LinkedHashMap<String, Long>()
        val perGridPreservedBytes = LinkedHashMap<String, Long>()
        var sharedReclaimableTotal = 0L
        var sharedPreservedTotal = 0L
        for (contributor in externalStorageContributors) {
            val contributorSnapshot = runCatching { contributor.readSnapshot() }
                .getOrDefault(ExternalStorageSnapshot())
            val sharedBytes = contributorSnapshot.sharedBytes.coerceAtLeast(0L)
            if (sharedBytes > 0L) {
                sharedContributorBytes[contributor.id] = sharedBytes
            }
            val explicitSharedReclaimable = contributorSnapshot.sharedReclaimableBytes
            if (explicitSharedReclaimable != null) {
                val clampedReclaimable = explicitSharedReclaimable.coerceIn(0L, sharedBytes)
                sharedReclaimableTotal += clampedReclaimable
                sharedPreservedTotal += sharedBytes - clampedReclaimable
            } else {
                when (contributor.clearLifecycle) {
                    ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
                    ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    -> sharedReclaimableTotal += sharedBytes

                    ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR -> sharedPreservedTotal += sharedBytes
                }
            }
            var perGridSum = 0L
            for ((rawKey, rawBytes) in contributorSnapshot.perGridBytes) {
                val coercedBytes = rawBytes.coerceAtLeast(0L)
                if (coercedBytes <= 0L) continue
                val sanitizedKey = GridCacheKey.sanitize(rawKey)
                perGridSum += coercedBytes
                perGridExternalBytes[sanitizedKey] = (perGridExternalBytes[sanitizedKey] ?: 0L) + coercedBytes
                when (contributor.clearLifecycle) {
                    ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR -> {
                        perGridSingleClearReclaimableBytes[sanitizedKey] =
                            (perGridSingleClearReclaimableBytes[sanitizedKey] ?: 0L) + coercedBytes
                        perGridAllClearReclaimableBytes[sanitizedKey] =
                            (perGridAllClearReclaimableBytes[sanitizedKey] ?: 0L) + coercedBytes
                    }

                    ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR -> {
                        perGridAllClearReclaimableBytes[sanitizedKey] =
                            (perGridAllClearReclaimableBytes[sanitizedKey] ?: 0L) + coercedBytes
                    }

                    ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR -> {
                        perGridPreservedBytes[sanitizedKey] =
                            (perGridPreservedBytes[sanitizedKey] ?: 0L) + coercedBytes
                    }
                }
            }
            totalContributorBytes[contributor.id] = sharedBytes + perGridSum
        }
        val sharedExternalTotal = sharedContributorBytes.values.sum()
        val contributorsTotal = totalContributorBytes.values.sum()
        val activeGridBytes = bucketTotalUsed + (perGridExternalBytes[snapshot.activeGridKey] ?: 0L)
        val activeGridReclaimable = bucketTotalUsed + (perGridSingleClearReclaimableBytes[snapshot.activeGridKey] ?: 0L)
        val activeGridPreserved = perGridPreservedBytes[snapshot.activeGridKey] ?: 0L
        val inactiveSummary = resolveInactiveGridSummary(
            gridsRoot = snapshot.gridsRoot,
            currentActiveGridKey = snapshot.activeGridKey,
            topologyGeneration = snapshot.topologyGeneration,
            cachedSummary = snapshot.cachedInactiveSummary,
        )
        val inactiveDiskBytesByKey = LinkedHashMap<String, Long>()
        for (entry in inactiveSummary.entries) {
            inactiveDiskBytesByKey[entry.gridKey] = entry.bytesUsed.coerceAtLeast(0L)
        }
        val inactiveGridKeys = LinkedHashSet<String>(inactiveDiskBytesByKey.keys)
        for (gridKey in perGridExternalBytes.keys) {
            if (gridKey != snapshot.activeGridKey) {
                inactiveGridKeys.add(gridKey)
            }
        }
        val inactiveEntries = inactiveGridKeys
            .mapNotNull { gridKey ->
                val diskBytes = inactiveDiskBytesByKey[gridKey] ?: 0L
                val totalBytes = (diskBytes + (perGridExternalBytes[gridKey] ?: 0L)).coerceAtLeast(0L)
                if (totalBytes <= 0L) return@mapNotNull null
                val reclaimable = (diskBytes + (perGridSingleClearReclaimableBytes[gridKey] ?: 0L)).coerceAtLeast(0L)
                val preserved = (perGridPreservedBytes[gridKey] ?: 0L).coerceAtLeast(0L)
                GridCacheSummary(
                    gridKey = gridKey,
                    bytesUsed = totalBytes,
                    isActive = false,
                    reclaimableBytes = reclaimable,
                    preservedBytes = preserved,
                )
            }
            .sortedWith(compareByDescending<GridCacheSummary> { it.bytesUsed }.thenBy { it.gridKey })
        val gridEntries = buildList(1 + inactiveEntries.size) {
            add(
                GridCacheSummary(
                    gridKey = snapshot.activeGridKey,
                    bytesUsed = activeGridBytes,
                    isActive = true,
                    reclaimableBytes = activeGridReclaimable,
                    preservedBytes = activeGridPreserved,
                ),
            )
            addAll(inactiveEntries)
        }
        val allGridsBytes = gridEntries.sumOf { it.bytesUsed }
        val allGridsReclaimable = (
            bucketTotalUsed +
                inactiveDiskBytesByKey.values.sum() +
                perGridAllClearReclaimableBytes.values.sum()
            ).coerceAtLeast(0L)
        val allGridsPreserved = gridEntries.sumOf { it.preservedBytes }
        val clearAllReclaimable = (allGridsReclaimable + sharedReclaimableTotal).coerceAtLeast(0L)
        val gridCount = ((if (activeGridBytes > 0L) 1 else 0) + inactiveEntries.size).coerceAtLeast(1)
        val freeDisk = queryFreeDiskBytes(snapshot.rootDir)
        val diskPressure = updateDiskPressureState(freeDisk, snapshot.policy.minFreeDiskBytes)
        return CacheOverview(
            totalBytesUsed = activeGridBytes,
            totalLimitBytes = snapshot.totalLimitBytes,
            freeDiskBytes = freeDisk,
            externalLocation = snapshot.externalLocation,
            rootPath = snapshot.rootDir.absolutePath,
            buckets = buckets,
            minFreeDiskBytes = snapshot.policy.minFreeDiskBytes,
            autoPurgeEnabled = snapshot.policy.autoPurgeEnabled,
            diskPressureActive = diskPressure,
            totalAutoPurgedFiles = snapshot.totalAutoPurgedFiles,
            totalAutoPurgedBytes = snapshot.totalAutoPurgedBytes,
            lastAutoPurgeMs = snapshot.lastAutoPurgeMs,
            lastPurgeReason = snapshot.lastPurgeReason,
            activeGridKey = snapshot.activeGridKey,
            allGridsBytesUsed = allGridsBytes,
            cachedGridCount = gridCount,
            gridEntries = gridEntries,
            externalContributorBytes = totalContributorBytes,
            externalContributorsTotalBytes = contributorsTotal,
            activeGridBytesUsed = activeGridBytes,
            sharedExternalBytesUsed = sharedExternalTotal,
            sharedExternalContributorBytes = sharedContributorBytes,
            activeGridReclaimableBytes = activeGridReclaimable,
            activeGridPreservedBytes = activeGridPreserved,
            allGridsReclaimableBytes = allGridsReclaimable,
            allGridsPreservedBytes = allGridsPreserved,
            sharedReclaimableExternalBytes = sharedReclaimableTotal,
            sharedPreservedExternalBytes = sharedPreservedTotal,
            clearAllReclaimableBytes = clearAllReclaimable,
        )
    }

    /**
     * Evaluate disk space headroom, global cache high-water threshold, and max asset age,
     * automatically purging the oldest assets in avatar-preserving priority order when any
     * threshold is crossed.
     *
     * Eviction order preserves avatar-critical caches (`GLTF_ASSETS` and `TEXTURES`) longest,
     * reclaiming `DOWNLOADS`, `SOUNDS`, and older `MESHES_ASSETS` first.
     */
    fun autoPurgeIfNeeded(
        nowMs: Long = System.currentTimeMillis(),
        forceSweep: Boolean = false,
        shouldAbort: () -> Boolean = { false },
    ): AutoPurgeSummary = autoPurgeIfNeededInternal(
        nowMs = nowMs,
        forceSweep = forceSweep,
        shouldAbort = shouldAbort,
    )

    /** Enforces each bucket's allocated share of [totalLimitBytes] and trims global multi-grid overflow. */
    fun enforceGlobalBudget() {
        enforceGlobalBudgetInternal()
    }

    /**
     * Perform a single bounded cache reclamation pass targeting [bytesToFree] bytes across
     * inactive grids, expendable external storage contributors, external buckets, and active-grid
     * managed buckets without evicting `PRESERVED_ON_MANUAL_CLEAR` contributors.
     */
    fun reclaimBytes(
        bytesToFree: Long,
        shouldAbort: () -> Boolean = { false },
    ): PurgeResult = reclaimBytesInternal(
        bytesToFree = bytesToFree,
        shouldAbort = shouldAbort,
    )

    internal fun computeBucketLimitsLocked(): BucketLimits = BucketLimits(
        sounds = bucketLimitBytesLocked(CacheBucket.SOUNDS),
        textures = bucketLimitBytesLocked(CacheBucket.TEXTURES),
        meshesAssets = bucketLimitBytesLocked(CacheBucket.MESHES_ASSETS),
        gltfAssets = bucketLimitBytesLocked(CacheBucket.GLTF_ASSETS),
        downloads = downloadsDiskLimitBytesLocked(),
        mapTiles = mapTilesDiskLimitBytesLocked(),
    )

    internal fun applyBucketLimits(limits: BucketLimits) {
        sounds.setMaxBytes(limits.sounds)
        textures.setMaxBytes(limits.textures)
        meshesAssets.setMaxBytes(limits.meshesAssets)
        gltfAssets.setMaxBytes(limits.gltfAssets)
        downloads.setMaxBytes(limits.downloads)
        mapTiles.setMaxBytes(limits.mapTiles)
    }

    /**
     * Reserve non-overlapping quarters of [CacheBucket.DOWNLOADS] for [downloads], [mapTiles],
     * `downloads_http`, and `downloads_coil`, assigning any integer-division remainder (0..3 bytes)
     * to [downloads] so their combined cap equals 100% of the DOWNLOADS bucket budget. When the
     * quarter share falls below [MIN_DOWNLOAD_CACHE_BYTES], `downloads_http` and `downloads_coil`
     * are disabled (0 bytes) and their unused shares remain available to [downloads].
     */
    private fun downloadsDiskLimitBytesLocked(): Long {
        val totalDownloads = bucketLimitBytesLocked(CacheBucket.DOWNLOADS)
        if (totalDownloads <= 0L) return 0L
        val quarterShare = totalDownloads / 4L
        val reservedOtherShares = if (quarterShare >= MIN_DOWNLOAD_CACHE_BYTES) {
            quarterShare * 3L // mapTiles + downloads_http + downloads_coil
        } else {
            quarterShare // mapTiles only; downloads_http and downloads_coil are 0 below threshold
        }
        return (totalDownloads - reservedOtherShares).coerceAtLeast(0L)
    }

    private fun mapTilesDiskLimitBytesLocked(): Long {
        val totalDownloads = bucketLimitBytesLocked(CacheBucket.DOWNLOADS)
        if (totalDownloads <= 0L) return 0L
        return (totalDownloads / 4L).coerceAtLeast(0L)
    }

    private fun bucketLimitBytesLocked(bucket: CacheBucket): Long {
        if (bucketEnabled[bucket] == false || totalLimitBytes <= 0L) return 0L
        val activeWeight = CacheBucket.entries
            .filter { bucketEnabled[it] != false }
            .sumOf { it.weight.toDouble() }
        if (activeWeight <= 0.0) return 0L
        return ((totalLimitBytes.toDouble() * bucket.weight.toDouble()) / activeWeight)
            .roundToLong()
            .coerceIn(0L, totalLimitBytes)
    }

    private fun diskCacheFor(bucket: CacheBucket): DiskByteCache? = when (bucket) {
        CacheBucket.SOUNDS -> sounds
        CacheBucket.TEXTURES -> textures
        CacheBucket.MESHES_ASSETS -> meshesAssets
        CacheBucket.GLTF_ASSETS -> gltfAssets
        CacheBucket.DOWNLOADS -> downloads
        CacheBucket.STREAMING -> null
    }

    internal fun diskCachesFor(bucket: CacheBucket): List<DiskByteCache> = when (bucket) {
        CacheBucket.SOUNDS -> listOf(sounds)
        CacheBucket.TEXTURES -> listOf(textures)
        CacheBucket.MESHES_ASSETS -> listOf(meshesAssets)
        CacheBucket.GLTF_ASSETS -> listOf(gltfAssets)
        CacheBucket.DOWNLOADS -> listOf(downloads, mapTiles)
        CacheBucket.STREAMING -> emptyList()
    }

    private fun aggregateDiskStats(bucket: CacheBucket): DiskByteCache.StatsSnapshot? {
        val caches = diskCachesFor(bucket)
        if (caches.isEmpty()) return null
        if (caches.size == 1) return caches[0].statsSnapshot()
        var bytesUsed = 0L
        var limitBytes = 0L
        var entryCount = 0
        var hits = 0L
        var misses = 0L
        var anyEnabled = false
        for (cache in caches) {
            val stats = cache.statsSnapshot()
            bytesUsed += stats.bytesUsed
            limitBytes += stats.limitBytes
            entryCount += stats.entryCount
            hits += stats.hits
            misses += stats.misses
            anyEnabled = anyEnabled || stats.enabled
        }
        return DiskByteCache.StatsSnapshot(
            bytesUsed = bytesUsed,
            limitBytes = limitBytes,
            entryCount = entryCount,
            hits = hits,
            misses = misses,
            enabled = anyEnabled,
        )
    }

    companion object {
        const val GRIDS_DIR_NAME: String = "grids"
        const val MAP_TILES_DIR_NAME: String = "map_tiles"
        const val MIN_DOWNLOAD_CACHE_BYTES: Long = 1L * 1024L * 1024L
        const val CONTRIBUTOR_WEBVIEW_PROFILES: String = "webview_profiles"
        const val CONTRIBUTOR_TRANSLATION_MODELS: String = "translation_models"
        const val CONTRIBUTOR_FILAMAT_CACHE: String = "filamat_cache"
        const val CONTRIBUTOR_OUTFIT_LOOKBOOK: String = "outfit_lookbook"
        const val CONTRIBUTOR_BUG_REPORTS: String = "bug_reports"
        const val CONTRIBUTOR_CHAT_LOGS: String = "chat_logs"
        const val CONTRIBUTOR_APPSEARCH_INDEX: String = "appsearch_index"
        const val CONTRIBUTOR_SNAPSHOT_JOURNAL: String = "snapshot_journal"
        const val CONTRIBUTOR_LINDEN_LEDGER: String = "linden_ledger"
        const val CONTRIBUTOR_OFFLINE_OUTBOX: String = "offline_outbox"
        const val CONTRIBUTOR_NOTECARD_DRAFTS: String = "notecard_drafts"
        const val CONTRIBUTOR_INVENTORY_SNAPSHOTS: String = "inventory_snapshots"
        const val CONTRIBUTOR_GROUP_NOTICE_COMPOSER: String = "group_notice_composer"
        const val CONTRIBUTOR_GROUP_NOTICE_DIGEST: String = "group_notice_digest"
        const val CONTRIBUTOR_TRACK_JOURNAL: String = "track_journal"
        const val CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS: String = "snapshot_journal_thumbnails"
        const val CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX: String = "snapshot_journal_index"
        const val CONTRIBUTOR_BUILD_STUDIO_PROJECTS: String = "build_studio_projects"
        const val CONTRIBUTOR_OFFLINE_STUDIO_PROJECT: String = "offline_studio_project"
        const val CONTRIBUTOR_HOP_ITINERARIES: String = "hop_itineraries"
        const val CONTRIBUTOR_RENT_LEASES: String = "rent_leases"
        const val CONTRIBUTOR_STUDIO_LOCAL_TEXTURES: String = "studio_local_textures"
        const val CONTRIBUTOR_STUDIO_BUILD_SYNC: String = "studio_build_sync"
        const val CONTRIBUTOR_UPDATE_APKS: String = "update_apks"
        const val CONTRIBUTOR_SHARED_EXPORTS: String = "shared_exports"
        const val CONTRIBUTOR_UI_SOUNDS: String = "ui_sounds"
        const val CONTRIBUTOR_INBOUND_SHARES: String = "inbound_shares"
        const val CONTRIBUTOR_BULK_UPLOAD_SPOOL: String = "bulk_upload_spool"
        const val CONTRIBUTOR_SOUND_STUDIO_CHUNKS: String = "sound_studio_chunks"
        const val CONTRIBUTOR_VIDEO_CLIP_TEMP: String = "video_clip_temp"
        const val CONTRIBUTOR_COLLADA_EXPORT_STAGE: String = "collada_export_stage"
        const val CONTRIBUTOR_SPATIAL_PINS: String = "spatial_pins"
        const val CONTRIBUTOR_PERFORMANCE_DECK: String = "performance_deck"
        const val CONTRIBUTOR_GESTURE_SOUNDBOARD: String = "gesture_soundboard"
        const val CONTRIBUTOR_SCRIPT_DIALOG_SHORTCUTS: String = "script_dialog_shortcuts"
        const val CONTRIBUTOR_SHOPPING_WISHLISTS: String = "shopping_wishlists"
        const val CONTRIBUTOR_MUTE_LIST_CACHE: String = "mute_list_cache"
        const val CONTRIBUTOR_PREFS_USER_BLOBS: String = "prefs_user_blobs"
        const val CONTRIBUTOR_INVENTORY_SMART_COLLECTIONS: String = "inventory_smart_collections"
        const val CONTRIBUTOR_INVENTORY_ITEM_TAGS: String = "inventory_item_tags"
        const val CONTRIBUTOR_HYPERGRID_PASSPORT: String = "hypergrid_passport"
        const val CONTRIBUTOR_STREAM_LIBRARY: String = "stream_library"
        const val CONTRIBUTOR_REGION_TRACKER: String = "region_tracker"
        const val CONTRIBUTOR_SAF_PENDING_ACTIONS: String = "saf_pending_actions"
        const val CONTRIBUTOR_VAULT_STAGING: String = "vault_staging"
        const val CONTRIBUTOR_SCRIPT_REVISIONS: String = "script_revisions"
        const val CONTRIBUTOR_MERCHANT_REPLY_TEMPLATES: String = "merchant_reply_templates"
        const val CONTRIBUTOR_INCIDENT_EVIDENCE_LOCKER: String = "incident_evidence_locker"
        const val CONTRIBUTOR_EXPLORATION_PASSPORT: String = "exploration_passport"
        const val CONTRIBUTOR_GROUP_TITLE_REGION_RULES: String = "group_title_region_rules"
        const val CONTRIBUTOR_IM_INBOX_TRIAGE: String = "im_inbox_triage"
        internal const val UNKNOWN_INACTIVE_PURGE_PRIORITY: Int = 6
        internal val MANAGED_INACTIVE_DIRS: Map<String, Int> = mapOf(
            CacheBucket.DOWNLOADS.dirName to CacheBucket.DOWNLOADS.purgePriority,
            MAP_TILES_DIR_NAME to CacheBucket.DOWNLOADS.purgePriority,
            CacheBucket.SOUNDS.dirName to CacheBucket.SOUNDS.purgePriority,
            "sound_stage" to CacheBucket.SOUNDS.purgePriority,
            CacheBucket.MESHES_ASSETS.dirName to CacheBucket.MESHES_ASSETS.purgePriority,
            CacheBucket.TEXTURES.dirName to CacheBucket.TEXTURES.purgePriority,
            CacheBucket.GLTF_ASSETS.dirName to CacheBucket.GLTF_ASSETS.purgePriority,
        )
        internal val ATOMIC_AUXILIARY_DIRS: Map<String, Int> = mapOf(
            CacheBucket.STREAMING.dirName to CacheBucket.STREAMING.purgePriority,
            "downloads_http" to CacheBucket.DOWNLOADS.purgePriority,
            "downloads_coil" to CacheBucket.DOWNLOADS.purgePriority,
        )
        internal val LEGACY_UNNAMESPACED_DIRS: List<String> = listOf(
            CacheBucket.SOUNDS.dirName,
            CacheBucket.STREAMING.dirName,
            CacheBucket.TEXTURES.dirName,
            CacheBucket.MESHES_ASSETS.dirName,
            CacheBucket.GLTF_ASSETS.dirName,
            CacheBucket.DOWNLOADS.dirName,
            MAP_TILES_DIR_NAME,
            "downloads_http",
            "downloads_coil",
            "sound_stage",
        )
        const val BYTES_PER_MIB: Long = 1024L * 1024L
        const val BYTES_PER_GIB: Long = 1024L * 1024L * 1024L
        const val MIN_TOTAL_CACHE_MB: Int = 256
        const val DEFAULT_TOTAL_CACHE_MB: Int = 2048 // 2 GiB
        const val MAX_TOTAL_CACHE_MB: Int = 100 * 1024 // 100 GiB = 102,400 MiB
        const val MAX_TOTAL_CACHE_BYTES: Long = 100L * BYTES_PER_GIB // 107,374,182,400 bytes

        fun formatBytes(
            bytes: Long,
            locale: Locale = Locale.getDefault(),
        ): String {
            val v = bytes.coerceAtLeast(0L)
            return when {
                v >= BYTES_PER_GIB -> String.format(locale, "%.2f GB", v.toDouble() / BYTES_PER_GIB.toDouble())
                v >= BYTES_PER_MIB -> String.format(locale, "%.1f MB", v.toDouble() / BYTES_PER_MIB.toDouble())
                v >= 1024L -> String.format(locale, "%.0f KB", v.toDouble() / 1024.0)
                else -> String.format(locale, "%d B", v)
            }
        }

        fun formatMbBudget(
            mb: Int,
            locale: Locale = Locale.getDefault(),
        ): String = when {
            mb >= 1024 && mb % 1024 == 0 -> String.format(locale, "%d GB", mb / 1024)
            mb >= 1024 -> String.format(locale, "%.1f GB", mb / 1024.0)
            else -> String.format(locale, "%d MB", mb)
        }
    }
}

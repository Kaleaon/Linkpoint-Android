package app.linkpoint.core.cache

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToLong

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
    operator fun plus(other: PurgeResult): PurgeResult =
        PurgeResult(filesRemoved + other.filesRemoved, bytesFreed + other.bytesFreed)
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
)

/**
 * Thread-safe persistent LRU disk cache backed by atomic `.tmp` -> `.dat` file writes.
 * Safe for pure-JVM unit tests as well as Android app-private internal/external cache dirs.
 */
class DiskByteCache(
    initialDir: File,
    initialMaxBytes: Long,
    initialEnabled: Boolean = true,
) {
    private data class Entry(
        val fileName: String,
        val sizeBytes: Long,
        var lastAccessMs: Long,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>(128, 0.75f, true)
    private var dir: File = initialDir
    private var maxBytes: Long = initialMaxBytes.coerceAtLeast(0L)
    private var bytesUsed: Long = 0L
    private var hits: Long = 0L
    private var misses: Long = 0L
    @Volatile var enabled: Boolean = initialEnabled

    /** Optional hook invoked after a new entry is persisted so background monitors can schedule threshold checks. */
    @Volatile var onBytesWritten: ((bytesWritten: Long) -> Unit)? = null

    /** Optional read-through hook for in-flight background writes not yet flushed to disk. */
    @Volatile internal var pendingReader: ((key: String) -> ByteArray?)? = null

    /** Optional async write-behind hook; returns true when the write was accepted for background persistence. */
    @Volatile internal var backgroundWriter: ((key: String, data: ByteArray, timestampMs: Long) -> Boolean)? = null

    init {
        synchronized(lock) {
            scanDirectoryLocked()
            trimToSizeLocked(maxBytes)
        }
    }

    fun directory(): File = synchronized(lock) { dir }

    fun maxBytes(): Long = synchronized(lock) { maxBytes }

    fun bytesUsed(): Long = synchronized(lock) { bytesUsed }

    fun entryCount(): Int = synchronized(lock) { entries.size }

    fun statsSnapshot(): StatsSnapshot = synchronized(lock) {
        StatsSnapshot(
            bytesUsed = bytesUsed,
            limitBytes = maxBytes,
            entryCount = entries.size,
            hits = hits,
            misses = misses,
            enabled = enabled,
        )
    }

    data class StatsSnapshot(
        val bytesUsed: Long,
        val limitBytes: Long,
        val entryCount: Int,
        val hits: Long,
        val misses: Long,
        val enabled: Boolean,
    )

    fun setMaxBytes(newMaxBytes: Long) {
        synchronized(lock) {
            maxBytes = newMaxBytes.coerceAtLeast(0L)
            trimToSizeLocked(maxBytes)
        }
    }

    fun switchDirectory(newDir: File, clearPreviousDir: Boolean = true) {
        synchronized(lock) {
            if (dir.absolutePath == newDir.absolutePath) return
            val oldDir = dir
            if (clearPreviousDir) {
                deleteDirectoryContents(oldDir)
            }
            dir = newDir
            entries.clear()
            bytesUsed = 0L
            scanDirectoryLocked()
            trimToSizeLocked(maxBytes)
        }
    }

    fun get(key: String): ByteArray? {
        if (!enabled) return null
        pendingReader?.invoke(key)?.let { pending ->
            synchronized(lock) { hits++ }
            return pending
        }
        val fileName = hashedFileName(key)
        synchronized(lock) {
            val entry = entries[fileName]
            if (entry == null) {
                misses++
                return null
            }
            val file = File(dir, fileName)
            if (!file.isFile) {
                entries.remove(fileName)
                bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
                misses++
                return null
            }
            return try {
                val data = file.readBytes()
                val now = System.currentTimeMillis()
                entry.lastAccessMs = now
                // Best-effort touch so restarts preserve approximate recency without blocking.
                runCatching { file.setLastModified(now) }.getOrNull()
                hits++
                data
            } catch (_: Exception) {
                entries.remove(fileName)
                bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
                runCatching { file.delete() }.getOrNull()
                misses++
                null
            }
        }
    }

    fun contains(key: String): Boolean {
        if (!enabled) return false
        if (pendingReader?.invoke(key) != null) return true
        val fileName = hashedFileName(key)
        synchronized(lock) {
            val e = entries[fileName] ?: return false
            val f = File(dir, e.fileName)
            if (!f.isFile) {
                entries.remove(fileName)
                bytesUsed = (bytesUsed - e.sizeBytes).coerceAtLeast(0L)
                return false
            }
            return true
        }
    }

    fun put(key: String, data: ByteArray, timestampMs: Long = System.currentTimeMillis()) {
        if (!enabled || data.isEmpty()) return
        val writer = backgroundWriter
        if (writer != null && writer(key, data, timestampMs)) {
            return
        }
        putImmediate(key, data, timestampMs)
    }

    /** Synchronous disk write used directly or by [BackgroundAssetCacheEngine]'s IO worker. */
    fun putImmediate(key: String, data: ByteArray, timestampMs: Long = System.currentTimeMillis()) {
        if (!enabled || data.isEmpty()) return
        val size = data.size.toLong()
        val fileName = hashedFileName(key)
        var written = false
        synchronized(lock) {
            if (maxBytes <= 0L || size > maxBytes) return
            if (!dir.exists() && !dir.mkdirs()) return

            // Remove old entry accounting before writing replacement.
            entries.remove(fileName)?.let { old ->
                bytesUsed = (bytesUsed - old.sizeBytes).coerceAtLeast(0L)
            }

            // Ensure room for incoming entry first (leaving headroom if needed).
            trimToSizeLocked((maxBytes - size).coerceAtLeast(0L))

            val target = File(dir, fileName)
            val tmp = File(dir, "$fileName.tmp")
            try {
                FileOutputStream(tmp).use { out ->
                    out.write(data)
                    out.flush()
                }
                if (target.exists() && !target.delete()) {
                    tmp.delete()
                    return
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                runCatching { target.setLastModified(timestampMs) }.getOrNull()
                entries[fileName] = Entry(fileName, size, timestampMs)
                bytesUsed += size
                trimToSizeLocked(maxBytes)
                written = true
            } catch (_: Exception) {
                runCatching { tmp.delete() }
            }
        }
        if (written) {
            onBytesWritten?.invoke(size)
        }
    }

    fun trimToSize(targetBytes: Long): PurgeResult = synchronized(lock) {
        trimToSizeLocked(targetBytes.coerceAtLeast(0L))
    }

    /** Evict the least-recently-used entries until at least [bytesToFree] bytes have been reclaimed. */
    fun evictOldest(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            val target = (bytesUsed - bytesToFree).coerceAtLeast(0L)
            trimToSizeLocked(target)
        }
    }

    /** Purge entries whose last-access timestamp is strictly older than [cutoffEpochMs]. */
    fun purgeOlderThan(cutoffEpochMs: Long): PurgeResult {
        if (cutoffEpochMs <= 0L) return PurgeResult()
        return synchronized(lock) {
            var removed = 0
            var freed = 0L
            val it = entries.entries.iterator()
            while (it.hasNext()) {
                val (_, entry) = it.next()
                if (entry.lastAccessMs < cutoffEpochMs) {
                    runCatching { File(dir, entry.fileName).delete() }.getOrNull()
                    bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
                    removed++
                    freed += entry.sizeBytes
                    it.remove()
                }
            }
            PurgeResult(removed, freed)
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            bytesUsed = 0L
            hits = 0L
            misses = 0L
            deleteDirectoryContents(dir)
        }
    }

    private fun scanDirectoryLocked() {
        entries.clear()
        bytesUsed = 0L
        if (!dir.exists()) {
            dir.mkdirs()
            return
        }
        val files = dir.listFiles() ?: return
        val scanned = ArrayList<Entry>(files.size)
        for (f in files) {
            if (!f.isFile) continue
            if (f.name.endsWith(".tmp")) {
                runCatching { f.delete() }.getOrNull()
                continue
            }
            if (!f.name.endsWith(".dat")) continue
            val len = f.length().coerceAtLeast(0L)
            scanned += Entry(f.name, len, f.lastModified())
        }
        // Insert oldest last-modified first so LinkedHashMap(accessOrder=true) evicts oldest first.
        scanned.sortBy { it.lastAccessMs }
        for (entry in scanned) {
            entries[entry.fileName] = entry
            bytesUsed += entry.sizeBytes
        }
    }

    private fun trimToSizeLocked(limit: Long): PurgeResult {
        if (bytesUsed <= limit) return PurgeResult()
        var removed = 0
        var freed = 0L
        val it = entries.entries.iterator()
        while (bytesUsed > limit && it.hasNext()) {
            val (_, entry) = it.next()
            val file = File(dir, entry.fileName)
            runCatching { file.delete() }.getOrNull()
            bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
            removed++
            freed += entry.sizeBytes
            it.remove()
        }
        return PurgeResult(removed, freed)
    }

    companion object {
        internal fun hashedFileName(key: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            val hex = StringBuilder(digest.size * 2 + 4)
            for (b in digest) {
                val i = b.toInt() and 0xFF
                if (i < 16) hex.append('0')
                hex.append(Integer.toHexString(i))
            }
            hex.append(".dat")
            return hex.toString()
        }

        fun deleteDirectoryContents(dir: File) {
            if (!dir.exists()) return
            dir.listFiles()?.forEach { child ->
                if (child.isDirectory) {
                    child.deleteRecursively()
                } else {
                    runCatching { child.delete() }.getOrNull()
                }
            }
        }
    }
}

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
    private val externalBytesProvider: (CacheBucket) -> Long = { 0L },
    private val externalEntryCountProvider: (CacheBucket) -> Int = { 0 },
    private val externalClearer: (CacheBucket) -> Unit = {},
    private val freeSpaceProvider: (File) -> Long = { dir ->
        var probe: File? = dir
        while (probe != null && !probe.exists()) probe = probe.parentFile
        probe?.usableSpace ?: 0L
    },
    initialGridKey: String = GridCacheKey.DEFAULT,
) {
    private val lock = Any()
    private var baseRootDir: File = initialRootDir.apply { mkdirs() }
    private var activeGridKey: String = GridCacheKey.sanitize(initialGridKey)
    private var rootDir: File = gridDirectoryLocked(activeGridKey).apply { mkdirs() }
    private var externalLocation: Boolean = false
    private var totalLimitBytes: Long = initialTotalLimitBytes.coerceIn(0L, MAX_TOTAL_CACHE_BYTES)
    private var policy: DiskSpacePolicy = initialPolicy
    private val bucketEnabled = CacheBucket.entries.associateWith { true }.toMutableMap()
    private var totalAutoPurgedFiles: Int = 0
    private var totalAutoPurgedBytes: Long = 0L
    private var lastAutoPurgeMs: Long = 0L
    private var lastPurgeReason: PurgeReason = PurgeReason.NONE

    // Initialize each bucket with its real computed budget so cold launch never trims existing files to 1 byte.
    val sounds = DiskByteCache(File(rootDir, CacheBucket.SOUNDS.dirName), bucketLimitBytesLocked(CacheBucket.SOUNDS))
    val textures = DiskByteCache(File(rootDir, CacheBucket.TEXTURES.dirName), bucketLimitBytesLocked(CacheBucket.TEXTURES))
    val meshesAssets = DiskByteCache(File(rootDir, CacheBucket.MESHES_ASSETS.dirName), bucketLimitBytesLocked(CacheBucket.MESHES_ASSETS))
    val gltfAssets = DiskByteCache(File(rootDir, CacheBucket.GLTF_ASSETS.dirName), bucketLimitBytesLocked(CacheBucket.GLTF_ASSETS))
    val downloads = DiskByteCache(File(rootDir, CacheBucket.DOWNLOADS.dirName), bucketLimitBytesLocked(CacheBucket.DOWNLOADS))

    fun allDiskCaches(): List<Pair<CacheBucket, DiskByteCache>> = listOf(
        CacheBucket.DOWNLOADS to downloads,
        CacheBucket.SOUNDS to sounds,
        CacheBucket.MESHES_ASSETS to meshesAssets,
        CacheBucket.TEXTURES to textures,
        CacheBucket.GLTF_ASSETS to gltfAssets,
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
     * Switch all managed disk cache buckets to [gridKey]'s isolated subdirectory without deleting
     * the previous grid's cached files. Returns `true` if the active grid actually changed.
     */
    fun switchGrid(gridKey: String): Boolean {
        val nextKey = GridCacheKey.sanitize(gridKey)
        synchronized(lock) {
            if (activeGridKey == nextKey) return false
            activeGridKey = nextKey
            val nextDir = gridDirectoryLocked(nextKey).apply { mkdirs() }
            rootDir = nextDir
            sounds.switchDirectory(File(nextDir, CacheBucket.SOUNDS.dirName), clearPreviousDir = false)
            textures.switchDirectory(File(nextDir, CacheBucket.TEXTURES.dirName), clearPreviousDir = false)
            meshesAssets.switchDirectory(File(nextDir, CacheBucket.MESHES_ASSETS.dirName), clearPreviousDir = false)
            gltfAssets.switchDirectory(File(nextDir, CacheBucket.GLTF_ASSETS.dirName), clearPreviousDir = false)
            downloads.switchDirectory(File(nextDir, CacheBucket.DOWNLOADS.dirName), clearPreviousDir = false)
            recomputeLimitsLocked()
            return true
        }
    }

    /** List all grid cache keys that currently have a directory on disk under `<baseRoot>/grids/`. */
    fun cachedGridKeys(): List<String> = synchronized(lock) {
        val gridsRoot = File(baseRootDir, GRIDS_DIR_NAME)
        val dirs = gridsRoot.listFiles()?.filter { it.isDirectory }?.map { it.name }?.sorted().orEmpty()
        if (activeGridKey in dirs) dirs else (dirs + activeGridKey).sorted()
    }

    /** Total cached bytes across all grids on disk (active grid + inactive grid directories). */
    fun allGridsTotalBytesUsed(): Long = synchronized(lock) {
        allGridsBytesUsedLocked(activeGridBytes = totalBytesUsedLocked())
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
        }
    }

    fun setTotalLimitMb(limitMb: Int) {
        setTotalLimitBytes(limitMb.coerceIn(0, MAX_TOTAL_CACHE_MB).toLong() * BYTES_PER_MIB)
    }

    fun setTotalLimitBytes(bytes: Long) {
        synchronized(lock) {
            totalLimitBytes = bytes.coerceIn(0L, MAX_TOTAL_CACHE_BYTES)
            recomputeLimitsLocked()
        }
    }

    fun isBucketEnabled(bucket: CacheBucket): Boolean = synchronized(lock) { bucketEnabled[bucket] ?: true }

    fun setBucketEnabled(bucket: CacheBucket, enabled: Boolean) {
        synchronized(lock) {
            bucketEnabled[bucket] = enabled
            diskCacheFor(bucket)?.enabled = enabled
            recomputeLimitsLocked()
        }
    }

    fun configureLocation(newRootDir: File, isExternal: Boolean, clearOldLocation: Boolean = true) {
        synchronized(lock) {
            externalLocation = isExternal
            if (baseRootDir.absolutePath == newRootDir.absolutePath) return
            newRootDir.mkdirs()
            val oldBaseRoot = baseRootDir
            baseRootDir = newRootDir
            val nextGridRoot = gridDirectoryLocked(activeGridKey).apply { mkdirs() }
            rootDir = nextGridRoot
            sounds.switchDirectory(File(nextGridRoot, CacheBucket.SOUNDS.dirName), clearPreviousDir = clearOldLocation)
            textures.switchDirectory(File(nextGridRoot, CacheBucket.TEXTURES.dirName), clearPreviousDir = clearOldLocation)
            meshesAssets.switchDirectory(File(nextGridRoot, CacheBucket.MESHES_ASSETS.dirName), clearPreviousDir = clearOldLocation)
            gltfAssets.switchDirectory(File(nextGridRoot, CacheBucket.GLTF_ASSETS.dirName), clearPreviousDir = clearOldLocation)
            downloads.switchDirectory(File(nextGridRoot, CacheBucket.DOWNLOADS.dirName), clearPreviousDir = clearOldLocation)
            if (clearOldLocation) {
                runCatching { oldBaseRoot.deleteRecursively() }.getOrNull()
            }
            recomputeLimitsLocked()
        }
    }

    fun bucketLimitBytes(bucket: CacheBucket): Long = synchronized(lock) { bucketLimitBytesLocked(bucket) }

    fun clearBucket(bucket: CacheBucket) {
        synchronized(lock) {
            diskCacheFor(bucket)?.clear()
            externalClearer(bucket)
            recomputeLimitsLocked()
        }
    }

    /** Clear all cache buckets for the currently active grid only, leaving other grids intact. */
    fun clearAll() {
        synchronized(lock) {
            sounds.clear()
            textures.clear()
            meshesAssets.clear()
            gltfAssets.clear()
            downloads.clear()
            for (b in CacheBucket.entries) {
                externalClearer(b)
            }
            recomputeLimitsLocked()
        }
    }

    /** Clear cached files for a specific [gridKey] without affecting other grids. */
    fun clearGrid(gridKey: String) {
        val targetKey = GridCacheKey.sanitize(gridKey)
        synchronized(lock) {
            if (targetKey == activeGridKey) {
                clearAll()
            } else {
                val targetDir = gridDirectoryLocked(targetKey)
                if (targetDir.exists()) {
                    runCatching { targetDir.deleteRecursively() }.getOrNull()
                }
            }
        }
    }

    /**
     * Clear caches for the active grid, delete all other per-grid cache directories under
     * `<baseRoot>/grids/`, and remove any legacy un-namespaced bucket directories under `<baseRoot>`.
     */
    fun clearAllGrids() {
        synchronized(lock) {
            clearAll()
            val gridsRoot = File(baseRootDir, GRIDS_DIR_NAME)
            gridsRoot.listFiles()?.forEach { child ->
                if (child.isDirectory && child.name != activeGridKey) {
                    runCatching { child.deleteRecursively() }.getOrNull()
                }
            }
            cleanupLegacyUnnamespacedLocked()
        }
    }

    /** Remove any legacy un-namespaced bucket directories directly under `<baseRoot>`. */
    fun cleanupLegacyUnnamespacedCaches() {
        synchronized(lock) {
            cleanupLegacyUnnamespacedLocked()
        }
    }

    fun overview(): CacheOverview = synchronized(lock) {
        val buckets = CacheBucket.entries.map { bucket ->
            val disk = diskCacheFor(bucket)?.statsSnapshot()
            val extBytes = externalBytesProvider(bucket).coerceAtLeast(0L)
            val extCount = externalEntryCountProvider(bucket).coerceAtLeast(0)
            BucketStats(
                bucket = bucket,
                bytesUsed = (disk?.bytesUsed ?: 0L) + extBytes,
                limitBytes = bucketLimitBytesLocked(bucket),
                entryCount = (disk?.entryCount ?: 0) + extCount,
                hits = disk?.hits ?: 0L,
                misses = disk?.misses ?: 0L,
                enabled = bucketEnabled[bucket] ?: true,
            )
        }
        val totalUsed = buckets.sumOf { it.bytesUsed }
        val allGridsBytes = allGridsBytesUsedLocked(activeGridBytes = totalUsed)
        val gridCount = countPopulatedGridsLocked(activeGridBytes = totalUsed)
        val freeDisk = queryFreeDiskBytesLocked()
        val diskPressure = policy.minFreeDiskBytes > 0L && freeDisk < policy.minFreeDiskBytes
        CacheOverview(
            totalBytesUsed = totalUsed,
            totalLimitBytes = totalLimitBytes,
            freeDiskBytes = freeDisk,
            externalLocation = externalLocation,
            rootPath = rootDir.absolutePath,
            buckets = buckets,
            minFreeDiskBytes = policy.minFreeDiskBytes,
            autoPurgeEnabled = policy.autoPurgeEnabled,
            diskPressureActive = diskPressure,
            totalAutoPurgedFiles = totalAutoPurgedFiles,
            totalAutoPurgedBytes = totalAutoPurgedBytes,
            lastAutoPurgeMs = lastAutoPurgeMs,
            lastPurgeReason = lastPurgeReason,
            activeGridKey = activeGridKey,
            allGridsBytesUsed = allGridsBytes,
            cachedGridCount = gridCount,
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
    ): AutoPurgeSummary = synchronized(lock) {
        val currentPolicy = policy
        val freeDisk = queryFreeDiskBytesLocked()
        val diskPressure = currentPolicy.minFreeDiskBytes > 0L && freeDisk < currentPolicy.minFreeDiskBytes
        if (!currentPolicy.autoPurgeEnabled && !forceSweep) {
            return AutoPurgeSummary(diskPressureActive = diskPressure)
        }

        var reclaimed = PurgeResult()
        var reason = PurgeReason.NONE

        // 1. Stale age sweep: evict untouched assets older than maxAssetAgeMs across all buckets.
        if (currentPolicy.maxAssetAgeMs > 0L) {
            val cutoff = nowMs - currentPolicy.maxAssetAgeMs
            if (cutoff > 0L) {
                for ((_, cache) in allDiskCaches()) {
                    reclaimed += cache.purgeOlderThan(cutoff)
                }
                if (reclaimed.filesRemoved > 0) {
                    reason = PurgeReason.STALE_AGE
                }
            }
        }

        // 2. Low free disk space threshold: reclaim enough bytes to restore minFreeDiskBytes + 15% buffer.
        val afterAgeFreeDisk = queryFreeDiskBytesLocked()
        val liveFreeDisk = maxOf(afterAgeFreeDisk, freeDisk + reclaimed.bytesFreed)
        if (currentPolicy.minFreeDiskBytes > 0L && liveFreeDisk < currentPolicy.minFreeDiskBytes) {
            val safetyHeadroom = (currentPolicy.minFreeDiskBytes / 6L).coerceAtMost(128L * BYTES_PER_MIB)
            val bytesNeeded = (currentPolicy.minFreeDiskBytes + safetyHeadroom - liveFreeDisk).coerceAtLeast(0L)
            val freedForDisk = purgeOldestAcrossBucketsLocked(bytesNeeded)
            reclaimed += freedForDisk
            if (freedForDisk.filesRemoved > 0) {
                reason = PurgeReason.LOW_DISK_SPACE
            }
        }

        // 3. Cache budget high-water mark: when total usage reaches highWaterRatio (or forceSweep),
        //    trim oldest assets down to lowWaterRatio so subsequent avatar bursts never stall.
        val totalUsedNow = totalBytesUsedLocked()
        val highWaterBytes = (totalLimitBytes.toDouble() * currentPolicy.highWaterRatio.toDouble()).roundToLong()
        val lowWaterBytes = (totalLimitBytes.toDouble() * currentPolicy.lowWaterRatio.toDouble()).roundToLong()
        if (totalLimitBytes > 0L && (totalUsedNow > highWaterBytes || (forceSweep && totalUsedNow > lowWaterBytes))) {
            val overflow = (totalUsedNow - lowWaterBytes).coerceAtLeast(0L)
            val freedForBudget = purgeOldestAcrossBucketsLocked(overflow)
            reclaimed += freedForBudget
            if (freedForBudget.filesRemoved > 0 && reason != PurgeReason.LOW_DISK_SPACE) {
                reason = if (forceSweep && totalUsedNow <= highWaterBytes) {
                    PurgeReason.MANUAL_MAINTENANCE
                } else {
                    PurgeReason.CACHE_HIGH_WATER
                }
            }
        }

        if (reclaimed.filesRemoved > 0) {
            totalAutoPurgedFiles += reclaimed.filesRemoved
            totalAutoPurgedBytes += reclaimed.bytesFreed
            lastAutoPurgeMs = nowMs
            lastPurgeReason = reason
        }

        val finalFree = maxOf(queryFreeDiskBytesLocked(), freeDisk + reclaimed.bytesFreed)
        AutoPurgeSummary(
            filesRemoved = reclaimed.filesRemoved,
            bytesFreed = reclaimed.bytesFreed,
            reason = reason,
            timestampMs = if (reclaimed.filesRemoved > 0) nowMs else 0L,
            diskPressureActive = currentPolicy.minFreeDiskBytes > 0L && finalFree < currentPolicy.minFreeDiskBytes,
        )
    }

    /** Enforces each bucket's allocated share of [totalLimitBytes] and trims overflow if external caches grew. */
    fun enforceGlobalBudget() {
        synchronized(lock) {
            recomputeLimitsLocked()
            val overflow = (totalBytesUsedLocked() - totalLimitBytes).coerceAtLeast(0L)
            if (overflow <= 0L) return
            purgeOldestAcrossBucketsLocked(overflow)
        }
    }

    private fun purgeOldestAcrossBucketsLocked(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        var remaining = bytesToFree
        var total = PurgeResult()
        // Reclaim lower-priority buckets (downloads, sounds) first, protecting hot avatar glTF & textures longest.
        val ordered = allDiskCaches().sortedBy { it.first.purgePriority }
        for ((_, cache) in ordered) {
            if (remaining <= 0L) break
            val used = cache.bytesUsed()
            if (used <= 0L) continue
            val take = minOf(used, remaining)
            val res = cache.evictOldest(take)
            total += res
            remaining = (remaining - res.bytesFreed).coerceAtLeast(0L)
        }
        return total
    }

    private fun totalBytesUsedLocked(): Long = CacheBucket.entries.sumOf { b ->
        val diskUsed = diskCacheFor(b)?.bytesUsed() ?: 0L
        val ext = externalBytesProvider(b).coerceAtLeast(0L)
        diskUsed + ext
    }

    private fun gridDirectoryLocked(sanitizedKey: String): File =
        File(File(baseRootDir, GRIDS_DIR_NAME), sanitizedKey)

    private fun allGridsBytesUsedLocked(activeGridBytes: Long): Long {
        var total = activeGridBytes.coerceAtLeast(0L)
        val gridsRoot = File(baseRootDir, GRIDS_DIR_NAME)
        val children = gridsRoot.listFiles() ?: return total
        for (child in children) {
            if (!child.isDirectory || child.name == activeGridKey) continue
            total += directorySizeBytes(child)
        }
        return total
    }

    private fun countPopulatedGridsLocked(activeGridBytes: Long): Int {
        var count = if (activeGridBytes > 0L) 1 else 0
        val gridsRoot = File(baseRootDir, GRIDS_DIR_NAME)
        val children = gridsRoot.listFiles() ?: return count.coerceAtLeast(1)
        for (child in children) {
            if (!child.isDirectory || child.name == activeGridKey) continue
            if (directorySizeBytes(child) > 0L) count++
        }
        return count.coerceAtLeast(1)
    }

    private fun cleanupLegacyUnnamespacedLocked() {
        for (name in LEGACY_UNNAMESPACED_DIRS) {
            val legacy = File(baseRootDir, name)
            if (legacy.exists()) {
                runCatching { legacy.deleteRecursively() }.getOrNull()
            }
        }
    }

    private fun directorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length().coerceAtLeast(0L)
        }
        return total
    }

    private fun queryFreeDiskBytesLocked(): Long =
        runCatching { freeSpaceProvider(rootDir).coerceAtLeast(0L) }.getOrDefault(0L)

    private fun recomputeLimitsLocked() {
        sounds.setMaxBytes(bucketLimitBytesLocked(CacheBucket.SOUNDS))
        textures.setMaxBytes(bucketLimitBytesLocked(CacheBucket.TEXTURES))
        meshesAssets.setMaxBytes(bucketLimitBytesLocked(CacheBucket.MESHES_ASSETS))
        gltfAssets.setMaxBytes(bucketLimitBytesLocked(CacheBucket.GLTF_ASSETS))
        downloads.setMaxBytes(bucketLimitBytesLocked(CacheBucket.DOWNLOADS))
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

    companion object {
        const val GRIDS_DIR_NAME: String = "grids"
        private val LEGACY_UNNAMESPACED_DIRS: List<String> = listOf(
            CacheBucket.SOUNDS.dirName,
            CacheBucket.STREAMING.dirName,
            CacheBucket.TEXTURES.dirName,
            CacheBucket.MESHES_ASSETS.dirName,
            CacheBucket.GLTF_ASSETS.dirName,
            CacheBucket.DOWNLOADS.dirName,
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

        fun formatBytes(bytes: Long): String {
            val v = bytes.coerceAtLeast(0L)
            return when {
                v >= BYTES_PER_GIB -> String.format(Locale.US, "%.2f GB", v.toDouble() / BYTES_PER_GIB.toDouble())
                v >= BYTES_PER_MIB -> String.format(Locale.US, "%.1f MB", v.toDouble() / BYTES_PER_MIB.toDouble())
                v >= 1024L -> String.format(Locale.US, "%.0f KB", v.toDouble() / 1024.0)
                else -> "$v B"
            }
        }

        fun formatMbBudget(mb: Int): String = when {
            mb >= 1024 && mb % 1024 == 0 -> "${mb / 1024} GB"
            mb >= 1024 -> String.format(Locale.US, "%.1f GB", mb / 1024.0)
            else -> "$mb MB"
        }
    }
}

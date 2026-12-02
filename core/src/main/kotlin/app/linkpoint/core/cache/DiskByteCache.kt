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
) {
    SOUNDS(
        dirName = "sounds",
        label = "Local Sounds",
        description = "Ogg Vorbis 3D object, gesture, trigger & ambient loop sounds",
        weight = 0.10f,
    ),
    STREAMING(
        dirName = "streaming",
        label = "Streaming Media",
        description = "Media3 parcel audio/video streams, HLS segments & media buffers",
        weight = 0.25f,
    ),
    TEXTURES(
        dirName = "textures",
        label = "Textures",
        description = "Compressed J2C/JP2 scene, avatar, sky & UI textures",
        weight = 0.35f,
    ),
    MESHES_ASSETS(
        dirName = "meshes_assets",
        label = "Meshes, Anims & Assets",
        description = "Meshes, sculpt maps, PBR materials, animations, notecards & gestures",
        weight = 0.20f,
    ),
    DOWNLOADS(
        dirName = "downloads",
        label = "Additional Downloads",
        description = "Map tiles, playlists, web images & general HTTP asset downloads",
        weight = 0.10f,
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

data class CacheOverview(
    val totalBytesUsed: Long,
    val totalLimitBytes: Long,
    val freeDiskBytes: Long,
    val externalLocation: Boolean,
    val rootPath: String,
    val buckets: List<BucketStats>,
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
                runCatching { file.setLastModified(now) }
                hits++
                data
            } catch (_: Exception) {
                entries.remove(fileName)
                bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
                runCatching { file.delete() }
                misses++
                null
            }
        }
    }

    fun contains(key: String): Boolean {
        if (!enabled) return false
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

    fun put(key: String, data: ByteArray) {
        if (!enabled || data.isEmpty()) return
        val size = data.size.toLong()
        val fileName = hashedFileName(key)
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
                val now = System.currentTimeMillis()
                runCatching { target.setLastModified(now) }
                entries[fileName] = Entry(fileName, size, now)
                bytesUsed += size
                trimToSizeLocked(maxBytes)
            } catch (_: Exception) {
                runCatching { tmp.delete() }
            }
        }
    }

    fun trimToSize(targetBytes: Long) {
        synchronized(lock) {
            trimToSizeLocked(targetBytes.coerceAtLeast(0L))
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
                runCatching { f.delete() }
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

    private fun trimToSizeLocked(limit: Long) {
        if (bytesUsed <= limit) return
        val it = entries.entries.iterator()
        while (bytesUsed > limit && it.hasNext()) {
            val (_, entry) = it.next()
            val file = File(dir, entry.fileName)
            runCatching { file.delete() }
            bytesUsed = (bytesUsed - entry.sizeBytes).coerceAtLeast(0L)
            it.remove()
        }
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
                    runCatching { child.delete() }
                }
            }
        }
    }
}

/**
 * Coordinates all persistent disk cache buckets (up to 100 GiB total) across:
 *  - [sounds]: local Ogg Vorbis 3D/gesture/ambient sound files
 *  - [textures]: compressed J2C/JP2 texture downloads
 *  - [meshesAssets]: meshes, sculpt maps, PBR materials, `.anim` keyframes, notecards, & gestures
 *  - [downloads]: general cacheable HTTP downloads (`CachingHttp`) + external download/image caches
 *  - streaming media: tracked & cleared via [externalBytesProvider]/[externalClearer] (Media3 cache)
 */
class AssetCacheManager(
    initialRootDir: File,
    initialTotalLimitBytes: Long = DEFAULT_TOTAL_CACHE_MB.toLong() * BYTES_PER_MIB,
    private val externalBytesProvider: (CacheBucket) -> Long = { 0L },
    private val externalEntryCountProvider: (CacheBucket) -> Int = { 0 },
    private val externalClearer: (CacheBucket) -> Unit = {},
    private val freeSpaceProvider: (File) -> Long = { dir ->
        var probe: File? = dir
        while (probe != null && !probe.exists()) probe = probe.parentFile
        probe?.usableSpace ?: 0L
    },
) {
    private val lock = Any()
    private var rootDir: File = initialRootDir.apply { mkdirs() }
    private var externalLocation: Boolean = false
    private var totalLimitBytes: Long = initialTotalLimitBytes.coerceIn(0L, MAX_TOTAL_CACHE_BYTES)
    private val bucketEnabled = CacheBucket.entries.associateWith { true }.toMutableMap()

    val sounds = DiskByteCache(File(rootDir, CacheBucket.SOUNDS.dirName), 1L)
    val textures = DiskByteCache(File(rootDir, CacheBucket.TEXTURES.dirName), 1L)
    val meshesAssets = DiskByteCache(File(rootDir, CacheBucket.MESHES_ASSETS.dirName), 1L)
    val downloads = DiskByteCache(File(rootDir, CacheBucket.DOWNLOADS.dirName), 1L)

    init {
        recomputeLimits()
    }

    fun rootDirectory(): File = synchronized(lock) { rootDir }

    fun totalLimitBytes(): Long = synchronized(lock) { totalLimitBytes }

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
            if (rootDir.absolutePath == newRootDir.absolutePath) return
            newRootDir.mkdirs()
            val oldRoot = rootDir
            rootDir = newRootDir
            sounds.switchDirectory(File(newRootDir, CacheBucket.SOUNDS.dirName), clearPreviousDir = clearOldLocation)
            textures.switchDirectory(File(newRootDir, CacheBucket.TEXTURES.dirName), clearPreviousDir = clearOldLocation)
            meshesAssets.switchDirectory(File(newRootDir, CacheBucket.MESHES_ASSETS.dirName), clearPreviousDir = clearOldLocation)
            downloads.switchDirectory(File(newRootDir, CacheBucket.DOWNLOADS.dirName), clearPreviousDir = clearOldLocation)
            if (clearOldLocation) {
                runCatching { oldRoot.deleteRecursively() }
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

    fun clearAll() {
        synchronized(lock) {
            sounds.clear()
            textures.clear()
            meshesAssets.clear()
            downloads.clear()
            for (b in CacheBucket.entries) {
                externalClearer(b)
            }
            recomputeLimitsLocked()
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
        val freeDisk = runCatching { freeSpaceProvider(rootDir).coerceAtLeast(0L) }.getOrDefault(0L)
        CacheOverview(
            totalBytesUsed = totalUsed,
            totalLimitBytes = totalLimitBytes,
            freeDiskBytes = freeDisk,
            externalLocation = externalLocation,
            rootPath = rootDir.absolutePath,
            buckets = buckets,
        )
    }

    /** Enforces each bucket's allocated share of [totalLimitBytes] and trims overflow if external caches grew. */
    fun enforceGlobalBudget() {
        synchronized(lock) {
            recomputeLimitsLocked()
            val externalUsed = CacheBucket.entries.sumOf { b ->
                val diskUsed = diskCacheFor(b)?.bytesUsed() ?: 0L
                val ext = externalBytesProvider(b).coerceAtLeast(0L)
                diskUsed + ext
            }
            var overflow = (externalUsed - totalLimitBytes).coerceAtLeast(0L)
            if (overflow <= 0L) return
            // Trim our controllable DiskByteCache buckets from largest used down until global usage fits.
            val shrinkOrder = listOf(textures, meshesAssets, sounds, downloads)
                .sortedByDescending { it.bytesUsed() }
            for (cache in shrinkOrder) {
                if (overflow <= 0L) break
                val used = cache.bytesUsed()
                if (used <= 0L) continue
                val take = minOf(used, overflow)
                cache.trimToSize((used - take).coerceAtLeast(0L))
                overflow -= take
            }
        }
    }

    private fun recomputeLimits() = synchronized(lock) { recomputeLimitsLocked() }

    private fun recomputeLimitsLocked() {
        sounds.setMaxBytes(bucketLimitBytesLocked(CacheBucket.SOUNDS))
        textures.setMaxBytes(bucketLimitBytesLocked(CacheBucket.TEXTURES))
        meshesAssets.setMaxBytes(bucketLimitBytesLocked(CacheBucket.MESHES_ASSETS))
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
        CacheBucket.DOWNLOADS -> downloads
        CacheBucket.STREAMING -> null
    }

    companion object {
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

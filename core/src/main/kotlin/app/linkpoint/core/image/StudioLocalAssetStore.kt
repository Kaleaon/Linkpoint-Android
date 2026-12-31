package app.linkpoint.core.image

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.PurgeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Standalone, project-scoped, disk-backed Local Texture store outside [app.linkpoint.core.ViewerSession].
 *
 * Persists each registered local texture as a compressed PNG file alongside a JSON metadata
 * manifest inside the active studio project directory, preserving its synthetic
 * `4c504c54-4c54-4...` UUID across app restarts and grid logouts.
 *
 * Decoded RGBA8 mip chains are hydrated lazily into an access-order LRU RAM cache bounded by
 * [DeviceTier] (`LocalTextureRegistry.budgetForTier`) and `MemoryBudgetProfile.localTextureCacheBytes`.
 * Evictions under memory pressure (`trimMemory`) or LRU rotation release only resident mip chains
 * while keeping PNG files and metadata intact on disk for lazy re-hydration.
 */
class StudioLocalAssetStore(
    projectDir: File,
    maxEntries: Int = LocalTextureRegistry.DEFAULT_MAX_ENTRIES,
    maxTotalBytes: Long = LocalTextureRegistry.DEFAULT_MAX_TOTAL_BYTES,
    maxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
    maxDiskEntries: Int = LocalTextureRegistry.DEFAULT_MAX_DISK_ENTRIES,
    maxDiskBytes: Long = LocalTextureRegistry.DEFAULT_MAX_DISK_BYTES,
    private val pngCodec: LocalTexturePngCodec = MinimalRgbaPngCodec,
    private val clockMs: () -> Long = System::currentTimeMillis,
    autoLoad: Boolean = true,
    onDiskEvicted: ((List<UUID>) -> Unit)? = null,
) : LocalTextureStore {

    @Serializable
    internal data class Manifest(
        val version: Int = MANIFEST_VERSION,
        val entries: List<ManifestRecord> = emptyList(),
    )

    @Serializable
    internal data class ManifestRecord(
        val id: String,
        val displayName: String,
        val width: Int,
        val height: Int,
        val hasAlpha: Boolean,
        val isFullyTransparent: Boolean = false,
        val createdAtMs: Long,
        val pngFileName: String,
        val fileSizeBytes: Long = 0L,
        val lastAccessedAtMs: Long? = null,
    )

    private data class StoredMeta(
        val id: UUID,
        val displayName: String,
        val width: Int,
        val height: Int,
        val hasAlpha: Boolean,
        val isFullyTransparent: Boolean = false,
        val createdAtMs: Long,
        val pngFileName: String,
        val fileSizeBytes: Long,
        val lastAccessedAtMs: Long,
        val lastAccessSeq: Long,
    )

    private val loadLock = Any()
    private val lock = Any()
    private val diskLock = Any()
    private val loaded = AtomicBoolean(false)
    private val sequence = AtomicLong(1L)
    private val accessSequence = AtomicLong(1L)

    @Volatile
    private var activeProjectDir: File = projectDir

    @Volatile
    private var _maxDimension: Int = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)

    @Volatile
    private var _maxEntries: Int = maxEntries.coerceAtLeast(1)

    @Volatile
    private var _maxTotalBytes: Long = maxTotalBytes.coerceAtLeast(1L)

    @Volatile
    private var _maxDiskEntries: Int = maxDiskEntries.coerceAtLeast(1)

    @Volatile
    private var _maxDiskBytes: Long = maxDiskBytes.coerceAtLeast(1L)

    @Volatile
    private var onDiskEvictedListener: ((List<UUID>) -> Unit)? = onDiskEvicted

    private val records = LinkedHashMap<UUID, StoredMeta>()

    /** Access-order LRU cache of hydrated RGBA8 mip chains currently resident in RAM. */
    private val hydratedCache = LinkedHashMap<UUID, TextureData>(16, 0.75f, true)

    private var accessMetadataDirty: Boolean = false
    private var accessMetadataVersion: Long = 0L
    private var lastAccessManifestFlushMs: Long = Long.MIN_VALUE

    private val _entriesFlow = MutableStateFlow<List<LocalTextureEntry>>(emptyList())

    override val activeEntries: StateFlow<List<LocalTextureEntry>> = _entriesFlow.asStateFlow()

    override val maxDimension: Int get() = _maxDimension
    override val maxEntries: Int get() = _maxEntries
    override val maxTotalBytes: Long get() = _maxTotalBytes

    /** Maximum number of persisted local texture entries retained on disk. */
    val maxDiskEntries: Int get() = _maxDiskEntries

    /** Maximum total persisted PNG bytes retained on disk. */
    val maxDiskBytes: Long get() = _maxDiskBytes

    /** True once [loadFromDisk] (or [ensureLoaded]) has completed for the active project directory. */
    val isLoaded: Boolean get() = loaded.get()

    /** Number of persisted local textures in the active studio project. */
    override val size: Int
        get() = synchronized(lock) { records.size }

    /** Number of textures whose RGBA8 mip chains are currently resident in the LRU RAM cache. */
    val residentEntryCount: Int
        get() = synchronized(lock) { hydratedCache.size }

    /** Total resident mip-chain bytes currently held in the LRU RAM cache. */
    override val totalResidentBytes: Long
        get() = synchronized(lock) {
            hydratedCache.values.sumOf { data -> data.levels.sumOf { it.size.toLong() } }
        }

    /** Directory containing persisted PNG files and `manifest.json` for the active project. */
    val assetsDir: File
        get() = File(activeProjectDir, ASSETS_SUBDIR)

    /** Path to the JSON metadata manifest inside [assetsDir]. */
    val manifestFile: File
        get() = File(assetsDir, MANIFEST_FILE_NAME)

    init {
        if (autoLoad) {
            loadFromDisk()
        }
    }

    /** Returns the on-disk PNG file path for [id] inside the active project directory. */
    fun pngFileFor(id: UUID): File = File(assetsDir, "$id.png")

    /**
     * Set or clear the callback invoked strictly outside internal locks whenever automatic disk
     * eviction (disk-quota enforcement, manifest bounding, or [reclaimBytes] LRU purge) permanently
     * deletes persisted local textures from disk.
     *
     * Not invoked for RAM-only evictions ([trimMemory] or LRU mip-chain rotation) or manual
     * [removeTexture] calls.
     */
    fun setOnDiskEvictedListener(listener: ((List<UUID>) -> Unit)?) {
        onDiskEvictedListener = listener
    }

    private fun notifyDiskEvicted(evictedIds: List<UUID>) {
        if (evictedIds.isEmpty()) return
        onDiskEvictedListener?.invoke(evictedIds)
    }

    /**
     * Non-destructively reclaims up to [bytesToFree] bytes by deleting only residual `.tmp`
     * files left behind in [assetsDir] by interrupted atomic writes. Manifest-tracked PNG files
     * and `manifest.json` are never deleted.
     */
    fun reclaimOrphanTempBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(diskLock) {
            val dir = assetsDir
            if (!dir.isDirectory) return@synchronized PurgeResult()
            val tempFiles = dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".tmp") }
                ?.sortedBy { it.lastModified() }
                ?: return@synchronized PurgeResult()
            var filesRemoved = 0
            var bytesFreed = 0L
            for (tmp in tempFiles) {
                val size = tmp.length().coerceAtLeast(0L)
                if (tmp.delete()) {
                    filesRemoved += 1
                    bytesFreed += size
                    if (bytesFreed >= bytesToFree) break
                }
            }
            PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }
    }

    /** True when [id] is a registered persisted local texture in the active studio project. */
    fun contains(id: UUID): Boolean {
        if (!LocalTextureRegistry.isLocalTextureId(id)) return false
        ensureLoaded()
        return synchronized(lock) { records.containsKey(id) }
    }

    /** True when [id]'s RGBA8 mip chain is currently resident in the LRU RAM cache. */
    fun isHydrated(id: UUID): Boolean = synchronized(lock) { hydratedCache.containsKey(id) }

    /**
     * Load (or reload) persisted texture metadata from [manifestFile] without eagerly decoding
     * PNG pixel data into RAM. Reconciles orphaned `.png` and `.tmp` files and enforces the
     * active on-disk quota. Safe to invoke on `Dispatchers.IO`.
     */
    fun loadFromDisk() {
        val diskEvictedIds: List<UUID>
        synchronized(loadLock) {
            val dir = assetsDir
            val manifest = File(dir, MANIFEST_FILE_NAME)
            diskEvictedIds = synchronized(diskLock) {
                val loadedMetas = readManifestLocked(dir, manifest, reconcileOrphans = true)
                val evictedFromDisk: List<StoredMeta>
                val snapshotForDisk: List<StoredMeta>
                synchronized(lock) {
                    records.clear()
                    hydratedCache.clear()
                    accessMetadataDirty = false
                    accessMetadataVersion += 1L
                    lastAccessManifestFlushMs = Long.MIN_VALUE
                    for (meta in loadedMetas) {
                        records[meta.id] = meta
                    }
                    evictedFromDisk = evictDiskQuotaLocked(
                        targetMaxDiskEntries = _maxDiskEntries,
                        targetMaxDiskBytes = _maxDiskBytes,
                        protectedId = null,
                    )
                    snapshotForDisk = records.values.toList()
                    publishLocked()
                }
                if (evictedFromDisk.isNotEmpty()) {
                    deleteStoredPngsLocked(dir, evictedFromDisk)
                    writeManifestLocked(manifest, snapshotForDisk)
                }
                evictedFromDisk.map { it.id }
            }
            loaded.set(true)
        }
        notifyDiskEvicted(diskEvictedIds)
    }

    /** Suspend helper to load persisted metadata on `Dispatchers.IO`. */
    suspend fun loadFromDiskAsync() = withContext(Dispatchers.IO) {
        loadFromDisk()
    }

    /**
     * Idempotently load persisted texture metadata from disk once per project directory.
     * Subsequent calls are a fast no-op until [switchProject] resets the active project.
     */
    fun ensureLoaded() {
        if (loaded.get()) return
        synchronized(loadLock) {
            if (loaded.get()) return
            loadFromDisk()
        }
    }

    /** Suspend helper to idempotently load persisted metadata on `Dispatchers.IO`. */
    suspend fun ensureLoadedAsync() {
        if (loaded.get()) return
        withContext(Dispatchers.IO) {
            ensureLoaded()
        }
    }

    /**
     * Switch the active studio project directory, clearing resident mip chains from the previous
     * project and loading the new project's metadata manifest from disk.
     */
    fun switchProject(newProjectDir: File, loadImmediately: Boolean = true) {
        synchronized(loadLock) {
            flushAccessMetadataIfDue(force = true)
            synchronized(diskLock) {
                synchronized(lock) {
                    records.clear()
                    hydratedCache.clear()
                    accessMetadataDirty = false
                    accessMetadataVersion += 1L
                    lastAccessManifestFlushMs = Long.MIN_VALUE
                    if (!loadImmediately) {
                        publishLocked()
                    }
                }
                activeProjectDir = newProjectDir
                if (!loadImmediately) {
                    loaded.set(false)
                }
            }
            if (loadImmediately) {
                loadFromDisk()
            }
        }
    }

    /**
     * Total bytes currently stored under [assetsDir] based purely on filesystem file lengths.
     * Never deserializes `manifest.json` or triggers [ensureLoaded].
     */
    fun totalBytesOnDisk(): Long = synchronized(diskLock) {
        val dir = assetsDir
        if (!dir.isDirectory) return@synchronized 0L
        val files = dir.listFiles() ?: return@synchronized 0L
        var total = 0L
        for (file in files) {
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        total
    }

    /**
     * Reclaims up to [bytesToFree] bytes under [assetsDir] for low-disk sweeps:
     * 1. Deletes uncommitted `.tmp` files first.
     * 2. Deletes unreferenced orphan `.png` files second.
     * 3. Evicts least-recently-used persisted `.png` files third, updating in-memory state and
     *    rewriting `manifest.json` atomically.
     */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val dir = assetsDir
        if (!dir.isDirectory) return PurgeResult()

        // Ensure records mirror manifest.json without pre-deleting .tmp/orphan files so we account
        // for those reclaimed bytes before touching valid persisted textures.
        val quotaEvictedIds = ArrayList<UUID>()
        var coldLoaded = false
        if (!loaded.get()) {
            synchronized(loadLock) {
                if (!loaded.get()) {
                    val manifest = File(dir, MANIFEST_FILE_NAME)
                    synchronized(diskLock) {
                        val loadedMetas = readManifestLocked(dir, manifest, reconcileOrphans = false)
                        synchronized(lock) {
                            records.clear()
                            hydratedCache.clear()
                            accessMetadataDirty = false
                            accessMetadataVersion += 1L
                            lastAccessManifestFlushMs = Long.MIN_VALUE
                            for (meta in loadedMetas) {
                                records[meta.id] = meta
                            }
                            publishLocked()
                        }
                    }
                    coldLoaded = true
                    loaded.set(true)
                }
            }
        }

        var filesRemoved = 0
        var bytesFreed = 0L

        fun deleteFileAccounting(file: File) {
            if (!file.isFile) return
            val size = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                filesRemoved += 1
                bytesFreed += size
            }
        }

        val evictedIds = ArrayList<UUID>()
        synchronized(diskLock) {
            // 1. Reclaim uncommitted .tmp files first.
            val tmpFiles = dir.listFiles().orEmpty()
            for (file in tmpFiles) {
                if (bytesFreed >= bytesToFree) break
                if (file.isFile && file.name.endsWith(".tmp", ignoreCase = true)) {
                    deleteFileAccounting(file)
                }
            }

            // 2. Reclaim unreferenced orphan .png files second while holding diskLock across the
            //    records snapshot and filesystem sweep so concurrent register() imports cannot be
            //    mistaken for orphans.
            if (bytesFreed < bytesToFree) {
                val referencedFileNames = synchronized(lock) {
                    records.values.mapTo(HashSet(records.size)) { it.pngFileName }
                }
                val pngFiles = dir.listFiles().orEmpty()
                for (file in pngFiles) {
                    if (bytesFreed >= bytesToFree) break
                    if (file.isFile && file.name.endsWith(".png", ignoreCase = true) && file.name !in referencedFileNames) {
                        deleteFileAccounting(file)
                    }
                }
            }

            // Enforce the cold store's configured quota after temporary and orphan cleanup.
            // Count all successfully deleted quota PNGs towards the requested reclaim amount,
            // so quota enforcement cannot cause a second, unnecessary LRU eviction.
            if (coldLoaded) {
                val evictedFromDisk: List<StoredMeta>
                val snapshotForDisk: List<StoredMeta>
                val capturedVersion: Long
                synchronized(lock) {
                    evictedFromDisk = evictDiskQuotaLocked(
                        targetMaxDiskEntries = _maxDiskEntries,
                        targetMaxDiskBytes = _maxDiskBytes,
                        protectedId = null,
                    )
                    snapshotForDisk = records.values.toList()
                    capturedVersion = accessMetadataVersion
                    if (evictedFromDisk.isNotEmpty()) publishLocked()
                }
                if (evictedFromDisk.isNotEmpty()) {
                    for (meta in evictedFromDisk) {
                        resolveSafePngFile(dir, meta.pngFileName)?.let(::deleteFileAccounting)
                        val _ = quotaEvictedIds.add(meta.id)
                    }
                    writeManifestLocked(File(dir, MANIFEST_FILE_NAME), snapshotForDisk)
                    synchronized(lock) {
                        clearAccessMetadataDirtyIfUnchangedLocked(capturedVersion)
                    }
                }
            }

            // 3. Evict least-recently-used persisted PNGs if more space is still needed.
            if (bytesFreed < bytesToFree) {
                val lruCandidates = synchronized(lock) {
                    records.values.sortedWith(LRU_DISK_COMPARATOR)
                }
                for (candidate in lruCandidates) {
                    if (bytesFreed >= bytesToFree) break
                    val pngFile = resolveSafePngFile(dir, candidate.pngFileName)
                    if (pngFile != null && pngFile.isFile) {
                        deleteFileAccounting(pngFile)
                    }
                    val _ = evictedIds.add(candidate.id)
                }
                if (evictedIds.isNotEmpty()) {
                    val snapshotForDisk: List<StoredMeta>
                    val capturedVersion: Long
                    synchronized(lock) {
                        for (id in evictedIds) {
                            val _ = records.remove(id)
                            val _ = hydratedCache.remove(id)
                        }
                        publishLocked()
                        snapshotForDisk = records.values.toList()
                        capturedVersion = accessMetadataVersion
                    }
                    val manifest = File(dir, MANIFEST_FILE_NAME)
                    writeManifestLocked(manifest, snapshotForDisk)
                    synchronized(lock) {
                        clearAccessMetadataDirtyIfUnchangedLocked(capturedVersion)
                    }
                }
            }
        }

        val allEvictedIds = if (quotaEvictedIds.isEmpty()) {
            evictedIds
        } else if (evictedIds.isEmpty()) {
            quotaEvictedIds
        } else {
            LinkedHashSet<UUID>(quotaEvictedIds.size + evictedIds.size).apply {
                val _ = addAll(quotaEvictedIds)
                val _ = addAll(evictedIds)
            }.toList()
        }
        notifyDiskEvicted(allEvictedIds)
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    /**
     * Register a power-of-two RGBA8 bottom-up local texture, persist its PNG bytes and JSON
     * metadata manifest to the active project directory, and hydrate its mip chain in the LRU
     * RAM cache.
     *
     * Evictions from the LRU cache free only resident mip chains and NEVER delete persisted PNG
     * files or metadata from disk.
     */
    override fun register(
        displayName: String,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray,
        usage: TextureUsage,
    ): Pair<LocalTextureEntry, List<UUID>> {
        ensureLoaded()
        require(width in 1..LocalTextureRegistry.MAX_DIMENSION && LocalTextureRegistry.isPowerOfTwo(width)) {
            "Local texture width must be a power of two in 1..${LocalTextureRegistry.MAX_DIMENSION} (got $width)"
        }
        require(height in 1..LocalTextureRegistry.MAX_DIMENSION && LocalTextureRegistry.isPowerOfTwo(height)) {
            "Local texture height must be a power of two in 1..${LocalTextureRegistry.MAX_DIMENSION} (got $height)"
        }
        val expectedBytes = width.toLong() * height.toLong() * 4L
        require(rgbaBottomUp.size.toLong() == expectedBytes) {
            "Expected $expectedBytes RGBA8 bytes for ${width}x$height, got ${rgbaBottomUp.size}"
        }

        val activeMaxDim = _maxDimension
        val capped = if (width > activeMaxDim || height > activeMaxDim) {
            TextureOps.downsampleToMaxDimension(
                img = J2kImage(width = width, height = height, components = 4, data = rgbaBottomUp),
                targetMaxDimension = activeMaxDim,
                usage = usage,
            )
        } else {
            null
        }
        val finalWidth = capped?.width ?: width
        val finalHeight = capped?.height ?: height
        val finalRgba = capped?.data ?: rgbaBottomUp
        val cleanName = displayName.trim().ifBlank { "Local Texture" }.take(63)
        val levels = TextureOps.mipChain(finalRgba, finalWidth, finalHeight, usage)
        val isFullyTransparent = LocalTextureRegistry.isRgbaFullyTransparent(finalRgba, hasAlpha)
        val textureData = TextureData(
            width = finalWidth,
            height = finalHeight,
            hasAlpha = hasAlpha,
            levels = levels,
            isFullyTransparent = isFullyTransparent,
            isPreviewMip = false,
            targetMaxDimension = max(finalWidth, finalHeight),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = usage,
            isTopDown = false,
        )

        val maxInputBytes = maxInputBytesForDimension(activeMaxDim)
        val persistedPngBytes = if (capped == null && pngBytes.isNotEmpty() && pngBytes.size.toLong() <= maxInputBytes) {
            pngBytes
        } else {
            pngCodec.encodePng(finalRgba, finalWidth, finalHeight)
        }
        require(persistedPngBytes.isNotEmpty()) {
            "Failed to encode local texture PNG bytes for '$cleanName'"
        }
        require(persistedPngBytes.size.toLong() <= maxInputBytes) {
            "Encoded PNG (${persistedPngBytes.size} bytes) exceeds tier limit ($maxInputBytes bytes)"
        }

        val createdAtMs = clockMs()
        val syntheticId = nextUniqueSyntheticUuid()
        val pngFileName = "$syntheticId.png"
        val meta = StoredMeta(
            id = syntheticId,
            displayName = cleanName,
            width = finalWidth,
            height = finalHeight,
            hasAlpha = hasAlpha,
            isFullyTransparent = isFullyTransparent,
            createdAtMs = createdAtMs,
            pngFileName = pngFileName,
            fileSizeBytes = persistedPngBytes.size.toLong(),
            lastAccessedAtMs = createdAtMs,
            lastAccessSeq = accessSequence.getAndIncrement(),
        )

        val dir = assetsDir
        val targetPng = File(dir, pngFileName)
        val manifest = File(dir, MANIFEST_FILE_NAME)

        val evictedFromDisk: List<StoredMeta>
        val evictedFromRam: List<UUID>
        val extraDroppedForManifest: List<StoredMeta>
        synchronized(diskLock) {
            writeBytesAtomically(targetPng, persistedPngBytes)
            val snapshotForDisk: List<StoredMeta>
            val capturedVersion: Long
            synchronized(lock) {
                records[syntheticId] = meta
                hydratedCache[syntheticId] = textureData
                evictedFromDisk = evictDiskQuotaLocked(
                    targetMaxDiskEntries = _maxDiskEntries,
                    targetMaxDiskBytes = _maxDiskBytes,
                    protectedId = syntheticId,
                )
                evictedFromRam = evictLruLocked(
                    targetMaxEntries = _maxEntries,
                    targetMaxBytes = _maxTotalBytes,
                    protectedId = syntheticId,
                )
                snapshotForDisk = records.values.toList()
                capturedVersion = accessMetadataVersion
                publishLocked()
            }
            deleteStoredPngsLocked(dir, evictedFromDisk)
            extraDroppedForManifest = writeManifestBoundedLocked(dir, manifest, snapshotForDisk, protectedId = syntheticId)
            synchronized(lock) {
                clearAccessMetadataDirtyIfUnchangedLocked(capturedVersion)
                if (extraDroppedForManifest.isNotEmpty()) {
                    for (dropped in extraDroppedForManifest) {
                        val _ = records.remove(dropped.id)
                        val _ = hydratedCache.remove(dropped.id)
                    }
                    publishLocked()
                }
            }
        }

        if (evictedFromDisk.isNotEmpty() || extraDroppedForManifest.isNotEmpty()) {
            val diskEvictedIds = LinkedHashSet<UUID>(evictedFromDisk.size + extraDroppedForManifest.size).apply {
                for (evictedMeta in evictedFromDisk) {
                    val _ = add(evictedMeta.id)
                }
                for (droppedMeta in extraDroppedForManifest) {
                    val _ = add(droppedMeta.id)
                }
            }.toList()
            notifyDiskEvicted(diskEvictedIds)
        }

        val entry = LocalTextureEntry(
            id = syntheticId,
            displayName = cleanName,
            width = finalWidth,
            height = finalHeight,
            hasAlpha = hasAlpha,
            textureData = textureData,
            pngBytes = ByteArray(0),
            createdAtMs = createdAtMs,
        )
        val allEvicted = if (evictedFromDisk.isEmpty() && extraDroppedForManifest.isEmpty()) {
            evictedFromRam
        } else {
            LinkedHashSet<UUID>(evictedFromRam.size + evictedFromDisk.size + extraDroppedForManifest.size).apply {
                val _ = addAll(evictedFromRam)
                for (evictedMeta in evictedFromDisk) {
                    val _ = add(evictedMeta.id)
                }
                for (droppedMeta in extraDroppedForManifest) {
                    val _ = add(droppedMeta.id)
                }
            }.toList()
        }
        return entry to allEvicted
    }

    /**
     * Re-register a bundled local texture PNG (for example extracted from a `.pfs` archive) under
     * its existing synthetic [id], persisting the PNG file and updating `manifest.json` without
     * minting a new UUID or eagerly inflating the full mip chain into RAM.
     *
     * Returns the existing entry if [id] is already registered, or `null` if [id] is not a valid
     * synthetic local texture UUID, exceeds tier byte limits, or fails PNG decoding/power-of-two
     * validation.
     */
    fun importBundledPng(
        id: UUID,
        displayName: String,
        pngBytes: ByteArray,
    ): LocalTextureEntry? {
        if (!LocalTextureRegistry.isLocalTextureId(id)) return null
        if (pngBytes.isEmpty()) return null
        ensureLoaded()
        get(id)?.let { return it }

        val activeMaxDim = _maxDimension
        val maxInputBytes = maxInputBytesForDimension(activeMaxDim)
        if (pngBytes.size.toLong() > maxInputBytes) return null

        val decoded = pngCodec.decodePng(pngBytes, activeMaxDim) ?: return null
        if (decoded.width !in 1..LocalTextureRegistry.MAX_DIMENSION || !LocalTextureRegistry.isPowerOfTwo(decoded.width)) {
            return null
        }
        if (decoded.height !in 1..LocalTextureRegistry.MAX_DIMENSION || !LocalTextureRegistry.isPowerOfTwo(decoded.height)) {
            return null
        }

        val cleanName = displayName.trim().ifBlank { "Local Texture" }.take(63)
        val createdAtMs = clockMs()
        val pngFileName = "$id.png"
        val isFullyTransparent = LocalTextureRegistry.isRgbaFullyTransparent(decoded.rgbaBottomUp, decoded.hasAlpha)
        val meta = StoredMeta(
            id = id,
            displayName = cleanName,
            width = decoded.width,
            height = decoded.height,
            hasAlpha = decoded.hasAlpha,
            isFullyTransparent = isFullyTransparent,
            createdAtMs = createdAtMs,
            pngFileName = pngFileName,
            fileSizeBytes = pngBytes.size.toLong(),
            lastAccessedAtMs = createdAtMs,
            lastAccessSeq = accessSequence.getAndIncrement(),
        )

        val dir = assetsDir
        val targetPng = File(dir, pngFileName)
        val manifest = File(dir, MANIFEST_FILE_NAME)

        var evictedFromDisk: List<StoredMeta> = emptyList()
        var extraDroppedForManifest: List<StoredMeta> = emptyList()
        var insertedEntry: LocalTextureEntry? = null
        synchronized(diskLock) {
            val alreadyPresent = synchronized(lock) { records.containsKey(id) }
            if (!alreadyPresent) {
                writeBytesAtomically(targetPng, pngBytes)
                val snapshotForDisk: List<StoredMeta>
                val capturedVersion: Long
                val inserted: Boolean
                synchronized(lock) {
                    if (records.containsKey(id)) {
                        inserted = false
                        snapshotForDisk = emptyList()
                        capturedVersion = 0L
                    } else {
                        records[id] = meta
                        evictedFromDisk = evictDiskQuotaLocked(
                            targetMaxDiskEntries = _maxDiskEntries,
                            targetMaxDiskBytes = _maxDiskBytes,
                            protectedId = id,
                        )
                        snapshotForDisk = records.values.toList()
                        capturedVersion = accessMetadataVersion
                        publishLocked()
                        inserted = true
                    }
                }
                if (inserted) {
                    deleteStoredPngsLocked(dir, evictedFromDisk)
                    extraDroppedForManifest = writeManifestBoundedLocked(dir, manifest, snapshotForDisk, protectedId = id)
                    synchronized(lock) {
                        clearAccessMetadataDirtyIfUnchangedLocked(capturedVersion)
                        if (extraDroppedForManifest.isNotEmpty()) {
                            for (dropped in extraDroppedForManifest) {
                                val _ = records.remove(dropped.id)
                                val _ = hydratedCache.remove(dropped.id)
                            }
                            publishLocked()
                        }
                    }
                    insertedEntry = toEntry(meta, metadataOnlyTextureData(meta))
                }
            }
        }

        if (evictedFromDisk.isNotEmpty() || extraDroppedForManifest.isNotEmpty()) {
            val diskEvictedIds = LinkedHashSet<UUID>(evictedFromDisk.size + extraDroppedForManifest.size).apply {
                for (evictedMeta in evictedFromDisk) {
                    val _ = add(evictedMeta.id)
                }
                for (droppedMeta in extraDroppedForManifest) {
                    val _ = add(droppedMeta.id)
                }
            }.toList()
            notifyDiskEvicted(diskEvictedIds)
        }
        return insertedEntry ?: get(id)
    }

    /** Look up metadata (and resident [TextureData] if hydrated) for [id]. */
    override fun get(id: UUID): LocalTextureEntry? {
        if (!LocalTextureRegistry.isLocalTextureId(id)) return null
        ensureLoaded()
        var shouldFlush = false
        var touchedAtMs = 0L
        val entry = synchronized(lock) {
            val meta = records[id] ?: return null
            val nowMs = clockMs()
            val touched = meta.copy(
                lastAccessedAtMs = nowMs,
                lastAccessSeq = accessSequence.getAndIncrement(),
            )
            records[id] = touched
            touchedAtMs = nowMs
            shouldFlush = markAccessMetadataDirtyLocked(nowMs)
            val data = hydratedCache[id] ?: metadataOnlyTextureData(touched)
            toEntry(touched, data)
        }
        if (shouldFlush) {
            flushAccessMetadataIfDue(force = false, nowMs = touchedAtMs)
        }
        return entry
    }

    /**
     * Resolve decoded GPU-ready [TextureData] for [id], hydrating lazily from the persisted PNG
     * on disk if the mip chain is not currently resident in the LRU RAM cache.
     */
    override fun resolveTextureData(id: UUID): TextureData? {
        if (!LocalTextureRegistry.isLocalTextureId(id)) return null
        ensureLoaded()
        val meta: StoredMeta
        var cachedResult: TextureData? = null
        var shouldFlush = false
        var touchedAtMs = 0L
        synchronized(lock) {
            val currentMeta = records[id]
            val cached = hydratedCache[id]
            if (cached != null) {
                if (currentMeta != null) {
                    val nowMs = clockMs()
                    records[id] = currentMeta.copy(
                        lastAccessedAtMs = nowMs,
                        lastAccessSeq = accessSequence.getAndIncrement(),
                    )
                    touchedAtMs = nowMs
                    shouldFlush = markAccessMetadataDirtyLocked(nowMs)
                }
                cachedResult = cached
                meta = currentMeta ?: return cached
            } else {
                meta = currentMeta ?: return null
            }
        }
        if (cachedResult != null) {
            if (shouldFlush) {
                flushAccessMetadataIfDue(force = false, nowMs = touchedAtMs)
            }
            return cachedResult
        }

        val activeMaxDim = _maxDimension
        val maxInputBytes = maxInputBytesForDimension(activeMaxDim)
        val pngFile = resolveSafePngFile(assetsDir, meta.pngFileName) ?: return null
        val pngBytes = synchronized(diskLock) {
            readBoundedFileBytes(pngFile, maxInputBytes)
        } ?: return null

        val decoded = pngCodec.decodePng(pngBytes, activeMaxDim) ?: return null
        if (!LocalTextureRegistry.isPowerOfTwo(decoded.width) || !LocalTextureRegistry.isPowerOfTwo(decoded.height)) {
            return null
        }
        val capped = if (decoded.width > activeMaxDim || decoded.height > activeMaxDim) {
            TextureOps.downsampleToMaxDimension(
                img = J2kImage(width = decoded.width, height = decoded.height, components = 4, data = decoded.rgbaBottomUp),
                targetMaxDimension = activeMaxDim,
                usage = TextureUsage.SRGB_COLOR,
            )
        } else {
            null
        }
        val finalW = capped?.width ?: decoded.width
        val finalH = capped?.height ?: decoded.height
        val finalRgba = capped?.data ?: decoded.rgbaBottomUp
        val levels = TextureOps.mipChain(finalRgba, finalW, finalH, TextureUsage.SRGB_COLOR)
        val resolvedHasAlpha = meta.hasAlpha || decoded.hasAlpha
        val isFullyTransparent = LocalTextureRegistry.isRgbaFullyTransparent(finalRgba, resolvedHasAlpha)
        val hydrated = TextureData(
            width = finalW,
            height = finalH,
            hasAlpha = resolvedHasAlpha,
            levels = levels,
            isFullyTransparent = isFullyTransparent,
            isPreviewMip = false,
            targetMaxDimension = max(finalW, finalH),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.SRGB_COLOR,
            isTopDown = false,
        )

        synchronized(lock) {
            val latestMeta = records[id] ?: return null
            val nowMs = clockMs()
            records[id] = latestMeta.copy(
                isFullyTransparent = isFullyTransparent,
                lastAccessedAtMs = nowMs,
                lastAccessSeq = accessSequence.getAndIncrement(),
            )
            hydratedCache[id] = hydrated
            val _ = evictLruLocked(
                targetMaxEntries = _maxEntries,
                targetMaxBytes = _maxTotalBytes,
                protectedId = id,
            )
            touchedAtMs = nowMs
            shouldFlush = markAccessMetadataDirtyLocked(nowMs)
            publishLocked()
        }
        if (shouldFlush) {
            flushAccessMetadataIfDue(force = false, nowMs = touchedAtMs)
        }
        return hydrated
    }

    /**
     * Read the stored compressed PNG bytes for [id] directly from disk without re-encoding,
     * enforcing bounded tier input limits (`16 MiB` on `CONSTRAINED`, `32 MiB` on `STANDARD`).
     */
    override fun readPngBytes(id: UUID): ByteArray? {
        if (!LocalTextureRegistry.isLocalTextureId(id)) return null
        ensureLoaded()
        val meta = synchronized(lock) {
            records[id] ?: return null
        }
        val pngFile = resolveSafePngFile(assetsDir, meta.pngFileName) ?: return null
        val maxInputBytes = maxInputBytesForDimension(_maxDimension)
        val bytes = synchronized(diskLock) {
            readBoundedFileBytes(pngFile, maxInputBytes)
        } ?: return null

        var shouldFlush = false
        var touchedAtMs = 0L
        synchronized(lock) {
            val latestMeta = records[id]
            if (latestMeta != null) {
                val nowMs = clockMs()
                records[id] = latestMeta.copy(
                    lastAccessedAtMs = nowMs,
                    lastAccessSeq = accessSequence.getAndIncrement(),
                )
                touchedAtMs = nowMs
                shouldFlush = markAccessMetadataDirtyLocked(nowMs)
            }
        }
        if (shouldFlush) {
            flushAccessMetadataIfDue(force = false, nowMs = touchedAtMs)
        }
        return bytes
    }

    /**
     * Returns true when [id] has a valid on-disk PNG file within the active tier byte limit
     * (`16 MiB` on `CONSTRAINED`, `32 MiB` on `STANDARD`), without loading PNG bytes into heap.
     */
    override fun hasPng(id: UUID): Boolean {
        if (!LocalTextureRegistry.isLocalTextureId(id)) return false
        ensureLoaded()
        val meta = synchronized(lock) { records[id] } ?: return false
        val pngFile = resolveSafePngFile(assetsDir, meta.pngFileName) ?: return false
        val maxInputBytes = maxInputBytesForDimension(_maxDimension)
        return synchronized(diskLock) {
            if (!pngFile.isFile) return@synchronized false
            val length = pngFile.length()
            length in 1L..maxInputBytes
        }
    }

    /**
     * Streams the stored compressed PNG file for [id] directly from disk into [output] using a
     * fixed 8 KiB buffer, enforcing bounded tier input limits (`16 MiB` on `CONSTRAINED`,
     * `32 MiB` on `STANDARD`) without buffering the entire PNG in heap memory.
     */
    override fun streamPngTo(id: UUID, output: OutputStream): Boolean {
        if (!LocalTextureRegistry.isLocalTextureId(id)) return false
        ensureLoaded()
        val meta = synchronized(lock) {
            records[id] ?: return false
        }
        val pngFile = resolveSafePngFile(assetsDir, meta.pngFileName) ?: return false
        val maxInputBytes = maxInputBytesForDimension(_maxDimension)
        val streamed = synchronized(diskLock) {
            streamBoundedFileBytes(pngFile, maxInputBytes, output)
        }
        if (!streamed) return false

        var shouldFlush = false
        var touchedAtMs = 0L
        synchronized(lock) {
            val latestMeta = records[id]
            if (latestMeta != null) {
                val nowMs = clockMs()
                records[id] = latestMeta.copy(
                    lastAccessedAtMs = nowMs,
                    lastAccessSeq = accessSequence.getAndIncrement(),
                )
                touchedAtMs = nowMs
                shouldFlush = markAccessMetadataDirtyLocked(nowMs)
            }
        }
        if (shouldFlush) {
            flushAccessMetadataIfDue(force = false, nowMs = touchedAtMs)
        }
        return true
    }

    /**
     * Permanently remove [localTextureId] from the active studio project (RAM cache, manifest, and
     * PNG file on disk).
     */
    override fun removeTexture(localTextureId: UUID): List<LocalTextureFaceRestore> {
        if (LocalTextureRegistry.isLocalTextureId(localTextureId)) {
            ensureLoaded()
        }
        synchronized(diskLock) {
            val removedMeta: StoredMeta?
            val snapshotForDisk: List<StoredMeta>
            val capturedVersion: Long
            synchronized(lock) {
                removedMeta = records.remove(localTextureId)
                val _ = hydratedCache.remove(localTextureId)
                snapshotForDisk = records.values.toList()
                capturedVersion = accessMetadataVersion
                if (removedMeta != null) {
                    publishLocked()
                }
            }
            if (removedMeta != null) {
                val dir = assetsDir
                val manifest = File(dir, MANIFEST_FILE_NAME)
                val pngFile = resolveSafePngFile(dir, removedMeta.pngFileName)
                if (pngFile != null && pngFile.exists()) {
                    val _ = pngFile.delete()
                }
                writeManifestLocked(manifest, snapshotForDisk)
                synchronized(lock) {
                    clearAccessMetadataDirtyIfUnchangedLocked(capturedVersion)
                }
            }
        }
        return emptyList()
    }

    /**
     * Reconfigure active dimension, resident entry-count, and resident-byte budgets while keeping
     * the current on-disk entry and byte quotas.
     */
    override fun updateBudget(
        maxDimension: Int,
        maxEntries: Int,
        maxTotalBytes: Long,
    ): LocalTextureTrimResult = updateBudget(
        maxDimension = maxDimension,
        maxEntries = maxEntries,
        maxTotalBytes = maxTotalBytes,
        maxDiskEntries = _maxDiskEntries,
        maxDiskBytes = _maxDiskBytes,
    )

    /**
     * Reconfigure active dimension, RAM cache caps, and on-disk entry/byte quotas.
     *
     * Evicts coldest hydrated mip chains from RAM to respect [maxEntries]/[maxTotalBytes] and,
     * when the store is loaded, evicts least-recently-used persisted PNG files from disk to
     * respect [maxDiskEntries]/[maxDiskBytes].
     */
    fun updateBudget(
        maxDimension: Int,
        maxEntries: Int,
        maxTotalBytes: Long,
        maxDiskEntries: Int,
        maxDiskBytes: Long,
    ): LocalTextureTrimResult {
        val clampedDim = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
        val clampedEntries = maxEntries.coerceAtLeast(1)
        val clampedBytes = maxTotalBytes.coerceAtLeast(1L)
        val clampedDiskEntries = maxDiskEntries.coerceAtLeast(1)
        val clampedDiskBytes = maxDiskBytes.coerceAtLeast(1L)
        val evictedFromDisk: List<StoredMeta>
        val evictedFromRam: List<UUID>
        synchronized(loadLock) {
            val isStoreLoaded = loaded.get()
            synchronized(diskLock) {
                val snapshotForDisk: List<StoredMeta>
                val capturedVersion: Long
                synchronized(lock) {
                    _maxDimension = clampedDim
                    _maxEntries = clampedEntries
                    _maxTotalBytes = clampedBytes
                    _maxDiskEntries = clampedDiskEntries
                    _maxDiskBytes = clampedDiskBytes
                    evictedFromDisk = if (isStoreLoaded) {
                        evictDiskQuotaLocked(
                            targetMaxDiskEntries = clampedDiskEntries,
                            targetMaxDiskBytes = clampedDiskBytes,
                            protectedId = null,
                        )
                    } else {
                        emptyList()
                    }
                    evictedFromRam = evictLruLocked(
                        targetMaxEntries = clampedEntries,
                        targetMaxBytes = clampedBytes,
                        protectedId = null,
                    )
                    if (evictedFromDisk.isNotEmpty()) {
                        snapshotForDisk = records.values.toList()
                        capturedVersion = accessMetadataVersion
                    } else {
                        snapshotForDisk = emptyList()
                        capturedVersion = 0L
                    }
                    if (evictedFromRam.isNotEmpty() || evictedFromDisk.isNotEmpty()) {
                        publishLocked()
                    }
                }
                if (evictedFromDisk.isNotEmpty()) {
                    val dir = assetsDir
                    val manifest = File(dir, MANIFEST_FILE_NAME)
                    deleteStoredPngsLocked(dir, evictedFromDisk)
                    writeManifestLocked(manifest, snapshotForDisk)
                    synchronized(lock) {
                        clearAccessMetadataDirtyIfUnchangedLocked(capturedVersion)
                    }
                }
            }
        }
        if (evictedFromDisk.isNotEmpty()) {
            notifyDiskEvicted(evictedFromDisk.map { it.id })
        }
        val evictedIds = if (evictedFromDisk.isEmpty()) {
            evictedFromRam
        } else {
            LinkedHashSet<UUID>(evictedFromRam.size + evictedFromDisk.size).apply {
                val _ = addAll(evictedFromRam)
                for (meta in evictedFromDisk) {
                    val _ = add(meta.id)
                }
            }.toList()
        }
        return LocalTextureTrimResult(evictedTextureIds = evictedIds, faceRestores = emptyList())
    }

    /**
     * Release hydrated RGBA8 mip chains from RAM under OS memory pressure while retaining all
     * PNG files and metadata intact on disk for lazy re-hydration.
     */
    override fun trimMemory(aggressive: Boolean): LocalTextureTrimResult = synchronized(lock) {
        if (hydratedCache.isEmpty()) {
            return@synchronized LocalTextureTrimResult(emptyList(), emptyList())
        }
        val evictedIds = if (aggressive) {
            val all = hydratedCache.keys.toList()
            hydratedCache.clear()
            all
        } else {
            val targetEntries = (_maxEntries / 2).coerceAtLeast(1)
            val targetBytes = (_maxTotalBytes / 2L).coerceAtLeast(1L)
            evictLruLocked(
                targetMaxEntries = targetEntries,
                targetMaxBytes = targetBytes,
                protectedId = null,
            )
        }
        if (evictedIds.isNotEmpty()) {
            publishLocked()
        }
        LocalTextureTrimResult(evictedTextureIds = evictedIds, faceRestores = emptyList())
    }

    /**
     * Immediately persist any pending in-memory LRU access timestamp updates to `manifest.json`.
     * Safe to invoke on host shutdown; no-op when the store is unloaded or clean.
     */
    fun flushAccessMetadata() {
        flushAccessMetadataIfDue(force = true)
    }

    private fun markAccessMetadataDirtyLocked(nowMs: Long): Boolean {
        accessMetadataDirty = true
        accessMetadataVersion += 1L
        return lastAccessManifestFlushMs == Long.MIN_VALUE ||
            (nowMs - lastAccessManifestFlushMs) >= ACCESS_MANIFEST_FLUSH_INTERVAL_MS
    }

    private fun clearAccessMetadataDirtyIfUnchangedLocked(capturedVersion: Long) {
        if (accessMetadataVersion == capturedVersion) {
            accessMetadataDirty = false
        }
    }

    private fun flushAccessMetadataIfDue(force: Boolean, nowMs: Long = clockMs()) {
        if (!loaded.get()) return
        synchronized(diskLock) {
            if (!loaded.get()) return
            val dir = assetsDir
            val manifest = File(dir, MANIFEST_FILE_NAME)
            val snapshotForDisk: List<StoredMeta>
            val capturedVersion: Long
            synchronized(lock) {
                if (!accessMetadataDirty) return
                if (!force &&
                    lastAccessManifestFlushMs != Long.MIN_VALUE &&
                    (nowMs - lastAccessManifestFlushMs) < ACCESS_MANIFEST_FLUSH_INTERVAL_MS
                ) {
                    return
                }
                if (records.isEmpty()) {
                    accessMetadataDirty = false
                    return
                }
                snapshotForDisk = records.values.toList()
                capturedVersion = accessMetadataVersion
            }
            val written = runCatching {
                writeManifestLocked(manifest, snapshotForDisk)
            }.isSuccess
            if (written) {
                synchronized(lock) {
                    lastAccessManifestFlushMs = nowMs
                    clearAccessMetadataDirtyIfUnchangedLocked(capturedVersion)
                }
            }
        }
    }

    private fun evictDiskQuotaLocked(
        targetMaxDiskEntries: Int,
        targetMaxDiskBytes: Long,
        protectedId: UUID?,
    ): List<StoredMeta> {
        var totalBytes = records.values.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }
        if (records.size <= targetMaxDiskEntries && totalBytes <= targetMaxDiskBytes) {
            return emptyList()
        }
        val candidates = records.values.sortedWith(LRU_DISK_COMPARATOR)
        val evicted = ArrayList<StoredMeta>()
        for (candidate in candidates) {
            if (records.size <= targetMaxDiskEntries && totalBytes <= targetMaxDiskBytes) break
            if (candidate.id == protectedId) continue
            val _ = records.remove(candidate.id)
            val _ = hydratedCache.remove(candidate.id)
            totalBytes = (totalBytes - candidate.fileSizeBytes.coerceAtLeast(0L)).coerceAtLeast(0L)
            val _ = evicted.add(candidate)
        }
        return evicted
    }

    private fun deleteStoredPngsLocked(dir: File, metas: List<StoredMeta>) {
        for (meta in metas) {
            val pngFile = resolveSafePngFile(dir, meta.pngFileName)
            if (pngFile != null && pngFile.exists()) {
                val _ = pngFile.delete()
            }
        }
    }

    private fun deleteOrphanFilesLocked(dir: File, referencedFileNames: Set<String>) {
        if (!dir.isDirectory) return
        val files = dir.listFiles() ?: return
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            if (name.endsWith(".tmp", ignoreCase = true) ||
                (name.endsWith(".png", ignoreCase = true) && name !in referencedFileNames)
            ) {
                val _ = file.delete()
            }
        }
    }

    private fun evictLruLocked(
        targetMaxEntries: Int,
        targetMaxBytes: Long,
        protectedId: UUID?,
    ): List<UUID> {
        val evicted = ArrayList<UUID>()
        var bytes = hydratedCache.values.sumOf { data -> data.levels.sumOf { it.size.toLong() } }
        val iterator = hydratedCache.entries.iterator()
        while (iterator.hasNext() && (hydratedCache.size > targetMaxEntries || bytes > targetMaxBytes)) {
            val coldest = iterator.next()
            if (coldest.key == protectedId) continue
            iterator.remove()
            bytes -= coldest.value.levels.sumOf { it.size.toLong() }
            val _ = evicted.add(coldest.key)
        }
        return evicted
    }

    private fun nextUniqueSyntheticUuid(): UUID {
        while (true) {
            val seq = sequence.getAndIncrement()
            val candidate = LocalTextureRegistry.generateSyntheticUuid(seq, clockMs())
            val exists = synchronized(lock) { records.containsKey(candidate) }
            if (!exists) return candidate
        }
    }

    private fun publishLocked() {
        _entriesFlow.value = records.values.map { meta ->
            val data = hydratedCache[meta.id] ?: metadataOnlyTextureData(meta)
            toEntry(meta, data)
        }
    }

    private fun toEntry(meta: StoredMeta, textureData: TextureData): LocalTextureEntry = LocalTextureEntry(
        id = meta.id,
        displayName = meta.displayName,
        width = meta.width,
        height = meta.height,
        hasAlpha = meta.hasAlpha,
        textureData = textureData,
        pngBytes = ByteArray(0),
        createdAtMs = meta.createdAtMs,
    )

    private fun metadataOnlyTextureData(meta: StoredMeta): TextureData = TextureData(
        width = meta.width,
        height = meta.height,
        hasAlpha = meta.hasAlpha,
        levels = emptyList(),
        isFullyTransparent = meta.isFullyTransparent,
        isPreviewMip = false,
        targetMaxDimension = max(meta.width, meta.height),
        pixelFormat = TexturePixelFormat.RGBA8,
        usage = TextureUsage.SRGB_COLOR,
        isTopDown = false,
    )

    private fun readManifestLocked(
        dir: File,
        manifestFile: File,
        reconcileOrphans: Boolean,
    ): List<StoredMeta> {
        if (!manifestFile.isFile) {
            if (reconcileOrphans) {
                deleteOrphanFilesLocked(dir, emptySet())
            }
            return emptyList()
        }
        val rawBytes = readBoundedFileBytes(manifestFile, MAX_MANIFEST_BYTES)
        val parsed = if (rawBytes != null) {
            runCatching {
                manifestJson.decodeFromString<Manifest>(rawBytes.toString(Charsets.UTF_8))
            }.getOrNull()
        } else {
            null
        }
        if (parsed == null) {
            val recovered = recoverValidPngMetasLocked(dir)
            if (reconcileOrphans) {
                val referenced = recovered.mapTo(HashSet(recovered.size)) { it.pngFileName }
                deleteOrphanFilesLocked(dir, referenced)
                val droppedForManifest = runCatching {
                    writeManifestBoundedLocked(dir, manifestFile, recovered, protectedId = null)
                }.onFailure {
                    val _ = manifestFile.delete()
                }.getOrDefault(emptyList())
                if (droppedForManifest.isNotEmpty()) {
                    val droppedIds = droppedForManifest.mapTo(HashSet(droppedForManifest.size)) { it.id }
                    return recovered.filterNot { it.id in droppedIds }
                }
            }
            return recovered
        }

        val result = ArrayList<StoredMeta>(parsed.entries.size)
        val seenIds = HashSet<UUID>(parsed.entries.size)
        for (record in parsed.entries) {
            val uuid = runCatching { UUID.fromString(record.id) }.getOrNull() ?: continue
            if (!LocalTextureRegistry.isLocalTextureId(uuid)) continue
            if (!seenIds.add(uuid)) continue
            if (record.width !in 1..LocalTextureRegistry.MAX_DIMENSION || !LocalTextureRegistry.isPowerOfTwo(record.width)) continue
            if (record.height !in 1..LocalTextureRegistry.MAX_DIMENSION || !LocalTextureRegistry.isPowerOfTwo(record.height)) continue
            val safeFile = resolveSafePngFile(dir, record.pngFileName) ?: continue
            if (!safeFile.isFile) continue
            val cleanName = record.displayName.trim().ifBlank { "Local Texture" }.take(63)
            val actualSize = safeFile.length().coerceAtLeast(0L)
            val resolvedLastAccess = record.lastAccessedAtMs ?: record.createdAtMs
            val _ = result.add(
                StoredMeta(
                    id = uuid,
                    displayName = cleanName,
                    width = record.width,
                    height = record.height,
                    hasAlpha = record.hasAlpha,
                    isFullyTransparent = record.isFullyTransparent,
                    createdAtMs = record.createdAtMs,
                    pngFileName = safeFile.name,
                    fileSizeBytes = actualSize,
                    lastAccessedAtMs = resolvedLastAccess,
                    lastAccessSeq = accessSequence.getAndIncrement(),
                ),
            )
        }
        if (reconcileOrphans) {
            val referenced = result.mapTo(HashSet(result.size)) { it.pngFileName }
            deleteOrphanFilesLocked(dir, referenced)
        }
        return result
    }

    private fun recoverValidPngMetasLocked(dir: File): List<StoredMeta> {
        if (!dir.isDirectory) return emptyList()
        val files = dir.listFiles() ?: return emptyList()
        val sortedFiles = files.sortedWith(compareBy<File>({ it.lastModified() }, { it.name }))
        val activeMaxDim = _maxDimension
        val maxInputBytes = maxInputBytesForDimension(activeMaxDim)
        val recovered = ArrayList<StoredMeta>()
        val seenIds = HashSet<UUID>()
        for (file in sortedFiles) {
            if (!file.isFile) continue
            val name = file.name
            if (!name.endsWith(".png", ignoreCase = true)) continue
            val stem = name.substring(0, name.length - 4)
            val uuid = runCatching { UUID.fromString(stem) }.getOrNull() ?: continue
            if (!LocalTextureRegistry.isLocalTextureId(uuid)) continue
            if (uuid in seenIds) continue
            val safeFile = resolveSafePngFile(dir, name) ?: continue
            val pngBytes = readBoundedFileBytes(safeFile, maxInputBytes) ?: continue
            val decoded = runCatching { pngCodec.decodePng(pngBytes, activeMaxDim) }.getOrNull() ?: continue
            if (decoded.width !in 1..LocalTextureRegistry.MAX_DIMENSION || !LocalTextureRegistry.isPowerOfTwo(decoded.width)) {
                continue
            }
            if (decoded.height !in 1..LocalTextureRegistry.MAX_DIMENSION || !LocalTextureRegistry.isPowerOfTwo(decoded.height)) {
                continue
            }
            val _ = seenIds.add(uuid)
            val timestampMs = safeFile.lastModified().takeIf { it > 0L } ?: clockMs()
            val isFullyTransparent = LocalTextureRegistry.isRgbaFullyTransparent(decoded.rgbaBottomUp, decoded.hasAlpha)
            val _ = recovered.add(
                StoredMeta(
                    id = uuid,
                    displayName = "Local Texture",
                    width = decoded.width,
                    height = decoded.height,
                    hasAlpha = decoded.hasAlpha,
                    isFullyTransparent = isFullyTransparent,
                    createdAtMs = timestampMs,
                    pngFileName = safeFile.name,
                    fileSizeBytes = safeFile.length().coerceAtLeast(0L),
                    lastAccessedAtMs = timestampMs,
                    lastAccessSeq = accessSequence.getAndIncrement(),
                ),
            )
        }
        return recovered
    }

    private fun encodeManifestBytes(metas: List<StoredMeta>): ByteArray {
        val payload = Manifest(
            version = MANIFEST_VERSION,
            entries = metas.map { meta ->
                ManifestRecord(
                    id = meta.id.toString(),
                    displayName = meta.displayName,
                    width = meta.width,
                    height = meta.height,
                    hasAlpha = meta.hasAlpha,
                    isFullyTransparent = meta.isFullyTransparent,
                    createdAtMs = meta.createdAtMs,
                    pngFileName = meta.pngFileName,
                    fileSizeBytes = meta.fileSizeBytes,
                    lastAccessedAtMs = meta.lastAccessedAtMs,
                )
            },
        )
        return manifestJson.encodeToString(Manifest.serializer(), payload).toByteArray(Charsets.UTF_8)
    }

    private fun writeManifestLocked(manifestFile: File, metas: List<StoredMeta>) {
        val encoded = encodeManifestBytes(metas)
        writeBytesAtomically(manifestFile, encoded)
    }

    private fun writeManifestBoundedLocked(
        dir: File,
        manifestFile: File,
        metas: List<StoredMeta>,
        protectedId: UUID?,
    ): List<StoredMeta> {
        val retained = ArrayList(metas)
        val dropped = ArrayList<StoredMeta>()
        var encoded = encodeManifestBytes(retained)
        while (encoded.size.toLong() > MAX_MANIFEST_BYTES && retained.size > 1) {
            val victim = retained
                .asSequence()
                .filter { it.id != protectedId }
                .minWithOrNull(LRU_DISK_COMPARATOR)
                ?: break
            val _ = retained.remove(victim)
            val _ = dropped.add(victim)
            val pngFile = resolveSafePngFile(dir, victim.pngFileName)
            if (pngFile != null && pngFile.exists()) {
                val _ = pngFile.delete()
            }
            encoded = encodeManifestBytes(retained)
        }
        writeBytesAtomically(manifestFile, encoded)
        return dropped
    }

    private fun writeBytesAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            val _ = parent.mkdirs()
        }
        val tmp = File(parent, "${target.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            if (target.exists()) {
                val _ = target.delete()
            }
            if (!tmp.renameTo(target)) {
                FileOutputStream(target).use { fos ->
                    fos.write(bytes)
                    fos.fd.sync()
                }
                val _ = tmp.delete()
            }
        }
    }

    private fun resolveSafePngFile(dir: File, fileName: String): File? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) {
            return null
        }
        val baseCanonical = runCatching { dir.canonicalFile }.getOrNull() ?: return null
        val candidate = runCatching { File(baseCanonical, fileName).canonicalFile }.getOrNull() ?: return null
        return if (candidate.parentFile == baseCanonical) candidate else null
    }

    private fun streamBoundedFileBytes(file: File, maxBytes: Long, output: OutputStream): Boolean {
        if (!file.isFile) return false
        val length = file.length()
        if (length <= 0L || length > maxBytes) return false
        FileInputStream(file).use { fis ->
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val read = fis.read(buffer)
                if (read == -1) break
                total += read.toLong()
                if (total > maxBytes) {
                    throw IOException("Local texture PNG exceeded maximum allowed size ($maxBytes bytes)")
                }
                output.write(buffer, 0, read)
            }
            return total > 0L
        }
    }

    private fun readBoundedFileBytes(file: File, maxBytes: Long): ByteArray? {
        if (!file.isFile) return null
        val length = file.length()
        if (length <= 0L || length > maxBytes) return null
        return runCatching {
            FileInputStream(file).use { fis ->
                val out = ByteArrayOutputStream(minOf(length.toInt(), 65536))
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = fis.read(buffer)
                    if (read == -1) break
                    total += read.toLong()
                    if (total > maxBytes) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }.getOrNull()
    }

    companion object {
        const val ASSETS_SUBDIR: String = "local_textures"
        const val MANIFEST_FILE_NAME: String = "manifest.json"
        const val MANIFEST_VERSION: Int = 1

        /** Maximum raw PNG bytes accepted during disk re-hydration on CONSTRAINED devices (16 MiB). */
        const val CONSTRAINED_MAX_INPUT_BYTES: Long = 16L * 1024L * 1024L

        /** Maximum raw PNG bytes accepted during disk re-hydration on STANDARD/HIGH_END devices (32 MiB). */
        const val STANDARD_MAX_INPUT_BYTES: Long = 32L * 1024L * 1024L

        private const val MAX_MANIFEST_BYTES: Long = 2L * 1024L * 1024L

        internal const val ACCESS_MANIFEST_FLUSH_INTERVAL_MS: Long = 5_000L

        private val LRU_DISK_COMPARATOR: Comparator<StoredMeta> =
            compareBy<StoredMeta>({ it.lastAccessedAtMs }, { it.lastAccessSeq })

        private val manifestJson = Json {
            ignoreUnknownKeys = true
            prettyPrint = false
        }

        /** Resolve bounded PNG input limit from the active tier [maxDimension]. */
        fun maxInputBytesForDimension(maxDimension: Int): Long = if (maxDimension <= 256) {
            CONSTRAINED_MAX_INPUT_BYTES
        } else {
            STANDARD_MAX_INPUT_BYTES
        }

        /** Create a [StudioLocalAssetStore] configured with [LocalTextureRegistry.budgetForTier] for [deviceTier]. */
        fun forDeviceTier(
            projectDir: File,
            deviceTier: DeviceTier,
            maxTotalBytesCap: Long = Long.MAX_VALUE,
            maxDiskBytesCap: Long = Long.MAX_VALUE,
            pngCodec: LocalTexturePngCodec = MinimalRgbaPngCodec,
            clockMs: () -> Long = System::currentTimeMillis,
            autoLoad: Boolean = true,
            onDiskEvicted: ((List<UUID>) -> Unit)? = null,
        ): StudioLocalAssetStore {
            val budget = LocalTextureRegistry.budgetForTier(deviceTier)
            return StudioLocalAssetStore(
                projectDir = projectDir,
                maxEntries = budget.maxEntries,
                maxTotalBytes = minOf(budget.maxTotalBytes, maxTotalBytesCap.coerceAtLeast(1L)),
                maxDimension = budget.maxDimension,
                maxDiskEntries = budget.maxDiskEntries,
                maxDiskBytes = minOf(budget.maxDiskBytes, maxDiskBytesCap.coerceAtLeast(1L)),
                pngCodec = pngCodec,
                clockMs = clockMs,
                autoLoad = autoLoad,
                onDiskEvicted = onDiskEvicted,
            )
        }
    }
}

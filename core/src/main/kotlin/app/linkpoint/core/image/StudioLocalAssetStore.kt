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
import java.util.UUID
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
    private val pngCodec: LocalTexturePngCodec = MinimalRgbaPngCodec,
    private val clockMs: () -> Long = System::currentTimeMillis,
    autoLoad: Boolean = true,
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
        val createdAtMs: Long,
        val pngFileName: String,
    )

    private data class StoredMeta(
        val id: UUID,
        val displayName: String,
        val width: Int,
        val height: Int,
        val hasAlpha: Boolean,
        val createdAtMs: Long,
        val pngFileName: String,
    )

    private val lock = Any()
    private val diskLock = Any()
    private val sequence = AtomicLong(1L)

    @Volatile
    private var activeProjectDir: File = projectDir

    @Volatile
    private var _maxDimension: Int = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)

    @Volatile
    private var _maxEntries: Int = maxEntries.coerceAtLeast(1)

    @Volatile
    private var _maxTotalBytes: Long = maxTotalBytes.coerceAtLeast(1L)

    private val records = LinkedHashMap<UUID, StoredMeta>()

    /** Access-order LRU cache of hydrated RGBA8 mip chains currently resident in RAM. */
    private val hydratedCache = LinkedHashMap<UUID, TextureData>(16, 0.75f, true)

    private val _entriesFlow = MutableStateFlow<List<LocalTextureEntry>>(emptyList())

    override val activeEntries: StateFlow<List<LocalTextureEntry>> = _entriesFlow.asStateFlow()

    override val maxDimension: Int get() = _maxDimension
    override val maxEntries: Int get() = _maxEntries
    override val maxTotalBytes: Long get() = _maxTotalBytes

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
     * Total bytes currently occupied by persisted files (PNGs, `manifest.json`, and any residual
     * temporary files) inside [assetsDir].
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
    fun contains(id: UUID): Boolean = synchronized(lock) { records.containsKey(id) }

    /** True when [id]'s RGBA8 mip chain is currently resident in the LRU RAM cache. */
    fun isHydrated(id: UUID): Boolean = synchronized(lock) { hydratedCache.containsKey(id) }

    /**
     * Load (or reload) persisted texture metadata from [manifestFile] without eagerly decoding
     * PNG pixel data into RAM. Safe to invoke on `Dispatchers.IO`.
     */
    fun loadFromDisk() {
        val dir = assetsDir
        val manifest = File(dir, MANIFEST_FILE_NAME)
        val loaded = synchronized(diskLock) {
            readManifestLocked(dir, manifest)
        }
        synchronized(lock) {
            records.clear()
            hydratedCache.clear()
            for (meta in loaded) {
                records[meta.id] = meta
            }
            publishLocked()
        }
    }

    /** Suspend helper to load persisted metadata on `Dispatchers.IO`. */
    suspend fun loadFromDiskAsync() = withContext(Dispatchers.IO) {
        loadFromDisk()
    }

    /**
     * Switch the active studio project directory, clearing resident mip chains from the previous
     * project and loading the new project's metadata manifest from disk.
     */
    fun switchProject(newProjectDir: File, loadImmediately: Boolean = true) {
        activeProjectDir = newProjectDir
        if (loadImmediately) {
            loadFromDisk()
        } else {
            synchronized(lock) {
                records.clear()
                hydratedCache.clear()
                publishLocked()
            }
        }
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
        val levels = TextureOps.mipChain(finalRgba, finalWidth, finalHeight)
        val textureData = TextureData(
            width = finalWidth,
            height = finalHeight,
            hasAlpha = hasAlpha,
            levels = levels,
            isFullyTransparent = false,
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
            createdAtMs = createdAtMs,
            pngFileName = pngFileName,
        )

        val dir = assetsDir
        val targetPng = File(dir, pngFileName)
        val manifest = File(dir, MANIFEST_FILE_NAME)

        val snapshotForDisk: List<StoredMeta>
        val evictedFromRam: List<UUID>
        synchronized(lock) {
            records[syntheticId] = meta
            hydratedCache[syntheticId] = textureData
            evictedFromRam = evictLruLocked(
                targetMaxEntries = _maxEntries,
                targetMaxBytes = _maxTotalBytes,
                protectedId = syntheticId,
            )
            snapshotForDisk = records.values.toList()
            publishLocked()
        }

        synchronized(diskLock) {
            writeBytesAtomically(targetPng, persistedPngBytes)
            writeManifestLocked(manifest, snapshotForDisk)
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
        return entry to evictedFromRam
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
        val meta = StoredMeta(
            id = id,
            displayName = cleanName,
            width = decoded.width,
            height = decoded.height,
            hasAlpha = decoded.hasAlpha,
            createdAtMs = createdAtMs,
            pngFileName = pngFileName,
        )

        val dir = assetsDir
        val targetPng = File(dir, pngFileName)
        val manifest = File(dir, MANIFEST_FILE_NAME)

        val snapshotForDisk: List<StoredMeta>
        val inserted: Boolean
        synchronized(lock) {
            if (records.containsKey(id)) {
                inserted = false
                snapshotForDisk = emptyList()
            } else {
                records[id] = meta
                snapshotForDisk = records.values.toList()
                publishLocked()
                inserted = true
            }
        }

        if (inserted) {
            synchronized(diskLock) {
                writeBytesAtomically(targetPng, pngBytes)
                writeManifestLocked(manifest, snapshotForDisk)
            }
        }
        return get(id)
    }

    /** Look up metadata (and resident [TextureData] if hydrated) for [id]. */
    override fun get(id: UUID): LocalTextureEntry? = synchronized(lock) {
        val meta = records[id] ?: return null
        val data = hydratedCache[id] ?: metadataOnlyTextureData(meta)
        toEntry(meta, data)
    }

    /**
     * Resolve decoded GPU-ready [TextureData] for [id], hydrating lazily from the persisted PNG
     * on disk if the mip chain is not currently resident in the LRU RAM cache.
     */
    override fun resolveTextureData(id: UUID): TextureData? {
        if (!LocalTextureRegistry.isLocalTextureId(id)) return null
        val meta: StoredMeta
        synchronized(lock) {
            hydratedCache[id]?.let { return it }
            meta = records[id] ?: return null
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
        val levels = TextureOps.mipChain(finalRgba, finalW, finalH)
        val hydrated = TextureData(
            width = finalW,
            height = finalH,
            hasAlpha = meta.hasAlpha || decoded.hasAlpha,
            levels = levels,
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = max(finalW, finalH),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.SRGB_COLOR,
            isTopDown = false,
        )

        synchronized(lock) {
            if (!records.containsKey(id)) return null
            hydratedCache[id] = hydrated
            val _ = evictLruLocked(
                targetMaxEntries = _maxEntries,
                targetMaxBytes = _maxTotalBytes,
                protectedId = id,
            )
            publishLocked()
        }
        return hydrated
    }

    /**
     * Read the stored compressed PNG bytes for [id] directly from disk without re-encoding,
     * enforcing bounded tier input limits (`16 MiB` on `CONSTRAINED`, `32 MiB` on `STANDARD`).
     */
    override fun readPngBytes(id: UUID): ByteArray? {
        if (!LocalTextureRegistry.isLocalTextureId(id)) return null
        val meta = synchronized(lock) { records[id] } ?: return null
        val pngFile = resolveSafePngFile(assetsDir, meta.pngFileName) ?: return null
        val maxInputBytes = maxInputBytesForDimension(_maxDimension)
        return synchronized(diskLock) {
            readBoundedFileBytes(pngFile, maxInputBytes)
        }
    }

    /**
     * Permanently remove [localTextureId] from the active studio project (RAM cache, manifest, and
     * PNG file on disk).
     */
    override fun removeTexture(localTextureId: UUID): List<LocalTextureFaceRestore> {
        val removedMeta: StoredMeta?
        val snapshotForDisk: List<StoredMeta>
        synchronized(lock) {
            removedMeta = records.remove(localTextureId)
            val _ = hydratedCache.remove(localTextureId)
            snapshotForDisk = records.values.toList()
            if (removedMeta != null) {
                publishLocked()
            }
        }
        if (removedMeta != null) {
            val dir = assetsDir
            val manifest = File(dir, MANIFEST_FILE_NAME)
            val pngFile = resolveSafePngFile(dir, removedMeta.pngFileName)
            synchronized(diskLock) {
                if (pngFile != null && pngFile.exists()) {
                    val _ = pngFile.delete()
                }
                writeManifestLocked(manifest, snapshotForDisk)
            }
        }
        return emptyList()
    }

    /**
     * Reconfigure active dimension, resident entry-count, and resident-byte budgets. Evicts
     * coldest hydrated mip chains from RAM to respect the new caps without deleting disk files.
     */
    override fun updateBudget(
        maxDimension: Int,
        maxEntries: Int,
        maxTotalBytes: Long,
    ): LocalTextureTrimResult {
        val clampedDim = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
        val clampedEntries = maxEntries.coerceAtLeast(1)
        val clampedBytes = maxTotalBytes.coerceAtLeast(1L)
        val evictedIds = synchronized(lock) {
            _maxDimension = clampedDim
            _maxEntries = clampedEntries
            _maxTotalBytes = clampedBytes
            val evicted = evictLruLocked(
                targetMaxEntries = clampedEntries,
                targetMaxBytes = clampedBytes,
                protectedId = null,
            )
            if (evicted.isNotEmpty()) {
                publishLocked()
            }
            evicted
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
        isFullyTransparent = false,
        isPreviewMip = false,
        targetMaxDimension = max(meta.width, meta.height),
        pixelFormat = TexturePixelFormat.RGBA8,
        usage = TextureUsage.SRGB_COLOR,
        isTopDown = false,
    )

    private fun readManifestLocked(dir: File, manifestFile: File): List<StoredMeta> {
        if (!manifestFile.isFile) return emptyList()
        val rawBytes = readBoundedFileBytes(manifestFile, MAX_MANIFEST_BYTES) ?: return emptyList()
        val parsed = runCatching {
            manifestJson.decodeFromString<Manifest>(rawBytes.toString(Charsets.UTF_8))
        }.getOrNull() ?: return emptyList()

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
            val _ = result.add(
                StoredMeta(
                    id = uuid,
                    displayName = cleanName,
                    width = record.width,
                    height = record.height,
                    hasAlpha = record.hasAlpha,
                    createdAtMs = record.createdAtMs,
                    pngFileName = safeFile.name,
                ),
            )
        }
        return result
    }

    private fun writeManifestLocked(manifestFile: File, metas: List<StoredMeta>) {
        val payload = Manifest(
            version = MANIFEST_VERSION,
            entries = metas.map { meta ->
                ManifestRecord(
                    id = meta.id.toString(),
                    displayName = meta.displayName,
                    width = meta.width,
                    height = meta.height,
                    hasAlpha = meta.hasAlpha,
                    createdAtMs = meta.createdAtMs,
                    pngFileName = meta.pngFileName,
                )
            },
        )
        val encoded = manifestJson.encodeToString(Manifest.serializer(), payload).toByteArray(Charsets.UTF_8)
        writeBytesAtomically(manifestFile, encoded)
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
            pngCodec: LocalTexturePngCodec = MinimalRgbaPngCodec,
            clockMs: () -> Long = System::currentTimeMillis,
            autoLoad: Boolean = true,
        ): StudioLocalAssetStore {
            val budget = LocalTextureRegistry.budgetForTier(deviceTier)
            return StudioLocalAssetStore(
                projectDir = projectDir,
                maxEntries = budget.maxEntries,
                maxTotalBytes = minOf(budget.maxTotalBytes, maxTotalBytesCap.coerceAtLeast(1L)),
                maxDimension = budget.maxDimension,
                pngCodec = pngCodec,
                clockMs = clockMs,
                autoLoad = autoLoad,
            )
        }
    }
}

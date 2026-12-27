package app.linkpoint.viewer.world

import android.content.Context
import android.util.Log
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.ParsedMatFile
import com.google.android.filament.Engine
import com.google.android.filament.Material
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Graphics backend API tag used for precompiled material loading and legacy `filamat_cache`
 * filename isolation.
 */
enum class MaterialTargetApi {
    OPENGL,
    VULKAN,
}

/**
 * Result of off-main-thread material payload preparation (precompiled asset `.filamat` read).
 *
 * Passed to [MobileMaterialCompiler.buildPreparedMaterial] or [Materials.attachOptionalMaterial]
 * on the Filament main thread so zero asset I/O occurs on the UI thread.
 */
data class PreparedMaterialPayload(
    val name: String,
    val bytes: ByteArray?,
    val source: String,
    val elapsedMs: Long,
    val cacheFilePath: String? = null,
    val error: String? = null,
    val targetApiName: String = "OPENGL",
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PreparedMaterialPayload) return false
        return name == other.name &&
            bytes.contentEquals(other.bytes) &&
            source == other.source &&
            elapsedMs == other.elapsedMs &&
            cacheFilePath == other.cacheFilePath &&
            error == other.error &&
            targetApiName == other.targetApiName
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + (bytes?.contentHashCode() ?: 0)
        result = 31 * result + source.hashCode()
        result = 31 * result + elapsedMs.hashCode()
        result = 31 * result + (cacheFilePath?.hashCode() ?: 0)
        result = 31 * result + (error?.hashCode() ?: 0)
        result = 31 * result + targetApiName.hashCode()
        return result
    }
}

/**
 * Loads precompiled Filament `.filamat` material bundles from `assets/materials/<name>.filamat`
 * (compiled at build time by `matc`), records load metrics in [records], and retains legacy
 * `noBackupFilesDir/filamat_cache` inspection and cleanup helpers for Diagnostics and storage
 * reclamation.
 */
object MobileMaterialCompiler {
    private const val TAG = "MobileFilamat"
    const val FILAMENT_VERSION = "1.82.0"
    private const val CACHE_DIR_NAME = "filamat_cache"
    internal const val DEFAULT_MAX_CACHE_BYTES = 16L * 1024L * 1024L
    internal const val SOURCE_ASSET = "Asset (.filamat)"
    const val SOURCE_MOBILE_CACHE = "Mobile Cache (.filamat)"
    const val SOURCE_MOBILE_COMPILED = "Mobile Compiled (filamat-android)"
    internal const val SOURCE_MISSING = "Missing"
    internal const val SOURCE_FALLBACK = "Fallback"

    @Volatile private var effectiveMaxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES

    val maxCacheBytes: Long
        get() = effectiveMaxCacheBytes

    /**
     * Updates the tier-scaled shader cache byte cap in place. When [context] is provided,
     * immediately enforces the new budget on `noBackupFilesDir/filamat_cache`.
     */
    fun updateMaxCacheBytes(
        newMaxBytes: Long,
        context: Context? = null,
    ) {
        val clamped = newMaxBytes.coerceAtLeast(0L)
        effectiveMaxCacheBytes = clamped
        if (context != null) {
            val _ = enforceCacheBudget(cacheDirectory(context), clamped)
        }
    }

    private val _records = MutableStateFlow<List<MaterialCompileRecord>>(emptyList())
    val records: StateFlow<List<MaterialCompileRecord>> = _records.asStateFlow()

    @Volatile var onCompileFailure: ((name: String, error: Throwable) -> Unit)? = null

    /** Record a precompiled asset material so Diagnostics shows the full material table. */
    fun recordAssetLoad(name: String, sizeBytes: Int, elapsedMs: Long) {
        upsertRecord(
            MaterialCompileRecord(
                name = name,
                source = SOURCE_ASSET,
                sizeBytes = sizeBytes,
                compileMs = elapsedMs,
            ),
        )
    }

    /**
     * Background-safe material payload loader that reads precompiled `assets/materials/<name>.filamat`
     * without touching Filament's main-thread `Engine`.
     */
    fun prepareMaterialPayload(
        context: Context,
        name: String,
        targetApi: MaterialTargetApi = MaterialTargetApi.OPENGL,
    ): PreparedMaterialPayload {
        val startNs = System.nanoTime()
        val assetBytes = runCatching {
            context.assets.open("materials/$name.filamat").use { it.readBytes() }
        }.getOrNull()
        if (assetBytes != null && assetBytes.isNotEmpty()) {
            val ms = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            return PreparedMaterialPayload(
                name = name,
                bytes = assetBytes,
                source = SOURCE_ASSET,
                elapsedMs = ms,
                targetApiName = targetApi.name,
            )
        }
        return PreparedMaterialPayload(
            name = name,
            bytes = null,
            source = SOURCE_MISSING,
            elapsedMs = 0L,
            error = "Precompiled materials/$name.filamat not found in assets",
            targetApiName = targetApi.name,
        )
    }

    /**
     * Suspend helper that reads all core `.filamat` asset payloads on [Dispatchers.IO].
     * Respects coroutine cancellation between materials.
     */
    suspend fun prepareCoreMaterialPayloads(
        context: Context,
        names: List<String> = Materials.CORE_MATERIAL_NAMES,
        targetApi: FilamentBackendApi,
    ): Map<String, PreparedMaterialPayload> = prepareCoreMaterialPayloads(
        context = context,
        names = names,
        targetApi = targetApi.toMaterialTargetApi(),
    )

    suspend fun prepareCoreMaterialPayloads(
        context: Context,
        names: List<String> = Materials.CORE_MATERIAL_NAMES,
        targetApi: MaterialTargetApi = MaterialTargetApi.OPENGL,
    ): Map<String, PreparedMaterialPayload> = withContext(Dispatchers.IO) {
        val _ = pruneStaleCache(context, targetApi)
        val result = LinkedHashMap<String, PreparedMaterialPayload>(names.size)
        for (name in names) {
            currentCoroutineContext().ensureActive()
            result[name] = prepareMaterialPayload(context, name, targetApi = targetApi)
        }
        result
    }

    /**
     * Suspend helper that loads an optional precompiled `.filamat` material payload on [Dispatchers.IO].
     */
    suspend fun prepareOptionalMaterialPayload(
        context: Context,
        name: String,
        targetApi: FilamentBackendApi,
    ): PreparedMaterialPayload = prepareOptionalMaterialPayload(
        context = context,
        name = name,
        targetApi = targetApi.toMaterialTargetApi(),
    )

    suspend fun prepareOptionalMaterialPayload(
        context: Context,
        name: String,
        targetApi: MaterialTargetApi = MaterialTargetApi.OPENGL,
    ): PreparedMaterialPayload {
        currentCoroutineContext().ensureActive()
        return withContext(Dispatchers.IO) {
            prepareMaterialPayload(context = context, name = name, targetApi = targetApi)
        }
    }

    /**
     * Pure-Kotlin/JVM-testable payload preparation core used by [prepareMaterialPayload].
     */
    fun prepareMaterialPayloadWithProvider(
        name: String,
        targetApiName: String = "OPENGL",
        preferSourceOverAsset: Boolean = false,
        skipDiskCache: Boolean = false,
        cacheDir: File,
        readAssetBytes: (String) -> ByteArray?,
        readAssetText: (String) -> String?,
        compileSource: (ParsedMatFile) -> ByteArray,
        clockNanos: () -> Long = System::nanoTime,
        maxCacheBytes: Long = effectiveMaxCacheBytes,
    ): PreparedMaterialPayload {
        val startNs = clockNanos()

        // 1. Prefer precompiled asset .filamat if bundled (unless caller requests updated .mat source first).
        if (!preferSourceOverAsset) {
            val assetBytes = readAssetBytes("materials/$name.filamat")
            if (assetBytes != null && assetBytes.isNotEmpty()) {
                val ms = ((clockNanos() - startNs) / 1_000_000L).coerceAtLeast(0L)
                return PreparedMaterialPayload(
                    name = name,
                    bytes = assetBytes,
                    source = SOURCE_ASSET,
                    elapsedMs = ms,
                    targetApiName = targetApiName,
                )
            }
        }

        // 2. Load .mat source from assets (expanding //!include directives) for on-device mobile compilation.
        val rawMatSource = readAssetText("materials/$name.mat")
        if (rawMatSource == null) {
            return PreparedMaterialPayload(
                name = name,
                bytes = null,
                source = SOURCE_MISSING,
                elapsedMs = 0L,
                error = "Neither materials/$name.filamat nor materials/$name.mat found in assets",
                targetApiName = targetApiName,
            )
        }
        val matSource = try {
            MatFileParser.expandIncludes(rawMatSource) { incName ->
                readAssetText("materials/include/$incName")
            }
        } catch (t: Throwable) {
            val ms = ((clockNanos() - startNs) / 1_000_000L).coerceAtLeast(0L)
            onCompileFailure?.invoke(name, t)
            return PreparedMaterialPayload(
                name = name,
                bytes = null,
                source = SOURCE_FALLBACK,
                elapsedMs = ms,
                error = "${t::class.simpleName}: ${t.message}",
                targetApiName = targetApiName,
            )
        }

        val cacheFile = File(cacheDir, cacheFileName(name, targetApiName, matSource))

        // 3. Check persistent mobile .filamat disk cache.
        if (!skipDiskCache && cacheFile.isFile && cacheFile.length() > 32L) {
            val cachedBytes = runCatching { cacheFile.readBytes() }.getOrNull()
            if (cachedBytes != null && cachedBytes.isNotEmpty()) {
                val _ = runCatching { cacheFile.setLastModified(System.currentTimeMillis()) }
                val ms = ((clockNanos() - startNs) / 1_000_000L).coerceAtLeast(0L)
                return PreparedMaterialPayload(
                    name = name,
                    bytes = cachedBytes,
                    source = SOURCE_MOBILE_CACHE,
                    elapsedMs = ms,
                    cacheFilePath = cacheFile.absolutePath,
                    targetApiName = targetApiName,
                )
            }
        }

        // 4. Compile .mat -> mobile .filamat natively on-device using filamat-android.
        return try {
            val parsed = MatFileParser.parse(matSource)
            val compiledBytes = compileSource(parsed)
            writeCacheAtomically(cacheDir, cacheFile, name, targetApiName, compiledBytes, maxCacheBytes)
            val ms = ((clockNanos() - startNs) / 1_000_000L).coerceAtLeast(0L)
            PreparedMaterialPayload(
                name = name,
                bytes = compiledBytes,
                source = SOURCE_MOBILE_COMPILED,
                elapsedMs = ms,
                cacheFilePath = cacheFile.absolutePath,
                targetApiName = targetApiName,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val ms = ((clockNanos() - startNs) / 1_000_000L).coerceAtLeast(0L)
            onCompileFailure?.invoke(name, t)
            PreparedMaterialPayload(
                name = name,
                bytes = null,
                source = SOURCE_FALLBACK,
                elapsedMs = ms,
                error = "${t::class.simpleName}: ${t.message}",
                targetApiName = targetApiName,
            )
        }
    }

    /**
     * Main-thread Filament builder that turns a [PreparedMaterialPayload] into a [Material]
     * and records diagnostics in [records]. Must be called on the Filament engine thread.
     */
    fun buildPreparedMaterial(
        engine: Engine,
        payload: PreparedMaterialPayload,
    ): Material? {
        val bytes = payload.bytes
        if (bytes == null || bytes.isEmpty()) {
            upsertRecord(
                MaterialCompileRecord(
                    name = payload.name,
                    source = payload.source,
                    sizeBytes = 0,
                    compileMs = payload.elapsedMs,
                    error = payload.error,
                ),
            )
            return null
        }

        val buildStartNs = System.nanoTime()
        return try {
            val mat = buildMaterialFromBytes(engine, bytes)
            val buildMs = (System.nanoTime() - buildStartNs) / 1_000_000L
            upsertRecord(
                MaterialCompileRecord(
                    name = payload.name,
                    source = payload.source,
                    sizeBytes = bytes.size,
                    compileMs = payload.elapsedMs + buildMs,
                ),
            )
            mat
        } catch (t: Throwable) {
            val buildMs = (System.nanoTime() - buildStartNs) / 1_000_000L
            Log.e(TAG, "Failed to build Filament material '${payload.name}' from ${payload.source}", t)
            if (payload.source == SOURCE_MOBILE_CACHE && payload.cacheFilePath != null) {
                val _ = runCatching { File(payload.cacheFilePath).delete() }
            }
            upsertRecord(
                MaterialCompileRecord(
                    name = payload.name,
                    source = SOURCE_FALLBACK,
                    sizeBytes = 0,
                    compileMs = payload.elapsedMs + buildMs,
                    error = "${t::class.simpleName}: ${t.message}",
                ),
            )
            onCompileFailure?.invoke(payload.name, t)
            null
        }
    }

    /**
     * Load precompiled `assets/materials/<name>.filamat` and build a Filament [Material].
     * Returns null if missing or invalid, allowing callers to fall back gracefully without crashing.
     */
    fun loadOrCompile(
        engine: Engine,
        context: Context,
        name: String,
        targetApi: MaterialTargetApi = MaterialTargetApi.OPENGL,
    ): Material? {
        val payload = prepareMaterialPayload(
            context = context,
            name = name,
            targetApi = targetApi,
        )
        return buildPreparedMaterial(engine, payload)
    }

    /** Delete all legacy cached on-device `.filamat` binaries from `noBackupFilesDir/filamat_cache`. */
    fun clearCache(context: Context): Int {
        val dir = cacheDirectory(context)
        val files = dir.listFiles() ?: return 0
        var deleted = 0
        for (f in files) {
            if (f.delete()) deleted++
        }
        return deleted
    }

    /**
     * Prunes legacy cached `.filamat` binaries that do not match [FILAMENT_VERSION] or [activeTargetApi],
     * removes leftover `.tmp` files, and enforces the LRU byte budget.
     */
    fun pruneStaleCache(
        context: Context,
        activeTargetApi: MaterialTargetApi,
        maxCacheBytes: Long = effectiveMaxCacheBytes,
    ): Int = pruneStaleCache(cacheDirectory(context), activeTargetApi.name, maxCacheBytes)

    internal fun pruneStaleCache(
        cacheDir: File,
        activeTargetApiName: String,
        maxCacheBytes: Long = effectiveMaxCacheBytes,
    ): Int {
        if (!cacheDir.isDirectory) return 0
        val apiTag = activeTargetApiName.trim().lowercase()
        val expectedMarker = "_${apiTag}_v${FILAMENT_VERSION}_"
        var deleted = 0
        for (file in cacheDir.listFiles().orEmpty()) {
            if (!file.isFile) continue
            val isStale = file.name.endsWith(".tmp") ||
                (file.name.endsWith(".filamat") && !file.name.contains(expectedMarker))
            if (isStale && runCatching { file.delete() }.getOrDefault(false)) {
                deleted++
            }
        }
        deleted += enforceCacheBudget(cacheDir, maxCacheBytes)
        return deleted
    }

    internal fun enforceCacheBudget(
        cacheDir: File,
        maxCacheBytes: Long = effectiveMaxCacheBytes,
        protectedFile: File? = null,
    ): Int {
        if (maxCacheBytes <= 0L || !cacheDir.isDirectory) return 0
        val files = cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".filamat") }?.toList().orEmpty()
        var totalBytes = files.sumOf { it.length() }
        if (totalBytes <= maxCacheBytes) return 0
        val protectedPath = protectedFile?.let { f ->
            runCatching { f.canonicalPath }.getOrElse { f.absolutePath }
        }
        val candidates = files
            .filter { f ->
                val p = runCatching { f.canonicalPath }.getOrElse { f.absolutePath }
                protectedPath == null || p != protectedPath
            }
            .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
        var deleted = 0
        for (file in candidates) {
            if (totalBytes <= maxCacheBytes) break
            val size = file.length()
            if (runCatching { file.delete() }.getOrDefault(false)) {
                totalBytes = (totalBytes - size).coerceAtLeast(0L)
                deleted++
            }
        }
        return deleted
    }

    fun cacheSizeBytes(context: Context): Long {
        val dir = cacheDirectory(context)
        return dir.listFiles()?.sumOf { if (it.isFile) it.length().coerceAtLeast(0L) else 0L } ?: 0L
    }

    /**
     * Reclaims up to [bytesToFree] bytes from `noBackupFilesDir/filamat_cache` during low-disk
     * sweeps by deleting leftover `.tmp` files first and then oldest `.filamat` binaries.
     */
    fun reclaimCacheBytes(
        context: Context,
        bytesToFree: Long,
    ): PurgeResult = reclaimCacheBytes(cacheDirectory(context), bytesToFree)

    internal fun reclaimCacheBytes(
        cacheDir: File,
        bytesToFree: Long,
    ): PurgeResult {
        if (bytesToFree <= 0L || !cacheDir.isDirectory) return PurgeResult()
        val files = cacheDir.listFiles()?.filter { it.isFile }.orEmpty()
        if (files.isEmpty()) return PurgeResult()
        var filesRemoved = 0
        var bytesFreed = 0L

        for (file in files.filter { it.name.endsWith(".tmp") }) {
            if (bytesFreed >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                filesRemoved++
                bytesFreed += size
            }
        }

        val filamatCandidates = files
            .filter { it.name.endsWith(".filamat") }
            .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
        for (file in filamatCandidates) {
            if (bytesFreed >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                filesRemoved++
                bytesFreed += size
            }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun cacheDirectory(context: Context): File = File(context.noBackupFilesDir, CACHE_DIR_NAME)

    /**
     * Build a deterministic, graphics-API-isolated disk cache filename in `filamat_cache`
     * so Vulkan SPIR-V and OpenGL ES binaries never collide or evict each other.
     */
    fun cacheFileName(name: String, targetApiName: String, matSource: String): String {
        val apiTag = targetApiName.trim().lowercase()
        val sourceHash = sha256Short("$FILAMENT_VERSION|${targetApiName.trim().uppercase()}|$matSource")
        return "${name}_${apiTag}_v${FILAMENT_VERSION}_$sourceHash.filamat"
    }

    private fun writeCacheAtomically(
        cacheDir: File,
        cacheFile: File,
        name: String,
        targetApiName: String,
        compiledBytes: ByteArray,
        maxCacheBytes: Long = effectiveMaxCacheBytes,
    ) {
        val _ = runCatching {
            cacheDir.mkdirs()
            val apiTag = targetApiName.trim().lowercase()
            // Clean old hashes for this material + targetApi (and legacy untagged cache files)
            // without deleting cached binaries compiled for another graphics API.
            cacheDir.listFiles { f ->
                f.name != cacheFile.name && (
                    f.name.startsWith("${name}_${apiTag}_v") ||
                        f.name.startsWith("${name}_v")
                    )
            }?.forEach { it.delete() }
            val tmp = File(cacheDir, "${cacheFile.name}.tmp")
            tmp.writeBytes(compiledBytes)
            if (!tmp.renameTo(cacheFile)) {
                cacheFile.writeBytes(compiledBytes)
                tmp.delete()
            }
            val _ = enforceCacheBudget(cacheDir, maxCacheBytes, protectedFile = cacheFile)
        }
    }

    /** Main-thread Filament material construction from raw `.filamat` bytes. */
    fun buildMaterialFromBytes(engine: Engine, bytes: ByteArray): Material {
        val buf = ByteBuffer.allocateDirect(bytes.size)
            .order(ByteOrder.nativeOrder())
            .put(bytes)
            .also { it.flip() }
        return Material.Builder().payload(buf, buf.remaining()).build(engine)
    }

    fun mapVariantFilterMask(variantFilter: List<String>): Int {
        var mask = 0
        for (raw in variantFilter) {
            mask = mask or when (raw.trim().lowercase()) {
                "directionallighting", "directional_lighting" -> Material.UserVariantFilterBit.DIRECTIONAL_LIGHTING
                "dynamiclighting", "dynamic_lighting" -> Material.UserVariantFilterBit.DYNAMIC_LIGHTING
                "shadowreceiver", "shadow_receiver" -> Material.UserVariantFilterBit.SHADOW_RECEIVER
                "skinning" -> Material.UserVariantFilterBit.SKINNING
                "fog" -> Material.UserVariantFilterBit.FOG
                "vsm" -> Material.UserVariantFilterBit.VSM
                "ssr" -> Material.UserVariantFilterBit.SSR
                "ste", "stereo" -> Material.UserVariantFilterBit.STE
                "motionvectors", "motion_vectors" -> Material.UserVariantFilterBit.MOTION_VECTORS
                "all" -> Material.UserVariantFilterBit.ALL
                else -> 0
            }
        }
        return mask
    }

    private fun upsertRecord(record: MaterialCompileRecord) {
        _records.update { current ->
            (current.filterNot { it.name == record.name } + record).sortedBy { it.name }
        }
    }

    internal fun clearRecordsForTest() {
        _records.value = emptyList()
    }

    fun resetForTests() {
        effectiveMaxCacheBytes = DEFAULT_MAX_CACHE_BYTES
        _records.value = emptyList()
        onCompileFailure = null
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.toHexString(0, 8)
    }
}

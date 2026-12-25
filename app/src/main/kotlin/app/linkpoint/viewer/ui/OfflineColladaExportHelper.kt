package app.linkpoint.viewer.ui

import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.SimObject
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Target prim scope for offline Build Studio COLLADA export. */
internal enum class OfflineColladaExportScope {
    SELECTED,
    ALL_SCENE,
}

/** Output container format for offline Build Studio COLLADA export. */
internal enum class OfflineColladaExportFormat {
    SINGLE_DAE,
    LOD_ZIP_PACKAGE,
}

/** Summary reported back to the studio status banner after a COLLADA export completes. */
internal data class OfflineColladaExportSummary(
    val primCount: Int,
    val geometryCount: Int,
    val triangleCount: Int,
    val fileCount: Int,
    val warnings: List<String>,
)

/** Staged COLLADA export file and summary held in app cache until SAF write completes. */
internal data class OfflineStagedColladaExport(
    val file: File,
    val summary: OfflineColladaExportSummary,
)

/**
 * Thrown before COLLADA staging writes any files when allocatable cache storage is below the
 * configured safety reserve.
 */
internal class InsufficientColladaStorageException(
    val availableBytes: Long,
    val requiredBytes: Long,
) : IOException(
    "Insufficient storage for COLLADA export (available=$availableBytes bytes, required=$requiredBytes bytes)",
)

/**
 * [OutputStream] wrapper that opens a [ZipEntry] lazily on the first write call so streaming a
 * missing or rejected local texture never emits an empty 0-byte ZIP entry.
 */
private class LazyZipEntryOutputStream(
    private val zos: ZipOutputStream,
    private val entryName: String,
) : OutputStream() {
    var entryOpened: Boolean = false
        private set

    private fun ensureEntryOpened() {
        if (!entryOpened) {
            zos.putNextEntry(ZipEntry(entryName))
            entryOpened = true
        }
    }

    override fun write(b: Int) {
        ensureEntryOpened()
        zos.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len <= 0) return
        ensureEntryOpened()
        zos.write(b, off, len)
    }
}

/**
 * [FilterOutputStream] wrapper that flushes the underlying stream on [close] without closing it,
 * allowing outer wrappers such as [ZipOutputStream] to be closed cleanly (releasing native
 * `Deflater` resources) while callers retain ownership of the wrapped stream lifecycle.
 */
private class NonClosingOutputStream(out: OutputStream) : FilterOutputStream(out) {
    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
    }

    override fun close() {
        out.flush()
    }
}

/**
 * Pure-Kotlin helper bridging [OfflineBuildStudioState] snapshots to [PrimToColladaExporter].
 *
 * Streams single `.dae` files directly to an [OutputStream] and streams 5-file LOD + convex-hull
 * physics packages through a temporary directory zipped into an [OutputStream], always deleting
 * the temporary directory in `finally`.
 */
internal object OfflineColladaExportHelper {
    const val MIME_TYPE_DAE: String = "application/xml"
    const val MIME_TYPE_ZIP: String = "application/zip"
    const val DEFAULT_ASSET_NAME: String = "LinkpointOfflineBuild"
    const val STAGE_DIR_NAME: String = "collada_export_stage"
    const val STAGED_FILE_PREFIX: String = "collada_export_stage_"
    const val LOD_TEMP_DIR_PREFIX: String = "collada_lod_"
    const val DEFAULT_MIN_FREE_SPACE_BYTES: Long = 64L * 1024L * 1024L
    private const val SUGGESTED_DAE_FILENAME: String = "linkpoint-offline-build.dae"
    private const val SUGGESTED_LOD_ZIP_FILENAME: String = "linkpoint-offline-build-lod.zip"

    private val activeStagedFilePaths: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val inFlightStagingPaths: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Dedicated managed staging directory under `cacheDir/collada_export_stage/`. */
    fun stageDir(cacheDir: File): File = File(cacheDir, STAGE_DIR_NAME)

    /** Marks [file] as an active staged export so background sweeps and reclaims never delete it. */
    fun registerActiveStagedFile(file: File) {
        val _ = activeStagedFilePaths.add(canonicalPathOrAbsolute(file))
    }

    /** Marks [path] as an active staged export so background sweeps and reclaims never delete it. */
    fun registerActiveStagedFile(path: String?) {
        if (path.isNullOrBlank()) return
        val _ = activeStagedFilePaths.add(canonicalPathOrAbsolute(File(path)))
    }

    /** Clears active protection for [file] once SAF write finishes or the picker is dismissed. */
    fun unregisterActiveStagedFile(file: File) {
        val _ = activeStagedFilePaths.remove(canonicalPathOrAbsolute(file))
    }

    /** Clears active protection for [path] once SAF write finishes or the picker is dismissed. */
    fun unregisterActiveStagedFile(path: String?) {
        if (path.isNullOrBlank()) return
        val _ = activeStagedFilePaths.remove(canonicalPathOrAbsolute(File(path)))
    }

    fun suggestedFilename(format: OfflineColladaExportFormat): String = when (format) {
        OfflineColladaExportFormat.SINGLE_DAE -> SUGGESTED_DAE_FILENAME
        OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> SUGGESTED_LOD_ZIP_FILENAME
    }

    /**
     * Resolves the ordered [SimObject] list to export for [scope].
     *
     * When [scope] is [OfflineColladaExportScope.SELECTED] but [selectedLocalIds] matches no prims
     * in [allPrims], falls back to [allPrims] so exports remain well-defined.
     */
    fun resolveExportPrims(
        allPrims: List<SimObject>,
        selectedLocalIds: List<Long>,
        scope: OfflineColladaExportScope,
    ): List<SimObject> {
        if (allPrims.isEmpty()) return emptyList()
        return when (scope) {
            OfflineColladaExportScope.ALL_SCENE -> allPrims

            OfflineColladaExportScope.SELECTED -> {
                if (selectedLocalIds.isEmpty()) {
                    allPrims
                } else {
                    val selectedSet = selectedLocalIds.toHashSet()
                    val selected = allPrims.filter { it.localId in selectedSet }
                    selected.ifEmpty { allPrims }
                }
            }
        }
    }

    /**
     * Runs [PrimToColladaExporter.inspectFaceLimits] on [prims] to surface pre-flight warnings for
     * any prim exceeding Second Life's 8-material-face limit.
     */
    fun inspectFaceLimitWarnings(
        prims: List<SimObject>,
        detail: Int = MeshLod.primDetailForTier(3),
    ): List<String> {
        if (prims.isEmpty()) return emptyList()
        val nodes = prims.mapIndexed { idx, obj ->
            PrimToColladaExporter.PrimExportNode.fromSimObject(
                obj = obj,
                mesh = null,
                name = "Prim_${obj.localId.takeIf { it != 0L } ?: idx}",
            )
        }
        return PrimToColladaExporter.inspectFaceLimits(nodes = nodes, detail = detail)
    }

    /**
     * Streams a single COLLADA 1.4.1 `.dae` document for [prims] to [output].
     *
     * Flushes the UTF-8 writer without closing [output] so callers such as `SafDocumentWriter`
     * can flush and close the underlying stream cleanly.
     */
    fun exportSingleDaeToStream(
        prims: List<SimObject>,
        output: OutputStream,
        faceLimitPolicy: PrimToColladaExporter.FaceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
        assetName: String = DEFAULT_ASSET_NAME,
        localTexturePngReader: ((UUID) -> ByteArray?)? = null,
    ): OfflineColladaExportSummary {
        require(prims.isNotEmpty()) { "No prims to export" }
        val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
        val summary = PrimToColladaExporter.exportLinksetToWriter(
            objects = prims,
            writer = writer,
            options = PrimToColladaExporter.ColladaExportOptions(
                faceLimitPolicy = faceLimitPolicy,
                assetName = assetName,
            ),
        )
        writer.flush()
        return OfflineColladaExportSummary(
            primCount = prims.size,
            geometryCount = summary.geometryCount,
            triangleCount = summary.triangleCount,
            fileCount = 1,
            warnings = summary.warnings,
        )
    }

    /**
     * Generates a 4-LOD + convex-hull physics `.dae` package in a temporary directory under
     * `cacheDir/collada_export_stage/`, zips all 5 `.dae` files (plus any referenced local texture
     * PNGs streamed one at a time via [localTexturePngStreamer] or [localTexturePngReader]) into
     * [output], and deletes the temporary directory in `finally`.
     *
     * Performs a pre-flight free-space check via [availableSpaceBytesProvider] before creating any
     * temporary files, throwing [InsufficientColladaStorageException] when allocatable storage is
     * below [minFreeSpaceBytes].
     *
     * Closes the [ZipOutputStream] (releasing its native `Deflater` on both success and failure)
     * through a non-closing [FilterOutputStream] wrapper so callers such as `SafDocumentWriter`
     * can flush and close the underlying [output] stream cleanly.
     */
    fun exportLodZipToStream(
        prims: List<SimObject>,
        output: OutputStream,
        cacheDir: File,
        faceLimitPolicy: PrimToColladaExporter.FaceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
        assetName: String = DEFAULT_ASSET_NAME,
        zipStreamFactory: (OutputStream) -> ZipOutputStream = ::ZipOutputStream,
        localTexturePngReader: ((UUID) -> ByteArray?)? = null,
        localTextureExists: ((UUID) -> Boolean)? = null,
        localTexturePngStreamer: ((UUID, OutputStream) -> Boolean)? = null,
        minFreeSpaceBytes: Long = DEFAULT_MIN_FREE_SPACE_BYTES,
        availableSpaceBytesProvider: (File) -> Long = ::defaultUsableSpaceBytes,
    ): OfflineColladaExportSummary {
        require(prims.isNotEmpty()) { "No prims to export" }
        ensureSufficientFreeSpace(
            cacheDir = cacheDir,
            minFreeSpaceBytes = minFreeSpaceBytes,
            availableSpaceBytesProvider = availableSpaceBytesProvider,
        )
        val stageRoot = stageDir(cacheDir)
        val _ = stageRoot.mkdirs()
        val tempDir = Files.createTempDirectory(stageRoot.toPath(), LOD_TEMP_DIR_PREFIX).toFile()
        val tempDirCanonical = canonicalPathOrAbsolute(tempDir)
        val _ = inFlightStagingPaths.add(tempDirCanonical)
        try {
            val bundledTexturePaths = LinkedHashMap<UUID, String>()
            val attemptedTextures = HashSet<UUID>()
            val hasTextureSource = localTexturePngStreamer != null || localTexturePngReader != null
            val textureResolver: ((UUID) -> String?)? = if (!hasTextureSource) {
                null
            } else {
                { textureId ->
                    bundledTexturePaths[textureId] ?: if (attemptedTextures.add(textureId)) {
                        val available = when {
                            localTextureExists != null -> localTextureExists(textureId)
                            localTexturePngReader != null -> localTexturePngReader(textureId)?.isNotEmpty() == true
                            else -> true
                        }
                        if (available) {
                            val relativePath = "textures/$textureId.png"
                            bundledTexturePaths[textureId] = relativePath
                            relativePath
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                }
            }
            val lodPackage = PrimToColladaExporter.exportLinksetLodPackageToDirectory(
                objects = prims,
                outputDirectory = tempDir,
                options = PrimToColladaExporter.ColladaExportOptions(
                    faceLimitPolicy = faceLimitPolicy,
                    assetName = assetName,
                    textureFileResolver = textureResolver,
                ),
            )
            val entries = lodPackage.entriesByName()
            var bundledTextureCount = 0
            val nonClosingOutput = NonClosingOutputStream(output)
            zipStreamFactory(BufferedOutputStream(nonClosingOutput)).use { zos ->
                for ((_, fileResult) in entries) {
                    zos.putNextEntry(ZipEntry(fileResult.file.name))
                    fileResult.file.inputStream().use { input ->
                        val _ = input.copyTo(zos)
                    }
                    zos.closeEntry()
                }
                for ((textureId, relativePath) in bundledTexturePaths) {
                    if (localTexturePngStreamer != null) {
                        val entryOut = LazyZipEntryOutputStream(zos, relativePath)
                        val streamed = localTexturePngStreamer(textureId, entryOut)
                        if (entryOut.entryOpened) {
                            zos.closeEntry()
                            if (streamed) {
                                bundledTextureCount++
                            }
                        }
                    } else if (localTexturePngReader != null) {
                        val pngBytes = localTexturePngReader(textureId)?.takeIf { it.isNotEmpty() }
                        if (pngBytes != null) {
                            zos.putNextEntry(ZipEntry(relativePath))
                            zos.write(pngBytes)
                            zos.closeEntry()
                            bundledTextureCount++
                        }
                    }
                }
            }

            val allWarnings = entries.values
                .flatMap { it.summary.warnings }
                .distinct()

            return OfflineColladaExportSummary(
                primCount = prims.size,
                geometryCount = lodPackage.highLod.summary.geometryCount,
                triangleCount = lodPackage.highLod.summary.triangleCount,
                fileCount = entries.size + bundledTextureCount,
                warnings = allWarnings,
            )
        } finally {
            val _ = tempDir.deleteRecursively()
            val _ = inFlightStagingPaths.remove(tempDirCanonical)
        }
    }

    /**
     * Stages a COLLADA export (`.dae` or 4-LOD `.zip`) into a temporary file under
     * `cacheDir/collada_export_stage/`.
     *
     * Performs a pre-flight free-space check via [availableSpaceBytesProvider] before creating any
     * staging directories or files, throwing [InsufficientColladaStorageException] when allocatable
     * storage is below [minFreeSpaceBytes]. Deletes the temporary file if staging throws so no
     * orphaned partial files remain in cache.
     */
    fun stageExportToCacheFile(
        prims: List<SimObject>,
        format: OfflineColladaExportFormat,
        cacheDir: File,
        faceLimitPolicy: PrimToColladaExporter.FaceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
        assetName: String = DEFAULT_ASSET_NAME,
        localTexturePngReader: ((UUID) -> ByteArray?)? = null,
        localTextureExists: ((UUID) -> Boolean)? = null,
        localTexturePngStreamer: ((UUID, OutputStream) -> Boolean)? = null,
        minFreeSpaceBytes: Long = DEFAULT_MIN_FREE_SPACE_BYTES,
        availableSpaceBytesProvider: (File) -> Long = ::defaultUsableSpaceBytes,
    ): OfflineStagedColladaExport {
        require(prims.isNotEmpty()) { "No prims to export" }
        ensureSufficientFreeSpace(
            cacheDir = cacheDir,
            minFreeSpaceBytes = minFreeSpaceBytes,
            availableSpaceBytesProvider = availableSpaceBytesProvider,
        )
        val stageRoot = stageDir(cacheDir)
        val _ = stageRoot.mkdirs()
        val suffix = when (format) {
            OfflineColladaExportFormat.SINGLE_DAE -> ".dae"
            OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> ".zip"
        }
        val stagedFile = File.createTempFile(STAGED_FILE_PREFIX, suffix, stageRoot)
        val stagedCanonical = canonicalPathOrAbsolute(stagedFile)
        val _ = inFlightStagingPaths.add(stagedCanonical)
        try {
            val summary = stagedFile.outputStream().use { out ->
                when (format) {
                    OfflineColladaExportFormat.SINGLE_DAE -> exportSingleDaeToStream(
                        prims = prims,
                        output = out,
                        faceLimitPolicy = faceLimitPolicy,
                        assetName = assetName,
                        localTexturePngReader = localTexturePngReader,
                    )

                    OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> exportLodZipToStream(
                        prims = prims,
                        output = out,
                        cacheDir = cacheDir,
                        faceLimitPolicy = faceLimitPolicy,
                        assetName = assetName,
                        localTexturePngReader = localTexturePngReader,
                        localTextureExists = localTextureExists,
                        localTexturePngStreamer = localTexturePngStreamer,
                        minFreeSpaceBytes = 0L,
                        availableSpaceBytesProvider = availableSpaceBytesProvider,
                    )
                }
            }
            return OfflineStagedColladaExport(file = stagedFile, summary = summary)
        } catch (t: Throwable) {
            val _ = stagedFile.delete()
            throw t
        } finally {
            val _ = inFlightStagingPaths.remove(stagedCanonical)
        }
    }

    /**
     * Returns total bytes currently occupied by managed COLLADA staging files under
     * `cacheDir/collada_export_stage/` plus any legacy root-level `collada_export_stage_*` files
     * or `collada_lod_*` directories in [cacheDir].
     */
    fun stagedBytesUsed(cacheDir: File): Long {
        var total = 0L
        val stageRoot = stageDir(cacheDir)
        if (stageRoot.isDirectory) {
            for (entry in stageRoot.walkTopDown()) {
                if (entry.isFile) {
                    total += entry.length().coerceAtLeast(0L)
                }
            }
        }
        if (cacheDir.isDirectory) {
            for (entry in cacheDir.listFiles().orEmpty()) {
                if (isLegacyStagedFile(entry)) {
                    total += entry.length().coerceAtLeast(0L)
                } else if (isLegacyLodTempDir(entry)) {
                    for (child in entry.walkTopDown()) {
                        if (child.isFile) {
                            total += child.length().coerceAtLeast(0L)
                        }
                    }
                }
            }
        }
        return total
    }

    /**
     * Reclaims up to [bytesToFree] bytes oldest-first from stale COLLADA staging files and
     * `collada_lod_*` directories across both `cacheDir/collada_export_stage/` and legacy
     * root-level leftovers in [cacheDir], preserving [keepFilePath], [activeStagedFilePaths], and
     * any in-flight staging file or directory.
     */
    fun reclaimStaleBytes(
        cacheDir: File,
        bytesToFree: Long,
        keepFilePath: String? = null,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val keepCanonical = keepFilePath
            ?.takeIf { it.isNotBlank() }
            ?.let { canonicalPathOrAbsolute(File(it)) }
        val candidates = ArrayList<File>()
        val staleDirs = ArrayList<File>()

        collectStaleEntries(
            cacheDir = cacheDir,
            keepCanonical = keepCanonical,
            candidates = candidates,
            staleDirs = staleDirs,
        )

        candidates.sortBy { it.lastModified() }
        var filesRemoved = 0
        var bytesFreed = 0L
        for (file in candidates) {
            if (bytesFreed >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                filesRemoved++
                bytesFreed += size
            }
        }
        pruneEmptyDirectories(staleDirs)
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    /**
     * Sweeps all orphaned COLLADA staging files and `collada_lod_*` directories across both
     * `cacheDir/collada_export_stage/` and legacy root-level leftovers in [cacheDir], preserving
     * [keepFilePath], [activeStagedFilePaths], and any in-flight staging file or directory.
     */
    fun cleanupStaleFiles(
        cacheDir: File,
        keepFilePath: String? = null,
    ): Int {
        val keepCanonical = keepFilePath
            ?.takeIf { it.isNotBlank() }
            ?.let { canonicalPathOrAbsolute(File(it)) }
        val candidates = ArrayList<File>()
        val staleDirs = ArrayList<File>()

        collectStaleEntries(
            cacheDir = cacheDir,
            keepCanonical = keepCanonical,
            candidates = candidates,
            staleDirs = staleDirs,
        )

        var deleted = 0
        for (file in candidates) {
            if (runCatching { file.delete() }.getOrDefault(false)) {
                deleted++
            }
        }
        pruneEmptyDirectories(staleDirs)
        return deleted
    }

    private fun ensureSufficientFreeSpace(
        cacheDir: File,
        minFreeSpaceBytes: Long,
        availableSpaceBytesProvider: (File) -> Long,
    ) {
        if (minFreeSpaceBytes <= 0L) return
        val availableBytes = availableSpaceBytesProvider(cacheDir).coerceAtLeast(0L)
        if (availableBytes < minFreeSpaceBytes) {
            throw InsufficientColladaStorageException(
                availableBytes = availableBytes,
                requiredBytes = minFreeSpaceBytes,
            )
        }
    }

    private fun collectStaleEntries(
        cacheDir: File,
        keepCanonical: String?,
        candidates: MutableList<File>,
        staleDirs: MutableList<File>,
    ) {
        val stageRoot = stageDir(cacheDir)
        if (stageRoot.isDirectory) {
            for (entry in stageRoot.listFiles().orEmpty()) {
                val canonical = canonicalPathOrAbsolute(entry)
                if (entry.isDirectory) {
                    if (isProtectedPath(canonical, keepCanonical)) continue
                    if (directoryContainsProtectedPath(entry, keepCanonical)) continue
                    val _ = staleDirs.add(entry)
                    for (child in entry.walkTopDown()) {
                        if (child.isFile) {
                            val _ = candidates.add(child)
                        }
                    }
                } else if (entry.isFile) {
                    if (isProtectedPath(canonical, keepCanonical)) continue
                    val _ = candidates.add(entry)
                }
            }
        }
        if (cacheDir.isDirectory) {
            for (entry in cacheDir.listFiles().orEmpty()) {
                val canonical = canonicalPathOrAbsolute(entry)
                if (isLegacyStagedFile(entry)) {
                    if (isProtectedPath(canonical, keepCanonical)) continue
                    val _ = candidates.add(entry)
                } else if (isLegacyLodTempDir(entry)) {
                    if (isProtectedPath(canonical, keepCanonical)) continue
                    if (directoryContainsProtectedPath(entry, keepCanonical)) continue
                    val _ = staleDirs.add(entry)
                    for (child in entry.walkTopDown()) {
                        if (child.isFile) {
                            val _ = candidates.add(child)
                        }
                    }
                }
            }
        }
    }

    private fun pruneEmptyDirectories(dirs: List<File>) {
        for (dir in dirs) {
            if (!dir.isDirectory) continue
            for (sub in dir.walkBottomUp()) {
                if (sub.isDirectory && sub.listFiles().orEmpty().isEmpty()) {
                    val _ = runCatching { sub.delete() }
                }
            }
        }
    }

    private fun isProtectedPath(canonicalPath: String, keepCanonical: String?): Boolean = (keepCanonical != null && canonicalPath == keepCanonical) ||
        canonicalPath in activeStagedFilePaths ||
        canonicalPath in inFlightStagingPaths

    private fun directoryContainsProtectedPath(dir: File, keepCanonical: String?): Boolean {
        val prefix = canonicalPathOrAbsolute(dir) + File.separator
        if (keepCanonical != null && keepCanonical.startsWith(prefix)) return true
        return activeStagedFilePaths.any { it.startsWith(prefix) } ||
            inFlightStagingPaths.any { it.startsWith(prefix) }
    }

    private fun isLegacyStagedFile(file: File): Boolean {
        if (!file.isFile) return false
        val name = file.name
        return name.startsWith(STAGED_FILE_PREFIX) && (name.endsWith(".dae") || name.endsWith(".zip"))
    }

    private fun isLegacyLodTempDir(file: File): Boolean = file.isDirectory && file.name.startsWith(LOD_TEMP_DIR_PREFIX)

    private fun defaultUsableSpaceBytes(dir: File): Long {
        var candidate: File? = dir
        while (candidate != null && !candidate.exists()) {
            candidate = candidate.parentFile
        }
        val existing = candidate ?: return 0L
        val fileStoreUsable = runCatching { Files.getFileStore(existing.toPath()).usableSpace }.getOrDefault(0L)
        return if (fileStoreUsable > 0L) fileStoreUsable else existing.usableSpace.coerceAtLeast(0L)
    }

    private fun canonicalPathOrAbsolute(file: File): String = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
}

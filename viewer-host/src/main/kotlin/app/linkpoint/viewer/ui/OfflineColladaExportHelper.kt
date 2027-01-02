package app.linkpoint.viewer.ui

import android.os.StatFs
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureSlot
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Target prim scope for offline Build Studio COLLADA export. */
enum class OfflineColladaExportScope {
    SELECTED,
    ALL_SCENE,
}

/** Output container format for offline Build Studio COLLADA export. */
enum class OfflineColladaExportFormat {
    SINGLE_DAE,
    LOD_ZIP_PACKAGE,
}

/** Summary reported back to the studio status banner after a COLLADA export completes. */
data class OfflineColladaExportSummary(
    val primCount: Int,
    val geometryCount: Int,
    val triangleCount: Int,
    val fileCount: Int,
    val warnings: List<String>,
)

/** Staged COLLADA export file and summary held in app cache until SAF write completes. */
data class OfflineStagedColladaExport(
    val file: File,
    val summary: OfflineColladaExportSummary,
)

/** Format-independent pre-flight warnings collected once per exported prim set. */
data class OfflineColladaPreflightInspection(
    val baseWarnings: List<String>,
    val singleDaeLocalTextureWarning: String? = null,
) {
    fun warningsFor(format: OfflineColladaExportFormat?): List<String> = if (format == OfflineColladaExportFormat.SINGLE_DAE && singleDaeLocalTextureWarning != null) {
        (baseWarnings + singleDaeLocalTextureWarning).distinct()
    } else {
        baseWarnings
    }
}

/**
 * Thrown before COLLADA staging writes any files when allocatable cache storage is below the
 * configured safety reserve.
 */
class InsufficientColladaStorageException(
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
object OfflineColladaExportHelper {
    const val MIME_TYPE_DAE: String = "application/xml"
    const val MIME_TYPE_ZIP: String = "application/zip"
    const val DEFAULT_ASSET_NAME: String = "LinkpointOfflineBuild"
    const val STAGE_DIR_NAME: String = "collada_export_stage"
    const val STAGED_FILE_PREFIX: String = "collada_export_stage_"
    const val LOD_TEMP_DIR_PREFIX: String = "collada_lod_"
    const val DEFAULT_MIN_FREE_SPACE_BYTES: Long = 64L * 1024L * 1024L
    const val DEFAULT_SCULPT_MAX_DIMENSION: Int = 64
    const val DEFAULT_SCULPT_CACHE_MAX_BYTES: Long = 512L * 1024L
    const val DEFAULT_SCULPT_CACHE_MAX_ENTRIES: Int = 32
    const val DEFAULT_MESH_CACHE_MAX_BYTES: Long = 8L * 1024L * 1024L
    const val DEFAULT_MESH_CACHE_MAX_ENTRIES: Int = 32
    private const val SCULPT_CACHE_ENTRY_OVERHEAD_BYTES: Long = 64L
    private const val MESH_CACHE_ENTRY_OVERHEAD_BYTES: Long = 128L
    private const val MESH_FACE_OVERHEAD_BYTES: Long = 64L
    private const val SUGGESTED_DAE_FILENAME: String = "linkpoint-offline-build.dae"
    private const val SUGGESTED_LOD_ZIP_FILENAME: String = "linkpoint-offline-build-lod.zip"

    private val stageLock = Any()
    private val activeStagedFilePaths = HashSet<String>()
    private val inFlightStagingPaths = HashSet<String>()

    /** Dedicated managed staging directory under `cacheDir/collada_export_stage/`. */
    fun stageDir(cacheDir: File): File = File(cacheDir, STAGE_DIR_NAME)

    /** Marks [file] as an active staged export so background sweeps and reclaims never delete it. */
    fun registerActiveStagedFile(file: File) {
        synchronized(stageLock) {
            val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return
            val _ = activeStagedFilePaths.add(canonical)
        }
    }

    /** Marks [path] as an active staged export so background sweeps and reclaims never delete it. */
    fun registerActiveStagedFile(path: String?) {
        if (path.isNullOrBlank()) return
        registerActiveStagedFile(File(path))
    }

    /** Clears active protection for [file] once SAF write finishes or the picker is dismissed. */
    fun unregisterActiveStagedFile(file: File) {
        synchronized(stageLock) {
            val canonical = runCatching { file.canonicalPath }.getOrNull() ?: return
            val _ = activeStagedFilePaths.remove(canonical)
        }
    }

    /** Clears active protection for [path] once SAF write finishes or the picker is dismissed. */
    fun unregisterActiveStagedFile(path: String?) {
        if (path.isNullOrBlank()) return
        unregisterActiveStagedFile(File(path))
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
     * Runs format-independent pre-flight inspection on [prims], returning base warnings (8-face
     * limit, missing/undecodable assets, lossy PBR, flexible rest-pose bake) separately from the
     * optional standalone `.dae` unembeddable local-texture warning so UI format toggles do not
     * re-decode scene geometry.
     */
    fun inspectPreflightWarnings(
        prims: List<SimObject>,
        detail: Int = MeshLod.primDetailForTier(3),
        meshBytesProvider: ((UUID) -> ByteArray?)? = null,
        sculptBytesProvider: ((UUID) -> ByteArray?)? = null,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)? = null,
        decodedSculptProvider: ((UUID) -> J2kImage?)? = null,
        editableMeshProvider: ((Long) -> EditableStudioMesh?)? = null,
        baseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)? = null,
        localTexturePngReader: ((UUID) -> ByteArray?)? = null,
        localTextureExists: ((UUID) -> Boolean)? = null,
        maxMeshInflatedBytes: Int = AssetStreamingTier.STANDARD.meshMaxInflatedBytes,
        maxSculptSourcePixels: Long = AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
        maxSculptCacheBytes: Long = DEFAULT_SCULPT_CACHE_MAX_BYTES,
        maxMeshCacheBytes: Long = DEFAULT_MESH_CACHE_MAX_BYTES,
    ): OfflineColladaPreflightInspection {
        if (prims.isEmpty()) return OfflineColladaPreflightInspection(emptyList(), null)
        val resolverWarnings = ArrayList<String>()
        val meshResolver = buildGeometryResolver(
            meshBytesProvider = meshBytesProvider,
            sculptBytesProvider = sculptBytesProvider,
            decodedMeshProvider = decodedMeshProvider,
            decodedSculptProvider = decodedSculptProvider,
            editableMeshProvider = editableMeshProvider,
            maxMeshInflatedBytes = maxMeshInflatedBytes,
            maxSculptSourcePixels = maxSculptSourcePixels,
            maxSculptCacheBytes = maxSculptCacheBytes,
            maxMeshCacheBytes = maxMeshCacheBytes,
            warnings = resolverWarnings,
        )
        val pbrByLocalId = LinkedHashMap<Long, Map<Int, ResolvedPbr>>(prims.size)
        val pbrResolver = buildPbrResolver(
            baseMaterialProvider = baseMaterialProvider,
            materialOverridesProvider = materialOverridesProvider,
            warnings = resolverWarnings,
        )
        val nodes = prims.mapIndexed { idx, obj ->
            val primName = primDisplayName(obj, idx)
            val resolvedMesh = meshResolver(obj, detail)
            val pbrFaces = pbrResolver(obj)
            if (pbrFaces.isNotEmpty()) {
                pbrByLocalId[obj.localId] = pbrFaces
            }
            PrimToColladaExporter.PrimExportNode.fromSimObject(
                obj = obj,
                mesh = resolvedMesh,
                name = primName,
                pbrFaces = pbrFaces,
            )
        }
        val faceWarnings = PrimToColladaExporter.inspectFaceLimits(nodes = nodes, detail = detail)
        val pbrWarnings = PrimToColladaExporter.collectPbrWarnings(nodes = nodes)
        val flexibleWarnings = PrimToColladaExporter.collectFlexibleWarnings(nodes = nodes)
        val singleDaeTextureWarning = collectSingleDaeLocalTextureWarning(
            prims = prims,
            pbrByLocalId = pbrByLocalId,
            localTexturePngReader = localTexturePngReader,
            localTextureExists = localTextureExists,
        )
        val baseWarnings = ArrayList<String>(faceWarnings.size + resolverWarnings.size + pbrWarnings.size + flexibleWarnings.size)
        val _ = baseWarnings.addAll(faceWarnings)
        val _ = baseWarnings.addAll(resolverWarnings)
        val _ = baseWarnings.addAll(pbrWarnings)
        val _ = baseWarnings.addAll(flexibleWarnings)
        return OfflineColladaPreflightInspection(
            baseWarnings = baseWarnings.distinct(),
            singleDaeLocalTextureWarning = singleDaeTextureWarning,
        )
    }

    /**
     * Runs pre-flight inspection on [prims] to surface Second Life 8-material-face limit warnings,
     * missing or undecodable mesh/sculpt/PBR asset warnings, lossy PBR-to-COLLADA conversion
     * warnings, and standalone `.dae` unembeddable local-texture warnings.
     */
    fun inspectFaceLimitWarnings(
        prims: List<SimObject>,
        detail: Int = MeshLod.primDetailForTier(3),
        meshBytesProvider: ((UUID) -> ByteArray?)? = null,
        sculptBytesProvider: ((UUID) -> ByteArray?)? = null,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)? = null,
        decodedSculptProvider: ((UUID) -> J2kImage?)? = null,
        editableMeshProvider: ((Long) -> EditableStudioMesh?)? = null,
        baseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)? = null,
        format: OfflineColladaExportFormat? = null,
        localTexturePngReader: ((UUID) -> ByteArray?)? = null,
        localTextureExists: ((UUID) -> Boolean)? = null,
        maxMeshInflatedBytes: Int = AssetStreamingTier.STANDARD.meshMaxInflatedBytes,
        maxSculptSourcePixels: Long = AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
        maxSculptCacheBytes: Long = DEFAULT_SCULPT_CACHE_MAX_BYTES,
        maxMeshCacheBytes: Long = DEFAULT_MESH_CACHE_MAX_BYTES,
    ): List<String> {
        val checkSingleDaeTextures = format == OfflineColladaExportFormat.SINGLE_DAE
        return inspectPreflightWarnings(
            prims = prims,
            detail = detail,
            meshBytesProvider = meshBytesProvider,
            sculptBytesProvider = sculptBytesProvider,
            decodedMeshProvider = decodedMeshProvider,
            decodedSculptProvider = decodedSculptProvider,
            editableMeshProvider = editableMeshProvider,
            baseMaterialProvider = baseMaterialProvider,
            materialOverridesProvider = materialOverridesProvider,
            localTexturePngReader = if (checkSingleDaeTextures) localTexturePngReader else null,
            localTextureExists = if (checkSingleDaeTextures) localTextureExists else null,
            maxMeshInflatedBytes = maxMeshInflatedBytes,
            maxSculptSourcePixels = maxSculptSourcePixels,
            maxSculptCacheBytes = maxSculptCacheBytes,
            maxMeshCacheBytes = maxMeshCacheBytes,
        ).warningsFor(format)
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
        localTextureExists: ((UUID) -> Boolean)? = null,
        meshBytesProvider: ((UUID) -> ByteArray?)? = null,
        sculptBytesProvider: ((UUID) -> ByteArray?)? = null,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)? = null,
        decodedSculptProvider: ((UUID) -> J2kImage?)? = null,
        editableMeshProvider: ((Long) -> EditableStudioMesh?)? = null,
        baseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)? = null,
        maxMeshInflatedBytes: Int = AssetStreamingTier.STANDARD.meshMaxInflatedBytes,
        maxSculptSourcePixels: Long = AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
        maxSculptCacheBytes: Long = DEFAULT_SCULPT_CACHE_MAX_BYTES,
        maxMeshCacheBytes: Long = DEFAULT_MESH_CACHE_MAX_BYTES,
        allScenePrims: List<SimObject> = emptyList(),
    ): OfflineColladaExportSummary {
        require(prims.isNotEmpty()) { "No prims to export" }
        val resolverWarnings = ArrayList<String>()
        val meshResolver: (SimObject, Int) -> PrimMesh =
            if (hasCustomGeometry(prims) || editableMeshProvider != null) {
                buildGeometryResolver(
                    meshBytesProvider = meshBytesProvider,
                    sculptBytesProvider = sculptBytesProvider,
                    decodedMeshProvider = decodedMeshProvider,
                    decodedSculptProvider = decodedSculptProvider,
                    editableMeshProvider = editableMeshProvider,
                    maxMeshInflatedBytes = maxMeshInflatedBytes,
                    maxSculptSourcePixels = maxSculptSourcePixels,
                    maxSculptCacheBytes = maxSculptCacheBytes,
                    maxMeshCacheBytes = maxMeshCacheBytes,
                    warnings = resolverWarnings,
                )
            } else {
                ::resolveDefaultGeometry
            }
        val pbrByLocalId = LinkedHashMap<Long, Map<Int, ResolvedPbr>>(prims.size)
        val rawPbrResolver = buildPbrResolver(
            baseMaterialProvider = baseMaterialProvider,
            materialOverridesProvider = materialOverridesProvider,
            warnings = resolverWarnings,
        )
        val pbrResolver: (SimObject) -> Map<Int, ResolvedPbr> = { obj ->
            rawPbrResolver(obj).also { resolved ->
                if (resolved.isNotEmpty()) {
                    pbrByLocalId[obj.localId] = resolved
                }
            }
        }
        val ancestorTransforms = buildAncestorTransforms(prims, allScenePrims)
        val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
        val summary = PrimToColladaExporter.exportLinksetToWriter(
            objects = prims,
            writer = writer,
            options = PrimToColladaExporter.ColladaExportOptions(
                faceLimitPolicy = faceLimitPolicy,
                assetName = assetName,
                ancestorTransforms = ancestorTransforms,
            ),
            meshResolver = meshResolver,
            pbrResolver = pbrResolver,
        )
        writer.flush()
        val singleDaeTextureWarning = collectSingleDaeLocalTextureWarning(
            prims = prims,
            pbrByLocalId = pbrByLocalId,
            localTexturePngReader = localTexturePngReader,
            localTextureExists = localTextureExists,
        )
        val allWarnings = ArrayList<String>(resolverWarnings.size + summary.warnings.size + 1)
        val _ = allWarnings.addAll(resolverWarnings)
        val _ = allWarnings.addAll(summary.warnings)
        if (singleDaeTextureWarning != null) {
            allWarnings += singleDaeTextureWarning
        }
        return OfflineColladaExportSummary(
            primCount = prims.size,
            geometryCount = summary.geometryCount,
            triangleCount = summary.triangleCount,
            fileCount = 1,
            warnings = allWarnings.distinct(),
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
        meshBytesProvider: ((UUID) -> ByteArray?)? = null,
        sculptBytesProvider: ((UUID) -> ByteArray?)? = null,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)? = null,
        decodedSculptProvider: ((UUID) -> J2kImage?)? = null,
        editableMeshProvider: ((Long) -> EditableStudioMesh?)? = null,
        baseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)? = null,
        maxMeshInflatedBytes: Int = AssetStreamingTier.STANDARD.meshMaxInflatedBytes,
        maxSculptSourcePixels: Long = AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
        maxSculptCacheBytes: Long = DEFAULT_SCULPT_CACHE_MAX_BYTES,
        maxMeshCacheBytes: Long = DEFAULT_MESH_CACHE_MAX_BYTES,
        allScenePrims: List<SimObject> = emptyList(),
    ): OfflineColladaExportSummary {
        require(prims.isNotEmpty()) { "No prims to export" }
        ensureSufficientFreeSpace(
            cacheDir = cacheDir,
            minFreeSpaceBytes = minFreeSpaceBytes,
            availableSpaceBytesProvider = availableSpaceBytesProvider,
        )
        require(localTexturePngStreamer == null || localTextureExists != null || localTexturePngReader != null) {
            "Streaming local textures requires an availability check"
        }
        val tempDir =
            synchronized(stageLock) {
                val stageRoot = ensureStageRoot(cacheDir)
                Files.createTempDirectory(stageRoot.toPath(), LOD_TEMP_DIR_PREFIX).toFile().also {
                    val _ = inFlightStagingPaths.add(it.canonicalPath)
                }
            }
        val tempDirCanonical = tempDir.canonicalPath
        try {
            val resolverWarnings = ArrayList<String>()
            val meshResolver = if (hasCustomGeometry(prims) || editableMeshProvider != null) {
                buildGeometryResolver(
                    meshBytesProvider = meshBytesProvider,
                    sculptBytesProvider = sculptBytesProvider,
                    decodedMeshProvider = decodedMeshProvider,
                    decodedSculptProvider = decodedSculptProvider,
                    editableMeshProvider = editableMeshProvider,
                    maxMeshInflatedBytes = maxMeshInflatedBytes,
                    maxSculptSourcePixels = maxSculptSourcePixels,
                    maxSculptCacheBytes = maxSculptCacheBytes,
                    maxMeshCacheBytes = maxMeshCacheBytes,
                    warnings = resolverWarnings,
                )
            } else {
                null
            }
            val pbrResolver = buildPbrResolver(
                baseMaterialProvider = baseMaterialProvider,
                materialOverridesProvider = materialOverridesProvider,
                warnings = resolverWarnings,
            )
            val bundledTexturePaths = LinkedHashMap<UUID, String>()
            val attemptedTextures = HashSet<UUID>()
            val hasTextureSource = localTexturePngStreamer != null || localTexturePngReader != null
            val textureResolver: ((UUID) -> String?)? =
                if (!hasTextureSource) {
                    null
                } else {
                    { textureId ->
                        bundledTexturePaths[textureId] ?: if (attemptedTextures.add(textureId)) {
                            val available =
                                when {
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
            val ancestorTransforms = buildAncestorTransforms(prims, allScenePrims)
            val lodPackage =
                PrimToColladaExporter.exportLinksetLodPackageToDirectory(
                    objects = prims,
                    outputDirectory = tempDir,
                    options =
                    PrimToColladaExporter.ColladaExportOptions(
                        faceLimitPolicy = faceLimitPolicy,
                        assetName = assetName,
                        textureFileResolver = textureResolver,
                        ancestorTransforms = ancestorTransforms,
                    ),
                    meshResolver = meshResolver,
                    pbrResolver = pbrResolver,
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
                        if (!streamed || !entryOut.entryOpened) {
                            throw IOException("Referenced local texture changed during export: $textureId")
                        }
                        zos.closeEntry()
                        bundledTextureCount++
                    } else if (localTexturePngReader != null) {
                        val pngBytes =
                            localTexturePngReader(textureId)?.takeIf { it.isNotEmpty() }
                                ?: throw IOException("Referenced local texture changed during export: $textureId")
                        zos.putNextEntry(ZipEntry(relativePath))
                        zos.write(pngBytes)
                        zos.closeEntry()
                        bundledTextureCount++
                    }
                }
            }

            val allWarnings = (resolverWarnings + entries.values.flatMap { it.summary.warnings })
                .distinct()

            return OfflineColladaExportSummary(
                primCount = prims.size,
                geometryCount = lodPackage.highLod.summary.geometryCount,
                triangleCount = lodPackage.highLod.summary.triangleCount,
                fileCount = entries.size + bundledTextureCount,
                warnings = allWarnings,
            )
        } finally {
            synchronized(stageLock) {
                deleteSafeTree(tempDir)
                val _ = inFlightStagingPaths.remove(tempDirCanonical)
            }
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
        meshBytesProvider: ((UUID) -> ByteArray?)? = null,
        sculptBytesProvider: ((UUID) -> ByteArray?)? = null,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)? = null,
        decodedSculptProvider: ((UUID) -> J2kImage?)? = null,
        editableMeshProvider: ((Long) -> EditableStudioMesh?)? = null,
        baseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)? = null,
        maxMeshInflatedBytes: Int = AssetStreamingTier.STANDARD.meshMaxInflatedBytes,
        maxSculptSourcePixels: Long = AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
        maxSculptCacheBytes: Long = DEFAULT_SCULPT_CACHE_MAX_BYTES,
        maxMeshCacheBytes: Long = DEFAULT_MESH_CACHE_MAX_BYTES,
        allScenePrims: List<SimObject> = emptyList(),
    ): OfflineStagedColladaExport {
        require(prims.isNotEmpty()) { "No prims to export" }
        ensureSufficientFreeSpace(
            cacheDir = cacheDir,
            minFreeSpaceBytes = minFreeSpaceBytes,
            availableSpaceBytesProvider = availableSpaceBytesProvider,
        )
        val suffix =
            when (format) {
                OfflineColladaExportFormat.SINGLE_DAE -> ".dae"
                OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> ".zip"
            }
        val stagedFile =
            synchronized(stageLock) {
                File.createTempFile(STAGED_FILE_PREFIX, suffix, ensureStageRoot(cacheDir)).also {
                    val _ = inFlightStagingPaths.add(it.canonicalPath)
                }
            }
        val stagedCanonical = stagedFile.canonicalPath
        try {
            val summary =
                stagedFile.outputStream().use { out ->
                    when (format) {
                        OfflineColladaExportFormat.SINGLE_DAE -> {
                            exportSingleDaeToStream(
                                prims = prims,
                                output = out,
                                faceLimitPolicy = faceLimitPolicy,
                                assetName = assetName,
                                localTexturePngReader = localTexturePngReader,
                                localTextureExists = localTextureExists,
                                meshBytesProvider = meshBytesProvider,
                                sculptBytesProvider = sculptBytesProvider,
                                decodedMeshProvider = decodedMeshProvider,
                                decodedSculptProvider = decodedSculptProvider,
                                editableMeshProvider = editableMeshProvider,
                                baseMaterialProvider = baseMaterialProvider,
                                materialOverridesProvider = materialOverridesProvider,
                                maxMeshInflatedBytes = maxMeshInflatedBytes,
                                maxSculptSourcePixels = maxSculptSourcePixels,
                                maxSculptCacheBytes = maxSculptCacheBytes,
                                maxMeshCacheBytes = maxMeshCacheBytes,
                                allScenePrims = allScenePrims,
                            )
                        }

                        OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> {
                            exportLodZipToStream(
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
                                meshBytesProvider = meshBytesProvider,
                                sculptBytesProvider = sculptBytesProvider,
                                decodedMeshProvider = decodedMeshProvider,
                                decodedSculptProvider = decodedSculptProvider,
                                editableMeshProvider = editableMeshProvider,
                                baseMaterialProvider = baseMaterialProvider,
                                materialOverridesProvider = materialOverridesProvider,
                                maxMeshInflatedBytes = maxMeshInflatedBytes,
                                maxSculptSourcePixels = maxSculptSourcePixels,
                                maxSculptCacheBytes = maxSculptCacheBytes,
                                maxMeshCacheBytes = maxMeshCacheBytes,
                                allScenePrims = allScenePrims,
                            )
                        }
                    }
                }
            // Transfer protection before returning to the UI/caller, without a purge window.
            synchronized(stageLock) {
                val _ = activeStagedFilePaths.add(stagedCanonical)
            }
            return OfflineStagedColladaExport(file = stagedFile, summary = summary)
        } catch (t: Throwable) {
            val _ = stagedFile.delete()
            throw t
        } finally {
            synchronized(stageLock) {
                val _ = inFlightStagingPaths.remove(stagedCanonical)
            }
        }
    }

    private fun buildAncestorTransforms(
        exportedPrims: List<SimObject>,
        allScenePrims: List<SimObject>,
    ): Map<Long, PrimToColladaExporter.AncestorTransform> {
        if (allScenePrims.isEmpty()) return emptyMap()
        val exportedIds = HashSet<Long>(exportedPrims.size)
        for (prim in exportedPrims) {
            if (prim.localId != 0L) {
                val _ = exportedIds.add(prim.localId)
            }
        }
        val ancestors = LinkedHashMap<Long, PrimToColladaExporter.AncestorTransform>()
        for (prim in allScenePrims) {
            if (prim.localId != 0L && prim.localId !in exportedIds) {
                ancestors[prim.localId] = PrimToColladaExporter.AncestorTransform.fromSimObject(prim)
            }
        }
        return ancestors
    }

    /**
     * Returns total bytes currently occupied by managed COLLADA staging files under
     * `cacheDir/collada_export_stage/` plus any legacy root-level `collada_export_stage_*` files
     * or `collada_lod_*` directories in [cacheDir].
     */
    fun stagedBytesUsed(cacheDir: File): Long = synchronized(stageLock) {
        val (_, files) = managedEntries(cacheDir)
        files.sumOf { it.length().coerceAtLeast(0L) }
    }

    /** Only exact managed staging filenames, never links or arbitrary restored paths. */
    fun resolveStagedFile(cacheDir: File, path: String?): File? = synchronized(stageLock) {
        if (path.isNullOrBlank()) return@synchronized null
        runCatching {
            val file = File(path)
            if (!isLegacyStagedFile(file)) return@runCatching null
            val parent = file.parentFile?.canonicalFile ?: return@runCatching null
            val root = cacheDir.canonicalFile
            val stage = safeStageRoot(cacheDir)
            if (parent != root && parent != stage) return@runCatching null
            file.canonicalFile.takeIf { it == File(parent, file.name) }
        }.getOrNull()
    }

    fun discardStagedFile(
        cacheDir: File,
        path: String?,
    ) {
        synchronized(stageLock) {
            val file = resolveStagedFile(cacheDir, path)
            if (file != null) {
                val _ = file.delete()
            }
            unregisterActiveStagedFile(path)
        }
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
    ): PurgeResult = synchronized(stageLock) {
        if (bytesToFree <= 0L) return@synchronized PurgeResult()
        val keepCanonical =
            keepFilePath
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
        PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    /**
     * Sweeps all orphaned COLLADA staging files and `collada_lod_*` directories across both
     * `cacheDir/collada_export_stage/` and legacy root-level leftovers in [cacheDir], preserving
     * [keepFilePath], [activeStagedFilePaths], and any in-flight staging file or directory.
     */
    fun cleanupStaleFiles(
        cacheDir: File,
        keepFilePath: String? = null,
    ): Int = synchronized(stageLock) {
        val keepCanonical =
            keepFilePath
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
        deleted
    }

    private fun primDisplayName(obj: SimObject, idx: Int = 0): String = "Prim_${obj.localId.takeIf { it != 0L } ?: idx}"

    private fun lodNameForDetail(detail: Int): String {
        val idx = MeshLod.PRIM_DETAIL_STEPS.indexOf(detail)
        return if (idx in MeshLod.LOD_NAMES.indices) MeshLod.LOD_NAMES[idx] else "high_lod"
    }

    private fun sculptGridForDetail(detail: Int): Int {
        val idx = MeshLod.PRIM_DETAIL_STEPS.indexOf(detail)
        return if (idx in MeshLod.SCULPT_GRID_STEPS.indices) {
            MeshLod.SCULPT_GRID_STEPS[idx]
        } else {
            Sculpt.DEFAULT_MAX_GRID
        }
    }

    private fun hasCustomGeometry(prims: List<SimObject>): Boolean = prims.any { obj ->
        if (PCode.isFoliage(obj.pcode)) return@any true
        val sculpt = obj.sculpt
        sculpt != null && sculpt.kind != SculptKind.NONE
    }

    private fun resolveDefaultGeometry(obj: SimObject, detail: Int): PrimMesh = if (PCode.isFoliage(obj.pcode)) {
        val tier = MeshLod.detailTierForPrimDetail(detail)
        PrimMesh(FoliageMeshGenerator.build(obj, detailTier = tier, heightmap = null))
    } else {
        PrimVolume.build(obj.params, detail)
    }

    private class SculptCacheEntry(
        val image: J2kImage?,
        val byteSize: Long,
    )

    private class MeshCacheEntry(
        val decoded: LlMesh.Decoded?,
        val hadRawBytes: Boolean,
        val byteSize: Long,
    )

    private fun estimateDecodedMeshBytes(decoded: LlMesh.Decoded?): Long {
        if (decoded == null) return MESH_CACHE_ENTRY_OVERHEAD_BYTES
        var total = MESH_CACHE_ENTRY_OVERHEAD_BYTES
        for (face in decoded.faces) {
            total += MESH_FACE_OVERHEAD_BYTES
            total += face.positions.size.toLong() * Float.SIZE_BYTES
            total += face.normals.size.toLong() * Float.SIZE_BYTES
            total += face.uvs.size.toLong() * Float.SIZE_BYTES
            total += face.indices.size.toLong() * Int.SIZE_BYTES
            face.skinJoints?.let { total += it.size.toLong() * Int.SIZE_BYTES }
            face.skinWeights?.let { total += it.size.toLong() * Float.SIZE_BYTES }
        }
        decoded.skin?.let { skin ->
            total += skin.bindShape.size.toLong() * Float.SIZE_BYTES
            for (matrix in skin.inverseBind) {
                total += matrix.size.toLong() * Float.SIZE_BYTES
            }
            skin.altInverseBind?.forEach { matrix ->
                total += matrix.size.toLong() * Float.SIZE_BYTES
            }
        }
        return total
    }

    private fun buildGeometryResolver(
        meshBytesProvider: ((UUID) -> ByteArray?)?,
        sculptBytesProvider: ((UUID) -> ByteArray?)?,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)?,
        decodedSculptProvider: ((UUID) -> J2kImage?)?,
        editableMeshProvider: ((Long) -> EditableStudioMesh?)? = null,
        maxMeshInflatedBytes: Int = AssetStreamingTier.STANDARD.meshMaxInflatedBytes,
        maxSculptSourcePixels: Long = AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
        maxSculptCacheBytes: Long = DEFAULT_SCULPT_CACHE_MAX_BYTES,
        maxMeshCacheBytes: Long = DEFAULT_MESH_CACHE_MAX_BYTES,
        warnings: MutableList<String>,
    ): (SimObject, Int) -> PrimMesh {
        val safeMaxMeshInflatedBytes = maxMeshInflatedBytes.coerceAtLeast(1)
        val safeMaxSculptSourcePixels = maxSculptSourcePixels.coerceAtLeast(1L)
        val safeMaxSculptCacheBytes = maxSculptCacheBytes.coerceAtLeast(0L)
        val safeMaxMeshCacheBytes = maxMeshCacheBytes.coerceAtLeast(0L)
        val decodedSculptCache = LinkedHashMap<UUID, SculptCacheEntry>(16, 0.75f, true)
        var cachedSculptBytes = 0L
        val decodedMeshCache = LinkedHashMap<Pair<UUID, String>, MeshCacheEntry>(16, 0.75f, true)
        var cachedMeshBytes = 0L
        val warnedAssets = HashSet<Pair<Long, UUID>>()

        fun putSculptCache(assetId: UUID, image: J2kImage?) {
            if (safeMaxSculptCacheBytes <= 0L) return
            val entryBytes = (image?.data?.size?.toLong() ?: 0L) + SCULPT_CACHE_ENTRY_OVERHEAD_BYTES
            if (entryBytes > safeMaxSculptCacheBytes) return
            val previous = decodedSculptCache.remove(assetId)
            if (previous != null) {
                cachedSculptBytes -= previous.byteSize
            }
            decodedSculptCache[assetId] = SculptCacheEntry(image = image, byteSize = entryBytes)
            cachedSculptBytes += entryBytes
            val iter = decodedSculptCache.entries.iterator()
            while (iter.hasNext() && (cachedSculptBytes > safeMaxSculptCacheBytes || decodedSculptCache.size > DEFAULT_SCULPT_CACHE_MAX_ENTRIES)) {
                val eldest = iter.next()
                cachedSculptBytes -= eldest.value.byteSize
                iter.remove()
            }
        }

        fun putMeshCache(key: Pair<UUID, String>, decoded: LlMesh.Decoded?, hadRawBytes: Boolean) {
            if (safeMaxMeshCacheBytes <= 0L) return
            val entryBytes = estimateDecodedMeshBytes(decoded)
            if (entryBytes > safeMaxMeshCacheBytes) return
            val previous = decodedMeshCache.remove(key)
            if (previous != null) {
                cachedMeshBytes -= previous.byteSize
            }
            decodedMeshCache[key] = MeshCacheEntry(decoded = decoded, hadRawBytes = hadRawBytes, byteSize = entryBytes)
            cachedMeshBytes += entryBytes
            val iter = decodedMeshCache.entries.iterator()
            while (iter.hasNext() && (cachedMeshBytes > safeMaxMeshCacheBytes || decodedMeshCache.size > DEFAULT_MESH_CACHE_MAX_ENTRIES)) {
                val eldest = iter.next()
                cachedMeshBytes -= eldest.value.byteSize
                iter.remove()
            }
        }

        return { obj, detail ->
            val editableMesh = editableMeshProvider?.invoke(obj.localId)
            if (editableMesh != null) {
                editableMesh.toPrimMesh()
            } else if (PCode.isFoliage(obj.pcode)) {
                resolveDefaultGeometry(obj, detail)
            } else {
                val sculpt = obj.sculpt
                if (sculpt == null || sculpt.kind == SculptKind.NONE) {
                    PrimVolume.build(obj.params, detail)
                } else {
                    val primName = primDisplayName(obj)
                    val assetId = sculpt.assetId
                    when (sculpt.kind) {
                        SculptKind.MESH -> {
                            val lodName = lodNameForDetail(detail)
                            val cacheKey = assetId to lodName
                            val cachedEntry = decodedMeshCache[cacheKey]
                            val hadRawBytes: Boolean
                            val decoded: LlMesh.Decoded? = if (cachedEntry != null) {
                                hadRawBytes = cachedEntry.hadRawBytes
                                cachedEntry.decoded
                            } else {
                                val rawBytes = meshBytesProvider?.invoke(assetId)?.takeIf { it.isNotEmpty() }
                                hadRawBytes = rawBytes != null
                                val resolved = if (rawBytes != null) {
                                    runCatching {
                                        LlMesh.decode(
                                            asset = rawBytes,
                                            preferred = lodName,
                                            maxInflatedBytes = safeMaxMeshInflatedBytes,
                                        )
                                    }.getOrNull()
                                } else {
                                    decodedMeshProvider?.invoke(assetId, lodName)
                                }
                                putMeshCache(cacheKey, resolved, hadRawBytes)
                                resolved
                            }
                            if (decoded != null && decoded.faces.isNotEmpty()) {
                                PrimMesh(decoded.faces)
                            } else {
                                if (warnedAssets.add(obj.localId to assetId)) {
                                    val reason = if (hadRawBytes) "could not be decoded" else "is missing"
                                    warnings += "Prim '$primName' mesh asset $assetId $reason; falling back to parametric prim geometry."
                                }
                                PrimVolume.build(obj.params, detail)
                            }
                        }

                        SculptKind.SCULPT -> {
                            var hadRawBytes = false
                            val cachedEntry = decodedSculptCache[assetId]
                            val image: J2kImage? = if (cachedEntry != null) {
                                cachedEntry.image
                            } else {
                                val rawBytes = sculptBytesProvider?.invoke(assetId)?.takeIf { it.isNotEmpty() }
                                hadRawBytes = rawBytes != null
                                val resolved = if (rawBytes != null) {
                                    runCatching {
                                        val decoded = J2kDecoder.decode(
                                            bytes = rawBytes,
                                            discardLevels = J2kHeader.discardLevelsFor(rawBytes, DEFAULT_SCULPT_MAX_DIMENSION),
                                            maxSourcePixels = safeMaxSculptSourcePixels,
                                        )
                                        TextureOps.downsampleToMaxDimension(
                                            img = decoded,
                                            targetMaxDimension = DEFAULT_SCULPT_MAX_DIMENSION,
                                            usage = TextureUsage.LINEAR_DATA,
                                        )
                                    }.getOrNull()
                                } else {
                                    decodedSculptProvider?.invoke(assetId)?.let { decoded ->
                                        TextureOps.downsampleToMaxDimension(
                                            img = decoded,
                                            targetMaxDimension = DEFAULT_SCULPT_MAX_DIMENSION,
                                            usage = TextureUsage.LINEAR_DATA,
                                        )
                                    }
                                }
                                putSculptCache(assetId, resolved)
                                resolved
                            }
                            if (image != null) {
                                PrimMesh(listOf(Sculpt.build(image, sculpt.type, maxGrid = sculptGridForDetail(detail))))
                            } else {
                                if (warnedAssets.add(obj.localId to assetId)) {
                                    val reason = if (hadRawBytes) "could not be decoded" else "is missing"
                                    warnings += "Prim '$primName' sculpt map $assetId $reason; falling back to parametric prim geometry."
                                }
                                PrimVolume.build(obj.params, detail)
                            }
                        }

                        SculptKind.NONE -> PrimVolume.build(obj.params, detail)
                    }
                }
            }
        }
    }

    private fun buildPbrResolver(
        baseMaterialProvider: ((UUID) -> GltfMaterial?)?,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)?,
        warnings: MutableList<String>,
    ): (SimObject) -> Map<Int, ResolvedPbr> {
        val warnedMissingMaterials = HashSet<Pair<Long, UUID>>()

        return { obj ->
            val overrides = materialOverridesProvider?.invoke(obj.localId).orEmpty()
            val faceIndices = LinkedHashSet<Int>()
            for (idx in obj.materialIds.indices) {
                val matId = obj.materialIds[idx]
                if (matId != FaceAppearance.NULL_ID && matId != BLANK_MATERIAL_ASSET_ID) {
                    val _ = faceIndices.add(idx)
                }
            }
            for (idx in overrides.keys) {
                val _ = faceIndices.add(idx)
            }
            if (faceIndices.isEmpty()) {
                emptyMap()
            } else {
                val primName = primDisplayName(obj)
                val resolved = LinkedHashMap<Int, ResolvedPbr>(faceIndices.size)
                for (faceIdx in faceIndices.sorted()) {
                    val baseId = obj.materialIds.getOrNull(faceIdx)
                        ?.takeUnless { it == FaceAppearance.NULL_ID || it == BLANK_MATERIAL_ASSET_ID }
                    val override = overrides[faceIdx]
                    val baseMat = baseId?.let { id -> baseMaterialProvider?.invoke(id) }
                    if (baseId != null && baseMat == null && warnedMissingMaterials.add(obj.localId to baseId)) {
                        warnings += "Prim '$primName' PBR material asset $baseId is missing; using fallback material values."
                    }
                    if (baseMat != null || override != null) {
                        resolved[faceIdx] = ResolvedPbr.resolve(baseMat, override)
                    }
                }
                resolved
            }
        }
    }

    private fun collectSingleDaeLocalTextureWarning(
        prims: List<SimObject>,
        pbrByLocalId: Map<Long, Map<Int, ResolvedPbr>>,
        localTexturePngReader: ((UUID) -> ByteArray?)?,
        localTextureExists: ((UUID) -> Boolean)? = null,
    ): String? {
        if (localTextureExists == null && localTexturePngReader == null) return null
        val candidateIds = LinkedHashSet<UUID>()
        for (obj in prims) {
            val pbrFaces = pbrByLocalId[obj.localId].orEmpty()
            for (pbr in pbrFaces.values) {
                val baseColorTex = pbr.textures[TextureSlot.BASE_COLOR]
                    ?.takeUnless { it == FaceAppearance.NULL_ID || it == FaceAppearance.BLANK_ID }
                if (baseColorTex != null) {
                    val _ = candidateIds.add(baseColorTex)
                }
            }
            val textures = obj.textures ?: continue
            if (textures.default.hasTexture) {
                val _ = candidateIds.add(textures.default.textureId)
            }
            for (faceIdx in textures.explicitFaces) {
                val appearance = textures.face(faceIdx)
                if (faceIdx !in pbrFaces && appearance.hasTexture) {
                    val _ = candidateIds.add(appearance.textureId)
                }
            }
        }
        var localTextureCount = 0
        for (texId in candidateIds) {
            val available = when {
                localTextureExists != null -> localTextureExists(texId)
                localTexturePngReader != null -> localTexturePngReader(texId)?.isNotEmpty() == true
                else -> false
            }
            if (available) {
                localTextureCount++
            }
        }
        if (localTextureCount == 0) return null
        return "Standalone .dae export cannot embed $localTextureCount local texture(s); " +
            "use 4-LOD + Physics .zip to bundle textures."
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
        val (dirs, files) = managedEntries(cacheDir)
        for (dir in dirs) {
            val canonical = dir.canonicalPath
            if (isProtectedPath(canonical, keepCanonical) || directoryContainsProtectedPath(dir, keepCanonical)) continue
            val _ = staleDirs.add(dir)
        }
        for (file in files) {
            val canonical = file.canonicalPath
            if (isProtectedPath(canonical, keepCanonical)) continue
            val containingDir = dirs.firstOrNull { canonical.startsWith(it.canonicalPath + File.separator) }
            if (containingDir != null && containingDir !in staleDirs) continue
            val _ = candidates.add(file)
        }
    }

    private fun managedEntries(cacheDir: File): Pair<List<File>, List<File>> {
        val dirs = ArrayList<File>()
        val files = ArrayList<File>()
        val roots = listOfNotNull(cacheDir.canonicalFile.takeIf(::isDirectoryNoFollow), safeStageRoot(cacheDir))
        for (root in roots) {
            for (entry in root.listFiles().orEmpty()) {
                if (isLegacyStagedFile(entry)) {
                    val _ = files.add(entry)
                } else if (isLegacyLodTempDir(entry)) {
                    val _ = dirs.add(entry)
                    for (child in safeWalk(entry, bottomUp = false)) {
                        if (isRegularFileNoFollow(child)) {
                            val _ = files.add(child)
                        }
                    }
                }
            }
        }
        return dirs to files
    }

    private fun pruneEmptyDirectories(dirs: List<File>) {
        for (dir in dirs) {
            for (sub in safeWalk(dir, bottomUp = true)) {
                if (isDirectoryNoFollow(sub) && sub.listFiles()?.isEmpty() == true) {
                    val _ = runCatching { sub.delete() }
                }
            }
        }
    }

    private fun deleteSafeTree(dir: File) {
        for (entry in safeWalk(dir, bottomUp = true)) {
            if (isRegularFileNoFollow(entry) || isDirectoryNoFollow(entry)) {
                val _ = runCatching { entry.delete() }
            }
        }
    }

    private fun safeWalk(
        dir: File,
        bottomUp: Boolean,
    ): Sequence<File> {
        if (!isDirectoryNoFollow(dir)) return emptySequence()
        val root = dir.canonicalPath
        val walk = if (bottomUp) dir.walkBottomUp() else dir.walkTopDown()
        return walk.onEnter {
            isDirectoryNoFollow(it) && (it.canonicalPath == root || it.canonicalPath.startsWith(root + File.separator))
        }
    }

    private fun isDirectoryNoFollow(file: File): Boolean = Files.isDirectory(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun isRegularFileNoFollow(file: File): Boolean = Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)

    private fun safeStageRoot(cacheDir: File): File? {
        val cacheRoot = cacheDir.canonicalFile
        val stage = File(cacheRoot, STAGE_DIR_NAME)
        return stage.takeIf { isDirectoryNoFollow(it) && it.canonicalFile == it }
    }

    private fun ensureStageRoot(cacheDir: File): File {
        val stage = stageDir(cacheDir.canonicalFile)
        val _ = stage.mkdirs()
        return safeStageRoot(cacheDir) ?: throw IOException("Unsafe COLLADA staging directory")
    }

    private fun isProtectedPath(
        canonicalPath: String,
        keepCanonical: String?,
    ): Boolean = (keepCanonical != null && canonicalPath == keepCanonical) ||
        canonicalPath in activeStagedFilePaths ||
        canonicalPath in inFlightStagingPaths

    private fun directoryContainsProtectedPath(
        dir: File,
        keepCanonical: String?,
    ): Boolean {
        val prefix = canonicalPathOrAbsolute(dir) + File.separator
        if (keepCanonical != null && keepCanonical.startsWith(prefix)) return true
        return activeStagedFilePaths.any { it.startsWith(prefix) } ||
            inFlightStagingPaths.any { it.startsWith(prefix) }
    }

    private fun isLegacyStagedFile(file: File): Boolean {
        if (!isRegularFileNoFollow(file)) return false
        val name = file.name
        return name.startsWith(STAGED_FILE_PREFIX) && (name.endsWith(".dae") || name.endsWith(".zip"))
    }

    private fun isLegacyLodTempDir(file: File): Boolean = isDirectoryNoFollow(file) && file.name.startsWith(LOD_TEMP_DIR_PREFIX)

    // Production callers can supply allocatable bytes; this fallback only queries free storage.
    private fun defaultUsableSpaceBytes(dir: File): Long = queryAvailableStagingSpace(dir)

    internal fun queryAvailableStagingSpace(
        dir: File,
        fileStoreSpace: (File) -> Long = { Files.getFileStore(it.toPath()).usableSpace },
        statFsSpace: (File) -> Long = { StatFs(it.absolutePath).availableBytes },
    ): Long {
        var candidate: File? = dir
        while (candidate != null && !candidate.exists()) {
            candidate = candidate.parentFile
        }
        val existing = candidate ?: return 0L
        // Query already-free storage only; do not request allocation or cache eviction here.
        return runCatching { fileStoreSpace(existing) }
            .getOrElse { runCatching { statFsSpace(existing) }.getOrDefault(0L) }
            .coerceAtLeast(0L)
    }

    private fun canonicalPathOrAbsolute(file: File): String = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
}

package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.SimObject
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.util.UUID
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
    private const val SUGGESTED_DAE_FILENAME: String = "linkpoint-offline-build.dae"
    private const val SUGGESTED_LOD_ZIP_FILENAME: String = "linkpoint-offline-build-lod.zip"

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
     * [cacheDir], zips all 5 `.dae` files (plus any referenced local texture PNGs resolved via
     * [localTexturePngReader]) into [output], and deletes the temporary directory in `finally`.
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
    ): OfflineColladaExportSummary {
        require(prims.isNotEmpty()) { "No prims to export" }
        val _ = cacheDir.mkdirs()
        val tempDir = Files.createTempDirectory(cacheDir.toPath(), "collada_lod_").toFile()
        try {
            val bundledTextures = LinkedHashMap<UUID, Pair<String, ByteArray>>()
            val attemptedTextures = HashSet<UUID>()
            val textureResolver: ((UUID) -> String?)? = if (localTexturePngReader == null) {
                null
            } else {
                { textureId ->
                    bundledTextures[textureId]?.first ?: if (attemptedTextures.add(textureId)) {
                        val pngBytes = localTexturePngReader(textureId)?.takeIf { it.isNotEmpty() }
                        if (pngBytes != null) {
                            val relativePath = "textures/$textureId.png"
                            bundledTextures[textureId] = relativePath to pngBytes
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
            val nonClosingOutput = NonClosingOutputStream(output)
            zipStreamFactory(BufferedOutputStream(nonClosingOutput)).use { zos ->
                for ((_, fileResult) in entries) {
                    zos.putNextEntry(ZipEntry(fileResult.file.name))
                    fileResult.file.inputStream().use { input ->
                        val _ = input.copyTo(zos)
                    }
                    zos.closeEntry()
                }
                for ((relativePath, pngBytes) in bundledTextures.values) {
                    zos.putNextEntry(ZipEntry(relativePath))
                    zos.write(pngBytes)
                    zos.closeEntry()
                }
            }

            val allWarnings = entries.values
                .flatMap { it.summary.warnings }
                .distinct()

            return OfflineColladaExportSummary(
                primCount = prims.size,
                geometryCount = lodPackage.highLod.summary.geometryCount,
                triangleCount = lodPackage.highLod.summary.triangleCount,
                fileCount = entries.size + bundledTextures.size,
                warnings = allWarnings,
            )
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    /**
     * Stages a COLLADA export (`.dae` or 4-LOD `.zip`) into a temporary file under [cacheDir].
     *
     * Deletes the temporary file if staging throws so no orphaned partial files remain in cache.
     */
    fun stageExportToCacheFile(
        prims: List<SimObject>,
        format: OfflineColladaExportFormat,
        cacheDir: File,
        faceLimitPolicy: PrimToColladaExporter.FaceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
        assetName: String = DEFAULT_ASSET_NAME,
        localTexturePngReader: ((UUID) -> ByteArray?)? = null,
    ): OfflineStagedColladaExport {
        require(prims.isNotEmpty()) { "No prims to export" }
        val _ = cacheDir.mkdirs()
        val suffix = when (format) {
            OfflineColladaExportFormat.SINGLE_DAE -> ".dae"
            OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> ".zip"
        }
        val stagedFile = File.createTempFile("collada_export_stage_", suffix, cacheDir)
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
                    )
                }
            }
            return OfflineStagedColladaExport(file = stagedFile, summary = summary)
        } catch (t: Throwable) {
            val _ = stagedFile.delete()
            throw t
        }
    }
}

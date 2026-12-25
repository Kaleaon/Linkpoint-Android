package app.linkpoint.viewer.ui

import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MeshLod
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
        baseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)? = null,
        format: OfflineColladaExportFormat? = null,
        localTexturePngReader: ((UUID) -> ByteArray?)? = null,
    ): List<String> {
        if (prims.isEmpty()) return emptyList()
        val resolverWarnings = ArrayList<String>()
        val meshResolver = buildGeometryResolver(
            meshBytesProvider = meshBytesProvider,
            sculptBytesProvider = sculptBytesProvider,
            decodedMeshProvider = decodedMeshProvider,
            decodedSculptProvider = decodedSculptProvider,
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
        val singleDaeTextureWarning = if (format == OfflineColladaExportFormat.SINGLE_DAE) {
            collectSingleDaeLocalTextureWarning(
                prims = prims,
                pbrByLocalId = pbrByLocalId,
                localTexturePngReader = localTexturePngReader,
            )
        } else {
            null
        }
        val combined = ArrayList<String>(faceWarnings.size + resolverWarnings.size + pbrWarnings.size + 1)
        val _ = combined.addAll(faceWarnings)
        val _ = combined.addAll(resolverWarnings)
        val _ = combined.addAll(pbrWarnings)
        if (singleDaeTextureWarning != null) {
            combined += singleDaeTextureWarning
        }
        return combined.distinct()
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
        meshBytesProvider: ((UUID) -> ByteArray?)? = null,
        sculptBytesProvider: ((UUID) -> ByteArray?)? = null,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)? = null,
        decodedSculptProvider: ((UUID) -> J2kImage?)? = null,
        baseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)? = null,
    ): OfflineColladaExportSummary {
        require(prims.isNotEmpty()) { "No prims to export" }
        val resolverWarnings = ArrayList<String>()
        val meshResolver = buildGeometryResolver(
            meshBytesProvider = meshBytesProvider,
            sculptBytesProvider = sculptBytesProvider,
            decodedMeshProvider = decodedMeshProvider,
            decodedSculptProvider = decodedSculptProvider,
            warnings = resolverWarnings,
        )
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
        val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
        val summary = PrimToColladaExporter.exportLinksetToWriter(
            objects = prims,
            writer = writer,
            options = PrimToColladaExporter.ColladaExportOptions(
                faceLimitPolicy = faceLimitPolicy,
                assetName = assetName,
            ),
            meshResolver = meshResolver,
            pbrResolver = pbrResolver,
        )
        writer.flush()
        val singleDaeTextureWarning = collectSingleDaeLocalTextureWarning(
            prims = prims,
            pbrByLocalId = pbrByLocalId,
            localTexturePngReader = localTexturePngReader,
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
        meshBytesProvider: ((UUID) -> ByteArray?)? = null,
        sculptBytesProvider: ((UUID) -> ByteArray?)? = null,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)? = null,
        decodedSculptProvider: ((UUID) -> J2kImage?)? = null,
        baseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)? = null,
    ): OfflineColladaExportSummary {
        require(prims.isNotEmpty()) { "No prims to export" }
        val _ = cacheDir.mkdirs()
        val tempDir = Files.createTempDirectory(cacheDir.toPath(), "collada_lod_").toFile()
        try {
            val resolverWarnings = ArrayList<String>()
            val meshResolver = buildGeometryResolver(
                meshBytesProvider = meshBytesProvider,
                sculptBytesProvider = sculptBytesProvider,
                decodedMeshProvider = decodedMeshProvider,
                decodedSculptProvider = decodedSculptProvider,
                warnings = resolverWarnings,
            )
            val pbrResolver = buildPbrResolver(
                baseMaterialProvider = baseMaterialProvider,
                materialOverridesProvider = materialOverridesProvider,
                warnings = resolverWarnings,
            )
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
                meshResolver = meshResolver,
                pbrResolver = pbrResolver,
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

            val allWarnings = (resolverWarnings + entries.values.flatMap { it.summary.warnings })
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
        meshBytesProvider: ((UUID) -> ByteArray?)? = null,
        sculptBytesProvider: ((UUID) -> ByteArray?)? = null,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)? = null,
        decodedSculptProvider: ((UUID) -> J2kImage?)? = null,
        baseMaterialProvider: ((UUID) -> GltfMaterial?)? = null,
        materialOverridesProvider: ((Long) -> Map<Int, MaterialOverride>?)? = null,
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
                        meshBytesProvider = meshBytesProvider,
                        sculptBytesProvider = sculptBytesProvider,
                        decodedMeshProvider = decodedMeshProvider,
                        decodedSculptProvider = decodedSculptProvider,
                        baseMaterialProvider = baseMaterialProvider,
                        materialOverridesProvider = materialOverridesProvider,
                    )

                    OfflineColladaExportFormat.LOD_ZIP_PACKAGE -> exportLodZipToStream(
                        prims = prims,
                        output = out,
                        cacheDir = cacheDir,
                        faceLimitPolicy = faceLimitPolicy,
                        assetName = assetName,
                        localTexturePngReader = localTexturePngReader,
                        meshBytesProvider = meshBytesProvider,
                        sculptBytesProvider = sculptBytesProvider,
                        decodedMeshProvider = decodedMeshProvider,
                        decodedSculptProvider = decodedSculptProvider,
                        baseMaterialProvider = baseMaterialProvider,
                        materialOverridesProvider = materialOverridesProvider,
                    )
                }
            }
            return OfflineStagedColladaExport(file = stagedFile, summary = summary)
        } catch (t: Throwable) {
            val _ = stagedFile.delete()
            throw t
        }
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

    private fun buildGeometryResolver(
        meshBytesProvider: ((UUID) -> ByteArray?)?,
        sculptBytesProvider: ((UUID) -> ByteArray?)?,
        decodedMeshProvider: ((UUID, String?) -> LlMesh.Decoded?)?,
        decodedSculptProvider: ((UUID) -> J2kImage?)?,
        warnings: MutableList<String>,
    ): (SimObject, Int) -> PrimMesh {
        val decodedSculptCache = HashMap<UUID, J2kImage?>()
        val warnedAssets = HashSet<Pair<Long, UUID>>()

        return { obj, detail ->
            val sculpt = obj.sculpt
            if (sculpt == null || sculpt.kind == SculptKind.NONE) {
                PrimVolume.build(obj.params, detail)
            } else {
                val primName = primDisplayName(obj)
                val assetId = sculpt.assetId
                when (sculpt.kind) {
                    SculptKind.MESH -> {
                        val lodName = lodNameForDetail(detail)
                        val rawBytes = meshBytesProvider?.invoke(assetId)?.takeIf { it.isNotEmpty() }
                        val decoded: LlMesh.Decoded? = if (rawBytes != null) {
                            runCatching { LlMesh.decode(rawBytes, preferred = lodName) }.getOrNull()
                        } else {
                            decodedMeshProvider?.invoke(assetId, lodName)
                        }
                        if (decoded != null && decoded.faces.isNotEmpty()) {
                            PrimMesh(decoded.faces)
                        } else {
                            if (warnedAssets.add(obj.localId to assetId)) {
                                val reason = if (rawBytes != null) "could not be decoded" else "is missing"
                                warnings += "Prim '$primName' mesh asset $assetId $reason; falling back to parametric prim geometry."
                            }
                            PrimVolume.build(obj.params, detail)
                        }
                    }

                    SculptKind.SCULPT -> {
                        var hadRawBytes = false
                        val image: J2kImage? = if (decodedSculptCache.containsKey(assetId)) {
                            decodedSculptCache[assetId]
                        } else {
                            val rawBytes = sculptBytesProvider?.invoke(assetId)?.takeIf { it.isNotEmpty() }
                            hadRawBytes = rawBytes != null
                            val resolved = if (rawBytes != null) {
                                runCatching { J2kDecoder.decode(rawBytes) }.getOrNull()
                            } else {
                                decodedSculptProvider?.invoke(assetId)
                            }
                            decodedSculptCache[assetId] = resolved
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
    ): String? {
        if (localTexturePngReader == null) return null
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
            if (localTexturePngReader(texId)?.isNotEmpty() == true) {
                localTextureCount++
            }
        }
        if (localTextureCount == 0) return null
        return "Standalone .dae export cannot embed $localTextureCount local texture(s); " +
            "use 4-LOD + Physics .zip to bundle textures."
    }
}

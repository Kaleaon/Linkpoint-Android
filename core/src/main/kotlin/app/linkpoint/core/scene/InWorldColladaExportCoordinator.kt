package app.linkpoint.core.scene

import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.LocalTexturePngCodec
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import app.linkpoint.core.util.mapBoundedParallel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.BufferedWriter
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Output container format for live in-world COLLADA export. */
enum class InWorldColladaOutputFormat {
    /** Single COLLADA 1.4.1 `.dae` file (or `.zip` bundle when textures are included). */
    SINGLE_DAE,

    /** 4-LOD (`high_lod`, `medium_lod`, `low_lod`, `lowest_lod`) + convex-hull physics `.zip` package. */
    LOD_ZIP_PACKAGE,
}

/** Configuration for [InWorldColladaExportCoordinator.exportLinkset]. */
data class InWorldColladaExportOptions(
    val outputFormat: InWorldColladaOutputFormat = InWorldColladaOutputFormat.SINGLE_DAE,
    val faceLimitPolicy: PrimToColladaExporter.FaceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
    val centerLinksetAtRoot: Boolean = true,
    val includePermittedTextures: Boolean = true,
    val tempDirectoryProvider: (() -> File)? = null,
) {
    /** True when the resulting output stream is a `.zip` archive rather than a standalone `.dae` XML document. */
    val producesZip: Boolean
        get() = outputFormat == InWorldColladaOutputFormat.LOD_ZIP_PACKAGE || includePermittedTextures
}

/** Phases emitted during live in-world COLLADA export. */
enum class InWorldColladaExportPhase {
    DOWNLOADING_TEXTURES,
    GENERATING_COLLADA,
    PACKAGING_ZIP,
}

/** Live progress snapshot emitted by [InWorldColladaExportCoordinator]. */
data class InWorldColladaExportProgress(
    val phase: InWorldColladaExportPhase,
    val currentStep: Int,
    val totalSteps: Int,
    val activeLabel: String,
    val downloadedTexturesCount: Int = 0,
    val totalTexturesCount: Int = 0,
)

/** Terminal outcome of [InWorldColladaExportCoordinator.exportLinkset]. */
sealed interface InWorldColladaExportOutcome {
    data class Completed(
        val primCount: Int,
        val geometryCount: Int,
        val triangleCount: Int,
        val textureCount: Int,
        val fileCount: Int,
        val isZipPackage: Boolean,
        val skippedPrimsCount: Int,
        val skippedTexturesCount: Int,
        val warnings: List<String> = emptyList(),
    ) : InWorldColladaExportOutcome

    data class Blocked(
        val audit: OxpExportAuditReport,
    ) : InWorldColladaExportOutcome

    data class Cancelled(
        val downloadedTexturesCount: Int,
        val totalTexturesCount: Int,
    ) : InWorldColladaExportOutcome

    data class Interrupted(
        val downloadedTexturesCount: Int,
        val totalTexturesCount: Int,
        val reason: String,
    ) : InWorldColladaExportOutcome

    data class Failed(
        val downloadedTexturesCount: Int,
        val totalTexturesCount: Int,
        val cause: Throwable,
        val failedTexturesCount: Int = 0,
    ) : InWorldColladaExportOutcome
}

/**
 * Asynchronous live in-world COLLADA 1.4.1 (`.dae`) linkset export coordinator.
 *
 * Consumes an [OxpExportAuditReport] produced by [OxpExportCoordinator.auditLinkset], strictly
 * excludes all blocked prims and non-exportable assets, pre-fetches permitted mesh, sculpt, and
 * PBR [GltfMaterial] assets, optionally downloads and decodes permitted diffuse and PBR
 * `BASE_COLOR` textures to PNG, and streams either a standalone `.dae` file or a `.zip` bundle
 * directly to the caller's [OutputStream].
 */
class InWorldColladaExportCoordinator(
    private val session: OxpExportSession,
    private val assetBatchConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
    private val pngCodec: LocalTexturePngCodec = MinimalRgbaPngCodec,
    private val maxTextureSourcePixels: Long = J2kDecoder.DEFAULT_MAX_SOURCE_PIXELS,
    private val maxMeshInflatedBytes: Int = AssetStreamingTier.STANDARD.meshMaxInflatedBytes,
    private val maxSculptSourcePixels: Long = AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
    private val maxSculptCacheBytes: Long = ColladaAssetResolvers.DEFAULT_SCULPT_CACHE_MAX_BYTES,
    private val maxMeshCacheBytes: Long = ColladaAssetResolvers.DEFAULT_MESH_CACHE_MAX_BYTES,
) {
    init {
        require(assetBatchConcurrency >= 1) {
            "assetBatchConcurrency must be >= 1 (was $assetBatchConcurrency)"
        }
    }

    private class PhaseDisconnectedException(val reason: String) : RuntimeException(reason)

    private class PrefetchedColladaAssets(
        val meshBytes: Map<UUID, ByteArray>,
        val sculptBytes: Map<UUID, ByteArray>,
        val baseMaterials: Map<UUID, GltfMaterial>,
        val undecodableMaterialIds: Set<UUID>,
    )

    private suspend fun prefetchPermittedAssets(
        meshIdsToFetch: Set<UUID>,
        sculptIdsToFetch: Set<UUID>,
        pbrMaterialIdsToFetch: Set<UUID>,
    ): PrefetchedColladaAssets {
        val prefetchedMeshBytes = LinkedHashMap<UUID, ByteArray>(meshIdsToFetch.size)
        if (meshIdsToFetch.isNotEmpty()) {
            val fetchedMeshes = mapBoundedParallel(
                items = meshIdsToFetch.toList(),
                maxConcurrency = assetBatchConcurrency,
            ) { _, meshId ->
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    throw PhaseDisconnectedException("Disconnected while downloading mesh $meshId")
                }
                val rawBytes = try {
                    session.fetchRawMeshBytes(meshId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    throw PhaseDisconnectedException("Disconnected while downloading mesh $meshId")
                }
                meshId to rawBytes
            }
            for ((meshId, rawBytes) in fetchedMeshes) {
                if (rawBytes != null && rawBytes.isNotEmpty()) {
                    prefetchedMeshBytes[meshId] = rawBytes
                }
            }
        }

        val prefetchedSculptBytes = LinkedHashMap<UUID, ByteArray>(sculptIdsToFetch.size)
        if (sculptIdsToFetch.isNotEmpty()) {
            val fetchedSculpts = mapBoundedParallel(
                items = sculptIdsToFetch.toList(),
                maxConcurrency = assetBatchConcurrency,
            ) { _, sculptId ->
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    throw PhaseDisconnectedException("Disconnected while downloading sculpt map $sculptId")
                }
                val rawBytes = try {
                    session.fetchRawTextureBytes(sculptId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    throw PhaseDisconnectedException("Disconnected while downloading sculpt map $sculptId")
                }
                sculptId to rawBytes
            }
            for ((sculptId, rawBytes) in fetchedSculpts) {
                if (rawBytes != null && rawBytes.isNotEmpty()) {
                    prefetchedSculptBytes[sculptId] = rawBytes
                }
            }
        }

        val prefetchedBaseMaterials = LinkedHashMap<UUID, GltfMaterial>(pbrMaterialIdsToFetch.size)
        val undecodableMaterialIds = HashSet<UUID>()
        if (pbrMaterialIdsToFetch.isNotEmpty()) {
            val fetchedMaterials = mapBoundedParallel(
                items = pbrMaterialIdsToFetch.toList(),
                maxConcurrency = assetBatchConcurrency,
            ) { _, matId ->
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    throw PhaseDisconnectedException("Disconnected while downloading PBR material $matId")
                }
                val rawBytes = try {
                    session.fetchRawAssetBytes(matId, OxpArchiveCodec.ASSET_TYPE_MATERIAL)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    throw PhaseDisconnectedException("Disconnected while downloading PBR material $matId")
                }
                matId to rawBytes
            }
            for ((matId, rawBytes) in fetchedMaterials) {
                if (rawBytes != null && rawBytes.isNotEmpty()) {
                    val parsed = parseGltfMaterialForExport(rawBytes)
                    if (parsed != null) {
                        prefetchedBaseMaterials[matId] = parsed
                    } else {
                        val _ = undecodableMaterialIds.add(matId)
                    }
                }
            }
        }

        return PrefetchedColladaAssets(
            meshBytes = prefetchedMeshBytes,
            sculptBytes = prefetchedSculptBytes,
            baseMaterials = prefetchedBaseMaterials,
            undecodableMaterialIds = undecodableMaterialIds,
        )
    }

    /**
     * [FilterOutputStream] wrapper that flushes without closing the wrapped stream so
     * [ZipOutputStream] can release its native `Deflater` while the caller retains stream ownership.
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
     * Export all permitted prims in [audit] as COLLADA 1.4.1 geometry to [output].
     *
     * Does not close [output]; flushes all buffered output before returning.
     */
    suspend fun exportLinkset(
        audit: OxpExportAuditReport,
        options: InWorldColladaExportOptions = InWorldColladaExportOptions(),
        output: OutputStream,
        onProgress: (InWorldColladaExportProgress) -> Unit = {},
    ): InWorldColladaExportOutcome {
        if (!audit.canExportAnything) {
            return InWorldColladaExportOutcome.Blocked(audit)
        }

        val permittedPrims = audit.permittedPrims
        val permittedSimObjects = permittedPrims.map { it.prim }
        val primNameByLocalId = LinkedHashMap<Long, String>(permittedPrims.size)
        for (entry in permittedPrims) {
            primNameByLocalId[entry.prim.localId] = entry.name
        }
        val blockedPrimsCount = audit.blockedPrims.size
        val blockedTexturesCount = audit.blockedAssets.count { it.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE }
        val permittedTextureAssetIds = audit.permittedAssets
            .asSequence()
            .filter { it.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE }
            .mapTo(HashSet()) { it.assetId }
        val permittedMaterialAssetIds = audit.permittedAssets
            .asSequence()
            .filter { it.assetType == OxpArchiveCodec.ASSET_TYPE_MATERIAL }
            .mapTo(HashSet()) { it.assetId }
        val blockedAssetIds = audit.blockedAssets.mapTo(HashSet()) { it.assetId }

        val meshIdsToFetch = LinkedHashSet<UUID>()
        val sculptIdsToFetch = LinkedHashSet<UUID>()
        val pbrMaterialIdsToFetch = LinkedHashSet<UUID>()
        for (entry in permittedPrims) {
            val prim = entry.prim
            val sculpt = prim.sculpt
            if (sculpt != null) {
                when (sculpt.kind) {
                    SculptKind.MESH -> {
                        if (!isUnfetchableMeshOrMaterialId(sculpt.assetId) && sculpt.assetId !in blockedAssetIds) {
                            val _ = meshIdsToFetch.add(sculpt.assetId)
                        }
                    }

                    SculptKind.SCULPT -> {
                        if (sculpt.assetId in permittedTextureAssetIds) {
                            val _ = sculptIdsToFetch.add(sculpt.assetId)
                        }
                    }

                    SculptKind.NONE -> Unit
                }
            }
            for (matId in prim.materialIds) {
                if (matId in permittedMaterialAssetIds && !isUnfetchableMeshOrMaterialId(matId)) {
                    val _ = pbrMaterialIdsToFetch.add(matId)
                }
            }
        }

        val stateLock = Any()
        var totalTextures = 0
        var totalSteps = if (options.producesZip) 2 else 1
        var attemptedCount = 0
        var lastReportedStep = 0
        var downloadedCount = 0
        var failedTexturesCount = 0
        val warnings = ArrayList<String>()
        val resolverWarnings = ArrayList<String>()

        fun emitDownloadProgressLocked(activeLabel: String, forCompletion: Boolean = false) {
            val rawStep = if (forCompletion) attemptedCount else attemptedCount + 1
            val step = rawStep.coerceAtLeast(lastReportedStep).coerceIn(1, totalSteps)
            lastReportedStep = step
            onProgress(
                InWorldColladaExportProgress(
                    phase = InWorldColladaExportPhase.DOWNLOADING_TEXTURES,
                    currentStep = step,
                    totalSteps = totalSteps,
                    activeLabel = activeLabel,
                    downloadedTexturesCount = downloadedCount,
                    totalTexturesCount = totalTextures,
                ),
            )
        }

        return try {
            val prefetched = prefetchPermittedAssets(
                meshIdsToFetch = meshIdsToFetch,
                sculptIdsToFetch = sculptIdsToFetch,
                pbrMaterialIdsToFetch = pbrMaterialIdsToFetch,
            )
            val prefetchedMeshBytes = prefetched.meshBytes
            val prefetchedSculptBytes = prefetched.sculptBytes
            val prefetchedBaseMaterials = prefetched.baseMaterials
            val undecodableMaterialIds = prefetched.undecodableMaterialIds

            val primNameProvider: (SimObject) -> String = { obj ->
                primNameByLocalId[obj.localId] ?: ColladaAssetResolvers.defaultPrimDisplayName(obj)
            }
            val rawPbrResolver = ColladaAssetResolvers.buildPbrResolver(
                baseMaterialProvider = { prefetchedBaseMaterials[it] },
                materialOverridesProvider = { localId -> session.scene.overridesFor(localId) },
                primNameProvider = primNameProvider,
                undecodableMaterialIds = undecodableMaterialIds,
                restrictedMaterialIds = blockedAssetIds,
                warnings = resolverWarnings,
            )
            val pbrByLocalId = LinkedHashMap<Long, Map<Int, ResolvedPbr>>(permittedPrims.size)
            for (entry in permittedPrims) {
                val resolved = rawPbrResolver(entry.prim)
                if (resolved.isNotEmpty()) {
                    pbrByLocalId[entry.prim.localId] = resolved
                }
            }
            val pbrResolver: (SimObject) -> Map<Int, ResolvedPbr> = { obj ->
                pbrByLocalId[obj.localId].orEmpty()
            }

            // Only consider permitted textures that are actually referenced by permitted prims
            // (legacy diffuse slots and resolved PBR BASE_COLOR slots).
            val referencedByPermittedPrims = collectReferencedDiffuseTextureIds(permittedPrims, pbrByLocalId)
            val permittedTextureEntries = if (options.includePermittedTextures) {
                audit.permittedAssets.filter { entry ->
                    entry.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE &&
                        entry.assetId in referencedByPermittedPrims
                }
            } else {
                emptyList()
            }

            totalTextures = permittedTextureEntries.size
            totalSteps = totalTextures + if (options.producesZip) 2 else 1

            val decodedPngByAssetId = LinkedHashMap<UUID, ByteArray>()

            if (permittedTextureEntries.isNotEmpty()) {
                val downloadedResults = mapBoundedParallel(
                    items = permittedTextureEntries,
                    maxConcurrency = assetBatchConcurrency,
                ) { _, textureEntry ->
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED) {
                        throw PhaseDisconnectedException("Disconnected while downloading ${textureEntry.label}")
                    }
                    synchronized(stateLock) {
                        emitDownloadProgressLocked(textureEntry.label)
                    }
                    val rawBytes = prefetchedSculptBytes[textureEntry.assetId] ?: try {
                        session.fetchRawTextureBytes(textureEntry.assetId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED) {
                        throw PhaseDisconnectedException("Disconnected while downloading ${textureEntry.label}")
                    }
                    val pngBytes = if (rawBytes != null && rawBytes.isNotEmpty()) {
                        decodeTextureToPng(rawBytes)
                    } else {
                        null
                    }
                    synchronized(stateLock) {
                        attemptedCount++
                        if (pngBytes != null && pngBytes.isNotEmpty()) {
                            downloadedCount++
                        } else {
                            failedTexturesCount++
                        }
                        emitDownloadProgressLocked(textureEntry.label, forCompletion = true)
                    }
                    textureEntry to pngBytes
                }

                for ((entry, pngBytes) in downloadedResults) {
                    if (pngBytes != null && pngBytes.isNotEmpty()) {
                        decodedPngByAssetId[entry.assetId] = pngBytes
                    } else {
                        warnings += "Could not decode permitted texture '${entry.label}' (${entry.assetId}); omitted from bundle."
                    }
                }
            }

            currentCoroutineContext().ensureActive()
            val safeBaseName = sanitizeExportBaseName(audit.rootName)
            onProgress(
                InWorldColladaExportProgress(
                    phase = InWorldColladaExportPhase.GENERATING_COLLADA,
                    currentStep = (totalTextures + 1).coerceAtMost(totalSteps),
                    totalSteps = totalSteps,
                    activeLabel = audit.rootName.ifBlank { safeBaseName },
                    downloadedTexturesCount = downloadedCount,
                    totalTexturesCount = totalTextures,
                ),
            )

            val meshResolver: (SimObject, Int) -> PrimMesh =
                if (ColladaAssetResolvers.hasCustomGeometry(permittedSimObjects)) {
                    ColladaAssetResolvers.buildGeometryResolver(
                        meshBytesProvider = { prefetchedMeshBytes[it] },
                        sculptBytesProvider = { prefetchedSculptBytes[it] },
                        primNameProvider = primNameProvider,
                        restrictedAssetIds = blockedAssetIds,
                        maxMeshInflatedBytes = maxMeshInflatedBytes,
                        maxSculptSourcePixels = maxSculptSourcePixels,
                        maxSculptCacheBytes = maxSculptCacheBytes,
                        maxMeshCacheBytes = maxMeshCacheBytes,
                        warnings = resolverWarnings,
                    )
                } else {
                    ColladaAssetResolvers::resolveDefaultGeometry
                }
            val primNameResolver: (SimObject, Int) -> String = { _, idx -> permittedPrims[idx].name }

            // Retain transform-only ancestor records for blocked prims so permitted children
            // keep exact world placement and shared linkset_root framing without exporting
            // blocked geometry, materials, textures, or names.
            val ancestorTransforms = buildMap {
                for (entry in audit.blockedPrims) {
                    val localId = entry.prim.localId
                    if (localId != 0L) {
                        this[localId] = PrimToColladaExporter.AncestorTransform.fromSimObject(entry.prim)
                    }
                }
            }

            // Strictly resolve only permitted, successfully decoded textures.
            val textureFileResolver: ((UUID) -> String?)? = if (decodedPngByAssetId.isNotEmpty()) {
                { textureId ->
                    if (textureId in decodedPngByAssetId) {
                        "textures/$textureId.png"
                    } else {
                        null
                    }
                }
            } else {
                null
            }

            val colladaOptions = PrimToColladaExporter.ColladaExportOptions(
                faceLimitPolicy = options.faceLimitPolicy,
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = options.centerLinksetAtRoot,
                validateOutput = true,
                validationMode = PrimToColladaExporter.ValidationMode.INLINE,
                assetName = safeBaseName,
                timestampIso = Instant.now().toString(),
                textureFileResolver = textureFileResolver,
                ancestorTransforms = ancestorTransforms,
            )

            when {
                options.outputFormat == InWorldColladaOutputFormat.SINGLE_DAE && !options.includePermittedTextures -> {
                    val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
                    val summary = PrimToColladaExporter.exportLinksetToWriter(
                        objects = permittedSimObjects,
                        writer = writer,
                        options = colladaOptions,
                        meshResolver = meshResolver,
                        pbrResolver = pbrResolver,
                        primNameResolver = primNameResolver,
                    )
                    writer.flush()
                    val allWarnings = ArrayList<String>(resolverWarnings.size + warnings.size + summary.warnings.size)
                    val _ = allWarnings.addAll(resolverWarnings)
                    val _ = allWarnings.addAll(warnings)
                    val _ = allWarnings.addAll(summary.warnings)
                    InWorldColladaExportOutcome.Completed(
                        primCount = permittedPrims.size,
                        geometryCount = summary.geometryCount,
                        triangleCount = summary.triangleCount,
                        textureCount = 0,
                        fileCount = 1,
                        isZipPackage = false,
                        skippedPrimsCount = blockedPrimsCount,
                        skippedTexturesCount = blockedTexturesCount,
                        warnings = allWarnings.distinct(),
                    )
                }

                options.outputFormat == InWorldColladaOutputFormat.SINGLE_DAE -> {
                    onProgress(
                        InWorldColladaExportProgress(
                            phase = InWorldColladaExportPhase.PACKAGING_ZIP,
                            currentStep = totalSteps,
                            totalSteps = totalSteps,
                            activeLabel = "$safeBaseName.zip",
                            downloadedTexturesCount = downloadedCount,
                            totalTexturesCount = totalTextures,
                        ),
                    )
                    val nonClosingOutput = NonClosingOutputStream(output)
                    var exportSummary: PrimToColladaExporter.ColladaExportSummary? = null
                    ZipOutputStream(BufferedOutputStream(nonClosingOutput)).use { zos ->
                        currentCoroutineContext().ensureActive()
                        zos.putNextEntry(ZipEntry("$safeBaseName.dae"))
                        val writer = BufferedWriter(OutputStreamWriter(zos, Charsets.UTF_8))
                        exportSummary = PrimToColladaExporter.exportLinksetToWriter(
                            objects = permittedSimObjects,
                            writer = writer,
                            options = colladaOptions,
                            meshResolver = meshResolver,
                            pbrResolver = pbrResolver,
                            primNameResolver = primNameResolver,
                        )
                        writer.flush()
                        zos.closeEntry()

                        for ((textureId, pngBytes) in decodedPngByAssetId) {
                            currentCoroutineContext().ensureActive()
                            zos.putNextEntry(ZipEntry("textures/$textureId.png"))
                            zos.write(pngBytes)
                            zos.closeEntry()
                        }
                    }
                    val summary = checkNotNull(exportSummary)
                    val allWarnings = ArrayList<String>(resolverWarnings.size + warnings.size + summary.warnings.size)
                    val _ = allWarnings.addAll(resolverWarnings)
                    val _ = allWarnings.addAll(warnings)
                    val _ = allWarnings.addAll(summary.warnings)
                    InWorldColladaExportOutcome.Completed(
                        primCount = permittedPrims.size,
                        geometryCount = summary.geometryCount,
                        triangleCount = summary.triangleCount,
                        textureCount = decodedPngByAssetId.size,
                        fileCount = 1 + decodedPngByAssetId.size,
                        isZipPackage = true,
                        skippedPrimsCount = blockedPrimsCount,
                        skippedTexturesCount = blockedTexturesCount,
                        warnings = allWarnings.distinct(),
                    )
                }

                else -> {
                    val tempDir = options.tempDirectoryProvider?.invoke()
                        ?: Files.createTempDirectory("inworld_collada_lod_").toFile()
                    try {
                        val lodPackage = PrimToColladaExporter.exportLinksetLodPackageToDirectory(
                            objects = permittedSimObjects,
                            outputDirectory = tempDir,
                            options = colladaOptions,
                            meshResolver = meshResolver,
                            pbrResolver = pbrResolver,
                            primNameResolver = primNameResolver,
                        )
                        currentCoroutineContext().ensureActive()
                        onProgress(
                            InWorldColladaExportProgress(
                                phase = InWorldColladaExportPhase.PACKAGING_ZIP,
                                currentStep = totalSteps,
                                totalSteps = totalSteps,
                                activeLabel = "$safeBaseName-lod.zip",
                                downloadedTexturesCount = downloadedCount,
                                totalTexturesCount = totalTextures,
                            ),
                        )
                        val entries = lodPackage.entriesByName()
                        val nonClosingOutput = NonClosingOutputStream(output)
                        ZipOutputStream(BufferedOutputStream(nonClosingOutput)).use { zos ->
                            for ((_, fileResult) in entries) {
                                currentCoroutineContext().ensureActive()
                                zos.putNextEntry(ZipEntry(fileResult.file.name))
                                fileResult.file.inputStream().use { input ->
                                    val _ = input.copyTo(zos)
                                }
                                zos.closeEntry()
                            }
                            for ((textureId, pngBytes) in decodedPngByAssetId) {
                                currentCoroutineContext().ensureActive()
                                zos.putNextEntry(ZipEntry("textures/$textureId.png"))
                                zos.write(pngBytes)
                                zos.closeEntry()
                            }
                        }
                        val allWarnings = ArrayList<String>(resolverWarnings.size + warnings.size)
                        val _ = allWarnings.addAll(resolverWarnings)
                        val _ = allWarnings.addAll(warnings)
                        for (fileResult in entries.values) {
                            val _ = allWarnings.addAll(fileResult.summary.warnings)
                        }
                        InWorldColladaExportOutcome.Completed(
                            primCount = permittedPrims.size,
                            geometryCount = lodPackage.highLod.summary.geometryCount,
                            triangleCount = lodPackage.highLod.summary.triangleCount,
                            textureCount = decodedPngByAssetId.size,
                            fileCount = entries.size + decodedPngByAssetId.size,
                            isZipPackage = true,
                            skippedPrimsCount = blockedPrimsCount,
                            skippedTexturesCount = blockedTexturesCount,
                            warnings = allWarnings.distinct(),
                        )
                    } finally {
                        val _ = runCatching { tempDir.deleteRecursively() }
                    }
                }
            }
        } catch (e: PhaseDisconnectedException) {
            val snapshotDownloaded = synchronized(stateLock) { downloadedCount }
            InWorldColladaExportOutcome.Interrupted(
                downloadedTexturesCount = snapshotDownloaded,
                totalTexturesCount = totalTextures,
                reason = e.reason,
            )
        } catch (_: CancellationException) {
            val snapshotDownloaded = synchronized(stateLock) { downloadedCount }
            InWorldColladaExportOutcome.Cancelled(
                downloadedTexturesCount = snapshotDownloaded,
                totalTexturesCount = totalTextures,
            )
        } catch (e: Exception) {
            val snapshotDownloaded = synchronized(stateLock) { downloadedCount }
            val snapshotFailed = synchronized(stateLock) { failedTexturesCount }
            if (session.state.value != ConnectionState.CONNECTED) {
                InWorldColladaExportOutcome.Interrupted(
                    downloadedTexturesCount = snapshotDownloaded,
                    totalTexturesCount = totalTextures,
                    reason = e.message ?: "Connection lost",
                )
            } else {
                InWorldColladaExportOutcome.Failed(
                    downloadedTexturesCount = snapshotDownloaded,
                    totalTexturesCount = totalTextures,
                    cause = e,
                    failedTexturesCount = snapshotFailed,
                )
            }
        }
    }

    private fun decodeTextureToPng(rawBytes: ByteArray): ByteArray? {
        if (isPngSignature(rawBytes)) return rawBytes
        return try {
            val decoded = J2kDecoder.decode(
                bytes = rawBytes,
                maxSourcePixels = maxTextureSourcePixels,
            )
            if (decoded.width <= 0 || decoded.height <= 0) return null
            val rgbaBottomUp = j2kImageToRgbaBottomUp(decoded)
            pngCodec.encodePng(rgbaBottomUp, decoded.width, decoded.height)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private val PNG_SIGNATURE = byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A,
        )

        /** Suggests a filesystem-safe filename for a live Collada export. */
        fun suggestedFilename(rootName: String, options: InWorldColladaExportOptions): String {
            val base = sanitizeExportBaseName(rootName)
            return when {
                options.outputFormat == InWorldColladaOutputFormat.LOD_ZIP_PACKAGE -> "$base-lod.zip"
                options.includePermittedTextures -> "$base-dae.zip"
                else -> "$base.dae"
            }
        }

        internal fun sanitizeExportBaseName(rawName: String): String = rawName.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "object_export" }

        private fun isPngSignature(bytes: ByteArray): Boolean {
            if (bytes.size < PNG_SIGNATURE.size) return false
            for (i in PNG_SIGNATURE.indices) {
                if (bytes[i] != PNG_SIGNATURE[i]) return false
            }
            return true
        }

        private fun isUnfetchableMeshOrMaterialId(id: UUID): Boolean = id == FaceAppearance.NULL_ID ||
            id == FaceAppearance.BLANK_ID ||
            id == BLANK_MATERIAL_ASSET_ID ||
            AvatarTextureSlots.isInvisibleTexture(id) ||
            id == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
            AvatarTextureSlots.isBomSentinel(id)

        private fun parseGltfMaterialForExport(bytes: ByteArray): GltfMaterial? = try {
            GltfMaterial.parseAsset(bytes)
        } catch (_: Exception) {
            try {
                GltfMaterial.parseGltf(String(bytes, Charsets.UTF_8))
            } catch (_: Exception) {
                null
            }
        }

        private fun collectReferencedDiffuseTextureIds(
            prims: List<OxpPrimAuditEntry>,
            pbrByLocalId: Map<Long, Map<Int, ResolvedPbr>>,
        ): Set<UUID> {
            val ids = LinkedHashSet<UUID>()
            for (entry in prims) {
                val pbrFaces = pbrByLocalId[entry.prim.localId].orEmpty()
                for (pbr in pbrFaces.values) {
                    val baseColorTex = pbr.textures[TextureSlot.BASE_COLOR]
                    if (baseColorTex != null &&
                        baseColorTex != FaceAppearance.NULL_ID &&
                        !AvatarTextureSlots.isBomSentinel(baseColorTex)
                    ) {
                        val _ = ids.add(baseColorTex)
                    }
                }
                val texEntry = entry.prim.textures ?: continue
                val defaultTex = texEntry.default.textureId
                if (defaultTex != FaceAppearance.NULL_ID && !AvatarTextureSlots.isBomSentinel(defaultTex)) {
                    val _ = ids.add(defaultTex)
                }
                for (faceIdx in texEntry.explicitFaces) {
                    val texId = texEntry.face(faceIdx).textureId
                    if (texId != FaceAppearance.NULL_ID && !AvatarTextureSlots.isBomSentinel(texId)) {
                        val _ = ids.add(texId)
                    }
                }
            }
            return ids
        }

        private fun j2kImageToRgbaBottomUp(img: J2kImage): ByteArray {
            val width = img.width
            val height = img.height
            val comps = img.components.coerceAtLeast(1)
            val src = img.data
            val dst = ByteArray(width * height * 4)
            val srcRowStride = width * comps
            val dstRowStride = width * 4
            for (y in 0 until height) {
                val srcRowOffset = y * srcRowStride
                val dstRowOffset = (height - 1 - y) * dstRowStride
                for (x in 0 until width) {
                    val s = srcRowOffset + x * comps
                    val d = dstRowOffset + x * 4
                    when (comps) {
                        1 -> {
                            val lum = src[s]
                            dst[d] = lum
                            dst[d + 1] = lum
                            dst[d + 2] = lum
                            dst[d + 3] = 0xFF.toByte()
                        }

                        2 -> {
                            val lum = src[s]
                            dst[d] = lum
                            dst[d + 1] = lum
                            dst[d + 2] = lum
                            dst[d + 3] = src[s + 1]
                        }

                        3 -> {
                            dst[d] = src[s]
                            dst[d + 1] = src[s + 1]
                            dst[d + 2] = src[s + 2]
                            dst[d + 3] = 0xFF.toByte()
                        }

                        else -> {
                            dst[d] = src[s]
                            dst[d + 1] = src[s + 1]
                            dst[d + 2] = src[s + 2]
                            dst[d + 3] = src[s + 3]
                        }
                    }
                }
            }
            return dst
        }
    }
}

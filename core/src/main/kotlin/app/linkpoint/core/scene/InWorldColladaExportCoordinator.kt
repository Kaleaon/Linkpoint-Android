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
 * excludes all blocked prims and non-exportable textures, converts permitted [SimObject] entries
 * via [PrimToColladaExporter.PrimExportNode.fromSimObject], optionally downloads and decodes
 * permitted textures to PNG, and streams either a standalone `.dae` file or a `.zip` bundle
 * directly to the caller's [OutputStream].
 */
class InWorldColladaExportCoordinator(
    private val session: OxpExportSession,
    private val assetBatchConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
    private val pngCodec: LocalTexturePngCodec = MinimalRgbaPngCodec,
    private val maxTextureSourcePixels: Long = J2kDecoder.DEFAULT_MAX_SOURCE_PIXELS,
) {
    init {
        require(assetBatchConcurrency >= 1) {
            "assetBatchConcurrency must be >= 1 (was $assetBatchConcurrency)"
        }
    }

    private class PhaseDisconnectedException(val reason: String) : RuntimeException(reason)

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
        val blockedPrimsCount = audit.blockedPrims.size
        val blockedTexturesCount = audit.blockedAssets.count { it.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE }

        // Only consider permitted textures that are actually referenced by permitted prims.
        val referencedByPermittedPrims = collectReferencedDiffuseTextureIds(permittedPrims)
        val permittedTextureEntries = if (options.includePermittedTextures) {
            audit.permittedAssets.filter { entry ->
                entry.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE &&
                    entry.assetId in referencedByPermittedPrims
            }
        } else {
            emptyList()
        }

        val totalTextures = permittedTextureEntries.size
        val totalSteps = totalTextures + if (options.producesZip) 2 else 1
        val stateLock = Any()
        var attemptedCount = 0
        var lastReportedStep = 0
        var downloadedCount = 0
        var failedTexturesCount = 0
        val warnings = ArrayList<String>()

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
                    val rawBytes = try {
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

            // Convert ONLY permitted SimObject entries via PrimExportNode.fromSimObject.
            val nodes = permittedPrims.map { entry ->
                PrimToColladaExporter.PrimExportNode.fromSimObject(
                    obj = entry.prim,
                    name = entry.name,
                )
            }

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
                    val summary = PrimToColladaExporter.exportToWriter(
                        nodes = nodes,
                        writer = writer,
                        options = colladaOptions,
                    )
                    writer.flush()
                    val _ = warnings.addAll(summary.warnings)
                    InWorldColladaExportOutcome.Completed(
                        primCount = permittedPrims.size,
                        geometryCount = summary.geometryCount,
                        triangleCount = summary.triangleCount,
                        textureCount = 0,
                        fileCount = 1,
                        isZipPackage = false,
                        skippedPrimsCount = blockedPrimsCount,
                        skippedTexturesCount = blockedTexturesCount,
                        warnings = warnings.distinct(),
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
                        exportSummary = PrimToColladaExporter.exportToWriter(
                            nodes = nodes,
                            writer = writer,
                            options = colladaOptions,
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
                    val _ = warnings.addAll(summary.warnings)
                    InWorldColladaExportOutcome.Completed(
                        primCount = permittedPrims.size,
                        geometryCount = summary.geometryCount,
                        triangleCount = summary.triangleCount,
                        textureCount = decodedPngByAssetId.size,
                        fileCount = 1 + decodedPngByAssetId.size,
                        isZipPackage = true,
                        skippedPrimsCount = blockedPrimsCount,
                        skippedTexturesCount = blockedTexturesCount,
                        warnings = warnings.distinct(),
                    )
                }

                else -> {
                    val tempDir = options.tempDirectoryProvider?.invoke()
                        ?: Files.createTempDirectory("inworld_collada_lod_").toFile()
                    try {
                        val lodPackage = PrimToColladaExporter.exportLodPackageToDirectory(
                            nodes = nodes,
                            outputDirectory = tempDir,
                            options = colladaOptions,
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
                        for (fileResult in entries.values) {
                            val _ = warnings.addAll(fileResult.summary.warnings)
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
                            warnings = warnings.distinct(),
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

        private fun collectReferencedDiffuseTextureIds(prims: List<OxpPrimAuditEntry>): Set<UUID> {
            val ids = LinkedHashSet<UUID>()
            for (entry in prims) {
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

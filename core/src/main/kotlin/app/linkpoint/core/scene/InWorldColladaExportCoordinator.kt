package app.linkpoint.core.scene

import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.llsd.Llsd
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
import java.io.IOException
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Output container mode for live in-world COLLADA export. */
enum class InWorldColladaOutputFormat {
    SINGLE_DAE,
    LOD_ZIP_PACKAGE,
}

/** User-configured options for exporting a permitted in-world linkset to COLLADA 1.4.1. */
data class InWorldColladaExportRequest(
    val outputFormat: InWorldColladaOutputFormat = InWorldColladaOutputFormat.SINGLE_DAE,
    val faceLimitPolicy: PrimToColladaExporter.FaceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
    val centerAtRoot: Boolean = true,
    val includePermittedTextures: Boolean = true,
) {
    /** True when the export emits a `.zip` archive rather than a standalone `.dae` XML document. */
    val emitsZipArchive: Boolean
        get() = outputFormat == InWorldColladaOutputFormat.LOD_ZIP_PACKAGE || includePermittedTextures
}

/** Progress phase emitted by [InWorldColladaExportCoordinator]. */
enum class InWorldColladaExportPhase {
    DOWNLOADING_TEXTURES,
    WRITING_COLLADA,
}

/** Live progress snapshot emitted during in-world COLLADA export. */
data class InWorldColladaExportProgress(
    val phase: InWorldColladaExportPhase,
    val currentStep: Int,
    val totalSteps: Int,
    val activeLabel: String,
    val downloadedTexturesCount: Int = 0,
    val totalTexturesCount: Int = 0,
)

/** Summary of a completed in-world COLLADA export. */
data class InWorldColladaExportSummary(
    val primCount: Int,
    val geometryCount: Int,
    val triangleCount: Int,
    val textureCount: Int,
    val skippedTexturesCount: Int,
    val fileCount: Int,
    val isZipArchive: Boolean,
    val warnings: List<String>,
)

/** Terminal outcome of [InWorldColladaExportCoordinator.exportLinkset]. */
sealed interface InWorldColladaExportOutcome {
    data class Completed(
        val summary: InWorldColladaExportSummary,
        val excludedPrimsCount: Int,
        val excludedTexturesCount: Int,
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

    data class LimitExceeded(
        val downloadedTexturesCount: Int,
        val totalTexturesCount: Int,
        val accumulatedBytes: Long,
        val maxBytes: Long,
        val assetLabel: String? = null,
        val isEntryLimit: Boolean = false,
    ) : InWorldColladaExportOutcome

    data class Failed(
        val downloadedTexturesCount: Int,
        val totalTexturesCount: Int,
        val cause: Throwable,
    ) : InWorldColladaExportOutcome
}

private class NonClosingColladaOutputStream(out: OutputStream) : FilterOutputStream(out) {
    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
    }

    override fun close() {
        out.flush()
    }
}

/**
 * Asynchronous in-world COLLADA 1.4.1 (`.dae` / 4-LOD + physics `.zip`) export coordinator.
 *
 * Consumes a pre-audited [OxpExportAuditReport] produced by [OxpExportCoordinator.auditLinkset],
 * converts only permitted [SimObject] prims via [PrimToColladaExporter.PrimExportNode.fromSimObject],
 * optionally downloads and decodes only permitted textures to PNG, and streams COLLADA XML or a
 * ZIP bundle directly to [OutputStream].
 */
class InWorldColladaExportCoordinator(
    private val session: OxpExportSession,
    private val assetBatchConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
    private val tempDirRoot: File? = null,
) {
    init {
        require(assetBatchConcurrency >= 1) {
            "assetBatchConcurrency must be >= 1 (was $assetBatchConcurrency)"
        }
    }

    private class PhaseDisconnectedException(val reason: String) : RuntimeException(reason)

    private class PhaseLimitExceededException(
        val accumulatedBytes: Long,
        val maxBytes: Long,
        val assetLabel: String?,
        val isEntryLimit: Boolean,
    ) : RuntimeException(
        if (isEntryLimit) {
            "Texture $assetLabel ($accumulatedBytes bytes) exceeded maxEntryBytes ($maxBytes)"
        } else {
            "COLLADA export ($accumulatedBytes bytes) exceeded maxTotalExportBytes ($maxBytes)"
        },
    )

    /**
     * Export permitted prims (and optionally permitted textures) from [audit] to [output].
     *
     * Restricted prims and textures are never converted, downloaded, or written.
     */
    suspend fun exportLinkset(
        audit: OxpExportAuditReport,
        request: InWorldColladaExportRequest,
        output: OutputStream,
        maxTotalExportBytes: Long = OxpArchiveCodec.MAX_TOTAL_UNCOMPRESSED_BYTES,
        maxEntryBytes: Long = OxpArchiveCodec.MAX_ENTRY_BYTES,
        onProgress: (InWorldColladaExportProgress) -> Unit = {},
    ): InWorldColladaExportOutcome {
        require(maxTotalExportBytes > 0L) { "maxTotalExportBytes must be positive, got $maxTotalExportBytes" }
        require(maxEntryBytes > 0L) { "maxEntryBytes must be positive, got $maxEntryBytes" }
        if (!audit.canExportAnything) {
            return InWorldColladaExportOutcome.Blocked(audit)
        }

        val permittedPrims = audit.permittedPrims
        val referencedByPermittedPrims = collectReferencedTexturesFromPrims(permittedPrims)
        val permittedTextures = if (request.includePermittedTextures) {
            audit.permittedAssets.filter { entry ->
                entry.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE &&
                    entry.assetId in referencedByPermittedPrims
            }
        } else {
            emptyList()
        }
        val excludedTexturesCount = audit.blockedAssets.count { it.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE }
        val totalTextures = permittedTextures.size
        val totalSteps = totalTextures + 1
        val stateLock = Any()
        var attemptedCount = 0
        var lastReportedStep = 0
        var downloadedCount = 0
        var skippedTexturesCount = 0
        var accumulatedBytes = 0L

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
            val bundledTextures = LinkedHashMap<UUID, Pair<String, ByteArray>>()
            if (permittedTextures.isNotEmpty()) {
                val decodedList = mapBoundedParallel(
                    items = permittedTextures,
                    maxConcurrency = assetBatchConcurrency,
                ) { _, texEntry ->
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED) {
                        throw PhaseDisconnectedException("Disconnected while downloading textures")
                    }
                    synchronized(stateLock) {
                        emitDownloadProgressLocked(texEntry.label)
                    }
                    val rawBytes = try {
                        session.fetchRawTextureBytes(texEntry.assetId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (rawBytes != null && rawBytes.size.toLong() > maxEntryBytes) {
                        throw PhaseLimitExceededException(
                            accumulatedBytes = rawBytes.size.toLong(),
                            maxBytes = maxEntryBytes,
                            assetLabel = texEntry.label,
                            isEntryLimit = true,
                        )
                    }
                    val pngBytes = rawBytes?.takeIf { it.isNotEmpty() }?.let(::decodeTextureBytesToPng)
                    if (pngBytes != null && pngBytes.size.toLong() > maxEntryBytes) {
                        throw PhaseLimitExceededException(
                            accumulatedBytes = pngBytes.size.toLong(),
                            maxBytes = maxEntryBytes,
                            assetLabel = texEntry.label,
                            isEntryLimit = true,
                        )
                    }
                    synchronized(stateLock) {
                        attemptedCount++
                        if (pngBytes != null) {
                            val nextTotal = accumulatedBytes + pngBytes.size.toLong()
                            if (nextTotal > maxTotalExportBytes) {
                                throw PhaseLimitExceededException(
                                    accumulatedBytes = nextTotal,
                                    maxBytes = maxTotalExportBytes,
                                    assetLabel = texEntry.label,
                                    isEntryLimit = false,
                                )
                            }
                            accumulatedBytes = nextTotal
                            downloadedCount++
                        } else {
                            skippedTexturesCount++
                        }
                        emitDownloadProgressLocked(texEntry.label, forCompletion = true)
                    }
                    texEntry to pngBytes
                }
                for ((texEntry, pngBytes) in decodedList) {
                    if (pngBytes != null) {
                        bundledTextures[texEntry.assetId] = "textures/${texEntry.assetId}.png" to pngBytes
                    }
                }
            }

            currentCoroutineContext().ensureActive()
            val safeAssetName = sanitizeAssetName(audit.rootName)
            onProgress(
                InWorldColladaExportProgress(
                    phase = InWorldColladaExportPhase.WRITING_COLLADA,
                    currentStep = totalSteps,
                    totalSteps = totalSteps,
                    activeLabel = audit.rootName.ifBlank { safeAssetName },
                    downloadedTexturesCount = downloadedCount,
                    totalTexturesCount = totalTextures,
                ),
            )

            val nodes = permittedPrims.map { entry ->
                PrimToColladaExporter.PrimExportNode.fromSimObject(
                    obj = entry.prim,
                    name = entry.name,
                )
            }
            val textureResolver: ((UUID) -> String?)? = if (request.includePermittedTextures) {
                { texId -> bundledTextures[texId]?.first }
            } else {
                null
            }
            val colladaOptions = PrimToColladaExporter.ColladaExportOptions(
                faceLimitPolicy = request.faceLimitPolicy,
                centerLinksetAtRoot = request.centerAtRoot,
                validateOutput = true,
                validationMode = PrimToColladaExporter.ValidationMode.INLINE,
                assetName = safeAssetName,
                textureFileResolver = textureResolver,
            )

            val summary = when {
                request.outputFormat == InWorldColladaOutputFormat.LOD_ZIP_PACKAGE ->
                    writeLodZipPackage(
                        nodes = nodes,
                        options = colladaOptions,
                        bundledTextures = bundledTextures,
                        skippedTexturesCount = skippedTexturesCount,
                        output = output,
                    )

                request.includePermittedTextures ->
                    writeSingleDaeZipPackage(
                        nodes = nodes,
                        options = colladaOptions,
                        daeFileName = "$safeAssetName.dae",
                        bundledTextures = bundledTextures,
                        skippedTexturesCount = skippedTexturesCount,
                        output = output,
                    )

                else ->
                    writeStandaloneDae(
                        nodes = nodes,
                        options = colladaOptions,
                        output = output,
                    )
            }

            InWorldColladaExportOutcome.Completed(
                summary = summary,
                excludedPrimsCount = audit.blockedPrims.size,
                excludedTexturesCount = excludedTexturesCount,
            )
        } catch (_: CancellationException) {
            InWorldColladaExportOutcome.Cancelled(
                downloadedTexturesCount = downloadedCount,
                totalTexturesCount = totalTextures,
            )
        } catch (e: PhaseDisconnectedException) {
            InWorldColladaExportOutcome.Interrupted(
                downloadedTexturesCount = downloadedCount,
                totalTexturesCount = totalTextures,
                reason = e.reason,
            )
        } catch (e: PhaseLimitExceededException) {
            InWorldColladaExportOutcome.LimitExceeded(
                downloadedTexturesCount = downloadedCount,
                totalTexturesCount = totalTextures,
                accumulatedBytes = e.accumulatedBytes,
                maxBytes = e.maxBytes,
                assetLabel = e.assetLabel,
                isEntryLimit = e.isEntryLimit,
            )
        } catch (e: Throwable) {
            InWorldColladaExportOutcome.Failed(
                downloadedTexturesCount = downloadedCount,
                totalTexturesCount = totalTextures,
                cause = e,
            )
        }
    }

    private fun writeStandaloneDae(
        nodes: List<PrimToColladaExporter.PrimExportNode>,
        options: PrimToColladaExporter.ColladaExportOptions,
        output: OutputStream,
    ): InWorldColladaExportSummary {
        val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
        val colladaSummary = PrimToColladaExporter.exportToWriter(
            nodes = nodes,
            writer = writer,
            options = options,
        )
        writer.flush()
        return InWorldColladaExportSummary(
            primCount = nodes.size,
            geometryCount = colladaSummary.geometryCount,
            triangleCount = colladaSummary.triangleCount,
            textureCount = 0,
            skippedTexturesCount = 0,
            fileCount = 1,
            isZipArchive = false,
            warnings = colladaSummary.warnings.distinct(),
        )
    }

    private suspend fun writeSingleDaeZipPackage(
        nodes: List<PrimToColladaExporter.PrimExportNode>,
        options: PrimToColladaExporter.ColladaExportOptions,
        daeFileName: String,
        bundledTextures: Map<UUID, Pair<String, ByteArray>>,
        skippedTexturesCount: Int,
        output: OutputStream,
    ): InWorldColladaExportSummary {
        var colladaSummary: PrimToColladaExporter.ColladaExportSummary? = null
        val nonClosing = NonClosingColladaOutputStream(output)
        ZipOutputStream(BufferedOutputStream(nonClosing)).use { zos ->
            currentCoroutineContext().ensureActive()
            zos.putNextEntry(ZipEntry(daeFileName))
            val writer = BufferedWriter(OutputStreamWriter(zos, Charsets.UTF_8))
            colladaSummary = PrimToColladaExporter.exportToWriter(
                nodes = nodes,
                writer = writer,
                options = options,
            )
            writer.flush()
            zos.closeEntry()

            for ((_, entryPair) in bundledTextures) {
                currentCoroutineContext().ensureActive()
                val (relativePath, pngBytes) = entryPair
                zos.putNextEntry(ZipEntry(relativePath))
                zos.write(pngBytes)
                zos.closeEntry()
            }
        }
        val resolvedSummary = colladaSummary
            ?: throw IOException("COLLADA export produced no summary")
        return InWorldColladaExportSummary(
            primCount = nodes.size,
            geometryCount = resolvedSummary.geometryCount,
            triangleCount = resolvedSummary.triangleCount,
            textureCount = bundledTextures.size,
            skippedTexturesCount = skippedTexturesCount,
            fileCount = 1 + bundledTextures.size,
            isZipArchive = true,
            warnings = resolvedSummary.warnings.distinct(),
        )
    }

    private suspend fun writeLodZipPackage(
        nodes: List<PrimToColladaExporter.PrimExportNode>,
        options: PrimToColladaExporter.ColladaExportOptions,
        bundledTextures: Map<UUID, Pair<String, ByteArray>>,
        skippedTexturesCount: Int,
        output: OutputStream,
    ): InWorldColladaExportSummary {
        val tempDir = if (tempDirRoot != null) {
            val _ = tempDirRoot.mkdirs()
            Files.createTempDirectory(tempDirRoot.toPath(), LOD_TEMP_DIR_PREFIX).toFile()
        } else {
            Files.createTempDirectory(LOD_TEMP_DIR_PREFIX).toFile()
        }
        try {
            currentCoroutineContext().ensureActive()
            val lodPackage = PrimToColladaExporter.exportLodPackageToDirectory(
                nodes = nodes,
                outputDirectory = tempDir,
                options = options,
            )
            val entries = lodPackage.entriesByName()
            val nonClosing = NonClosingColladaOutputStream(output)
            ZipOutputStream(BufferedOutputStream(nonClosing)).use { zos ->
                for ((_, fileResult) in entries) {
                    currentCoroutineContext().ensureActive()
                    zos.putNextEntry(ZipEntry(fileResult.file.name))
                    fileResult.file.inputStream().use { input ->
                        val _ = input.copyTo(zos)
                    }
                    zos.closeEntry()
                }
                for ((_, entryPair) in bundledTextures) {
                    currentCoroutineContext().ensureActive()
                    val (relativePath, pngBytes) = entryPair
                    zos.putNextEntry(ZipEntry(relativePath))
                    zos.write(pngBytes)
                    zos.closeEntry()
                }
            }
            val warnings = entries.values.flatMap { it.summary.warnings }.distinct()
            return InWorldColladaExportSummary(
                primCount = nodes.size,
                geometryCount = lodPackage.highLod.summary.geometryCount,
                triangleCount = lodPackage.highLod.summary.triangleCount,
                textureCount = bundledTextures.size,
                skippedTexturesCount = skippedTexturesCount,
                fileCount = entries.size + bundledTextures.size,
                isZipArchive = true,
                warnings = warnings,
            )
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    companion object {
        const val MIME_TYPE_DAE: String = "application/xml"
        const val MIME_TYPE_ZIP: String = "application/zip"
        private const val LOD_TEMP_DIR_PREFIX: String = "linkpoint_collada_lod_"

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

        fun mimeType(request: InWorldColladaExportRequest): String = if (request.emitsZipArchive) MIME_TYPE_ZIP else MIME_TYPE_DAE

        fun suggestedFileName(
            baseName: String,
            request: InWorldColladaExportRequest,
        ): String {
            val safeBase = sanitizeAssetName(baseName)
                .removeSuffix(".dae")
                .removeSuffix(".DAE")
                .removeSuffix(".zip")
                .removeSuffix(".ZIP")
                .ifBlank { "object_export" }
            return when {
                request.outputFormat == InWorldColladaOutputFormat.LOD_ZIP_PACKAGE -> "${safeBase}_lod.zip"
                request.includePermittedTextures -> "${safeBase}_collada.zip"
                else -> "$safeBase.dae"
            }
        }

        internal fun sanitizeAssetName(rawName: String): String = rawName.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "object_export" }

        internal fun collectReferencedTexturesFromPrims(
            prims: List<OxpPrimAuditEntry>,
        ): Set<UUID> {
            val result = LinkedHashSet<UUID>()
            for (entry in prims) {
                val texEntry = entry.prim.textures ?: continue
                val defaultId = texEntry.default.textureId
                if (isExportableTextureId(defaultId)) {
                    val _ = result.add(defaultId)
                }
                for (faceIdx in texEntry.explicitFaces) {
                    val faceTexId = texEntry.face(faceIdx).textureId
                    if (isExportableTextureId(faceTexId)) {
                        val _ = result.add(faceTexId)
                    }
                }
            }
            return result
        }

        private fun isExportableTextureId(id: UUID): Boolean = id != Llsd.NIL_UUID &&
            id != FaceAppearance.NULL_ID &&
            !AvatarTextureSlots.isBomSentinel(id)

        internal fun decodeTextureBytesToPng(rawBytes: ByteArray): ByteArray? {
            if (rawBytes.isEmpty()) return null
            if (isPngBytes(rawBytes)) return rawBytes
            return try {
                val decoded = J2kDecoder.decode(rawBytes)
                val topDown = TextureOps.toTopDownRgba(decoded)
                val bottomUp = flipTopDownToBottomUp(topDown.rgba, decoded.width, decoded.height)
                MinimalRgbaPngCodec.encodePng(bottomUp, decoded.width, decoded.height)
            } catch (_: Exception) {
                null
            }
        }

        private fun isPngBytes(bytes: ByteArray): Boolean {
            if (bytes.size < PNG_SIGNATURE.size) return false
            for (i in PNG_SIGNATURE.indices) {
                if (bytes[i] != PNG_SIGNATURE[i]) return false
            }
            return true
        }

        private fun flipTopDownToBottomUp(topDownRgba: ByteArray, width: Int, height: Int): ByteArray {
            val rowBytes = width * 4
            val bottomUp = ByteArray(topDownRgba.size)
            for (y in 0 until height) {
                val srcOffset = y * rowBytes
                val dstOffset = (height - 1 - y) * rowBytes
                System.arraycopy(topDownRgba, srcOffset, bottomUp, dstOffset, rowBytes)
            }
            return bottomUp
        }
    }
}

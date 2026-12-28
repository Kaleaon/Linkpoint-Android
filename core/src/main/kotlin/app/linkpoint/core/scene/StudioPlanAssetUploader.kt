package app.linkpoint.core.scene

import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.LocalTexturePngCodec
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.util.mapBoundedParallel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.UUID

internal class PhaseDisconnectedException(
    val interruptionReason: StudioPlanRezInterruptionReason,
) : RuntimeException()

internal data class PreparedStudioAssetUploads(
    val uploadPlan: StudioAssetUploadPlan,
    val bundledTextureIds: Set<UUID>,
    val bundledMaterialIds: Set<UUID>,
    val textureUploadQueue: List<StudioPlanLocalTexture>,
    val materialUploadQueue: List<UUID>,
    val missingTextureIds: List<UUID>,
    val missingMaterialIds: List<UUID>,
)

internal class StudioPlanAssetUploader(
    private val session: StudioPlanRezSession,
    private val assetBatchConcurrency: Int,
    private val pngCodec: LocalTexturePngCodec = MinimalRgbaPngCodec,
) {
    private data class TextureSourceFingerprint(
        val isBundled: Boolean,
        val name: String,
        val primarySize: Int,
        val primaryHash: Int,
        val contentVersion: Long = 0L,
        val width: Int = 0,
        val height: Int = 0,
    )

    private data class CachedTranscodedTexture(
        val fingerprint: TextureSourceFingerprint,
        val payload: StudioPlanLocalTexture,
    )

    private val transcodeCacheLock = Any()
    private var cachedProjectId: String? = null
    private val transcodedTextures = HashMap<UUID, CachedTranscodedTexture>()

    private sealed interface AssetQuoteRequest {
        data class Texture(val localId: UUID, val name: String) : AssetQuoteRequest
        data class Material(val localId: UUID) : AssetQuoteRequest
    }

    private sealed interface AssetQuoteOutcome {
        data class Texture(val localId: UUID, val quote: AssetUploadQuote) : AssetQuoteOutcome
        data class Material(val localId: UUID, val quote: AssetUploadQuote) : AssetQuoteOutcome
    }

    suspend fun quoteAssetUploads(
        project: PrimforgeProject,
        alreadyPromotedTextures: Map<UUID, UUID>,
        alreadyPromotedMaterials: Map<UUID, UUID>,
    ): StudioPlanTextureQuoteSummary {
        val uploadPlan = project.planAssetUploads(
            includePbrMaterials = session.hasModifyMaterialParamsCapability,
            includeLegacyMaterials = session.hasRenderMaterialsCapability,
        )
        val referencedTextures = uploadPlan.textureIds.filterNot { it in alreadyPromotedTextures }
        val referencedMaterials = uploadPlan.materialIds.filterNot { it in alreadyPromotedMaterials }

        val missingTextures = ArrayList<UUID>()
        val quoteRequests = ArrayList<AssetQuoteRequest>(referencedTextures.size + referencedMaterials.size)

        for (texId in referencedTextures) {
            currentCoroutineContext().ensureActive()
            val payload = resolveTexturePayload(texId, project)
            if (payload == null) {
                missingTextures += texId
            } else {
                quoteRequests += AssetQuoteRequest.Texture(texId, payload.name)
            }
        }

        val missingMaterials = ArrayList<UUID>()
        for (matId in referencedMaterials) {
            currentCoroutineContext().ensureActive()
            val hasPayload = matId in project.pbrMaterials ||
                project.assets[matId]?.bytes?.isNotEmpty() == true
            if (!hasPayload) {
                missingMaterials += matId
            } else {
                quoteRequests += AssetQuoteRequest.Material(matId)
            }
        }

        val uploadDescription = "Uploaded from ${project.manifest.projectName}"
        val quoteOutcomes = mapBoundedParallel(
            items = quoteRequests,
            maxConcurrency = assetBatchConcurrency,
        ) { _, request ->
            currentCoroutineContext().ensureActive()
            when (request) {
                is AssetQuoteRequest.Texture -> AssetQuoteOutcome.Texture(
                    localId = request.localId,
                    quote = session.requestTextureUploadQuote(
                        name = request.name,
                        description = uploadDescription,
                    ),
                )

                is AssetQuoteRequest.Material -> AssetQuoteOutcome.Material(
                    localId = request.localId,
                    quote = session.requestMaterialUploadQuote(
                        name = "Material ${request.localId.toString().take(8)}",
                        description = uploadDescription,
                    ),
                )
            }
        }

        val textureQuotes = LinkedHashMap<UUID, AssetUploadQuote>()
        val materialQuotes = LinkedHashMap<UUID, AssetUploadQuote>()
        var totalPrice = 0
        for (outcome in quoteOutcomes) {
            when (outcome) {
                is AssetQuoteOutcome.Texture -> {
                    textureQuotes[outcome.localId] = outcome.quote
                    totalPrice += outcome.quote.uploadPrice
                }

                is AssetQuoteOutcome.Material -> {
                    materialQuotes[outcome.localId] = outcome.quote
                    totalPrice += outcome.quote.uploadPrice
                }
            }
        }

        return StudioPlanTextureQuoteSummary(
            quotesByLocalId = textureQuotes,
            totalUploadPrice = totalPrice,
            missingPayloadIds = missingTextures,
            materialQuotesByLocalId = materialQuotes,
            missingMaterialPayloadIds = missingMaterials,
        )
    }

    fun prepareUploads(
        project: PrimforgeProject,
        uploadBundledAssets: Boolean,
        initialPromotedTextures: Map<UUID, UUID>,
        initialPromotedMaterials: Map<UUID, UUID>,
    ): PreparedStudioAssetUploads {
        val bundledTextureIds: Set<UUID> = buildSet {
            for ((assetId, asset) in project.assets) {
                if (asset.kind == PfsAssetKind.TEXTURE) {
                    val _ = add(assetId)
                }
            }
        }
        val bundledMaterialIds: Set<UUID> = buildSet {
            val _ = addAll(project.pbrMaterials.keys)
            for ((assetId, asset) in project.assets) {
                if (asset.kind == PfsAssetKind.GLTF_MATERIAL) {
                    val _ = add(assetId)
                }
            }
        }

        val uploadPlan = project.planAssetUploads(
            includePbrMaterials = session.hasModifyMaterialParamsCapability,
            includeLegacyMaterials = session.hasRenderMaterialsCapability,
        )
        val texturePayloadsById = if (uploadBundledAssets) {
            uploadPlan.textureIds
                .filterNot { it in initialPromotedTextures }
                .associateWith { id -> resolveTexturePayload(id, project) }
        } else {
            emptyMap()
        }
        val missingTextureIds = texturePayloadsById.filterValues { it == null }.keys.toList()
        val textureUploadQueue = texturePayloadsById.values.filterNotNull()

        val referencedMaterialIds = if (uploadBundledAssets) {
            uploadPlan.materialIds
                .filterNot { it in initialPromotedMaterials }
        } else {
            emptyList()
        }
        val missingMaterialIds = referencedMaterialIds.filterNot {
            it in project.pbrMaterials || project.assets[it]?.bytes?.isNotEmpty() == true
        }
        val materialUploadQueue = referencedMaterialIds - missingMaterialIds.toSet()

        return PreparedStudioAssetUploads(
            uploadPlan = uploadPlan,
            bundledTextureIds = bundledTextureIds,
            bundledMaterialIds = bundledMaterialIds,
            textureUploadQueue = textureUploadQueue,
            materialUploadQueue = materialUploadQueue,
            missingTextureIds = missingTextureIds,
            missingMaterialIds = missingMaterialIds,
        )
    }

    suspend fun uploadTextures(
        project: PrimforgeProject,
        textureUploadQueue: List<StudioPlanLocalTexture>,
        prequotedTextureUploads: Map<UUID, AssetUploadQuote>,
        onBeforeUpload: (label: String) -> Unit,
        onUploaded: (localTextureId: UUID, serverAssetId: UUID, label: String) -> Unit,
    ) {
        if (textureUploadQueue.isEmpty()) return
        val _ = mapBoundedParallel(
            items = textureUploadQueue,
            maxConcurrency = assetBatchConcurrency,
        ) { index, payload ->
            currentCoroutineContext().ensureActive()
            if (session.state.value != ConnectionState.CONNECTED) {
                throw PhaseDisconnectedException(
                    StudioPlanRezInterruptionReason.DisconnectedBeforeTextureUpload(
                        textureIndex = index + 1,
                        totalTextures = textureUploadQueue.size,
                    ),
                )
            }
            onBeforeUpload(payload.name)
            val uploaded = session.uploadTexture(
                name = payload.name,
                imageBytes = payload.imageBytes,
                description = "Uploaded from ${project.manifest.projectName}",
                quote = prequotedTextureUploads[payload.localTextureId],
            )
            val _ = session.localTextures.promoteTexture(
                localTextureId = payload.localTextureId,
                serverAssetId = uploaded.assetId,
            )
            synchronized(transcodeCacheLock) {
                val _ = transcodedTextures.remove(payload.localTextureId)
            }
            onUploaded(payload.localTextureId, uploaded.assetId, payload.name)
        }
    }

    suspend fun uploadMaterials(
        project: PrimforgeProject,
        materialUploadQueue: List<UUID>,
        resolvedPbrMaterials: Map<UUID, GltfMaterial>,
        promotedTexturesSnapshot: Map<UUID, UUID>,
        bundledTextureIds: Set<UUID>,
        prequotedMaterialUploads: Map<UUID, AssetUploadQuote>,
        onBeforeUpload: (label: String) -> Unit,
        onUploaded: (localMaterialId: UUID, serverAssetId: UUID, label: String) -> Unit,
    ) {
        if (materialUploadQueue.isEmpty()) return
        val _ = mapBoundedParallel(
            items = materialUploadQueue,
            maxConcurrency = assetBatchConcurrency,
        ) { index, matId ->
            currentCoroutineContext().ensureActive()
            if (session.state.value != ConnectionState.CONNECTED) {
                throw PhaseDisconnectedException(
                    StudioPlanRezInterruptionReason.DisconnectedBeforeMaterialUpload(
                        materialIndex = index + 1,
                        totalMaterials = materialUploadQueue.size,
                    ),
                )
            }
            val matName = "Material ${matId.toString().take(8)}"
            onBeforeUpload(matName)
            val gltfBytes = resolveMaterialBytesForUpload(
                matId = matId,
                project = project,
                resolvedPbrMaterials = resolvedPbrMaterials,
                promotedTextureMap = promotedTexturesSnapshot,
                bundledTextureIds = bundledTextureIds,
            )
                ?: error("Bundled material payload missing at upload time: $matId")
            val uploaded = session.uploadMaterialAsset(
                name = matName,
                gltfMaterialBytes = gltfBytes,
                description = "Uploaded from ${project.manifest.projectName}",
                quote = prequotedMaterialUploads[matId],
            )
            onUploaded(matId, uploaded.assetId, matName)
        }
    }

    fun resolveTexturePayload(
        texId: UUID,
        project: PrimforgeProject,
    ): StudioPlanLocalTexture? {
        val projectId = project.manifest.projectId
        val bundled = project.assets[texId]
        if (bundled != null && bundled.kind == PfsAssetKind.TEXTURE && bundled.bytes.isNotEmpty()) {
            val name = "Texture ${texId.toString().take(8)}"
            val fingerprint = TextureSourceFingerprint(
                isBundled = true,
                name = name,
                primarySize = bundled.bytes.size,
                primaryHash = bundled.bytes.contentHashCode(),
            )
            lookupCachedTexture(projectId, texId, fingerprint)?.let { return it }
            val j2cBytes = transcodeBytesToJ2c(bundled.bytes) ?: return null
            val payload = StudioPlanLocalTexture(
                localTextureId = texId,
                name = name,
                imageBytes = j2cBytes,
            )
            storeCachedTexture(projectId, texId, fingerprint, payload)
            return payload
        }
        val entry = session.localTextures.get(texId) ?: return null
        val name = entry.displayName.ifBlank { "Studio Texture" }
        val td = entry.textureData
        val usableLevel0 = td.levels.firstOrNull()?.takeIf {
            td.pixelFormat == TexturePixelFormat.RGBA8 &&
                td.width > 0 &&
                td.height > 0 &&
                it.size >= td.width * td.height * 4
        }
        val fingerprint = TextureSourceFingerprint(
            isBundled = false,
            name = name,
            primarySize = usableLevel0?.size ?: entry.pngBytes.size,
            primaryHash = usableLevel0?.contentHashCode() ?: entry.pngBytes.contentHashCode(),
            contentVersion = entry.contentVersion,
            width = td.width,
            height = td.height,
        )
        lookupCachedTexture(projectId, texId, fingerprint)?.let { return it }
        val j2cBytes = when {
            usableLevel0 != null -> encodeRgbaPixelsToJ2c(
                rgba = usableLevel0,
                width = td.width,
                height = td.height,
                isTopDown = td.isTopDown,
            )

            entry.pngBytes.isNotEmpty() -> transcodeBytesToJ2c(entry.pngBytes)

            else -> null
        } ?: return null
        val payload = StudioPlanLocalTexture(
            localTextureId = texId,
            name = name,
            imageBytes = j2cBytes,
        )
        storeCachedTexture(projectId, texId, fingerprint, payload)
        return payload
    }

    private fun lookupCachedTexture(
        projectId: String,
        texId: UUID,
        fingerprint: TextureSourceFingerprint,
    ): StudioPlanLocalTexture? = synchronized(transcodeCacheLock) {
        if (cachedProjectId != projectId) {
            transcodedTextures.clear()
            cachedProjectId = projectId
            return@synchronized null
        }
        transcodedTextures[texId]?.takeIf { it.fingerprint == fingerprint }?.payload
    }

    private fun storeCachedTexture(
        projectId: String,
        texId: UUID,
        fingerprint: TextureSourceFingerprint,
        payload: StudioPlanLocalTexture,
    ) {
        synchronized(transcodeCacheLock) {
            if (cachedProjectId != projectId) {
                transcodedTextures.clear()
                cachedProjectId = projectId
            }
            transcodedTextures[texId] = CachedTranscodedTexture(fingerprint, payload)
        }
    }

    private fun transcodeBytesToJ2c(bytes: ByteArray): ByteArray? {
        if (bytes.isEmpty()) return null
        if (MeshUploadEncoder.isJpeg2000Codestream(bytes)) {
            return bytes.takeIf { J2kHeader.probe(it) != null }
        }
        J2kHeader.extractCodestream(bytes)?.let { extracted ->
            if (MeshUploadEncoder.isJpeg2000Codestream(extracted) && J2kHeader.probe(extracted) != null) {
                return extracted
            }
        }
        val decoded = try {
            pngCodec.decodePng(bytes, J2kEncoder.SL_MAX_TEXTURE_DIMENSION)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        if (decoded.width <= 0 || decoded.height <= 0) return null
        if (decoded.rgbaBottomUp.size < decoded.width * decoded.height * 4) return null
        return encodeRgbaPixelsToJ2c(
            rgba = decoded.rgbaBottomUp,
            width = decoded.width,
            height = decoded.height,
            isTopDown = false,
        )
    }

    private fun encodeRgbaPixelsToJ2c(
        rgba: ByteArray,
        width: Int,
        height: Int,
        isTopDown: Boolean,
    ): ByteArray? = try {
        val topDown = if (isTopDown) rgba else flipRgbaBottomUpToTopDown(rgba, width, height)
        val encoded = J2kEncoder.encode(
            width = width,
            height = height,
            components = 4,
            pixels = topDown,
            options = J2kEncodeOptions(
                maxDimension = J2kEncoder.SL_MAX_TEXTURE_DIMENSION,
                resizeToPowerOfTwo = true,
            ),
        ).bytes
        encoded.takeIf { MeshUploadEncoder.isJpeg2000Codestream(it) && J2kHeader.probe(it) != null }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun flipRgbaBottomUpToTopDown(
        rgba: ByteArray,
        width: Int,
        height: Int,
    ): ByteArray {
        val rowBytes = width * 4
        val dst = ByteArray(height * rowBytes)
        for (y in 0 until height) {
            val srcOffset = (height - 1 - y) * rowBytes
            val dstOffset = y * rowBytes
            System.arraycopy(rgba, srcOffset, dst, dstOffset, rowBytes)
        }
        return dst
    }

    fun resolveMaterialBytesForUpload(
        matId: UUID,
        project: PrimforgeProject,
        resolvedPbrMaterials: Map<UUID, GltfMaterial>,
        promotedTextureMap: Map<UUID, UUID>,
        bundledTextureIds: Set<UUID>,
    ): ByteArray? {
        val material = resolvedPbrMaterials[matId]
            ?: project.pbrMaterials[matId]
            ?: project.assets[matId]
                ?.takeIf { it.bytes.isNotEmpty() }
                ?.let { asset ->
                    runCatching { GltfMaterial.parseGltf(String(asset.bytes, Charsets.UTF_8)) }.getOrNull()
                }
            ?: return null
        val rewrittenTextures = LinkedHashMap<TextureSlot, UUID>(material.textures.size)
        for ((slot, texId) in material.textures) {
            val resolved = resolveStudioTextureUuidForWire(texId, promotedTextureMap, bundledTextureIds)
            if (resolved != Llsd.NIL_UUID) {
                rewrittenTextures[slot] = resolved
            }
        }
        val rewrittenSpec = material.specularTextureId
            ?.let { resolveStudioTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
            ?.takeUnless { it == Llsd.NIL_UUID }
        val rewrittenSpecColor = material.specularColorTextureId
            ?.let { resolveStudioTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
            ?.takeUnless { it == Llsd.NIL_UUID }
        val rewrittenTransmission = material.transmissionTextureId
            ?.let { resolveStudioTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
            ?.takeUnless { it == Llsd.NIL_UUID }
        val rewrittenThickness = material.thicknessTextureId
            ?.let { resolveStudioTextureUuidForWire(it, promotedTextureMap, bundledTextureIds) }
            ?.takeUnless { it == Llsd.NIL_UUID }
        val cleanMaterial = material.copy(
            textures = rewrittenTextures,
            specularTextureId = rewrittenSpec,
            specularColorTextureId = rewrittenSpecColor,
            transmissionTextureId = rewrittenTransmission,
            thicknessTextureId = rewrittenThickness,
        )
        return cleanMaterial.toGltfJson().toByteArray(Charsets.UTF_8)
    }
}

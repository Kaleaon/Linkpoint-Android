package app.linkpoint.core.scene

import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTexturePngCodec
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.util.mapBoundedParallel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

internal class PhaseDisconnectedException(
    val interruptionReason: StudioPlanRezInterruptionReason,
) : RuntimeException()

internal class UploadFeeApprovalBlockedException(
    val blocker: StudioPlanPreflightBlocker,
    message: String,
) : IllegalStateException(message)

internal data class PreparedStudioAssetUploads(
    val uploadPlan: StudioAssetUploadPlan,
    val bundledTextureIds: Set<UUID>,
    val bundledMaterialIds: Set<UUID>,
    val textureUploadQueue: List<StudioPlanLocalTexture>,
    val materialUploadQueue: List<UUID>,
    val missingTextureIds: List<UUID>,
    val missingMaterialIds: List<UUID>,
    val bundledSculptIds: Set<UUID> = emptySet(),
)

internal class StudioPlanAssetUploader(
    private val session: StudioPlanRezSession,
    private val assetBatchConcurrency: Int,
    private val pngCodec: LocalTexturePngCodec = MinimalRgbaPngCodec,
    private val transcodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private class CachedTexturePayload(
        val sourceBundledBytes: ByteArray?,
        val sourceLocalEntry: LocalTextureEntry?,
        val sourceContentVersion: Long,
        val payload: StudioPlanLocalTexture,
    )

    private val transcodedCache = ConcurrentHashMap<UUID, CachedTexturePayload>()
    private val cacheGeneration = AtomicLong(0L)

    fun clearTranscodedCache() {
        val _ = cacheGeneration.incrementAndGet()
        transcodedCache.clear()
    }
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

        val (missingTextures, textureQuoteRequests) = if (referencedTextures.isEmpty()) {
            emptyList<UUID>() to emptyList<AssetQuoteRequest>()
        } else {
            withContext(transcodeDispatcher) {
                val missing = ArrayList<UUID>()
                val requests = ArrayList<AssetQuoteRequest>(referencedTextures.size)
                for (texId in referencedTextures) {
                    currentCoroutineContext().ensureActive()
                    val payload = resolveTexturePayload(texId, project)
                    if (payload == null) {
                        missing += texId
                    } else {
                        requests += AssetQuoteRequest.Texture(texId, payload.name)
                    }
                }
                missing to requests
            }
        }
        val quoteRequests = ArrayList<AssetQuoteRequest>(textureQuoteRequests.size + referencedMaterials.size).apply {
            val _ = addAll(textureQuoteRequests)
        }

        val missingMaterials = ArrayList<UUID>()
        for (matId in referencedMaterials) {
            currentCoroutineContext().ensureActive()
            if (!hasValidMaterialPayload(matId, project)) {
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

    suspend fun prepareUploads(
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
        val bundledSculptIds: Set<UUID> = buildSet {
            for ((assetId, asset) in project.assets) {
                if (asset.kind == PfsAssetKind.SCULPT) {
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
            val unpromotedTextureIds = uploadPlan.textureIds.filterNot { it in initialPromotedTextures }
            if (unpromotedTextureIds.isEmpty()) {
                emptyMap()
            } else {
                withContext(transcodeDispatcher) {
                    val resolved = LinkedHashMap<UUID, StudioPlanLocalTexture?>(unpromotedTextureIds.size)
                    for (id in unpromotedTextureIds) {
                        currentCoroutineContext().ensureActive()
                        resolved[id] = resolveTexturePayload(id, project)
                    }
                    resolved
                }
            }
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
        val missingMaterialIds = referencedMaterialIds.filterNot { matId ->
            hasValidMaterialPayload(matId, project)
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
            bundledSculptIds = bundledSculptIds,
        )
    }

    internal fun hasTexturePayloadCandidate(
        texId: UUID,
        project: PrimforgeProject,
    ): Boolean {
        val bundled = project.assets[texId]
        if (bundled != null && bundled.kind == PfsAssetKind.TEXTURE && bundled.bytes.isNotEmpty()) {
            return true
        }
        val entry = session.localTextures.get(texId) ?: return false
        val textureData = entry.textureData
        val hasRawRgba = textureData.levels.isNotEmpty() &&
            textureData.pixelFormat == TexturePixelFormat.RGBA8 &&
            textureData.width > 0 &&
            textureData.height > 0
        return hasRawRgba || entry.pngBytes.isNotEmpty()
    }

    internal fun hasValidMaterialPayload(
        matId: UUID,
        project: PrimforgeProject,
    ): Boolean = matId in project.pbrMaterials || project.assets[matId]
        ?.takeIf { it.bytes.isNotEmpty() }
        ?.let { asset ->
            asset.kind != PfsAssetKind.GLTF_MATERIAL ||
                runCatching { GltfMaterial.parseGltf(String(asset.bytes, Charsets.UTF_8)) }.isSuccess
        } == true

    fun validateUploadQuotesAndFeeApproval(
        textureUploadQueue: List<StudioPlanLocalTexture>,
        materialUploadQueue: List<UUID>,
        prequotedTextureUploads: Map<UUID, AssetUploadQuote>,
        prequotedMaterialUploads: Map<UUID, AssetUploadQuote>,
        approvedUploadFeeLinden: Int?,
    ): StudioPlanPreflightBlocker? {
        if (textureUploadQueue.isEmpty() && materialUploadQueue.isEmpty()) return null
        val missingTextureQuotes = textureUploadQueue.count { it.localTextureId !in prequotedTextureUploads }
        val missingMaterialQuotes = materialUploadQueue.count { it !in prequotedMaterialUploads }
        val missingTotal = missingTextureQuotes + missingMaterialQuotes
        if (missingTotal > 0) {
            return StudioPlanPreflightBlocker.UploadFeeQuoteRequired(unquotedAssetCount = missingTotal)
        }
        val quotedTotalLinden = textureUploadQueue.sumOf {
            prequotedTextureUploads.getValue(it.localTextureId).uploadPrice.coerceAtLeast(0)
        } + materialUploadQueue.sumOf {
            prequotedMaterialUploads.getValue(it).uploadPrice.coerceAtLeast(0)
        }
        if (quotedTotalLinden > 0 && (approvedUploadFeeLinden == null || quotedTotalLinden > approvedUploadFeeLinden)) {
            return StudioPlanPreflightBlocker.UploadFeeApprovalRequired(
                quotedUploadFeeLinden = quotedTotalLinden,
                approvedUploadFeeLinden = approvedUploadFeeLinden,
            )
        }
        return null
    }

    suspend fun uploadTextures(
        project: PrimforgeProject,
        textureUploadQueue: List<StudioPlanLocalTexture>,
        prequotedTextureUploads: Map<UUID, AssetUploadQuote>,
        approvedUploadFeeLinden: Int? = null,
        onBeforeUpload: (label: String) -> Unit,
        onUploaded: (localTextureId: UUID, serverAssetId: UUID, label: String) -> Unit,
    ) {
        if (textureUploadQueue.isEmpty()) return
        val blocker = validateUploadQuotesAndFeeApproval(
            textureUploadQueue = textureUploadQueue,
            materialUploadQueue = emptyList(),
            prequotedTextureUploads = prequotedTextureUploads,
            prequotedMaterialUploads = emptyMap(),
            approvedUploadFeeLinden = approvedUploadFeeLinden,
        )
        if (blocker != null) {
            throw UploadFeeApprovalBlockedException(
                blocker = blocker,
                message = "Refusing unquoted or unapproved texture upload: $blocker",
            )
        }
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
            val quote = prequotedTextureUploads[payload.localTextureId]
                ?: throw UploadFeeApprovalBlockedException(
                    blocker = StudioPlanPreflightBlocker.UploadFeeQuoteRequired(unquotedAssetCount = 1),
                    message = "Missing prequoted upload quote for texture ${payload.name} (${payload.localTextureId})",
                )
            onBeforeUpload(payload.name)
            val uploaded = session.uploadTexture(
                name = payload.name,
                imageBytes = payload.imageBytes,
                description = "Uploaded from ${project.manifest.projectName}",
                quote = quote,
            )
            val _ = session.localTextures.promoteTexture(
                localTextureId = payload.localTextureId,
                serverAssetId = uploaded.assetId,
            )
            val _ = transcodedCache.remove(payload.localTextureId)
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
        approvedUploadFeeLinden: Int? = null,
        onBeforeUpload: (label: String) -> Unit,
        onUploaded: (localMaterialId: UUID, serverAssetId: UUID, label: String) -> Unit,
    ) {
        if (materialUploadQueue.isEmpty()) return
        val blocker = validateUploadQuotesAndFeeApproval(
            textureUploadQueue = emptyList(),
            materialUploadQueue = materialUploadQueue,
            prequotedTextureUploads = emptyMap(),
            prequotedMaterialUploads = prequotedMaterialUploads,
            approvedUploadFeeLinden = approvedUploadFeeLinden,
        )
        if (blocker != null) {
            throw UploadFeeApprovalBlockedException(
                blocker = blocker,
                message = "Refusing unquoted or unapproved material upload: $blocker",
            )
        }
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
            val quote = prequotedMaterialUploads[matId]
                ?: throw UploadFeeApprovalBlockedException(
                    blocker = StudioPlanPreflightBlocker.UploadFeeQuoteRequired(unquotedAssetCount = 1),
                    message = "Missing prequoted upload quote for material $matName ($matId)",
                )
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
                quote = quote,
            )
            onUploaded(matId, uploaded.assetId, matName)
        }
    }

    fun resolveTexturePayload(
        texId: UUID,
        project: PrimforgeProject,
    ): StudioPlanLocalTexture? {
        val bundled = project.assets[texId]
        if (bundled != null && bundled.kind == PfsAssetKind.TEXTURE && bundled.bytes.isNotEmpty()) {
            val generation = cacheGeneration.get()
            val cached = transcodedCache[texId]
            if (cached != null && cached.sourceBundledBytes === bundled.bytes) {
                return cached.payload
            }
            val j2cBytes = transcodeBytesToJ2c(bundled.bytes) ?: return null
            val payload = StudioPlanLocalTexture(
                localTextureId = texId,
                name = "Texture ${texId.toString().take(8)}",
                imageBytes = j2cBytes,
            )
            cacheTranscodedPayload(
                texId = texId,
                generation = generation,
                entry = CachedTexturePayload(
                    sourceBundledBytes = bundled.bytes,
                    sourceLocalEntry = null,
                    sourceContentVersion = -1L,
                    payload = payload,
                ),
            )
            return payload
        }
        val entry = session.localTextures.get(texId) ?: return null
        val generation = cacheGeneration.get()
        val cached = transcodedCache[texId]
        if (cached != null && cached.sourceLocalEntry === entry && cached.sourceContentVersion == entry.contentVersion) {
            return cached.payload
        }
        val j2cBytes = transcodeLocalEntryToJ2c(entry) ?: return null
        val payload = StudioPlanLocalTexture(
            localTextureId = texId,
            name = entry.displayName.ifBlank { "Studio Texture" },
            imageBytes = j2cBytes,
        )
        cacheTranscodedPayload(
            texId = texId,
            generation = generation,
            entry = CachedTexturePayload(
                sourceBundledBytes = null,
                sourceLocalEntry = entry,
                sourceContentVersion = entry.contentVersion,
                payload = payload,
            ),
        )
        return payload
    }

    private fun cacheTranscodedPayload(
        texId: UUID,
        generation: Long,
        entry: CachedTexturePayload,
    ) {
        if (cacheGeneration.get() != generation) return
        transcodedCache[texId] = entry
        if (cacheGeneration.get() != generation) {
            val _ = transcodedCache.remove(texId, entry)
        }
    }

    private fun transcodeLocalEntryToJ2c(entry: LocalTextureEntry): ByteArray? {
        val textureData = entry.textureData
        if (
            textureData.levels.isNotEmpty() &&
            textureData.pixelFormat == TexturePixelFormat.RGBA8 &&
            textureData.width > 0 &&
            textureData.height > 0
        ) {
            val raw = textureData.levels.first()
            val expectedBytes = textureData.width.toLong() * textureData.height.toLong() * 4L
            if (expectedBytes in 1L..Int.MAX_VALUE.toLong() && raw.size.toLong() >= expectedBytes) {
                val topDown = if (textureData.isTopDown) {
                    raw
                } else {
                    flipRgbaBottomUpToTopDown(raw, textureData.width, textureData.height)
                }
                return encodeRgbaTopDownToJ2c(textureData.width, textureData.height, topDown)
            }
        }
        if (entry.pngBytes.isNotEmpty()) {
            return transcodeBytesToJ2c(entry.pngBytes)
        }
        return null
    }

    private fun transcodeBytesToJ2c(rawBytes: ByteArray): ByteArray? {
        if (rawBytes.isEmpty()) return null
        if (isValidJ2cCodestream(rawBytes)) return rawBytes
        extractJp2Codestream(rawBytes)?.let { return it }
        val decoded = try {
            pngCodec.decodePng(rawBytes, J2kEncoder.SL_MAX_TEXTURE_DIMENSION)
        } catch (_: IllegalArgumentException) {
            null
        } ?: return null
        val expectedBytes = decoded.width.toLong() * decoded.height.toLong() * 4L
        if (
            decoded.width <= 0 ||
            decoded.height <= 0 ||
            expectedBytes > Int.MAX_VALUE.toLong() ||
            decoded.rgbaBottomUp.size.toLong() < expectedBytes
        ) {
            return null
        }
        val topDown = flipRgbaBottomUpToTopDown(decoded.rgbaBottomUp, decoded.width, decoded.height)
        return encodeRgbaTopDownToJ2c(decoded.width, decoded.height, topDown)
    }

    private fun encodeRgbaTopDownToJ2c(width: Int, height: Int, rgbaTopDown: ByteArray): ByteArray? {
        val encoded = try {
            J2kEncoder.encode(
                width = width,
                height = height,
                components = 4,
                pixels = rgbaTopDown,
                options = J2kEncodeOptions(
                    maxDimension = J2kEncoder.SL_MAX_TEXTURE_DIMENSION,
                    resizeToPowerOfTwo = true,
                ),
            ).bytes
        } catch (_: IllegalArgumentException) {
            return null
        }
        return encoded.takeIf { isValidJ2cCodestream(it) }
    }

    private fun isValidJ2cCodestream(bytes: ByteArray): Boolean = MeshUploadEncoder.isJpeg2000Codestream(bytes) && J2kHeader.probe(bytes) != null

    private fun extractJp2Codestream(bytes: ByteArray): ByteArray? {
        if (bytes.size < 12 || MeshUploadEncoder.isJpeg2000Codestream(bytes)) return null
        fun u32(p: Int): Int = ((bytes[p].toInt() and 0xFF) shl 24) or
            ((bytes[p + 1].toInt() and 0xFF) shl 16) or
            ((bytes[p + 2].toInt() and 0xFF) shl 8) or
            (bytes[p + 3].toInt() and 0xFF)

        fun u32Long(p: Int): Long = u32(p).toLong() and 0xFFFFFFFFL

        var p = 0
        while (p + 8 <= bytes.size) {
            val remaining = (bytes.size - p).toLong()
            var len = u32Long(p)
            val type = u32(p + 4)
            var header = 8
            if (len == 1L) {
                if (p + 16 > bytes.size) return null
                len = (u32Long(p + 8) shl 32) or u32Long(p + 12)
                header = 16
            } else if (len == 0L) {
                len = remaining
            }
            if (len < header) return null
            if (type == JP2C_BOX_TYPE) {
                val payloadStart = p + header
                val payloadEnd = p + minOf(len, remaining).toInt()
                if (payloadStart >= payloadEnd) return null
                val slice = bytes.copyOfRange(payloadStart, payloadEnd)
                return slice.takeIf { isValidJ2cCodestream(it) }
            }
            if (len > remaining) return null
            p += len.toInt()
        }
        return null
    }

    private fun flipRgbaBottomUpToTopDown(
        rgbaBottomUp: ByteArray,
        width: Int,
        height: Int,
    ): ByteArray {
        val rowBytes = width * 4
        val out = ByteArray(height * rowBytes)
        for (y in 0 until height) {
            val srcOffset = (height - 1 - y) * rowBytes
            val dstOffset = y * rowBytes
            System.arraycopy(rgbaBottomUp, srcOffset, out, dstOffset, rowBytes)
        }
        return out
    }

    private companion object {
        const val JP2C_BOX_TYPE = 0x6A703263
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

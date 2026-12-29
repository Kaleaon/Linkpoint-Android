package app.linkpoint.core.scene

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.util.mapBoundedParallel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.UUID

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
)

internal class StudioPlanAssetUploader(
    private val session: StudioPlanRezSession,
    private val assetBatchConcurrency: Int,
) {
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
            return StudioPlanLocalTexture(
                localTextureId = texId,
                name = "Texture ${texId.toString().take(8)}",
                imageBytes = bundled.bytes,
            )
        }
        val entry = session.localTextures.get(texId) ?: return null
        if (entry.pngBytes.isEmpty()) return null
        return StudioPlanLocalTexture(
            localTextureId = texId,
            name = entry.displayName.ifBlank { "Studio Texture" },
            imageBytes = entry.pngBytes,
        )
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

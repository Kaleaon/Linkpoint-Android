package app.linkpoint.core.scene

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.UploadedAssetResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.util.UUID

/** Aggregated server fee quote for cross-grid `.oxp` asset uploads. */
data class OxpUploadQuoteSummary(
    val quotesByAssetId: Map<UUID, AssetUploadQuote>,
    val totalUploadPrice: Int,
    val quotedAssetsCount: Int,
    val skippedUnsupportedCount: Int = 0,
)

/** Phases emitted during `.oxp` linkset import. */
enum class OxpImportPhase {
    PREFLIGHT,
    UPLOADING_ASSETS,
    REZZING_PRIMS,
    RESTORING_CONTENTS,
    LINKING,
}

/** Live progress snapshot emitted by [OxpImportCoordinator]. */
data class OxpImportProgress(
    val phase: OxpImportPhase,
    val currentStep: Int,
    val totalSteps: Int,
    val uploadedAssetsCount: Int,
    val totalAssetsCount: Int,
    val rezzedPrimsCount: Int,
    val totalPrimsCount: Int,
    val restoredItemsCount: Int,
    val totalItemsCount: Int,
    val activeLabel: String,
)

/** Terminal outcome of [OxpImportCoordinator.importArchive]. */
sealed interface OxpImportOutcome {
    data class Completed(
        val rezzedPrimsCount: Int,
        val uploadedAssetsCount: Int,
        val restoredItemsCount: Int,
        val linked: Boolean,
        val localIds: List<Long>,
    ) : OxpImportOutcome

    data class Blocked(
        val preflight: StudioPlanPreflightResult,
    ) : OxpImportOutcome

    data class Cancelled(
        val rezzedPrimsCount: Int,
        val uploadedAssetsCount: Int,
        val restoredItemsCount: Int,
        val localIds: List<Long>,
    ) : OxpImportOutcome

    data class Interrupted(
        val rezzedPrimsCount: Int,
        val uploadedAssetsCount: Int,
        val restoredItemsCount: Int,
        val localIds: List<Long>,
        val reason: String,
    ) : OxpImportOutcome

    data class Failed(
        val rezzedPrimsCount: Int,
        val uploadedAssetsCount: Int,
        val restoredItemsCount: Int,
        val localIds: List<Long>,
        val cause: Throwable,
    ) : OxpImportOutcome
}

/**
 * Minimal session contract required by [OxpImportCoordinator], backed directly by
 * [ViewerSession]'s existing upload, prim editing, task inventory, and linking APIs.
 */
interface OxpImportSession {
    val state: StateFlow<ConnectionState>
    val parcel: StateFlow<ParcelInfo?>
    val regionSizeX: Float
        get() = RegionInfo.DEFAULT_REGION_SIZE_METERS
    val regionSizeY: Float
        get() = RegionInfo.DEFAULT_REGION_SIZE_METERS
    val agentPosition: StateFlow<Vec3?>
    val selfId: UUID?
    val activeGroupId: StateFlow<UUID?>
    val groups: StateFlow<List<GroupInfo>>
    val rlvaAllowsRez: Boolean
    val scene: SceneStore

    suspend fun requestTextureUploadQuote(name: String, description: String): AssetUploadQuote
    suspend fun requestMaterialUploadQuote(name: String, description: String): AssetUploadQuote
    suspend fun requestSoundUploadQuote(name: String, description: String): AssetUploadQuote
    suspend fun requestAnimationUploadQuote(name: String, description: String): AssetUploadQuote
    suspend fun requestNotecardUploadQuote(name: String, description: String): AssetUploadQuote
    suspend fun requestScriptUploadQuote(name: String, description: String): AssetUploadQuote

    suspend fun uploadTexture(name: String, imageBytes: ByteArray, description: String, quote: AssetUploadQuote? = null): UploadedAssetResult
    suspend fun uploadMaterialAsset(name: String, gltfMaterialBytes: ByteArray, description: String, quote: AssetUploadQuote? = null): UploadedAssetResult
    suspend fun uploadSoundAsset(name: String, soundBytes: ByteArray, description: String, quote: AssetUploadQuote? = null): UploadedAssetResult
    suspend fun uploadAnimationAsset(name: String, animBytes: ByteArray, description: String, quote: AssetUploadQuote? = null): UploadedAssetResult
    suspend fun uploadNotecardAsset(name: String, notecardBytes: ByteArray, description: String, quote: AssetUploadQuote? = null): UploadedAssetResult
    suspend fun uploadScriptAsset(name: String, scriptBytes: ByteArray, description: String, quote: AssetUploadQuote? = null): UploadedAssetResult

    fun rezPrim(preset: PrimPreset): Boolean
    fun updateObjectShape(localId: Long, params: PrimParams)
    fun editObjectTransform(localId: Long, position: Vec3? = null, rotationXyz: Vec3? = null, scale: Vec3? = null)
    fun renameObject(localId: Long, name: String, description: String)
    fun updateObjectFlags(localId: Long, usePhysics: Boolean, isTemporary: Boolean, isPhantom: Boolean, castShadows: Boolean)
    fun updateObjectLight(localId: Long, params: LightParams?)
    fun updateObjectLightImage(localId: Long, params: LightImageParams?)
    fun updateObjectFlexible(localId: Long, params: FlexibleParams?)
    fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData)
    fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry)
    suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean
    fun copyInventoryToTask(localId: Long, item: InventoryItem)
    fun linkObjects(localIds: List<Long>)
}

/** Direct adapter from a live [ViewerSession] to [OxpImportSession]. */
class ViewerSessionOxpImportAdapter(
    private val session: ViewerSession,
) : OxpImportSession {
    override val state: StateFlow<ConnectionState> get() = session.state
    override val parcel: StateFlow<ParcelInfo?> get() = session.parcel
    override val regionSizeX: Float
        get() = session.region.value?.regionSizeX ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    override val regionSizeY: Float
        get() = session.region.value?.regionSizeY ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
    override val agentPosition: StateFlow<Vec3?> get() = session.agentPosition
    override val selfId: UUID? get() = session.selfId
    override val activeGroupId: StateFlow<UUID?> get() = session.activeGroupId
    override val groups: StateFlow<List<GroupInfo>> get() = session.groups
    override val rlvaAllowsRez: Boolean get() = session.rlva.canRez()
    override val scene: SceneStore get() = session.scene

    override suspend fun requestTextureUploadQuote(name: String, description: String): AssetUploadQuote = session.requestTextureUploadQuote(name = name, description = description)

    override suspend fun requestMaterialUploadQuote(name: String, description: String): AssetUploadQuote = session.requestMaterialUploadQuote(name = name, description = description)

    override suspend fun requestSoundUploadQuote(name: String, description: String): AssetUploadQuote = session.requestSoundUploadQuote(name = name, description = description)

    override suspend fun requestAnimationUploadQuote(name: String, description: String): AssetUploadQuote = session.requestAnimationUploadQuote(name = name, description = description)

    override suspend fun requestNotecardUploadQuote(name: String, description: String): AssetUploadQuote = session.requestNotecardUploadQuote(name = name, description = description)

    override suspend fun requestScriptUploadQuote(name: String, description: String): AssetUploadQuote = session.requestScriptUploadQuote(name = name, description = description)

    override suspend fun uploadTexture(
        name: String,
        imageBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = session.uploadTexture(name = name, imageBytes = imageBytes, description = description, quote = quote)

    override suspend fun uploadMaterialAsset(
        name: String,
        gltfMaterialBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = session.uploadMaterialAsset(name = name, gltfMaterialBytes = gltfMaterialBytes, description = description, quote = quote)

    override suspend fun uploadSoundAsset(
        name: String,
        soundBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = session.uploadSoundAsset(name = name, wavBytes = soundBytes, description = description, quote = quote)

    override suspend fun uploadAnimationAsset(
        name: String,
        animBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = session.uploadAnimationAsset(name = name, animBytes = animBytes, description = description, quote = quote)

    override suspend fun uploadNotecardAsset(
        name: String,
        notecardBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = session.uploadNotecardAsset(name = name, notecardBytes = notecardBytes, description = description, quote = quote)

    override suspend fun uploadScriptAsset(
        name: String,
        scriptBytes: ByteArray,
        description: String,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = session.uploadScriptAsset(name = name, scriptBytes = scriptBytes, description = description, quote = quote)

    override fun rezPrim(preset: PrimPreset): Boolean = session.rezPrim(preset)

    override fun updateObjectShape(localId: Long, params: PrimParams) = session.updateObjectShape(localId, params)

    override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) = session.editObjectTransform(localId, position, rotationXyz, scale)

    override fun renameObject(localId: Long, name: String, description: String) = session.renameObject(localId, name, description)

    override fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
    ) = session.updateObjectFlags(localId, usePhysics, isTemporary, isPhantom, castShadows)

    override fun updateObjectLight(localId: Long, params: LightParams?) = session.updateObjectLight(localId, params)

    override fun updateObjectLightImage(localId: Long, params: LightImageParams?) = session.updateObjectLightImage(localId, params)

    override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = session.updateObjectFlexible(localId, params)

    override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = session.updateObjectPhysics(localId, physics)

    override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) = session.updateObjectTextureEntry(localId, textureEntry)

    override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial): Boolean = session.commitFaceMaterialEdit(objectId, side, material)

    override fun copyInventoryToTask(localId: Long, item: InventoryItem) = session.copyInventoryToTask(localId, item)

    override fun linkObjects(localIds: List<Long>) = session.linkObjects(localIds)
}

/**
 * Cross-grid Firestorm `.oxp` v2 linkset import coordinator.
 *
 * Evaluates parcel preflight, quotes server L$ upload fees, uploads enabled bundled textures,
 * PBR materials, sounds, animations, notecards, and scripts, rezzes and positions each prim,
 * applies shapes/flags/features/textures/materials, drops task inventory contents via
 * [OxpImportSession.copyInventoryToTask], and re-links the linkset with root prim first.
 */
class OxpImportCoordinator(
    private val session: OxpImportSession,
    private val rezObjectTimeoutMs: Long = StudioPlanRezCoordinator.DEFAULT_REZ_OBJECT_TIMEOUT_MS,
) {
    /** Evaluate current parcel eligibility and remaining prim capacity for [archive]. */
    fun evaluatePreflight(archive: OxpArchive): StudioPlanPreflightResult = evaluateOxpImportPreflight(
        connectionState = session.state.value,
        parcel = session.parcel.value,
        selfId = session.selfId,
        activeGroupId = session.activeGroupId.value,
        groups = session.groups.value,
        rlvaAllowsRez = session.rlvaAllowsRez,
        archive = archive,
    )

    /**
     * Request server L$ upload fee quotes for all enabled bundled assets in [archive].
     * No asset bytes are uploaded and no L$ is charged during quoting.
     */
    suspend fun quoteAssetUploads(
        archive: OxpArchive,
        uploadBundledAssets: Boolean = true,
        restoreScriptsAndNotecards: Boolean = true,
    ): OxpUploadQuoteSummary {
        if (!uploadBundledAssets || archive.assets.isEmpty()) {
            return OxpUploadQuoteSummary(
                quotesByAssetId = emptyMap(),
                totalUploadPrice = 0,
                quotedAssetsCount = 0,
            )
        }
        val candidates = selectAssetsForUpload(archive, restoreScriptsAndNotecards)
        val quotes = LinkedHashMap<UUID, AssetUploadQuote>()
        var totalPrice = 0
        var skipped = 0
        val description = "Imported from ${archive.name}"

        for (asset in candidates) {
            currentCoroutineContext().ensureActive()
            val name = asset.name.ifBlank { "Asset ${asset.assetId.toString().take(8)}" }.take(63)
            val quote = when (asset.assetType) {
                OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                OxpArchiveCodec.ASSET_TYPE_TEXTURE_TGA,
                OxpArchiveCodec.ASSET_TYPE_SNAPSHOT,
                OxpArchiveCodec.ASSET_TYPE_IMAGE_TGA,
                OxpArchiveCodec.ASSET_TYPE_IMAGE_JPEG,
                -> session.requestTextureUploadQuote(name, description)

                OxpArchiveCodec.ASSET_TYPE_MATERIAL -> session.requestMaterialUploadQuote(name, description)

                OxpArchiveCodec.ASSET_TYPE_SOUND,
                OxpArchiveCodec.ASSET_TYPE_SOUND_WAV,
                -> session.requestSoundUploadQuote(name, description)

                OxpArchiveCodec.ASSET_TYPE_ANIMATION -> session.requestAnimationUploadQuote(name, description)

                OxpArchiveCodec.ASSET_TYPE_NOTECARD -> session.requestNotecardUploadQuote(name, description)

                OxpArchiveCodec.ASSET_TYPE_LSL_TEXT -> session.requestScriptUploadQuote(name, description)

                else -> {
                    skipped++
                    null
                }
            }
            if (quote != null) {
                quotes[asset.assetId] = quote
                totalPrice += quote.uploadPrice
            }
        }

        return OxpUploadQuoteSummary(
            quotesByAssetId = quotes,
            totalUploadPrice = totalPrice,
            quotedAssetsCount = quotes.size,
            skippedUnsupportedCount = skipped,
        )
    }

    /**
     * Import [archive] onto the currently connected parcel.
     * Halts immediately on coroutine cancellation or mid-stream disconnect and reports partial progress.
     */
    suspend fun importArchive(
        archive: OxpArchive,
        uploadBundledAssets: Boolean = true,
        restoreScriptsAndNotecards: Boolean = true,
        prequotedUploads: Map<UUID, AssetUploadQuote> = emptyMap(),
        anchorOverride: Vec3? = null,
        useLegacyParentLocalRecovery: Boolean = detectLegacyParentLocalOxpArchive(archive),
        onProgress: (OxpImportProgress) -> Unit = {},
    ): OxpImportOutcome {
        val preflight = evaluatePreflight(archive)
        if (!preflight.canRez) {
            return OxpImportOutcome.Blocked(preflight)
        }

        val uploadQueue = if (uploadBundledAssets) {
            selectAssetsForUpload(archive, restoreScriptsAndNotecards)
        } else {
            emptyList()
        }
        val missingQuoteAsset = uploadQueue.firstOrNull { asset ->
            isSupportedUploadAssetType(asset.assetType) && asset.assetId !in prequotedUploads
        }
        if (missingQuoteAsset != null) {
            val missingLabel = missingQuoteAsset.name.ifBlank { missingQuoteAsset.assetId.toString() }
            return OxpImportOutcome.Failed(
                rezzedPrimsCount = 0,
                uploadedAssetsCount = 0,
                restoredItemsCount = 0,
                localIds = emptyList(),
                cause = IllegalStateException(
                    "Missing confirmed upload quote for asset $missingLabel (${missingQuoteAsset.assetId})",
                ),
            )
        }
        val totalContentItems = archive.linkset.sumOf { prim ->
            filterContentsForRestore(prim.contents, restoreScriptsAndNotecards).size
        }
        val linkStep = if (archive.linkset.size >= 2) 1 else 0
        val totalSteps = (uploadQueue.size + archive.linkset.size + totalContentItems + linkStep).coerceAtLeast(1)

        var completedSteps = 0
        var uploadedAssetsCount = 0
        var restoredItemsCount = 0
        val uploadedByOriginalId = LinkedHashMap<UUID, UploadedAssetResult>()
        val remappedAssetIds = LinkedHashMap<UUID, UUID>()
        val rezzedLocalIds = ArrayList<Long>(archive.linkset.size)
        val deferredFlagFinalizations = ArrayList<Pair<Long, StudioPlanFlags>>()

        return try {
            // Phase 1: Upload bundled assets for cross-grid use.
            val uploadDesc = "Imported from ${archive.name}"
            for (asset in uploadQueue) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return OxpImportOutcome.Interrupted(
                        rezzedPrimsCount = rezzedLocalIds.size,
                        uploadedAssetsCount = uploadedAssetsCount,
                        restoredItemsCount = restoredItemsCount,
                        localIds = rezzedLocalIds.toList(),
                        reason = "Disconnected before uploading ${asset.name.ifBlank { asset.assetId.toString() }}",
                    )
                }
                val assetName = asset.name.ifBlank { "Asset ${asset.assetId.toString().take(8)}" }.take(63)
                onProgress(
                    OxpImportProgress(
                        phase = OxpImportPhase.UPLOADING_ASSETS,
                        currentStep = completedSteps + 1,
                        totalSteps = totalSteps,
                        uploadedAssetsCount = uploadedAssetsCount,
                        totalAssetsCount = uploadQueue.size,
                        rezzedPrimsCount = rezzedLocalIds.size,
                        totalPrimsCount = archive.linkset.size,
                        restoredItemsCount = restoredItemsCount,
                        totalItemsCount = totalContentItems,
                        activeLabel = assetName,
                    ),
                )
                val quote = if (isSupportedUploadAssetType(asset.assetType)) {
                    prequotedUploads[asset.assetId]
                        ?: return OxpImportOutcome.Failed(
                            rezzedPrimsCount = rezzedLocalIds.size,
                            uploadedAssetsCount = uploadedAssetsCount,
                            restoredItemsCount = restoredItemsCount,
                            localIds = rezzedLocalIds.toList(),
                            cause = IllegalStateException(
                                "Missing confirmed upload quote for asset $assetName (${asset.assetId})",
                            ),
                        )
                } else {
                    null
                }
                val result = when (asset.assetType) {
                    OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                    OxpArchiveCodec.ASSET_TYPE_TEXTURE_TGA,
                    OxpArchiveCodec.ASSET_TYPE_SNAPSHOT,
                    OxpArchiveCodec.ASSET_TYPE_IMAGE_TGA,
                    OxpArchiveCodec.ASSET_TYPE_IMAGE_JPEG,
                    -> session.uploadTexture(assetName, asset.bytes, uploadDesc, quote)

                    OxpArchiveCodec.ASSET_TYPE_MATERIAL ->
                        session.uploadMaterialAsset(assetName, asset.bytes, uploadDesc, quote)

                    OxpArchiveCodec.ASSET_TYPE_SOUND,
                    OxpArchiveCodec.ASSET_TYPE_SOUND_WAV,
                    -> session.uploadSoundAsset(assetName, asset.bytes, uploadDesc, quote)

                    OxpArchiveCodec.ASSET_TYPE_ANIMATION ->
                        session.uploadAnimationAsset(assetName, asset.bytes, uploadDesc, quote)

                    OxpArchiveCodec.ASSET_TYPE_NOTECARD ->
                        session.uploadNotecardAsset(assetName, asset.bytes, uploadDesc, quote)

                    OxpArchiveCodec.ASSET_TYPE_LSL_TEXT ->
                        session.uploadScriptAsset(assetName, asset.bytes, uploadDesc, quote)

                    else -> null
                }
                if (result != null) {
                    uploadedByOriginalId[asset.assetId] = result
                    remappedAssetIds[asset.assetId] = result.assetId
                    uploadedAssetsCount++
                }
                completedSteps++
            }

            // Phase 2: Sequential prim rezzing and property/texture/material application.
            val basePos = anchorOverride ?: session.agentPosition.value ?: Vec3(128f, 128f, 30f)
            val rootSource = archive.linkset.getOrNull(archive.rootIndex)
            val rootSourcePos = rootSource?.position ?: Vec3.ZERO
            val rootSourceRot = (rootSource?.rotation ?: Quat.IDENTITY).normalized()
            val applyLegacyParentLocal = useLegacyParentLocalRecovery && isEligibleForLegacyParentLocalRecovery(archive)
            val knownLocalIds = HashSet<Long>()
            session.scene.forEachObject { obj -> knownLocalIds += obj.localId }

            for ((index, prim) in archive.linkset.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return OxpImportOutcome.Interrupted(
                        rezzedPrimsCount = rezzedLocalIds.size,
                        uploadedAssetsCount = uploadedAssetsCount,
                        restoredItemsCount = restoredItemsCount,
                        localIds = rezzedLocalIds.toList(),
                        reason = "Disconnected after rezzing ${rezzedLocalIds.size} of ${archive.linkset.size} prims",
                    )
                }
                onProgress(
                    OxpImportProgress(
                        phase = OxpImportPhase.REZZING_PRIMS,
                        currentStep = completedSteps + 1,
                        totalSteps = totalSteps,
                        uploadedAssetsCount = uploadedAssetsCount,
                        totalAssetsCount = uploadQueue.size,
                        rezzedPrimsCount = rezzedLocalIds.size,
                        totalPrimsCount = archive.linkset.size,
                        restoredItemsCount = restoredItemsCount,
                        totalItemsCount = totalContentItems,
                        activeLabel = prim.name,
                    ),
                )

                val sent = session.rezPrim(inferPrimPreset(prim.params))
                if (!sent) {
                    return OxpImportOutcome.Failed(
                        rezzedPrimsCount = rezzedLocalIds.size,
                        uploadedAssetsCount = uploadedAssetsCount,
                        restoredItemsCount = restoredItemsCount,
                        localIds = rezzedLocalIds.toList(),
                        cause = IllegalStateException("Session blocked rezzing prim ${prim.name}"),
                    )
                }

                val assignedLocalId = awaitNextRezzedPrimLocalId(knownLocalIds)
                    ?: return if (session.state.value != ConnectionState.CONNECTED) {
                        OxpImportOutcome.Interrupted(
                            rezzedPrimsCount = rezzedLocalIds.size,
                            uploadedAssetsCount = uploadedAssetsCount,
                            restoredItemsCount = restoredItemsCount,
                            localIds = rezzedLocalIds.toList(),
                            reason = "Disconnected awaiting ObjectUpdate for ${prim.name}",
                        )
                    } else {
                        OxpImportOutcome.Failed(
                            rezzedPrimsCount = rezzedLocalIds.size,
                            uploadedAssetsCount = uploadedAssetsCount,
                            restoredItemsCount = restoredItemsCount,
                            localIds = rezzedLocalIds.toList(),
                            cause = IllegalStateException("Timed out awaiting ObjectUpdate for ${prim.name}"),
                        )
                    }

                knownLocalIds += assignedLocalId
                rezzedLocalIds += assignedLocalId

                val offset = if (index == archive.rootIndex) {
                    Vec3.ZERO
                } else if (applyLegacyParentLocal) {
                    rootSourceRot.rotate(prim.position)
                } else {
                    Vec3(
                        prim.position.x - rootSourcePos.x,
                        prim.position.y - rootSourcePos.y,
                        prim.position.z - rootSourcePos.z,
                    )
                }
                val targetRotation = if (index == archive.rootIndex || !applyLegacyParentLocal) {
                    prim.rotation
                } else {
                    (rootSourceRot * prim.rotation).normalized()
                }
                val maxX = session.regionSizeX.takeIf { it.isFinite() && it > 0f } ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
                val maxY = session.regionSizeY.takeIf { it.isFinite() && it > 0f } ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
                val targetPosition = Vec3(
                    x = (basePos.x + offset.x).coerceIn(0f, maxX),
                    y = (basePos.y + offset.y).coerceIn(0f, maxY),
                    z = (basePos.z + offset.z).coerceIn(0f, 4096f),
                )

                session.updateObjectShape(assignedLocalId, prim.params)
                session.editObjectTransform(
                    localId = assignedLocalId,
                    position = targetPosition,
                    rotationXyz = targetRotation.toPackedXyz(),
                    scale = prim.scale,
                )
                session.renameObject(assignedLocalId, prim.name, prim.description)
                session.updateObjectFlags(
                    localId = assignedLocalId,
                    usePhysics = false,
                    isTemporary = false,
                    isPhantom = prim.flags.isPhantom,
                    castShadows = prim.flags.castShadows,
                )
                if (prim.flags.usePhysics || prim.flags.isTemporary) {
                    deferredFlagFinalizations += assignedLocalId to prim.flags
                }
                prim.light?.let { session.updateObjectLight(assignedLocalId, it) }
                prim.lightImage?.let { li ->
                    val resolvedTex = remappedAssetIds[li.texture] ?: li.texture
                    val safeLi = li.copy(texture = resolvedTex)
                    if (safeLi.isSpotlight) {
                        session.updateObjectLightImage(assignedLocalId, safeLi)
                    }
                }
                prim.flexible?.let { session.updateObjectFlexible(assignedLocalId, it) }
                prim.physics?.let { session.updateObjectPhysics(assignedLocalId, it) }
                prim.textures?.let { te ->
                    session.updateObjectTextureEntry(assignedLocalId, remapTextureEntry(te, remappedAssetIds))
                }

                // Apply bundled PBR glTF materials per face if the rezzed prim has a known fullId.
                val rezzedFullId = session.scene.get(assignedLocalId)?.fullId
                if (rezzedFullId != null && prim.pbrMaterialIds.isNotEmpty()) {
                    for ((faceIndex, origMatId) in prim.pbrMaterialIds.withIndex()) {
                        if (origMatId == Llsd.NIL_UUID) continue
                        val matAsset = archive.assets[origMatId] ?: continue
                        val parsedMaterial = runCatching {
                            GltfMaterial.parseAsset(matAsset.bytes)
                        }.getOrNull() ?: continue
                        val _ = session.commitFaceMaterialEdit(rezzedFullId, faceIndex, parsedMaterial)
                    }
                }

                completedSteps++

                // Phase 3 (per prim): Restore exported object contents via copyInventoryToTask.
                val itemsToRestore = filterContentsForRestore(prim.contents, restoreScriptsAndNotecards)
                for (contentItem in itemsToRestore) {
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED) {
                        return OxpImportOutcome.Interrupted(
                            rezzedPrimsCount = rezzedLocalIds.size,
                            uploadedAssetsCount = uploadedAssetsCount,
                            restoredItemsCount = restoredItemsCount,
                            localIds = rezzedLocalIds.toList(),
                            reason = "Disconnected while restoring ${contentItem.name}",
                        )
                    }
                    onProgress(
                        OxpImportProgress(
                            phase = OxpImportPhase.RESTORING_CONTENTS,
                            currentStep = completedSteps + 1,
                            totalSteps = totalSteps,
                            uploadedAssetsCount = uploadedAssetsCount,
                            totalAssetsCount = uploadQueue.size,
                            rezzedPrimsCount = rezzedLocalIds.size,
                            totalPrimsCount = archive.linkset.size,
                            restoredItemsCount = restoredItemsCount,
                            totalItemsCount = totalContentItems,
                            activeLabel = contentItem.name,
                        ),
                    )
                    val uploaded = contentItem.assetId?.let { uploadedByOriginalId[it] }
                        ?: uploadedByOriginalId[contentItem.itemId]
                    val resolvedAssetId = uploaded?.assetId ?: contentItem.assetId
                    val resolvedItemId = uploaded?.inventoryItemId ?: contentItem.itemId
                    val resolvedFolderId = uploaded?.folderId ?: Llsd.NIL_UUID
                    val owner = session.selfId ?: Llsd.NIL_UUID
                    if (resolvedAssetId != null && resolvedAssetId != Llsd.NIL_UUID) {
                        val invItem = InventoryItem(
                            id = resolvedItemId,
                            parentId = resolvedFolderId,
                            name = contentItem.name,
                            assetType = contentItem.assetType,
                            invType = contentItem.invType,
                            description = contentItem.description,
                            assetId = resolvedAssetId,
                            flags = contentItem.flags.toInt(),
                            creatorId = owner,
                            ownerId = owner,
                            baseMask = contentItem.permissions.baseMask,
                            ownerMask = contentItem.permissions.ownerMask,
                            groupMask = contentItem.permissions.groupMask,
                            everyoneMask = contentItem.permissions.everyoneMask,
                            nextOwnerMask = contentItem.permissions.nextOwnerMask,
                        )
                        session.copyInventoryToTask(assignedLocalId, invItem)
                        restoredItemsCount++
                    }
                    completedSteps++
                }
            }

            // Phase 4: Re-link multi-prim linkset with root prim first.
            var linked = false
            if (rezzedLocalIds.size >= 2) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return OxpImportOutcome.Interrupted(
                        rezzedPrimsCount = rezzedLocalIds.size,
                        uploadedAssetsCount = uploadedAssetsCount,
                        restoredItemsCount = restoredItemsCount,
                        localIds = rezzedLocalIds.toList(),
                        reason = "Disconnected before linking ${rezzedLocalIds.size} prims",
                    )
                }
                onProgress(
                    OxpImportProgress(
                        phase = OxpImportPhase.LINKING,
                        currentStep = totalSteps,
                        totalSteps = totalSteps,
                        uploadedAssetsCount = uploadedAssetsCount,
                        totalAssetsCount = uploadQueue.size,
                        rezzedPrimsCount = rezzedLocalIds.size,
                        totalPrimsCount = archive.linkset.size,
                        restoredItemsCount = restoredItemsCount,
                        totalItemsCount = totalContentItems,
                        activeLabel = archive.name,
                    ),
                )
                val rootFirstIds = StudioPlanRezCoordinator.buildRootFirstLinkOrder(
                    localIds = rezzedLocalIds,
                    rootIndex = archive.rootIndex,
                )
                session.linkObjects(rootFirstIds)
                linked = true
            }

            // Phase 5: Apply deferred physics/temporary flags after linking (or after placement/restore for single-prim builds).
            for ((localId, flags) in deferredFlagFinalizations) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return OxpImportOutcome.Interrupted(
                        rezzedPrimsCount = rezzedLocalIds.size,
                        uploadedAssetsCount = uploadedAssetsCount,
                        restoredItemsCount = restoredItemsCount,
                        localIds = rezzedLocalIds.toList(),
                        reason = "Disconnected while finalizing flags for ${rezzedLocalIds.size} prims",
                    )
                }
                session.updateObjectFlags(
                    localId = localId,
                    usePhysics = flags.usePhysics,
                    isTemporary = flags.isTemporary,
                    isPhantom = flags.isPhantom,
                    castShadows = flags.castShadows,
                )
            }

            OxpImportOutcome.Completed(
                rezzedPrimsCount = rezzedLocalIds.size,
                uploadedAssetsCount = uploadedAssetsCount,
                restoredItemsCount = restoredItemsCount,
                linked = linked,
                localIds = rezzedLocalIds.toList(),
            )
        } catch (_: CancellationException) {
            OxpImportOutcome.Cancelled(
                rezzedPrimsCount = rezzedLocalIds.size,
                uploadedAssetsCount = uploadedAssetsCount,
                restoredItemsCount = restoredItemsCount,
                localIds = rezzedLocalIds.toList(),
            )
        } catch (e: Exception) {
            if (session.state.value != ConnectionState.CONNECTED) {
                OxpImportOutcome.Interrupted(
                    rezzedPrimsCount = rezzedLocalIds.size,
                    uploadedAssetsCount = uploadedAssetsCount,
                    restoredItemsCount = restoredItemsCount,
                    localIds = rezzedLocalIds.toList(),
                    reason = e.message ?: "Connection lost",
                )
            } else {
                OxpImportOutcome.Failed(
                    rezzedPrimsCount = rezzedLocalIds.size,
                    uploadedAssetsCount = uploadedAssetsCount,
                    restoredItemsCount = restoredItemsCount,
                    localIds = rezzedLocalIds.toList(),
                    cause = e,
                )
            }
        }
    }

    private fun isSupportedUploadAssetType(assetType: Int): Boolean = when (assetType) {
        OxpArchiveCodec.ASSET_TYPE_TEXTURE,
        OxpArchiveCodec.ASSET_TYPE_TEXTURE_TGA,
        OxpArchiveCodec.ASSET_TYPE_SNAPSHOT,
        OxpArchiveCodec.ASSET_TYPE_IMAGE_TGA,
        OxpArchiveCodec.ASSET_TYPE_IMAGE_JPEG,
        OxpArchiveCodec.ASSET_TYPE_MATERIAL,
        OxpArchiveCodec.ASSET_TYPE_SOUND,
        OxpArchiveCodec.ASSET_TYPE_SOUND_WAV,
        OxpArchiveCodec.ASSET_TYPE_ANIMATION,
        OxpArchiveCodec.ASSET_TYPE_NOTECARD,
        OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
        -> true

        else -> false
    }

    private fun selectAssetsForUpload(
        archive: OxpArchive,
        restoreScriptsAndNotecards: Boolean,
    ): List<OxpBundledAsset> = archive.assets.values
        .filter { asset ->
            asset.bytes.isNotEmpty() &&
                (
                    restoreScriptsAndNotecards ||
                        (
                            asset.assetType != OxpArchiveCodec.ASSET_TYPE_LSL_TEXT &&
                                asset.assetType != OxpArchiveCodec.ASSET_TYPE_NOTECARD
                            )
                    )
        }
        .sortedBy { it.assetId.toString() }

    private fun filterContentsForRestore(
        contents: List<OxpInventoryItem>,
        restoreScriptsAndNotecards: Boolean,
    ): List<OxpInventoryItem> = if (restoreScriptsAndNotecards) {
        contents
    } else {
        contents.filterNot {
            it.assetType == OxpArchiveCodec.ASSET_TYPE_LSL_TEXT ||
                it.assetType == OxpArchiveCodec.ASSET_TYPE_NOTECARD
        }
    }

    private suspend fun awaitNextRezzedPrimLocalId(knownLocalIds: Set<Long>): Long? {
        findNewPrimLocalId(knownLocalIds)?.let { return it }
        return try {
            withTimeout(rezObjectTimeoutMs) {
                var matchedId: Long? = null
                val _ = combine(session.state, session.scene.structuralRevision) { connState, _ ->
                    connState
                }.first { connState ->
                    if (connState != ConnectionState.CONNECTED) {
                        true
                    } else {
                        matchedId = findNewPrimLocalId(knownLocalIds)
                        matchedId != null
                    }
                }
                matchedId
            }
        } catch (_: TimeoutCancellationException) {
            null
        }
    }

    private fun findNewPrimLocalId(knownLocalIds: Set<Long>): Long? {
        var found: Long? = null
        session.scene.forEachObject { obj ->
            if (found == null && obj.pcode == PCode.PRIM && obj.localId !in knownLocalIds) {
                found = obj.localId
            }
        }
        return found
    }

    private fun remapTextureEntry(entry: TextureEntry, remapped: Map<UUID, UUID>): TextureEntry {
        if (remapped.isEmpty()) return entry
        val nextDefaultTex = remapped[entry.default.textureId] ?: entry.default.textureId
        val nextDefault = if (nextDefaultTex != entry.default.textureId) {
            entry.default.copy(textureId = nextDefaultTex)
        } else {
            entry.default
        }
        val nextFaces = HashMap<Int, FaceAppearance>(entry.explicitFaces.size)
        var changed = nextDefault !== entry.default
        for (faceIdx in entry.explicitFaces) {
            val face = entry.face(faceIdx)
            val mapped = remapped[face.textureId]
            if (mapped != null && mapped != face.textureId) {
                nextFaces[faceIdx] = face.copy(textureId = mapped)
                changed = true
            } else {
                nextFaces[faceIdx] = face
            }
        }
        return if (changed) TextureEntry(default = nextDefault, faces = nextFaces) else entry
    }

    private fun inferPrimPreset(params: PrimParams): PrimPreset = when {
        params.pathCurve == 32 && (params.profileCurve and 0x0F) == 5 -> PrimPreset.SPHERE
        params.pathCurve == 32 && (params.profileCurve and 0x0F) == 0 -> PrimPreset.TORUS
        params.pathCurve == 32 && (params.profileCurve and 0x0F) == 1 -> PrimPreset.TUBE
        params.pathCurve == 32 && (params.profileCurve and 0x0F) == 2 -> PrimPreset.RING
        (params.profileCurve and 0x0F) == 0 -> PrimPreset.CYLINDER
        (params.profileCurve and 0x0F) == 2 -> PrimPreset.PRISM
        else -> PrimPreset.BOX
    }
}

/** Maximum Second Life linkset span in meters used to detect legacy parent-local `.oxp` archives. */
const val OXP_MAX_LINK_DISTANCE_METERS: Float = 54f

/**
 * Returns `true` when [archive] is an unmarked Linkpoint-Android multi-prim archive eligible
 * for legacy parent-local coordinate recovery. Firestorm archives and archives declaring
 * `coordinate_space = "region"` are always excluded.
 */
internal fun isEligibleForLegacyParentLocalRecovery(archive: OxpArchive): Boolean = archive.linkset.size >= 2 &&
    archive.client.equals(OxpArchiveCodec.DEFAULT_CLIENT_NAME, ignoreCase = true) &&
    !archive.hasRegionCoordinateSpace

/**
 * Detects unmarked Linkpoint-Android `.oxp` archives whose child prims were exported with
 * parent-local coordinates instead of region-space transforms.
 *
 * Triggers only when [archive] is eligible via [isEligibleForLegacyParentLocalRecovery], at least
 * one child prim exceeds the 54 m link limit under region-space subtraction, and every child prim
 * fits within 54 m under parent-local composition against the root prim.
 */
fun detectLegacyParentLocalOxpArchive(archive: OxpArchive): Boolean {
    if (!isEligibleForLegacyParentLocalRecovery(archive)) return false
    val rootIndex = archive.rootIndex
    val root = archive.linkset.getOrNull(rootIndex) ?: return false
    val rootPos = root.position
    val rootRot = root.rotation.normalized()
    var anyExceedsRegionLimit = false
    for ((index, prim) in archive.linkset.withIndex()) {
        if (index == rootIndex) continue
        val regionDist = (prim.position - rootPos).length()
        val localDist = rootRot.rotate(prim.position).length()
        if (!regionDist.isFinite() || !localDist.isFinite()) return false
        if (localDist > OXP_MAX_LINK_DISTANCE_METERS) return false
        if (regionDist > OXP_MAX_LINK_DISTANCE_METERS) {
            anyExceedsRegionLimit = true
        }
    }
    return anyExceedsRegionLimit
}

/** Pure-Kotlin parcel preflight evaluator for Firestorm `.oxp` v2 linkset imports. */
fun evaluateOxpImportPreflight(
    connectionState: ConnectionState,
    parcel: ParcelInfo?,
    selfId: UUID?,
    activeGroupId: UUID?,
    groups: List<GroupInfo>,
    rlvaAllowsRez: Boolean,
    archive: OxpArchive,
): StudioPlanPreflightResult = evaluateStudioPlanPreflight(
    connectionState = connectionState,
    parcel = parcel,
    selfId = selfId,
    activeGroupId = activeGroupId,
    groups = groups,
    rlvaAllowsRez = rlvaAllowsRez,
    plan = StudioPlan(
        name = archive.name,
        prims = archive.linkset.map { prim ->
            StudioPlanPrim(name = prim.name, params = prim.params)
        },
        rootIndex = archive.rootIndex,
    ),
)

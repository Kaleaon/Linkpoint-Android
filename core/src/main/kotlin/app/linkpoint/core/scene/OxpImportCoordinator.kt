package app.linkpoint.core.scene

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.OggInfo
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import app.linkpoint.core.util.mapBoundedParallel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
        val skippedItemsCount: Int = 0,
        val skippedContentsCount: Int = skippedItemsCount,
        val skippedUnsupportedAssetsCount: Int = 0,
        val warnings: List<String> = emptyList(),
    ) : OxpImportOutcome

    data class Blocked(
        val preflight: StudioPlanPreflightResult,
    ) : OxpImportOutcome

    data class Cancelled(
        val rezzedPrimsCount: Int,
        val uploadedAssetsCount: Int,
        val restoredItemsCount: Int,
        val localIds: List<Long>,
        val skippedItemsCount: Int = 0,
    ) : OxpImportOutcome

    data class Interrupted(
        val rezzedPrimsCount: Int,
        val uploadedAssetsCount: Int,
        val restoredItemsCount: Int,
        val localIds: List<Long>,
        val reason: String,
        val skippedItemsCount: Int = 0,
    ) : OxpImportOutcome

    data class Failed(
        val rezzedPrimsCount: Int,
        val uploadedAssetsCount: Int,
        val restoredItemsCount: Int,
        val localIds: List<Long>,
        val cause: Throwable,
        val skippedItemsCount: Int = 0,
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
    val inventory: StateFlow<InventoryState>
    val objectProperties: StateFlow<Map<UUID, ObjectInspectInfo>>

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

    fun rezPrim(preset: PrimPreset, addFlags: Long = 0L): Vec3?
    fun inspectObject(localId: Long)
    fun deselectObject(localId: Long)
    fun updateObjectShape(localId: Long, params: PrimParams)
    fun editObjectTransform(localId: Long, position: Vec3? = null, rotationXyz: Vec3? = null, scale: Vec3? = null)
    fun renameObject(localId: Long, name: String, description: String)
    fun updateObjectFlags(localId: Long, usePhysics: Boolean, isTemporary: Boolean, isPhantom: Boolean, castShadows: Boolean)
    fun updateObjectClickAction(localId: Long, clickAction: Int)
    fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?)
    fun updateObjectLight(localId: Long, params: LightParams?)
    fun updateObjectLightImage(localId: Long, params: LightImageParams?)
    fun updateObjectFlexible(localId: Long, params: FlexibleParams?)
    fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData)
    fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry)
    fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean
    suspend fun flushMaterialUpdates(): Boolean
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
    override val inventory: StateFlow<InventoryState> get() = session.inventory
    override val objectProperties: StateFlow<Map<UUID, ObjectInspectInfo>> get() = session.objectProperties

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

    override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? = session.rezPrim(preset, addFlags)

    override fun inspectObject(localId: Long) = session.inspectObject(localId)

    override fun deselectObject(localId: Long) = session.deselectObject(localId)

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

    override fun updateObjectClickAction(localId: Long, clickAction: Int) = session.updateObjectClickAction(localId, clickAction)

    override fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) = session.updateObjectSculpt(localId, sculpt)

    override fun updateObjectLight(localId: Long, params: LightParams?) = session.updateObjectLight(localId, params)

    override fun updateObjectLightImage(localId: Long, params: LightImageParams?) = session.updateObjectLightImage(localId, params)

    override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = session.updateObjectFlexible(localId, params)

    override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = session.updateObjectPhysics(localId, physics)

    override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) = session.updateObjectTextureEntry(localId, textureEntry)

    override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = session.queueFaceMaterialApply(objectId, side, assetId)

    override suspend fun flushMaterialUpdates(): Boolean = session.flushMaterialUpdates()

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
    private val assetBatchConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
) {
    init {
        require(assetBatchConcurrency >= 1) {
            "assetBatchConcurrency must be >= 1 (was $assetBatchConcurrency)"
        }
    }

    private class PhaseDisconnectedException(val reason: String) : RuntimeException(reason)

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
        val description = "Imported from ${archive.name}"

        val quotedPairs = mapBoundedParallel(
            items = candidates,
            maxConcurrency = assetBatchConcurrency,
        ) { _, asset ->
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
                -> if (isUploadableOggSound(asset.bytes)) {
                    session.requestSoundUploadQuote(name, description)
                } else {
                    null
                }

                OxpArchiveCodec.ASSET_TYPE_ANIMATION -> session.requestAnimationUploadQuote(name, description)

                OxpArchiveCodec.ASSET_TYPE_NOTECARD -> session.requestNotecardUploadQuote(name, description)

                OxpArchiveCodec.ASSET_TYPE_LSL_TEXT -> session.requestScriptUploadQuote(name, description)

                else -> null
            }
            asset.assetId to quote
        }

        val quotes = LinkedHashMap<UUID, AssetUploadQuote>()
        var totalPrice = 0
        var skipped = 0
        for ((assetId, quote) in quotedPairs) {
            if (quote != null) {
                quotes[assetId] = quote
                totalPrice += quote.uploadPrice
            } else {
                skipped++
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
            isSupportedUploadAsset(asset) && asset.assetId !in prequotedUploads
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

        val stateLock = Any()
        var completedSteps = 0
        var lastReportedStep = 0
        var uploadedAssetsCount = 0
        var restoredItemsCount = 0
        var skippedItemsCount = 0
        var skippedUnsupportedAssetsCount = 0
        val warnings = ArrayList<String>()
        val uploadedByOriginalId = LinkedHashMap<UUID, UploadedAssetResult>()
        val remappedAssetIds = LinkedHashMap<UUID, UUID>()
        val rezzedLocalIds = ArrayList<Long>(archive.linkset.size)
        val deferredFlagFinalizations = ArrayList<Pair<Long, StudioPlanFlags>>()

        fun emitUploadProgressLocked(activeLabel: String, forCompletion: Boolean = false) {
            val rawStep = if (forCompletion) completedSteps else completedSteps + 1
            val step = rawStep.coerceAtLeast(lastReportedStep).coerceIn(1, totalSteps)
            lastReportedStep = step
            onProgress(
                OxpImportProgress(
                    phase = OxpImportPhase.UPLOADING_ASSETS,
                    currentStep = step,
                    totalSteps = totalSteps,
                    uploadedAssetsCount = uploadedAssetsCount,
                    totalAssetsCount = uploadQueue.size,
                    rezzedPrimsCount = rezzedLocalIds.size,
                    totalPrimsCount = archive.linkset.size,
                    restoredItemsCount = restoredItemsCount,
                    totalItemsCount = totalContentItems,
                    activeLabel = activeLabel,
                ),
            )
        }

        return try {
            // Phase 1: Upload bundled assets for cross-grid use with bounded concurrency per dependency tier
            // (Tier 0 textures -> Tier 1 PBR materials referencing remapped textures -> Tier 2 remaining assets).
            val uploadDesc = "Imported from ${archive.name}"
            val tieredUploadQueues = uploadQueue.groupBy { uploadOrderTier(it.assetType) }
            for (tier in listOf(0, 1, 2)) {
                val tierAssets = tieredUploadQueues[tier].orEmpty()
                if (tierAssets.isEmpty()) continue
                val remappedTexturesSnapshot = if (tier == 1) remappedAssetIds.toMap() else emptyMap()
                val uploadResults = mapBoundedParallel(
                    items = tierAssets,
                    maxConcurrency = assetBatchConcurrency,
                ) { _, asset ->
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED) {
                        throw PhaseDisconnectedException(
                            "Disconnected before uploading ${asset.name.ifBlank { asset.assetId.toString() }}",
                        )
                    }
                    val assetName = asset.name.ifBlank { "Asset ${asset.assetId.toString().take(8)}" }.take(63)
                    synchronized(stateLock) {
                        emitUploadProgressLocked(assetName)
                    }
                    val quote = if (isSupportedUploadAsset(asset)) {
                        prequotedUploads[asset.assetId]
                            ?: throw IllegalStateException(
                                "Missing confirmed upload quote for asset $assetName (${asset.assetId})",
                            )
                    } else {
                        null
                    }
                    var skippedUnsupported = false
                    var warning: String? = null
                    val result = when (asset.assetType) {
                        OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                        OxpArchiveCodec.ASSET_TYPE_TEXTURE_TGA,
                        OxpArchiveCodec.ASSET_TYPE_SNAPSHOT,
                        OxpArchiveCodec.ASSET_TYPE_IMAGE_TGA,
                        OxpArchiveCodec.ASSET_TYPE_IMAGE_JPEG,
                        -> session.uploadTexture(assetName, asset.bytes, uploadDesc, quote)

                        OxpArchiveCodec.ASSET_TYPE_MATERIAL -> {
                            val preparedBytes = rewriteMaterialAssetTextureUuids(asset.bytes, remappedTexturesSnapshot)
                            session.uploadMaterialAsset(assetName, preparedBytes, uploadDesc, quote)
                        }

                        OxpArchiveCodec.ASSET_TYPE_SOUND,
                        OxpArchiveCodec.ASSET_TYPE_SOUND_WAV,
                        -> if (isUploadableOggSound(asset.bytes)) {
                            session.uploadSoundAsset(assetName, asset.bytes, uploadDesc, quote)
                        } else {
                            skippedUnsupported = true
                            warning = "Skipped unsupported audio asset '$assetName' (requires 44.1 kHz Ogg Vorbis <= 30s)."
                            null
                        }

                        OxpArchiveCodec.ASSET_TYPE_ANIMATION ->
                            session.uploadAnimationAsset(assetName, asset.bytes, uploadDesc, quote)

                        OxpArchiveCodec.ASSET_TYPE_NOTECARD ->
                            session.uploadNotecardAsset(assetName, asset.bytes, uploadDesc, quote)

                        OxpArchiveCodec.ASSET_TYPE_LSL_TEXT ->
                            session.uploadScriptAsset(assetName, asset.bytes, uploadDesc, quote)

                        else -> {
                            skippedUnsupported = true
                            null
                        }
                    }
                    synchronized(stateLock) {
                        if (result != null) {
                            uploadedAssetsCount++
                        }
                        completedSteps++
                        emitUploadProgressLocked(assetName, forCompletion = true)
                    }
                    PhaseUploadOutcome(
                        originalAssetId = asset.assetId,
                        result = result,
                        skippedUnsupported = skippedUnsupported,
                        warning = warning,
                    )
                }
                for (entry in uploadResults) {
                    val result = entry.result
                    if (result != null) {
                        uploadedByOriginalId[entry.originalAssetId] = result
                        remappedAssetIds[entry.originalAssetId] = result.assetId
                    }
                    if (entry.skippedUnsupported) {
                        skippedUnsupportedAssetsCount++
                    }
                    entry.warning?.let { warnings += it }
                }
            }

            // Phase 2: Sequential prim rezzing and property/texture/material application.
            val basePos = anchorOverride ?: session.agentPosition.value ?: Vec3(128f, 128f, 30f)
            val maxX = session.regionSizeX.takeIf { it.isFinite() && it > 0f } ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
            val maxY = session.regionSizeY.takeIf { it.isFinite() && it > 0f } ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
            val rootAnchor = Vec3(
                x = basePos.x.coerceIn(0f, maxX),
                y = basePos.y.coerceIn(0f, maxY),
                z = basePos.z.coerceIn(0f, 4096f),
            )
            val rootSource = archive.linkset.getOrNull(archive.rootIndex)
            val rootSourcePos = rootSource?.position ?: Vec3.ZERO
            val rootSourceRot = (rootSource?.rotation ?: Quat.IDENTITY).normalized()
            val applyLegacyParentLocal = useLegacyParentLocalRecovery && isEligibleForLegacyParentLocalRecovery(archive)
            val knownLocalIds = HashSet<Long>()
            session.scene.forEachObject { obj -> val _ = knownLocalIds.add(obj.localId) }

            for ((index, prim) in archive.linkset.withIndex()) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return OxpImportOutcome.Interrupted(
                        rezzedPrimsCount = rezzedLocalIds.size,
                        uploadedAssetsCount = uploadedAssetsCount,
                        restoredItemsCount = restoredItemsCount,
                        localIds = rezzedLocalIds.toList(),
                        reason = "Disconnected after rezzing ${rezzedLocalIds.size} of ${archive.linkset.size} prims",
                        skippedItemsCount = skippedItemsCount,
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

                val preset = inferPrimPreset(prim.params)
                val rezTarget = session.rezPrim(
                    preset = preset,
                    addFlags = SimObject.FLAGS_CREATE_SELECTED,
                ) ?: return OxpImportOutcome.Failed(
                    rezzedPrimsCount = rezzedLocalIds.size,
                    uploadedAssetsCount = uploadedAssetsCount,
                    restoredItemsCount = restoredItemsCount,
                    localIds = rezzedLocalIds.toList(),
                    cause = IllegalStateException("Session blocked rezzing prim ${prim.name}"),
                )

                val matched = awaitNextRezzedPrim(
                    knownLocalIds = knownLocalIds,
                    rezTarget = rezTarget,
                    preset = preset,
                ) ?: return if (session.state.value != ConnectionState.CONNECTED) {
                    OxpImportOutcome.Interrupted(
                        rezzedPrimsCount = rezzedLocalIds.size,
                        uploadedAssetsCount = uploadedAssetsCount,
                        restoredItemsCount = restoredItemsCount,
                        localIds = rezzedLocalIds.toList(),
                        reason = "Disconnected awaiting ObjectUpdate for ${prim.name}",
                        skippedItemsCount = skippedItemsCount,
                    )
                } else {
                    OxpImportOutcome.Failed(
                        rezzedPrimsCount = rezzedLocalIds.size,
                        uploadedAssetsCount = uploadedAssetsCount,
                        restoredItemsCount = restoredItemsCount,
                        localIds = rezzedLocalIds.toList(),
                        cause = IllegalStateException("Timed out awaiting ObjectUpdate for ${prim.name}"),
                        skippedItemsCount = skippedItemsCount,
                    )
                }

                val assignedLocalId = matched.localId
                val _ = knownLocalIds.add(assignedLocalId)
                rezzedLocalIds += assignedLocalId

                val worldOffset = if (index == archive.rootIndex) {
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
                val targetPosition = Vec3(
                    x = (rootAnchor.x + worldOffset.x).coerceIn(0f, maxX),
                    y = (rootAnchor.y + worldOffset.y).coerceIn(0f, maxY),
                    z = (rootAnchor.z + worldOffset.z).coerceIn(0f, 4096f),
                )
                val targetRotation = if (index == archive.rootIndex || !applyLegacyParentLocal) {
                    prim.rotation.normalized()
                } else {
                    (rootSourceRot * prim.rotation).normalized()
                }

                session.updateObjectShape(assignedLocalId, prim.params)
                session.editObjectTransform(
                    localId = assignedLocalId,
                    position = targetPosition,
                    rotationXyz = targetRotation.toPackedXyz(),
                    scale = prim.scale,
                )
                session.renameObject(assignedLocalId, prim.name, prim.description)
                // Keep physics and temporary flags disabled until linking completes so prims do not move apart or expire.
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
                if (prim.clickAction != ClickAction.TOUCH) {
                    session.updateObjectClickAction(assignedLocalId, prim.clickAction)
                }
                prim.sculpt?.let { sculpt ->
                    if (sculpt.kind == SculptKind.SCULPT && sculpt.assetId != Llsd.NIL_UUID) {
                        val resolvedSculptId = remappedAssetIds[sculpt.assetId] ?: sculpt.assetId
                        session.updateObjectSculpt(assignedLocalId, sculpt.copy(assetId = resolvedSculptId))
                    }
                }
                if (!prim.hoverText.isNullOrEmpty() || prim.hoverTextColor != null) {
                    warnings += "Prim '${prim.name}' has saved hover text/color that Second Life only sets via LSL scripts."
                }
                if (prim.particles != null) {
                    warnings += "Prim '${prim.name}' has a saved particle system that Second Life only sets via LSL scripts."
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

                // Apply remapped PBR glTF material asset UUIDs per face via ModifyMaterialParams.
                val rezzedFullId = session.scene.get(assignedLocalId)?.fullId
                if (rezzedFullId != null && prim.pbrMaterialIds.isNotEmpty()) {
                    var queuedAny = false
                    for ((faceIndex, origMatId) in prim.pbrMaterialIds.withIndex()) {
                        if (origMatId == Llsd.NIL_UUID) continue
                        val resolvedMatId = remappedAssetIds[origMatId] ?: origMatId
                        if (resolvedMatId == Llsd.NIL_UUID) continue
                        if (session.queueFaceMaterialApply(rezzedFullId, faceIndex, resolvedMatId)) {
                            queuedAny = true
                        }
                    }
                    if (queuedAny) {
                        val flushed = session.flushMaterialUpdates()
                        if (!flushed) {
                            warnings += "Failed to apply PBR materials to prim '${prim.name}'."
                        }
                    }
                }

                if (matched.needsDeselect) {
                    session.deselectObject(assignedLocalId)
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
                            skippedItemsCount = skippedItemsCount,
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
                    val invItem = if (uploadBundledAssets) {
                        val uploaded = contentItem.assetId?.let { uploadedByOriginalId[it] }
                            ?: uploadedByOriginalId[contentItem.itemId]
                        if (
                            uploaded != null &&
                            uploaded.assetId != Llsd.NIL_UUID &&
                            uploaded.inventoryItemId != Llsd.NIL_UUID &&
                            uploaded.folderId != Llsd.NIL_UUID
                        ) {
                            val owner = session.selfId ?: Llsd.NIL_UUID
                            InventoryItem(
                                id = uploaded.inventoryItemId,
                                parentId = uploaded.folderId,
                                name = contentItem.name,
                                assetType = contentItem.assetType,
                                invType = contentItem.invType,
                                description = contentItem.description,
                                assetId = uploaded.assetId,
                                flags = contentItem.flags.toInt(),
                                creatorId = owner,
                                ownerId = owner,
                                baseMask = contentItem.permissions.baseMask,
                                ownerMask = contentItem.permissions.ownerMask,
                                groupMask = contentItem.permissions.groupMask,
                                everyoneMask = contentItem.permissions.everyoneMask,
                                nextOwnerMask = contentItem.permissions.nextOwnerMask,
                            )
                        } else {
                            null
                        }
                    } else {
                        findRestorableAgentInventoryItem(session.inventory.value, contentItem)
                    }
                    if (invItem != null) {
                        session.copyInventoryToTask(assignedLocalId, invItem)
                        restoredItemsCount++
                    } else {
                        skippedItemsCount++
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
                        skippedItemsCount = skippedItemsCount,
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
                        skippedItemsCount = skippedItemsCount,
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
                skippedItemsCount = skippedItemsCount,
                skippedContentsCount = skippedItemsCount,
                skippedUnsupportedAssetsCount = skippedUnsupportedAssetsCount,
                warnings = warnings.toList(),
            )
        } catch (e: PhaseDisconnectedException) {
            OxpImportOutcome.Interrupted(
                rezzedPrimsCount = rezzedLocalIds.size,
                uploadedAssetsCount = uploadedAssetsCount,
                restoredItemsCount = restoredItemsCount,
                localIds = rezzedLocalIds.toList(),
                reason = e.reason,
                skippedItemsCount = skippedItemsCount,
            )
        } catch (_: CancellationException) {
            OxpImportOutcome.Cancelled(
                rezzedPrimsCount = rezzedLocalIds.size,
                uploadedAssetsCount = uploadedAssetsCount,
                restoredItemsCount = restoredItemsCount,
                localIds = rezzedLocalIds.toList(),
                skippedItemsCount = skippedItemsCount,
            )
        } catch (e: Exception) {
            if (session.state.value != ConnectionState.CONNECTED) {
                OxpImportOutcome.Interrupted(
                    rezzedPrimsCount = rezzedLocalIds.size,
                    uploadedAssetsCount = uploadedAssetsCount,
                    restoredItemsCount = restoredItemsCount,
                    localIds = rezzedLocalIds.toList(),
                    reason = e.message ?: "Connection lost",
                    skippedItemsCount = skippedItemsCount,
                )
            } else {
                OxpImportOutcome.Failed(
                    rezzedPrimsCount = rezzedLocalIds.size,
                    uploadedAssetsCount = uploadedAssetsCount,
                    restoredItemsCount = restoredItemsCount,
                    localIds = rezzedLocalIds.toList(),
                    cause = e,
                    skippedItemsCount = skippedItemsCount,
                )
            }
        }
    }

    private fun isSupportedUploadAsset(asset: OxpBundledAsset): Boolean = when (asset.assetType) {
        OxpArchiveCodec.ASSET_TYPE_TEXTURE,
        OxpArchiveCodec.ASSET_TYPE_TEXTURE_TGA,
        OxpArchiveCodec.ASSET_TYPE_SNAPSHOT,
        OxpArchiveCodec.ASSET_TYPE_IMAGE_TGA,
        OxpArchiveCodec.ASSET_TYPE_IMAGE_JPEG,
        OxpArchiveCodec.ASSET_TYPE_MATERIAL,
        OxpArchiveCodec.ASSET_TYPE_ANIMATION,
        OxpArchiveCodec.ASSET_TYPE_NOTECARD,
        OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
        -> true

        OxpArchiveCodec.ASSET_TYPE_SOUND,
        OxpArchiveCodec.ASSET_TYPE_SOUND_WAV,
        -> isUploadableOggSound(asset.bytes)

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
        .sortedWith(
            compareBy<OxpBundledAsset>(
                { uploadOrderTier(it.assetType) },
                { it.assetId.toString() },
            ),
        )

    private fun uploadOrderTier(assetType: Int): Int = when (assetType) {
        OxpArchiveCodec.ASSET_TYPE_TEXTURE,
        OxpArchiveCodec.ASSET_TYPE_TEXTURE_TGA,
        OxpArchiveCodec.ASSET_TYPE_SNAPSHOT,
        OxpArchiveCodec.ASSET_TYPE_IMAGE_TGA,
        OxpArchiveCodec.ASSET_TYPE_IMAGE_JPEG,
        -> 0

        OxpArchiveCodec.ASSET_TYPE_MATERIAL -> 1

        else -> 2
    }

    private fun findRestorableAgentInventoryItem(
        inventory: InventoryState,
        contentItem: OxpInventoryItem,
    ): InventoryItem? {
        val targetAssetId = contentItem.assetId?.takeIf { it != Llsd.NIL_UUID } ?: return null
        var fallbackMatch: InventoryItem? = null
        for ((folderId, folderItems) in inventory.items) {
            if (folderId == Llsd.NIL_UUID || inventory.isLibraryFolder(folderId)) continue
            for (item in folderItems) {
                if (item.id == Llsd.NIL_UUID || item.parentId == Llsd.NIL_UUID) continue
                if (item.isLink || inventory.isLibraryItem(item) || inventory.isItemInTrash(item)) continue
                if (item.assetId != targetAssetId) continue
                if (item.assetType == contentItem.assetType) {
                    return item
                }
                if (fallbackMatch == null) {
                    fallbackMatch = item
                }
            }
        }
        return fallbackMatch
    }

    private fun isUploadableOggSound(bytes: ByteArray): Boolean {
        val info = try {
            OggInfo.parse(bytes)
        } catch (_: IllegalArgumentException) {
            return false
        }
        return info.sampleRate == 44_100 &&
            info.totalSamples > 0L &&
            info.durationSeconds <= 30.05f
    }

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

    private data class PhaseUploadOutcome(
        val originalAssetId: UUID,
        val result: UploadedAssetResult?,
        val skippedUnsupported: Boolean,
        val warning: String?,
    )

    private data class MatchedRezzedPrim(
        val localId: Long,
        val needsDeselect: Boolean,
    )

    private suspend fun awaitNextRezzedPrim(
        knownLocalIds: Set<Long>,
        rezTarget: Vec3,
        preset: PrimPreset,
    ): MatchedRezzedPrim? {
        val inspectedLocalIds = HashSet<Long>()
        findMatchingRezzedPrim(
            knownLocalIds = knownLocalIds,
            rezTarget = rezTarget,
            preset = preset,
            objectProperties = session.objectProperties.value,
            inspectedLocalIds = inspectedLocalIds,
        )?.let { return it }
        return try {
            withTimeout(rezObjectTimeoutMs) {
                var matched: MatchedRezzedPrim? = null
                val _ = combine(
                    session.state,
                    session.scene.structuralRevision,
                    session.objectProperties,
                ) { connState, _, props ->
                    connState to props
                }.first { (connState, props) ->
                    if (connState != ConnectionState.CONNECTED) {
                        true
                    } else {
                        matched = findMatchingRezzedPrim(
                            knownLocalIds = knownLocalIds,
                            rezTarget = rezTarget,
                            preset = preset,
                            objectProperties = props,
                            inspectedLocalIds = inspectedLocalIds,
                        )
                        matched != null
                    }
                }
                matched
            }
        } catch (_: TimeoutCancellationException) {
            null
        }
    }

    private fun findMatchingRezzedPrim(
        knownLocalIds: Set<Long>,
        rezTarget: Vec3,
        preset: PrimPreset,
        objectProperties: Map<UUID, ObjectInspectInfo>,
        inspectedLocalIds: MutableSet<Long>,
    ): MatchedRezzedPrim? {
        val selfId = session.selfId
        val maxDistSq = StudioPlanRezCoordinator.REZ_MATCH_RADIUS_METERS * StudioPlanRezCoordinator.REZ_MATCH_RADIUS_METERS

        var bestCreateSelected: SimObject? = null
        var bestCreateSelectedDistSq = Float.POSITIVE_INFINITY
        val nearbyUnknownOwner = ArrayList<SimObject>()
        var bestFallback: SimObject? = null
        var bestFallbackDistSq = Float.POSITIVE_INFINITY

        session.scene.forEachObject { obj ->
            if (
                obj.pcode != PCode.PRIM ||
                obj.parentId != 0L ||
                obj.attachmentPoint != 0 ||
                obj.localId in knownLocalIds
            ) {
                return@forEachObject
            }
            val distSq = distanceSquared(obj.position, rezTarget)
            if (distSq > maxDistSq) return@forEachObject

            val knownOwner = resolveKnownOwner(obj, objectProperties)
            if (knownOwner != null && knownOwner != selfId) return@forEachObject

            if ((obj.updateFlags and SimObject.FLAGS_CREATE_SELECTED) != 0L) {
                if (distSq < bestCreateSelectedDistSq) {
                    bestCreateSelected = obj
                    bestCreateSelectedDistSq = distSq
                }
                return@forEachObject
            }

            if (knownOwner == null) {
                val _ = nearbyUnknownOwner.add(obj)
            } else if (selfId != null && knownOwner == selfId && matchesPresetShapeCurve(obj.params, preset)) {
                if (distSq < bestFallbackDistSq) {
                    bestFallback = obj
                    bestFallbackDistSq = distSq
                }
            }
        }

        bestCreateSelected?.let { matched ->
            return MatchedRezzedPrim(localId = matched.localId, needsDeselect = true)
        }
        bestFallback?.let { matched ->
            return MatchedRezzedPrim(
                localId = matched.localId,
                needsDeselect = matched.localId in inspectedLocalIds,
            )
        }

        if (selfId != null && nearbyUnknownOwner.isNotEmpty()) {
            var inspectedAny = false
            for (candidate in nearbyUnknownOwner) {
                if (inspectedLocalIds.add(candidate.localId)) {
                    session.inspectObject(candidate.localId)
                    inspectedAny = true
                }
            }
            if (inspectedAny) {
                val updatedProps = session.objectProperties.value
                var bestAfterInspect: SimObject? = null
                var bestAfterInspectDistSq = Float.POSITIVE_INFINITY
                for (candidate in nearbyUnknownOwner) {
                    val refreshed = session.scene.get(candidate.localId) ?: candidate
                    if (
                        refreshed.pcode != PCode.PRIM ||
                        refreshed.parentId != 0L ||
                        refreshed.attachmentPoint != 0 ||
                        refreshed.localId in knownLocalIds
                    ) {
                        continue
                    }
                    val distSq = distanceSquared(refreshed.position, rezTarget)
                    if (distSq > maxDistSq) continue
                    val knownOwner = resolveKnownOwner(refreshed, updatedProps)
                    if (knownOwner == selfId && matchesPresetShapeCurve(refreshed.params, preset)) {
                        if (distSq < bestAfterInspectDistSq) {
                            bestAfterInspect = refreshed
                            bestAfterInspectDistSq = distSq
                        }
                    }
                }
                bestAfterInspect?.let { matched ->
                    return MatchedRezzedPrim(
                        localId = matched.localId,
                        needsDeselect = matched.localId in inspectedLocalIds,
                    )
                }
            }
        }
        return null
    }

    private fun resolveKnownOwner(
        obj: SimObject,
        objectProperties: Map<UUID, ObjectInspectInfo>,
    ): UUID? {
        val propsOwner = obj.fullId?.let { objectProperties[it]?.ownerId }
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
        val sceneOwner = obj.ownerId
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
        return propsOwner ?: sceneOwner
    }

    private fun matchesPresetShapeCurve(params: PrimParams, preset: PrimPreset): Boolean = params.pathCurve == preset.pathCurve &&
        (params.profileCurve and 0x0F) == (preset.profileCurve and 0x0F)

    private fun distanceSquared(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return dx * dx + dy * dy + dz * dz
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

    companion object {
        const val MAX_LINKSET_PRIMS: Int = 255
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

/**
 * Rewrite embedded texture UUIDs inside a bundled glTF 2.0 PBR material asset (supporting both
 * Second Life LLSD `{version, type, data}` envelopes and raw glTF 2.0 UTF-8 JSON) using
 * [remappedAssetIds]. Unrecognized or unchanged payloads are returned unmodified.
 */
internal fun rewriteMaterialAssetTextureUuids(
    bytes: ByteArray,
    remappedAssetIds: Map<UUID, UUID>,
): ByteArray {
    if (remappedAssetIds.isEmpty() || bytes.isEmpty()) return bytes
    val envelope = runCatching { LlsdBinary.parse(bytes).value as? Map<*, *> }.getOrNull()
    val version = envelope?.get("version") as? String
    val type = envelope?.get("type") as? String
    val data = envelope?.get("data") as? String
    if (version in GltfMaterial.ACCEPTED_ASSET_VERSIONS && type == GltfMaterial.ASSET_TYPE && data != null) {
        val rewrittenData = rewriteGltfJsonTextureUuids(data, remappedAssetIds)
        if (rewrittenData == data) return bytes
        val updatedEnvelope = LinkedHashMap<String, Any?>(envelope.size)
        for ((key, value) in envelope) {
            if (key is String) {
                updatedEnvelope[key] = value
            }
        }
        updatedEnvelope["data"] = rewrittenData
        return LlsdBinary.encode(updatedEnvelope)
    }

    val rawJson = bytes.toString(Charsets.UTF_8)
    val rewrittenJson = rewriteGltfJsonTextureUuids(rawJson, remappedAssetIds)
    return if (rewrittenJson == rawJson) bytes else rewrittenJson.toByteArray(Charsets.UTF_8)
}

private fun rewriteGltfJsonTextureUuids(
    gltfJson: String,
    remappedAssetIds: Map<UUID, UUID>,
): String {
    val root = runCatching { Json.parseToJsonElement(gltfJson) as? JsonObject }.getOrNull() ?: return gltfJson
    val images = root["images"] as? JsonArray ?: return gltfJson
    if (images.isEmpty()) return gltfJson

    var changed = false
    val rewrittenImages = images.map { element ->
        val obj = element as? JsonObject ?: return@map element
        val uriPrimitive = obj["uri"] as? JsonPrimitive ?: return@map element
        if (!uriPrimitive.isString) return@map element
        val parsedUuid = runCatching { UUID.fromString(uriPrimitive.content) }.getOrNull() ?: return@map element
        val remapped = remappedAssetIds[parsedUuid] ?: return@map element
        if (remapped == parsedUuid) return@map element
        changed = true
        JsonObject(obj.toMutableMap().apply { put("uri", JsonPrimitive(remapped.toString())) })
    }
    if (!changed) return gltfJson
    return JsonObject(root.toMutableMap().apply { put("images", JsonArray(rewrittenImages)) }).toString()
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
): StudioPlanPreflightResult {
    val base = evaluateStudioPlanPreflight(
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
    return if (archive.linkset.size > OxpImportCoordinator.MAX_LINKSET_PRIMS) {
        base.copy(
            blockers = base.blockers + StudioPlanPreflightBlocker.LinksetLimitExceeded(
                primCount = archive.linkset.size,
                maxPrims = OxpImportCoordinator.MAX_LINKSET_PRIMS,
            ),
        )
    } else {
        base
    }
}

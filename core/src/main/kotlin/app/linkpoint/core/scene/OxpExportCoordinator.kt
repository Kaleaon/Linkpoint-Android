package app.linkpoint.core.scene

import app.linkpoint.core.RlvaViewRestrictedException
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import app.linkpoint.core.util.mapBoundedParallel
import app.linkpoint.core.withRlvaNoticeDeduplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.util.UUID

/** Export eligibility audit record for one prim in the linkset. */
data class OxpPrimAuditEntry(
    val prim: SimObject,
    val linkNumber: Int,
    val isRoot: Boolean,
    val name: String,
    val properties: ObjectInspectInfo?,
    val eligibility: ObjectPermissionsLogic.ExportEligibility,
)

/** Export eligibility audit record for one referenced texture or PBR material asset. */
data class OxpAssetAuditEntry(
    val assetId: UUID,
    val assetType: Int,
    val label: String,
    val eligibility: ObjectPermissionsLogic.ExportEligibility,
)

/** Export eligibility audit record for one task inventory item inside a prim. */
data class OxpContentAuditEntry(
    val primLocalId: Long,
    val primFullId: UUID?,
    val primName: String,
    val item: TaskInventoryItem,
    val eligibility: ObjectPermissionsLogic.ExportEligibility,
)

/** Cause of a prim task inventory load failure during `.oxp` export auditing. */
enum class OxpTaskInventoryFailureReason {
    FAILED,
    TIMED_OUT,
}

/** Recorded failure or timeout while loading a prim's task inventory during `.oxp` audit. */
data class OxpTaskInventoryLoadFailure(
    val primLocalId: Long,
    val primFullId: UUID,
    val primName: String,
    val reason: OxpTaskInventoryFailureReason,
    val detail: String? = null,
)

/** Complete pre-export permission audit summary for a selected linkset. */
data class OxpExportAuditReport(
    val rootName: String,
    val gridPlatform: GridPlatform,
    val gridName: String,
    val primEntries: List<OxpPrimAuditEntry>,
    val assetEntries: List<OxpAssetAuditEntry>,
    val contentEntries: List<OxpContentAuditEntry>,
    val inventoryLoadFailures: List<OxpTaskInventoryLoadFailure> = emptyList(),
    val legacyMaterials: Map<UUID, LegacyMaterial> = emptyMap(),
) {
    val permittedPrims: List<OxpPrimAuditEntry> get() = primEntries.filter { it.eligibility.allowed }
    val blockedPrims: List<OxpPrimAuditEntry> get() = primEntries.filterNot { it.eligibility.allowed }
    val permittedAssets: List<OxpAssetAuditEntry> get() = assetEntries.filter { it.eligibility.allowed }
    val blockedAssets: List<OxpAssetAuditEntry> get() = assetEntries.filterNot { it.eligibility.allowed }
    val permittedContents: List<OxpContentAuditEntry> get() = contentEntries.filter { it.eligibility.allowed }
    val blockedContents: List<OxpContentAuditEntry> get() = contentEntries.filterNot { it.eligibility.allowed }

    val canExportAnything: Boolean get() = permittedPrims.isNotEmpty()
    val isFullyPermitted: Boolean
        get() = canExportAnything &&
            blockedPrims.isEmpty() &&
            blockedAssets.isEmpty() &&
            blockedContents.isEmpty() &&
            inventoryLoadFailures.isEmpty()
}

/** Phases emitted during `.oxp` export. */
enum class OxpExportPhase {
    AUDITING_PROPERTIES,
    FETCHING_INVENTORY,
    DOWNLOADING_ASSETS,
    WRITING_ARCHIVE,
}

/** Live progress snapshot emitted by [OxpExportCoordinator]. */
data class OxpExportProgress(
    val phase: OxpExportPhase,
    val currentStep: Int,
    val totalSteps: Int,
    val activeLabel: String,
    val downloadedAssetsCount: Int = 0,
    val totalAssetsCount: Int = 0,
)

/** Terminal outcome of [OxpExportCoordinator.exportLinkset]. */
sealed interface OxpExportOutcome {
    data class Completed(
        val writeResult: OxpWriteResult,
        val skippedAssetsCount: Int,
        val skippedContentsCount: Int,
    ) : OxpExportOutcome

    data class Blocked(
        val audit: OxpExportAuditReport,
    ) : OxpExportOutcome

    data class Cancelled(
        val downloadedAssetsCount: Int,
        val totalAssetsCount: Int,
    ) : OxpExportOutcome

    data class Interrupted(
        val downloadedAssetsCount: Int,
        val totalAssetsCount: Int,
        val reason: String,
    ) : OxpExportOutcome

    data class LimitExceeded(
        val downloadedAssetsCount: Int,
        val totalAssetsCount: Int,
        val accumulatedBytes: Long,
        val maxBytes: Long,
        val assetLabel: String? = null,
        val isEntryLimit: Boolean = false,
    ) : OxpExportOutcome

    data class Failed(
        val downloadedAssetsCount: Int,
        val totalAssetsCount: Int,
        val cause: Throwable,
        val failedAssetsCount: Int = 0,
        val failedContentsCount: Int = 0,
    ) : OxpExportOutcome
}

/**
 * True when [id] can never name a material asset: the null UUID and the
 * blank/invisible/default-avatar/Bakes on Mesh texture sentinels. A prim carrying one in a
 * PBR or legacy material slot has no material there, so export must not
 * audit, resolve, or fetch it (matching the raw-export fetch refusal).
 */
private fun isSentinelMaterialId(id: UUID): Boolean = id == FaceAppearance.NULL_ID ||
    id == FaceAppearance.BLANK_ID ||
    AvatarTextureSlots.isInvisibleTexture(id) ||
    id == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
    AvatarTextureSlots.isBomSentinel(id)

/**
 * True when [id] can never name a texture asset: the null UUID and Bakes on
 * Mesh sentinels. The blank and built-in invisible textures stay fetchable --
 * they are real texture assets a face can legitimately carry.
 */
private fun isUnfetchableTextureId(id: UUID): Boolean = id == FaceAppearance.NULL_ID || AvatarTextureSlots.isBomSentinel(id)

/**
 * Minimal session contract required by [OxpExportCoordinator], backed by [ViewerSession] via
 * [ViewerSessionOxpExportAdapter].
 */
interface OxpExportSession {
    val state: StateFlow<ConnectionState>
    val selfId: UUID?
    val gridPlatform: GridPlatform
    val gridName: String
    val scene: SceneStore
    val objectProperties: StateFlow<Map<UUID, ObjectInspectInfo>>
    val taskInventories: StateFlow<Map<UUID, List<TaskInventoryItem>>>
    val taskInventoryStates: StateFlow<Map<UUID, TaskInventoryLoadState>>
    val inventory: StateFlow<InventoryState>

    fun requestObjectProperties(localId: Long, fullId: UUID? = null, force: Boolean = false)
    fun requestTaskInventory(localId: Long)
    suspend fun fetchRawTextureBytes(textureId: UUID): ByteArray?
    suspend fun fetchRawMeshBytes(meshId: UUID): ByteArray? = null
    suspend fun fetchRawAssetBytes(assetId: UUID, assetType: Int): ByteArray?
    suspend fun fetchTaskAssetBytes(
        taskId: UUID,
        itemId: UUID,
        assetType: Int,
        ownerId: UUID?,
        assetId: UUID?,
    ): ByteArray?
    suspend fun fetchLegacyMaterials(materialIds: List<UUID>): Map<UUID, LegacyMaterial> = emptyMap()

    /**
     * Execute [block] within a batch export scope so repeated RLVa restriction notices of the
     * same [SessionNoticeReason] are deduplicated for the duration of the export.
     */
    suspend fun <T> withExportNoticeDeduplication(block: suspend () -> T): T = block()
}

/** Direct adapter from a live [ViewerSession] to [OxpExportSession]. */
class ViewerSessionOxpExportAdapter(
    private val session: ViewerSession,
    private val legacyMaterialFetcher: LegacyMaterialFetcher? = null,
) : OxpExportSession {
    override val state: StateFlow<ConnectionState> get() = session.state
    override val selfId: UUID? get() = session.selfId
    override val gridPlatform: GridPlatform get() = session.gridCapabilityProfile.value.platform
    override val gridName: String get() = session.gridCapabilityProfile.value.gridCacheKey.ifBlank { session.region.value?.name.orEmpty() }
    override val scene: SceneStore get() = session.scene
    override val objectProperties: StateFlow<Map<UUID, ObjectInspectInfo>> get() = session.objectProperties
    override val taskInventories: StateFlow<Map<UUID, List<TaskInventoryItem>>> get() = session.taskInventories
    override val taskInventoryStates: StateFlow<Map<UUID, TaskInventoryLoadState>> get() = session.taskInventoryStates
    override val inventory: StateFlow<InventoryState> get() = session.inventory

    override fun requestObjectProperties(localId: Long, fullId: UUID?, force: Boolean) {
        session.requestObjectProperties(localId = localId, fullId = fullId, force = force)
    }

    override fun requestTaskInventory(localId: Long) {
        session.requestTaskInventory(localId)
    }

    override suspend fun fetchRawTextureBytes(textureId: UUID): ByteArray? = session.fetchRawTextureBytesForExport(textureId)

    override suspend fun fetchRawMeshBytes(meshId: UUID): ByteArray? = session.fetchRawMeshBytesForExport(meshId)

    override suspend fun fetchRawAssetBytes(assetId: UUID, assetType: Int): ByteArray? = session.fetchRawAssetBytesForExport(assetId, assetType)

    override suspend fun fetchTaskAssetBytes(
        taskId: UUID,
        itemId: UUID,
        assetType: Int,
        ownerId: UUID?,
        assetId: UUID?,
    ): ByteArray? = try {
        session.fetchTaskAssetBytes(
            taskId = taskId,
            itemId = itemId,
            assetType = assetType,
            ownerId = ownerId,
            assetId = assetId,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: RlvaViewRestrictedException) {
        throw e
    } catch (_: Exception) {
        null
    }

    override suspend fun <T> withExportNoticeDeduplication(block: suspend () -> T): T = session.withRlvaNoticeDeduplication(block)

    override suspend fun fetchLegacyMaterials(materialIds: List<UUID>): Map<UUID, LegacyMaterial> {
        val uniqueIds = materialIds.asSequence()
            .filterNot(::isSentinelMaterialId)
            .distinct()
            .toList()
        if (uniqueIds.isEmpty()) return emptyMap()
        val resolved = LinkedHashMap<UUID, LegacyMaterial>(uniqueIds.size)
        val missing = ArrayList<UUID>()
        for (id in uniqueIds) {
            val cached = legacyMaterialFetcher?.peek(id)
            if (cached != null) {
                resolved[id] = cached
            } else {
                missing += id
            }
        }
        if (missing.isNotEmpty() && session.state.value == ConnectionState.CONNECTED) {
            val expectedGeneration = legacyMaterialFetcher?.currentGeneration()
            val capUrl = session.capabilities.value["RenderMaterials"]?.takeIf { it.isNotBlank() }
            if (capUrl != null) {
                val batchSize = (legacyMaterialFetcher?.maxBatchSize ?: LegacyMaterialFetcher.DEFAULT_MAX_BATCH_SIZE).coerceAtLeast(1)
                val maxConcurrent = (legacyMaterialFetcher?.maxConcurrent ?: LegacyMaterialFetcher.DEFAULT_MAX_CONCURRENT).coerceAtLeast(1)
                val maxResponseBytes = (legacyMaterialFetcher?.maxResponseBytes ?: Caps.MAX_CAPABILITY_RESPONSE_BYTES).coerceAtLeast(1)
                val batches = missing.chunked(batchSize)
                val batchResults = mapBoundedParallel(
                    items = batches,
                    maxConcurrency = maxConcurrent,
                ) { _, batch ->
                    currentCoroutineContext().ensureActive()
                    val decoded = try {
                        val body = LegacyMaterialCodec.encodeRequest(batch)
                        val resp = session.http.post(
                            capUrl,
                            body,
                            "application/llsd+xml",
                            mapOf("Accept" to "application/llsd+xml"),
                            30_000,
                            maxResponseBytes = maxResponseBytes,
                        )
                        if (resp.ok && resp.body.isNotEmpty()) {
                            LegacyMaterialCodec.decodeResponse(resp.body)
                        } else {
                            emptyMap()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyMap()
                    }
                    if (legacyMaterialFetcher != null && decoded.isNotEmpty()) {
                        for ((id, material) in decoded) {
                            legacyMaterialFetcher.put(id, material, expectedGeneration = expectedGeneration)
                        }
                    }
                    decoded
                }
                for (decoded in batchResults) {
                    resolved.putAll(decoded)
                }
            }
        }
        return resolved
    }
}

/**
 * Asynchronous Firestorm `.oxp` v2 linkset export coordinator.
 *
 * Inspects `session.scene.linksetMembers`, fetches object properties and task inventories,
 * enforces Second Life / OpenSim export permissions via [ObjectPermissionsLogic], downloads
 * permitted textures/materials/contents, and writes a compressed `.oxp` v2 LLSD ZIP archive.
 */
class OxpExportCoordinator(
    private val session: OxpExportSession,
    private val metadataTimeoutMs: Long = DEFAULT_METADATA_TIMEOUT_MS,
    private val assetBatchConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
    private val metadataBatchConcurrency: Int = DEFAULT_METADATA_BATCH_CONCURRENCY,
) {
    init {
        require(assetBatchConcurrency >= 1) {
            "assetBatchConcurrency must be >= 1 (was $assetBatchConcurrency)"
        }
        require(metadataBatchConcurrency >= 1) {
            "metadataBatchConcurrency must be >= 1 (was $metadataBatchConcurrency)"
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
            "Asset $assetLabel ($accumulatedBytes bytes) exceeded maxEntryBytes ($maxBytes)"
        } else {
            "Export ($accumulatedBytes bytes) exceeded maxTotalExportBytes ($maxBytes)"
        },
    )

    private data class DownloadedContentOutcome(
        val primLocalId: Long,
        val effectiveAssetId: UUID,
        val bundledAsset: OxpBundledAsset,
        val inventoryItem: OxpInventoryItem,
    )

    /** Inspect the linkset containing [targetLocalId] and evaluate per-prim, per-asset, and per-content export permissions. */
    suspend fun auditLinkset(
        targetLocalId: Long,
        includeContents: Boolean = true,
        onProgress: (OxpExportProgress) -> Unit = {},
    ): OxpExportAuditReport {
        val target = session.scene.get(targetLocalId)
            ?: return OxpExportAuditReport(
                rootName = "Object",
                gridPlatform = session.gridPlatform,
                gridName = session.gridName,
                primEntries = emptyList(),
                assetEntries = emptyList(),
                contentEntries = emptyList(),
            )

        val rawMembers = session.scene.linksetMembers(target).ifEmpty { listOf(target) }
        val rootObj = rawMembers.firstOrNull { it.parentId == 0L } ?: rawMembers.first()
        val orderedMembers = buildList {
            add(rootObj)
            for (member in rawMembers) {
                if (member.localId != rootObj.localId) add(member)
            }
        }

        // Step 1: Ensure object properties are loaded for every member.
        val stateLock = Any()
        val resolvedPropsByIndex = arrayOfNulls<ObjectInspectInfo>(orderedMembers.size)
        val missingMembers = ArrayList<IndexedValue<SimObject>>()
        var propsCompleted = 0
        var propsLastStep = 0

        fun emitPropsProgressLocked(activeLabel: String, forCompletion: Boolean = false) {
            val rawStep = if (forCompletion) propsCompleted else propsCompleted + 1
            val step = rawStep.coerceAtLeast(propsLastStep).coerceIn(1, orderedMembers.size)
            propsLastStep = step
            onProgress(
                OxpExportProgress(
                    phase = OxpExportPhase.AUDITING_PROPERTIES,
                    currentStep = step,
                    totalSteps = orderedMembers.size,
                    activeLabel = activeLabel,
                ),
            )
        }

        for ((index, member) in orderedMembers.withIndex()) {
            currentCoroutineContext().ensureActive()
            val fullId = member.fullId
            val cached = fullId?.let { session.objectProperties.value[it] }
            if (cached != null) {
                resolvedPropsByIndex[index] = cached
                propsCompleted++
                emitPropsProgressLocked(
                    activeLabel = cached.name.ifBlank { "Prim ${index + 1}" },
                    forCompletion = true,
                )
            } else {
                missingMembers += IndexedValue(index, member)
            }
        }

        if (missingMembers.isNotEmpty()) {
            val fetchedProps = mapBoundedParallel(
                items = missingMembers,
                maxConcurrency = metadataBatchConcurrency,
            ) { _, (index, member) ->
                currentCoroutineContext().ensureActive()
                val fullId = member.fullId
                val initialLabel = fullId?.let { session.objectProperties.value[it]?.name }?.ifBlank { null }
                    ?: "Prim ${index + 1}"
                synchronized(stateLock) {
                    emitPropsProgressLocked(initialLabel)
                }
                var info = fullId?.let { session.objectProperties.value[it] }
                if (info == null && session.state.value == ConnectionState.CONNECTED) {
                    session.requestObjectProperties(member.localId, fullId, force = false)
                    if (fullId != null) {
                        info = awaitObjectProperties(fullId)
                    }
                }
                synchronized(stateLock) {
                    propsCompleted++
                    emitPropsProgressLocked(
                        activeLabel = info?.name?.ifBlank { null } ?: initialLabel,
                        forCompletion = true,
                    )
                }
                index to info
            }
            for ((index, info) in fetchedProps) {
                if (info != null) {
                    resolvedPropsByIndex[index] = info
                }
            }
        }

        val propsByFullId = LinkedHashMap<UUID, ObjectInspectInfo>()
        for ((index, member) in orderedMembers.withIndex()) {
            val fullId = member.fullId
            val info = resolvedPropsByIndex[index]
            if (fullId != null && info != null) {
                propsByFullId[fullId] = info
            }
        }

        val platform = session.gridPlatform
        val agentId = session.selfId
        val inventoryByAssetId = indexInventoryByAssetId(session.inventory.value)

        // Step 2: Evaluate per-prim export permissions.
        val primEntries = orderedMembers.mapIndexed { idx, member ->
            val info = member.fullId?.let { propsByFullId[it] }
            val name = info?.name?.takeIf { it.isNotBlank() } ?: if (idx == 0) "Object" else "Prim ${idx + 1}"
            val eligibility = ObjectPermissionsLogic.evaluateObjectExportEligibility(
                inspectInfo = info,
                agentId = agentId,
                gridPlatform = platform,
            )
            OxpPrimAuditEntry(
                prim = member,
                linkNumber = idx + 1,
                isRoot = idx == 0,
                name = name,
                properties = info,
                eligibility = eligibility,
            )
        }

        // Step 3: Collect referenced textures, PBR materials, and legacy Blinn-Phong materials across the linkset.
        val allLegacyMaterialIds = LinkedHashSet<UUID>()
        for (entry in primEntries) {
            allLegacyMaterialIds += collectReferencedLegacyMaterials(entry.prim)
        }
        val resolvedLegacyMaterials = if (allLegacyMaterialIds.isNotEmpty()) {
            session.fetchLegacyMaterials(allLegacyMaterialIds.toList())
        } else {
            emptyMap()
        }

        val seenAssets = LinkedHashMap<UUID, OxpAssetAuditEntry>()
        val permittedLegacyMaterials = LinkedHashMap<UUID, LegacyMaterial>()

        fun auditTextureAsset(
            texId: UUID,
            primEligibility: ObjectPermissionsLogic.ExportEligibility,
            fallbackPrefix: String = "Texture",
        ): OxpAssetAuditEntry {
            val existing = seenAssets[texId]
            if (existing != null && existing.eligibility.allowed) {
                return existing
            }
            val invItem = inventoryByAssetId[texId to OxpArchiveCodec.ASSET_TYPE_TEXTURE]
            val elig = ObjectPermissionsLogic.evaluateReferencedAssetExportEligibility(
                primEligibility = primEligibility,
                matchingInventoryItem = invItem,
                agentId = agentId,
                gridPlatform = platform,
            )
            val audited = OxpAssetAuditEntry(
                assetId = texId,
                assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                label = invItem?.name?.takeIf { it.isNotBlank() } ?: "$fallbackPrefix ${texId.toString().take(8)}",
                eligibility = elig,
            )
            if (existing == null || elig.allowed) {
                seenAssets[texId] = audited
            }
            return seenAssets.getValue(texId)
        }

        // Pre-collect unique permitted PBR material IDs in deterministic prim/material order
        // so raw material fetches execute with bounded concurrency before populating seenAssets.
        val pbrMaterialsToFetch = LinkedHashSet<UUID>()
        if (session.state.value == ConnectionState.CONNECTED) {
            for (entry in primEntries) {
                for (matId in entry.prim.materialIds) {
                    if (isSentinelMaterialId(matId) || matId in pbrMaterialsToFetch) continue
                    val invItem = inventoryByAssetId[matId to OxpArchiveCodec.ASSET_TYPE_MATERIAL]
                    val elig = ObjectPermissionsLogic.evaluateReferencedAssetExportEligibility(
                        primEligibility = entry.eligibility,
                        matchingInventoryItem = invItem,
                        agentId = agentId,
                        gridPlatform = platform,
                    )
                    if (elig.allowed) {
                        val _ = pbrMaterialsToFetch.add(matId)
                    }
                }
            }
        }
        val fetchedPbrMaterialBytes: Map<UUID, ByteArray?> = if (pbrMaterialsToFetch.isNotEmpty()) {
            mapBoundedParallel(
                items = pbrMaterialsToFetch.toList(),
                maxConcurrency = assetBatchConcurrency,
            ) { _, matId ->
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    matId to null
                } else {
                    val matBytes = try {
                        session.fetchRawAssetBytes(matId, OxpArchiveCodec.ASSET_TYPE_MATERIAL)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    matId to matBytes
                }
            }.toMap()
        } else {
            emptyMap()
        }

        for (entry in primEntries) {
            val prim = entry.prim
            val textures = collectReferencedTextures(prim)
            for (texId in textures) {
                if (texId == Llsd.NIL_UUID) continue
                val _ = auditTextureAsset(texId, entry.eligibility)
            }
            session.scene.overridesFor(prim.localId)?.values?.forEach { override ->
                for (texId in override.textures) {
                    if (texId != null && !isUnfetchableTextureId(texId)) {
                        val _ = auditTextureAsset(
                            texId = texId,
                            primEligibility = entry.eligibility,
                            fallbackPrefix = "Material Texture",
                        )
                    }
                }
            }
            for (matId in prim.materialIds) {
                if (isSentinelMaterialId(matId)) continue
                val existing = seenAssets[matId]
                if (existing != null && existing.eligibility.allowed) continue
                val invItem = inventoryByAssetId[matId to OxpArchiveCodec.ASSET_TYPE_MATERIAL]
                val baseElig = ObjectPermissionsLogic.evaluateReferencedAssetExportEligibility(
                    primEligibility = entry.eligibility,
                    matchingInventoryItem = invItem,
                    agentId = agentId,
                    gridPlatform = platform,
                )
                val effectiveElig = if (!baseElig.allowed) {
                    baseElig
                } else {
                    val matBytes = fetchedPbrMaterialBytes[matId]
                    val parsedMaterial = matBytes?.takeIf { it.isNotEmpty() }?.let(::parseGltfMaterialForExport)
                    if (parsedMaterial == null) {
                        ObjectPermissionsLogic.ExportEligibility.denied(
                            ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA,
                        )
                    } else {
                        var firstDeniedReason: ObjectPermissionsLogic.ExportDenyReason? = null
                        for (embeddedTexId in collectMaterialEmbeddedTextureIds(parsedMaterial)) {
                            val texAudit = auditTextureAsset(
                                texId = embeddedTexId,
                                primEligibility = entry.eligibility,
                                fallbackPrefix = "Material Texture",
                            )
                            if (!texAudit.eligibility.allowed && firstDeniedReason == null) {
                                firstDeniedReason = texAudit.eligibility.denyReason
                                    ?: ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA
                            }
                        }
                        if (firstDeniedReason != null) {
                            ObjectPermissionsLogic.ExportEligibility.denied(firstDeniedReason)
                        } else {
                            baseElig
                        }
                    }
                }
                val audited = OxpAssetAuditEntry(
                    assetId = matId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                    label = invItem?.name?.takeIf { it.isNotBlank() } ?: "Material ${matId.toString().take(8)}",
                    eligibility = effectiveElig,
                )
                if (existing == null || effectiveElig.allowed) {
                    seenAssets[matId] = audited
                }
            }
            for (legacyMatId in collectReferencedLegacyMaterials(prim)) {
                val legacyMat = resolvedLegacyMaterials[legacyMatId]
                if (legacyMat == null) {
                    if (legacyMatId !in seenAssets) {
                        seenAssets[legacyMatId] = OxpAssetAuditEntry(
                            assetId = legacyMatId,
                            assetType = OxpArchiveCodec.ASSET_TYPE_MATERIAL,
                            label = "Legacy Material ${legacyMatId.toString().take(8)}",
                            eligibility = ObjectPermissionsLogic.ExportEligibility.denied(
                                ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA,
                            ),
                        )
                    }
                    continue
                }
                val normAllowed = legacyMat.normMap?.takeIf { !isUnfetchableTextureId(it) }?.let { normId ->
                    auditTextureAsset(normId, entry.eligibility, fallbackPrefix = "Normal Map").eligibility.allowed
                } ?: true
                val specAllowed = legacyMat.specMap?.takeIf { !isUnfetchableTextureId(it) }?.let { specId ->
                    auditTextureAsset(specId, entry.eligibility, fallbackPrefix = "Specular Map").eligibility.allowed
                } ?: true
                if (entry.eligibility.allowed && normAllowed && specAllowed) {
                    permittedLegacyMaterials[legacyMatId] = legacyMat
                }
            }
        }

        // Step 4: Optionally fetch task inventory and evaluate per-item export permissions.
        val contentEntries = ArrayList<OxpContentAuditEntry>()
        val inventoryLoadFailures = ArrayList<OxpTaskInventoryLoadFailure>()
        if (includeContents) {
            val eligibleInventoryPrims = primEntries.mapNotNull { entry ->
                if (!entry.eligibility.allowed) return@mapNotNull null
                val fullId = entry.prim.fullId ?: return@mapNotNull null
                entry to fullId
            }
            if (eligibleInventoryPrims.isNotEmpty()) {
                val invTotalSteps = eligibleInventoryPrims.size
                var invCompleted = 0
                var invLastStep = 0

                fun emitInventoryProgressLocked(activeLabel: String, forCompletion: Boolean = false) {
                    val rawStep = if (forCompletion) invCompleted else invCompleted + 1
                    val step = rawStep.coerceAtLeast(invLastStep).coerceIn(1, invTotalSteps)
                    invLastStep = step
                    onProgress(
                        OxpExportProgress(
                            phase = OxpExportPhase.FETCHING_INVENTORY,
                            currentStep = step,
                            totalSteps = invTotalSteps,
                            activeLabel = activeLabel,
                        ),
                    )
                }

                val inventoryResults = mapBoundedParallel(
                    items = eligibleInventoryPrims,
                    maxConcurrency = metadataBatchConcurrency,
                ) { _, (entry, fullId) ->
                    currentCoroutineContext().ensureActive()
                    synchronized(stateLock) {
                        emitInventoryProgressLocked(entry.name)
                    }
                    val fetchResult = loadTaskInventory(entry.prim.localId, fullId)
                    synchronized(stateLock) {
                        invCompleted++
                        emitInventoryProgressLocked(entry.name, forCompletion = true)
                    }
                    Triple(entry, fullId, fetchResult)
                }

                for ((entry, fullId, fetchResult) in inventoryResults) {
                    when (fetchResult) {
                        is TaskInventoryFetchResult.Loaded -> {
                            for (item in fetchResult.items) {
                                val itemInvMatch = item.assetId?.let { inventoryByAssetId[it to item.assetType] }
                                val elig = ObjectPermissionsLogic.evaluateTaskItemExportEligibility(
                                    item = item,
                                    parentObjectProperties = entry.properties,
                                    agentId = agentId,
                                    gridPlatform = platform,
                                    itemCreatorId = itemInvMatch?.creatorId,
                                )
                                contentEntries += OxpContentAuditEntry(
                                    primLocalId = entry.prim.localId,
                                    primFullId = fullId,
                                    primName = entry.name,
                                    item = item,
                                    eligibility = elig,
                                )
                            }
                        }

                        is TaskInventoryFetchResult.Failed -> {
                            inventoryLoadFailures += OxpTaskInventoryLoadFailure(
                                primLocalId = entry.prim.localId,
                                primFullId = fullId,
                                primName = entry.name,
                                reason = OxpTaskInventoryFailureReason.FAILED,
                                detail = fetchResult.reason,
                            )
                        }

                        TaskInventoryFetchResult.TimedOut -> {
                            inventoryLoadFailures += OxpTaskInventoryLoadFailure(
                                primLocalId = entry.prim.localId,
                                primFullId = fullId,
                                primName = entry.name,
                                reason = OxpTaskInventoryFailureReason.TIMED_OUT,
                            )
                        }
                    }
                }
            }
        }

        val rootName = primEntries.firstOrNull()?.name?.ifBlank { "Object" } ?: "Object"
        return OxpExportAuditReport(
            rootName = rootName,
            gridPlatform = platform,
            gridName = session.gridName,
            primEntries = primEntries,
            assetEntries = seenAssets.values.toList(),
            contentEntries = contentEntries,
            inventoryLoadFailures = inventoryLoadFailures,
            legacyMaterials = permittedLegacyMaterials,
        )
    }

    /**
     * Download permitted assets and contents for [audit] and write a compressed `.oxp` v2 archive
     * to [output]. Restricted prims, textures, materials, and inventory items are strictly excluded.
     */
    suspend fun exportLinkset(
        audit: OxpExportAuditReport,
        includeContents: Boolean,
        output: OutputStream,
        maxTotalExportBytes: Long = OxpArchiveCodec.MAX_TOTAL_UNCOMPRESSED_BYTES,
        maxEntryBytes: Long = OxpArchiveCodec.MAX_ENTRY_BYTES,
        onProgress: (OxpExportProgress) -> Unit = {},
    ): OxpExportOutcome {
        require(maxTotalExportBytes > 0L) { "maxTotalExportBytes must be positive, got $maxTotalExportBytes" }
        require(maxEntryBytes > 0L) { "maxEntryBytes must be positive, got $maxEntryBytes" }
        if (!audit.canExportAnything) {
            return OxpExportOutcome.Blocked(audit)
        }

        val permittedAssets = audit.permittedAssets
        val permittedContents = if (includeContents) audit.permittedContents else emptyList()
        val totalDownloads = permittedAssets.size + permittedContents.size
        val totalSteps = totalDownloads + 1
        val stateLock = Any()
        var attemptedCount = 0
        var lastReportedStep = 0
        var downloadedCount = 0
        var accumulatedBytes = 0L
        val reservedSizeByAssetId = HashMap<UUID, Long>()
        var failedAssetsCount = 0
        var failedContentsCount = 0
        var rlvaSkippedAssetsCount = 0
        var rlvaSkippedContentsCount = 0
        val rlvaSkippedAssetIds = HashSet<UUID>()

        fun emitDownloadProgressLocked(activeLabel: String, forCompletion: Boolean = false) {
            val rawStep = if (forCompletion) attemptedCount else attemptedCount + 1
            val step = rawStep.coerceAtLeast(lastReportedStep).coerceIn(1, totalSteps)
            lastReportedStep = step
            onProgress(
                OxpExportProgress(
                    phase = OxpExportPhase.DOWNLOADING_ASSETS,
                    currentStep = step,
                    totalSteps = totalSteps,
                    activeLabel = activeLabel,
                    downloadedAssetsCount = downloadedCount,
                    totalAssetsCount = totalDownloads,
                ),
            )
        }

        return try {
            val bundledAssets = LinkedHashMap<UUID, OxpBundledAsset>()
            val contentsByPrimLocalId = LinkedHashMap<Long, MutableList<OxpInventoryItem>>()

            session.withExportNoticeDeduplication {
                // Download permitted textures & PBR materials with bounded concurrency, then commit in deterministic order.
                if (permittedAssets.isNotEmpty()) {
                    val downloadedAssets = mapBoundedParallel(
                        items = permittedAssets,
                        maxConcurrency = assetBatchConcurrency,
                    ) { _, assetEntry ->
                        currentCoroutineContext().ensureActive()
                        if (session.state.value != ConnectionState.CONNECTED) {
                            throw PhaseDisconnectedException(
                                "Disconnected while downloading ${assetEntry.label}",
                            )
                        }
                        synchronized(stateLock) {
                            emitDownloadProgressLocked(assetEntry.label)
                        }
                        val bytes = try {
                            if (assetEntry.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE) {
                                session.fetchRawTextureBytes(assetEntry.assetId)
                            } else {
                                session.fetchRawAssetBytes(assetEntry.assetId, assetEntry.assetType)
                            }
                        } catch (_: RlvaViewRestrictedException) {
                            synchronized(stateLock) {
                                rlvaSkippedAssetsCount++
                                val _ = rlvaSkippedAssetIds.add(assetEntry.assetId)
                                attemptedCount++
                                emitDownloadProgressLocked(assetEntry.label, forCompletion = true)
                            }
                            return@mapBoundedParallel null
                        }
                        if (bytes != null && bytes.isNotEmpty()) {
                            val entrySize = bytes.size.toLong()
                            if (entrySize > maxEntryBytes) {
                                throw PhaseLimitExceededException(
                                    accumulatedBytes = entrySize,
                                    maxBytes = maxEntryBytes,
                                    assetLabel = assetEntry.label,
                                    isEntryLimit = true,
                                )
                            }
                            synchronized(stateLock) {
                                val previousSize = reservedSizeByAssetId[assetEntry.assetId] ?: 0L
                                val nextTotalBytes = accumulatedBytes - previousSize + entrySize
                                if (nextTotalBytes > maxTotalExportBytes) {
                                    throw PhaseLimitExceededException(
                                        accumulatedBytes = nextTotalBytes,
                                        maxBytes = maxTotalExportBytes,
                                        assetLabel = assetEntry.label,
                                        isEntryLimit = false,
                                    )
                                }
                                accumulatedBytes = nextTotalBytes
                                reservedSizeByAssetId[assetEntry.assetId] = entrySize
                                downloadedCount++
                                attemptedCount++
                                emitDownloadProgressLocked(assetEntry.label, forCompletion = true)
                            }
                            OxpBundledAsset(
                                assetId = assetEntry.assetId,
                                assetType = assetEntry.assetType,
                                name = assetEntry.label,
                                extension = OxpArchiveCodec.defaultExtensionForAssetType(assetEntry.assetType),
                                bytes = bytes,
                            )
                        } else {
                            if (session.state.value != ConnectionState.CONNECTED) {
                                throw PhaseDisconnectedException(
                                    "Disconnected while downloading ${assetEntry.label}",
                                )
                            }
                            synchronized(stateLock) {
                                failedAssetsCount++
                                attemptedCount++
                                emitDownloadProgressLocked(assetEntry.label, forCompletion = true)
                            }
                            null
                        }
                    }
                    for (bundled in downloadedAssets) {
                        if (bundled != null) {
                            bundledAssets[bundled.assetId] = bundled
                        }
                    }
                }

                // Download permitted task inventory payloads with bounded concurrency and group by prim in deterministic order.
                if (permittedContents.isNotEmpty()) {
                    val downloadedContents = mapBoundedParallel(
                        items = permittedContents,
                        maxConcurrency = assetBatchConcurrency,
                    ) { _, contentEntry ->
                        currentCoroutineContext().ensureActive()
                        if (session.state.value != ConnectionState.CONNECTED) {
                            throw PhaseDisconnectedException(
                                "Disconnected while downloading ${contentEntry.item.name}",
                            )
                        }
                        val item = contentEntry.item
                        synchronized(stateLock) {
                            emitDownloadProgressLocked(item.name)
                        }
                        // A sentinel asset id names no asset: bundle the
                        // task-fetched payload under the item id, never under
                        // the sentinel.
                        val effectiveAssetId =
                            item.assetId?.takeUnless { isSentinelMaterialId(it) } ?: item.itemId
                        when (val fetchResult = fetchContentBytes(contentEntry)) {
                            is ContentFetchResult.Bytes -> {
                                val bytes = fetchResult.data
                                val entrySize = bytes.size.toLong()
                                if (entrySize > maxEntryBytes) {
                                    throw PhaseLimitExceededException(
                                        accumulatedBytes = entrySize,
                                        maxBytes = maxEntryBytes,
                                        assetLabel = item.name,
                                        isEntryLimit = true,
                                    )
                                }
                                synchronized(stateLock) {
                                    val previousSize = reservedSizeByAssetId[effectiveAssetId] ?: 0L
                                    val nextTotalBytes = accumulatedBytes - previousSize + entrySize
                                    if (nextTotalBytes > maxTotalExportBytes) {
                                        throw PhaseLimitExceededException(
                                            accumulatedBytes = nextTotalBytes,
                                            maxBytes = maxTotalExportBytes,
                                            assetLabel = item.name,
                                            isEntryLimit = false,
                                        )
                                    }
                                    accumulatedBytes = nextTotalBytes
                                    reservedSizeByAssetId[effectiveAssetId] = entrySize
                                    downloadedCount++
                                    attemptedCount++
                                    emitDownloadProgressLocked(item.name, forCompletion = true)
                                }
                                DownloadedContentOutcome(
                                    primLocalId = contentEntry.primLocalId,
                                    effectiveAssetId = effectiveAssetId,
                                    bundledAsset = OxpBundledAsset(
                                        assetId = effectiveAssetId,
                                        assetType = item.assetType,
                                        name = item.name,
                                        extension = OxpArchiveCodec.defaultExtensionForAssetType(item.assetType),
                                        bytes = bytes,
                                    ),
                                    inventoryItem = OxpInventoryItem(
                                        itemId = item.itemId,
                                        assetId = effectiveAssetId,
                                        name = item.name,
                                        description = item.description,
                                        assetType = item.assetType,
                                        invType = item.invType,
                                        flags = item.flags,
                                        permissions = OxpPermissionsMetadata(
                                            ownerId = item.ownerId ?: Llsd.NIL_UUID,
                                            groupId = item.groupId ?: Llsd.NIL_UUID,
                                            baseMask = item.baseMask,
                                            ownerMask = item.ownerMask,
                                            groupMask = item.groupMask,
                                            everyoneMask = item.everyoneMask,
                                            nextOwnerMask = item.nextOwnerMask,
                                        ),
                                    ),
                                )
                            }

                            is ContentFetchResult.RlvaRestricted -> {
                                synchronized(stateLock) {
                                    rlvaSkippedContentsCount++
                                    attemptedCount++
                                    emitDownloadProgressLocked(item.name, forCompletion = true)
                                }
                                null
                            }

                            ContentFetchResult.Missing -> {
                                if (session.state.value != ConnectionState.CONNECTED) {
                                    throw PhaseDisconnectedException(
                                        "Disconnected while downloading ${item.name}",
                                    )
                                }
                                synchronized(stateLock) {
                                    failedContentsCount++
                                    attemptedCount++
                                    emitDownloadProgressLocked(item.name, forCompletion = true)
                                }
                                null
                            }
                        }
                    }
                    for (downloaded in downloadedContents) {
                        if (downloaded != null) {
                            bundledAssets[downloaded.effectiveAssetId] = downloaded.bundledAsset
                            contentsByPrimLocalId.getOrPut(downloaded.primLocalId) { ArrayList() } += downloaded.inventoryItem
                        }
                    }
                }
            }

            if (failedAssetsCount > 0 || failedContentsCount > 0) {
                return OxpExportOutcome.Failed(
                    downloadedAssetsCount = downloadedCount,
                    totalAssetsCount = totalDownloads,
                    cause = IOException(
                        "Failed to download $failedAssetsCount asset(s) and $failedContentsCount content item(s)",
                    ),
                    failedAssetsCount = failedAssetsCount,
                    failedContentsCount = failedContentsCount,
                )
            }

            // Build sanitized OxpPrim list containing ONLY permitted prims, permitted texture/material UUIDs, and permitted contents.
            val permittedAssetIds = audit.permittedAssets.map { it.assetId }.toHashSet()
            val _ = permittedAssetIds.removeAll(rlvaSkippedAssetIds)
            val permittedPbrMaterialIds = audit.permittedAssets
                .asSequence()
                .filter { it.assetType == OxpArchiveCodec.ASSET_TYPE_MATERIAL && !isSentinelMaterialId(it.assetId) }
                .map { it.assetId }
                .toHashSet()
            val permittedLegacyMaterialIds = audit.legacyMaterials.keys
            val primsByLocalId = audit.primEntries.associate { it.prim.localId to it.prim }
            val auditedRootPrim = audit.primEntries.firstOrNull { it.isRoot }?.prim
                ?: audit.primEntries.firstOrNull()?.prim
            val rootWorldTransform = auditedRootPrim?.let { root ->
                session.scene.worldTransform(root)?.let { (pos, rot) -> pos to rot.normalized() }
                    ?: (root.position to root.rotation.normalized())
            }
            val oxpPrims = audit.permittedPrims.mapIndexed { idx, entry ->
                val prim = entry.prim
                val props = entry.properties
                val (worldPosition, worldRotation) = resolveRegionTransform(
                    prim = prim,
                    primsByLocalId = primsByLocalId,
                    auditedRootPrim = auditedRootPrim,
                    rootWorldTransform = rootWorldTransform,
                )
                val sanitizedTextures = prim.textures?.let { te ->
                    sanitizeTextureEntryForExport(te, permittedAssetIds, permittedLegacyMaterialIds)
                }
                val sanitizedMaterials = prim.materialIds.map { matId ->
                    if (matId in permittedPbrMaterialIds) matId else Llsd.NIL_UUID
                }
                val sanitizedLightImage = prim.lightImage?.let { li ->
                    if (li.texture in permittedAssetIds) li else li.copy(texture = Llsd.NIL_UUID)
                }
                val flags = StudioPlanFlags(
                    usePhysics = (prim.updateFlags and FLAG_USE_PHYSICS) != 0L,
                    isTemporary = (prim.updateFlags and FLAG_TEMPORARY) != 0L,
                    isPhantom = (prim.updateFlags and FLAG_PHANTOM) != 0L,
                    castShadows = (prim.updateFlags and FLAG_CAST_SHADOWS) != 0L,
                )
                OxpPrim(
                    linkNumber = idx + 1,
                    isRoot = idx == 0,
                    name = entry.name,
                    description = props?.description.orEmpty(),
                    pcode = prim.pcode,
                    clickAction = prim.clickAction,
                    position = worldPosition,
                    rotation = worldRotation,
                    scale = prim.scale,
                    params = prim.params,
                    flags = flags,
                    sculpt = prim.sculpt?.takeIf { it.kind != SculptKind.MESH && it.assetId in permittedAssetIds },
                    flexible = prim.flexible,
                    light = prim.light,
                    lightImage = sanitizedLightImage,
                    particles = prim.particles,
                    physics = prim.physicsData,
                    textures = sanitizedTextures,
                    pbrMaterialIds = sanitizedMaterials,
                    permissions = OxpPermissionsMetadata(
                        creatorId = props?.creatorId ?: Llsd.NIL_UUID,
                        ownerId = props?.ownerId ?: Llsd.NIL_UUID,
                        groupId = props?.groupId ?: Llsd.NIL_UUID,
                        baseMask = props?.baseMask ?: ObjectPermissionsLogic.PERM_ALL,
                        ownerMask = props?.ownerMask ?: ObjectPermissionsLogic.PERM_ALL,
                        groupMask = props?.groupMask ?: 0L,
                        everyoneMask = props?.everyoneMask ?: 0L,
                        nextOwnerMask = props?.nextOwnerMask ?: ObjectPermissionsLogic.PERM_ALL,
                    ),
                    contents = contentsByPrimLocalId[prim.localId].orEmpty(),
                    hoverText = prim.text,
                    hoverTextColor = if (!prim.text.isNullOrEmpty()) prim.textColor else null,
                )
            }

            currentCoroutineContext().ensureActive()
            onProgress(
                OxpExportProgress(
                    phase = OxpExportPhase.WRITING_ARCHIVE,
                    currentStep = totalSteps,
                    totalSteps = totalSteps,
                    activeLabel = audit.rootName,
                    downloadedAssetsCount = downloadedCount,
                    totalAssetsCount = totalDownloads,
                ),
            )

            val archive = OxpArchive(
                formatVersion = OxpArchiveCodec.OXP_FORMAT_VERSION,
                name = audit.rootName,
                description = audit.permittedPrims.firstOrNull()?.properties?.description.orEmpty(),
                author = session.selfId?.toString().orEmpty(),
                gridName = audit.gridName,
                creationDateIso = Instant.now().toString(),
                linkset = oxpPrims,
                assets = bundledAssets,
                legacyMaterials = audit.legacyMaterials,
                coordinateSpace = OxpArchiveCodec.COORDINATE_SPACE_REGION,
            )
            val writeResult = OxpArchiveCodec.write(archive, output)
            OxpExportOutcome.Completed(
                writeResult = writeResult,
                skippedAssetsCount = audit.blockedAssets.size + rlvaSkippedAssetsCount,
                skippedContentsCount = if (includeContents) audit.blockedContents.size + rlvaSkippedContentsCount else 0,
            )
        } catch (e: PhaseDisconnectedException) {
            val snapshotDownloaded = synchronized(stateLock) { downloadedCount }
            OxpExportOutcome.Interrupted(
                downloadedAssetsCount = snapshotDownloaded,
                totalAssetsCount = totalDownloads,
                reason = e.reason,
            )
        } catch (e: PhaseLimitExceededException) {
            val snapshotDownloaded = synchronized(stateLock) { downloadedCount }
            OxpExportOutcome.LimitExceeded(
                downloadedAssetsCount = snapshotDownloaded,
                totalAssetsCount = totalDownloads,
                accumulatedBytes = e.accumulatedBytes,
                maxBytes = e.maxBytes,
                assetLabel = e.assetLabel,
                isEntryLimit = e.isEntryLimit,
            )
        } catch (_: CancellationException) {
            val snapshotDownloaded = synchronized(stateLock) { downloadedCount }
            OxpExportOutcome.Cancelled(
                downloadedAssetsCount = snapshotDownloaded,
                totalAssetsCount = totalDownloads,
            )
        } catch (e: Exception) {
            val snapshotDownloaded = synchronized(stateLock) { downloadedCount }
            if (session.state.value != ConnectionState.CONNECTED) {
                OxpExportOutcome.Interrupted(
                    downloadedAssetsCount = snapshotDownloaded,
                    totalAssetsCount = totalDownloads,
                    reason = e.message ?: "Connection lost",
                )
            } else {
                OxpExportOutcome.Failed(
                    downloadedAssetsCount = snapshotDownloaded,
                    totalAssetsCount = totalDownloads,
                    cause = e,
                )
            }
        }
    }

    private sealed interface ContentFetchResult {
        data class Bytes(val data: ByteArray) : ContentFetchResult
        data class RlvaRestricted(val reason: SessionNoticeReason) : ContentFetchResult
        data object Missing : ContentFetchResult
    }

    private suspend fun fetchContentBytes(entry: OxpContentAuditEntry): ContentFetchResult {
        val item = entry.item
        val taskId = entry.primFullId
        // A sentinel asset id is masked, not readable: route through the
        // task transfer (identified by task + item) like a null/masked
        // asset id, for every content type -- not just scripts/notecards.
        // A sentinel task or item id can never be transferred, so only a
        // readable asset id may still be raw-fetched then.
        val rawAssetId = item.assetId
        val assetMasked = rawAssetId == null || isSentinelMaterialId(rawAssetId)
        val taskReadable = taskId != null &&
            !isSentinelMaterialId(taskId) &&
            !isSentinelMaterialId(item.itemId)
        if (taskId != null && taskReadable && (assetMasked || item.isScript || item.isNotecard)) {
            val taskBytes = try {
                session.fetchTaskAssetBytes(
                    taskId = taskId,
                    itemId = item.itemId,
                    assetType = item.assetType,
                    ownerId = item.ownerId,
                    assetId = item.assetId,
                )
            } catch (e: RlvaViewRestrictedException) {
                return ContentFetchResult.RlvaRestricted(e.reason)
            }
            taskBytes?.takeIf { it.isNotEmpty() }?.let { return ContentFetchResult.Bytes(it) }
        }
        val assetId = item.assetId?.takeUnless { isSentinelMaterialId(it) } ?: return ContentFetchResult.Missing
        val rawBytes = try {
            session.fetchRawAssetBytes(assetId, item.assetType)
        } catch (e: RlvaViewRestrictedException) {
            return ContentFetchResult.RlvaRestricted(e.reason)
        }
        return if (rawBytes != null && rawBytes.isNotEmpty()) {
            ContentFetchResult.Bytes(rawBytes)
        } else {
            ContentFetchResult.Missing
        }
    }

    private suspend fun awaitObjectProperties(fullId: UUID): ObjectInspectInfo? {
        session.objectProperties.value[fullId]?.let { return it }
        return try {
            withTimeout(metadataTimeoutMs) {
                session.objectProperties.first { fullId in it }[fullId]
            }
        } catch (_: TimeoutCancellationException) {
            session.objectProperties.value[fullId]
        }
    }

    private sealed interface TaskInventoryFetchResult {
        data class Loaded(val items: List<TaskInventoryItem>) : TaskInventoryFetchResult
        data class Failed(val reason: String) : TaskInventoryFetchResult
        data object TimedOut : TaskInventoryFetchResult
    }

    private suspend fun loadTaskInventory(localId: Long, fullId: UUID): TaskInventoryFetchResult {
        val existingState = session.taskInventoryStates.value[fullId]
        if (existingState is TaskInventoryLoadState.Loaded) {
            return TaskInventoryFetchResult.Loaded(existingState.items)
        }
        if (existingState !is TaskInventoryLoadState.Failed) {
            val cached = session.taskInventories.value[fullId]
            if (cached != null) {
                return TaskInventoryFetchResult.Loaded(cached)
            }
        }
        if (session.state.value != ConnectionState.CONNECTED) {
            return TaskInventoryFetchResult.Failed("Disconnected")
        }
        session.requestTaskInventory(localId)
        return try {
            withTimeout(metadataTimeoutMs) {
                val state = session.taskInventoryStates.first { map ->
                    val s = map[fullId]
                    s is TaskInventoryLoadState.Loaded || s is TaskInventoryLoadState.Failed
                }[fullId]
                when (state) {
                    is TaskInventoryLoadState.Loaded -> TaskInventoryFetchResult.Loaded(state.items)
                    is TaskInventoryLoadState.Failed -> TaskInventoryFetchResult.Failed(state.reason)
                    else -> TaskInventoryFetchResult.Failed("Task inventory unavailable")
                }
            }
        } catch (_: TimeoutCancellationException) {
            TaskInventoryFetchResult.TimedOut
        }
    }

    private fun resolveRegionTransform(
        prim: SimObject,
        primsByLocalId: Map<Long, SimObject>,
        auditedRootPrim: SimObject?,
        rootWorldTransform: Pair<Vec3, Quat>?,
    ): Pair<Vec3, Quat> {
        session.scene.worldTransform(prim)?.let { (pos, rot) ->
            return pos to rot.normalized()
        }
        var pos = prim.position
        var rot = prim.rotation
        var cur = prim
        var depth = 0
        while (cur.parentId != 0L && depth < 8) {
            val parent = primsByLocalId[cur.parentId] ?: break
            pos = parent.position + parent.rotation.rotate(pos)
            rot = parent.rotation * rot
            cur = parent
            depth++
        }
        if (cur.parentId != 0L &&
            auditedRootPrim != null &&
            cur.localId != auditedRootPrim.localId &&
            rootWorldTransform != null
        ) {
            val (rootPos, rootRot) = rootWorldTransform
            pos = rootPos + rootRot.rotate(pos)
            rot = rootRot * rot
        }
        return pos to rot.normalized()
    }

    private fun parseGltfMaterialForExport(bytes: ByteArray): GltfMaterial? = try {
        GltfMaterial.parseAsset(bytes)
    } catch (_: Exception) {
        try {
            GltfMaterial.parseGltf(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    private fun collectMaterialEmbeddedTextureIds(material: GltfMaterial): List<UUID> {
        val out = LinkedHashSet<UUID>()
        for (texId in material.textures.values) {
            if (!isUnfetchableTextureId(texId)) {
                val _ = out.add(texId)
            }
        }
        material.specularTextureId?.takeIf { !isUnfetchableTextureId(it) }?.let { val _ = out.add(it) }
        material.specularColorTextureId?.takeIf { !isUnfetchableTextureId(it) }?.let { val _ = out.add(it) }
        material.transmissionTextureId?.takeIf { !isUnfetchableTextureId(it) }?.let { val _ = out.add(it) }
        material.thicknessTextureId?.takeIf { !isUnfetchableTextureId(it) }?.let { val _ = out.add(it) }
        return out.toList()
    }

    private fun collectReferencedTextures(prim: SimObject): List<UUID> {
        val out = LinkedHashSet<UUID>()
        prim.textures?.let { te ->
            if (!isUnfetchableTextureId(te.default.textureId)) out += te.default.textureId
            for (faceIdx in te.explicitFaces) {
                val tex = te.face(faceIdx).textureId
                if (!isUnfetchableTextureId(tex)) out += tex
            }
        }
        prim.lightImage?.texture?.takeIf { !isUnfetchableTextureId(it) }?.let { out += it }
        prim.sculpt?.takeIf { it.kind == SculptKind.SCULPT && !isUnfetchableTextureId(it.assetId) }?.let { out += it.assetId }
        return out.toList()
    }

    private fun collectReferencedLegacyMaterials(prim: SimObject): List<UUID> {
        val out = LinkedHashSet<UUID>()
        prim.textures?.let { te ->
            if (!isSentinelMaterialId(te.default.materialId)) out += te.default.materialId
            for (faceIdx in te.explicitFaces) {
                val matId = te.face(faceIdx).materialId
                if (!isSentinelMaterialId(matId)) out += matId
            }
        }
        return out.toList()
    }

    private fun sanitizeTextureEntryForExport(
        entry: TextureEntry,
        permittedAssetIds: Set<UUID>,
        permittedLegacyMaterialIds: Set<UUID>,
    ): TextureEntry {
        val defaultTex = if (entry.default.textureId in permittedAssetIds) {
            entry.default.textureId
        } else {
            FaceAppearance.BLANK_ID
        }
        val defaultMat = if (entry.default.materialId in permittedLegacyMaterialIds) {
            entry.default.materialId
        } else {
            FaceAppearance.NULL_ID
        }
        val sanitizedDefault = if (defaultTex != entry.default.textureId || defaultMat != entry.default.materialId) {
            entry.default.copy(textureId = defaultTex, materialId = defaultMat)
        } else {
            entry.default
        }
        val sanitizedFaces = HashMap<Int, FaceAppearance>(entry.explicitFaces.size)
        for (faceIdx in entry.explicitFaces) {
            val face = entry.face(faceIdx)
            val safeTex = if (face.textureId in permittedAssetIds) {
                face.textureId
            } else {
                FaceAppearance.BLANK_ID
            }
            val safeMat = if (face.materialId in permittedLegacyMaterialIds) {
                face.materialId
            } else {
                FaceAppearance.NULL_ID
            }
            sanitizedFaces[faceIdx] = if (safeTex != face.textureId || safeMat != face.materialId) {
                face.copy(textureId = safeTex, materialId = safeMat)
            } else {
                face
            }
        }
        return TextureEntry(default = sanitizedDefault, faces = sanitizedFaces)
    }

    private fun indexInventoryByAssetId(state: InventoryState): Map<Pair<UUID, Int>, InventoryItem> {
        val map = HashMap<Pair<UUID, Int>, InventoryItem>()
        for (folderItems in state.items.values) {
            for (item in folderItems) {
                val assetId = item.assetId ?: continue
                // Only real texture records may establish ownership for blank/invisible.
                // Other masked asset IDs cannot prove creator ownership, and a
                // wrong-type inventory record cannot authorize a referenced asset.
                val unavailable = if (item.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE) {
                    isUnfetchableTextureId(assetId)
                } else {
                    isSentinelMaterialId(assetId)
                }
                val key = assetId to item.assetType
                if (!unavailable && key !in map) {
                    map[key] = item
                }
            }
        }
        return map
    }

    companion object {
        const val DEFAULT_METADATA_TIMEOUT_MS: Long = 3_000L
        const val DEFAULT_METADATA_BATCH_CONCURRENCY: Int = DEFAULT_ASSET_BATCH_CONCURRENCY
        private const val FLAG_USE_PHYSICS: Long = 0x00000001L
        private const val FLAG_PHANTOM: Long = 0x00000400L
        private const val FLAG_TEMPORARY: Long = 0x00000010L
        private const val FLAG_CAST_SHADOWS: Long = 0x00800000L
    }
}

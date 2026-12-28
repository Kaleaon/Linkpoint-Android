package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.applyLocalMeshOverride
import app.linkpoint.core.clearLocalMeshBindings
import app.linkpoint.core.clearLocalMeshOverride
import app.linkpoint.core.clearLocalMeshes
import app.linkpoint.core.reloadLocalMesh
import app.linkpoint.core.removeLocalMesh
import app.linkpoint.core.rezLocalMeshPlaceholder
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.LocalMeshBudgetExceededException
import app.linkpoint.core.scene.LocalMeshEntry
import app.linkpoint.core.scene.LocalMeshObjectRestore
import app.linkpoint.core.scene.LocalMeshRegistry
import app.linkpoint.core.scene.MeshLodLevelOption
import app.linkpoint.core.scene.MeshLodSourceMode
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.core.trimLocalMeshes
import java.util.UUID

/**
 * Cohesive domain controller for session-scoped Local Meshes, delegated from [ViewerHost] to keep
 * `ViewerHost.kt` under its file-size ceiling.
 */
class ViewerHostLocalMeshController(
    private val host: ViewerHost,
) {
    /**
     * Parse, encode (all 4 LOD tiers + real Collada/glTF skinning weights when present), decode,
     * and register a client-only Local Mesh entry in the active session registry.
     */
    fun registerLocalMesh(
        displayName: String,
        sourceBytes: ByteArray,
        sourceFileName: String,
        sourceUriString: String? = null,
        customLodSources: Map<MeshLodTier, Pair<String, ByteArray>> = emptyMap(),
        lastModifiedMs: Long? = null,
    ): LocalMeshEntry {
        val activeMaxBytes = host.session.localMeshes.maxTotalBytes
        if (sourceBytes.size.toLong() > activeMaxBytes) {
            throw LocalMeshBudgetExceededException(activeMaxBytes, "Local mesh source exceeds resident mesh budget")
        }
        for ((_, pair) in customLodSources) {
            if (pair.second.size.toLong() > activeMaxBytes) {
                throw LocalMeshBudgetExceededException(activeMaxBytes, "Local mesh LOD source exceeds resident mesh budget")
            }
        }
        val parsed = MeshUploadEncoder.parseModel(sourceBytes, sourceFileName)
        MeshUploadEncoder.validateModelGeometry(parsed, label = displayName)
        val options = buildUploadOptions(parsed, customLodSources)
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(parsed, options)
        val maxInflatedBytes = AssetStreamingTier.fromDeviceTier(host.deviceTier).meshMaxInflatedBytes
        val decodedLods = MeshUploadEncoder.decodeAllLods(
            llMeshBytes = encoded.llMeshBytes,
            maxInflatedBytes = maxInflatedBytes,
            maxTotalDecodedBytes = activeMaxBytes,
        )
        val lodTriCounts = mapOf(
            MeshLodTier.HIGH to encoded.highTriangles,
            MeshLodTier.MEDIUM to encoded.mediumTriangles,
            MeshLodTier.LOW to encoded.lowTriangles,
            MeshLodTier.LOWEST to encoded.lowestTriangles,
        )
        val uriByIdBefore = snapshotActiveSourceUris()
        val (entry, evictedIds) = host.session.localMeshes.register(
            displayName = displayName,
            sourceFileName = sourceFileName,
            sourceBytes = sourceBytes,
            decodedLods = decodedLods,
            lodTriangleCounts = lodTriCounts,
            lodCustomFileNames = customLodSources.mapValues { it.value.first },
            uploadOptions = options,
            isRigged = parsed.isRigged,
            jointCount = parsed.skin?.jointNames?.size ?: 0,
            unknownJointCount = parsed.skin?.unknownJoints?.size ?: 0,
            boundsSize = encoded.boundsSize,
            sourceUri = sourceUriString,
            lastModifiedMs = lastModifiedMs,
        )
        if (evictedIds.isNotEmpty()) {
            evictLocalMeshIds(evictedIds)
            releaseEvictedSourceUris(evictedIds, uriByIdBefore)
        }
        return entry
    }

    /**
     * Re-parse and hot-reload an existing Local Mesh entry in place while preserving its synthetic
     * UUID and live object/attachment bindings, then evict stale static and rigged GPU geometry
     * caches so bound objects immediately rebuild.
     */
    fun reloadLocalMesh(
        localMeshId: UUID,
        sourceBytes: ByteArray? = null,
        customLodSources: Map<MeshLodTier, Pair<String, ByteArray>>? = null,
        lastModifiedMs: Long? = null,
        sourceFileName: String? = null,
        sourceUri: String? = null,
        expectedContentVersion: Long? = null,
    ): LocalMeshEntry? {
        val activeMaxBytes = host.session.localMeshes.maxTotalBytes
        if (sourceBytes != null && sourceBytes.size.toLong() > activeMaxBytes) {
            throw LocalMeshBudgetExceededException(activeMaxBytes, "Local mesh source exceeds resident mesh budget")
        }
        if (customLodSources != null) {
            for ((_, pair) in customLodSources) {
                if (pair.second.size.toLong() > activeMaxBytes) {
                    throw LocalMeshBudgetExceededException(activeMaxBytes, "Local mesh LOD source exceeds resident mesh budget")
                }
            }
        }
        val parsedCustomLods = customLodSources?.mapValues { (_, pair) ->
            pair.first to MeshUploadEncoder.parseModel(pair.second, pair.first)
        }
        val uriByIdBefore = snapshotActiveSourceUris()
        val previousSourceUri = uriByIdBefore[localMeshId]
        val result = host.session.reloadLocalMesh(
            localMeshId = localMeshId,
            sourceBytes = sourceBytes,
            customLodModels = parsedCustomLods,
            lastModifiedMs = lastModifiedMs,
            sourceFileName = sourceFileName,
            sourceUri = sourceUri,
            expectedContentVersion = expectedContentVersion,
        ) ?: return null
        val (updated, evictedIds) = result
        val toEvict = if (evictedIds.isEmpty()) {
            listOf(updated.id)
        } else {
            ArrayList<UUID>(evictedIds.size + 1).apply {
                val _ = add(updated.id)
                val _ = addAll(evictedIds)
            }
        }
        evictLocalMeshIds(toEvict)
        if (evictedIds.isNotEmpty()) {
            releaseEvictedSourceUris(evictedIds, uriByIdBefore)
        }
        if (previousSourceUri != null && previousSourceUri != updated.sourceUri) {
            val _ = host.safUriGrantReleaser.releaseIfUnreferenced(previousSourceUri)
        }
        return updated
    }

    /**
     * Assign a custom `.dae`/`.gltf`/`.glb` file to a specific [MeshLodTier] slot of [localMeshId]
     * and immediately hot-reload the entry + GPU caches.
     */
    fun assignLocalMeshLod(
        localMeshId: UUID,
        tier: MeshLodTier,
        lodFileName: String,
        lodBytes: ByteArray,
        lodUri: String? = null,
    ): LocalMeshEntry? {
        val nextSourceBytes = if (tier == MeshLodTier.HIGH) lodBytes else null
        return reloadLocalMesh(
            localMeshId = localMeshId,
            sourceBytes = nextSourceBytes,
            sourceFileName = lodFileName.takeIf { tier == MeshLodTier.HIGH },
            sourceUri = lodUri.takeIf { tier == MeshLodTier.HIGH },
            customLodSources = mapOf(tier to (lodFileName to lodBytes)),
        )
    }

    /** Apply [localMeshId] as a client-only mesh override on prim or worn attachment [localId]. */
    fun applyLocalMeshOverride(
        localId: Long,
        localMeshId: UUID,
    ): Boolean {
        val applied = host.session.applyLocalMeshOverride(localId, localMeshId)
        if (applied) {
            evictLocalMeshIds(listOf(localMeshId))
        }
        return applied
    }

    /** Restore original server mesh/prim shape on [localId] (or delete local placeholder). */
    fun clearLocalMeshOverride(localId: Long): Boolean = host.session.clearLocalMeshOverride(localId)

    /** Rez a client-only local mesh placeholder in front of the avatar. */
    fun rezLocalMeshPlaceholder(localMeshId: UUID): Long? = host.session.rezLocalMeshPlaceholder(localMeshId)

    /** Remove [localMeshId], restore all bound objects locally, and evict its GPU buffers. */
    fun removeLocalMesh(localMeshId: UUID): List<LocalMeshObjectRestore> {
        val restores = host.session.removeLocalMesh(localMeshId)
        evictLocalMeshIds(listOf(localMeshId))
        return restores
    }

    /** Release any unreferenced SAF read grant for a removed local mesh once undo is committed. */
    fun finalizeLocalMeshRemoval(sourceUri: String?) {
        val _ = host.safUriGrantReleaser.releaseIfUnreferenced(sourceUri)
    }

    /** Undo removal of a Local Mesh entry by re-registering and re-applying its prior bindings. */
    fun undoRemoveLocalMesh(
        previousEntry: LocalMeshEntry,
        restores: List<LocalMeshObjectRestore>,
    ): LocalMeshEntry {
        val uriByIdBefore = snapshotActiveSourceUris()
        val (restored, evictedIds) = host.session.localMeshes.register(
            displayName = previousEntry.displayName,
            sourceFileName = previousEntry.sourceFileName,
            sourceBytes = previousEntry.sourceBytes,
            decodedLods = previousEntry.decodedLods,
            lodTriangleCounts = previousEntry.lodTriangleCounts,
            lodCustomFileNames = previousEntry.lodCustomFileNames,
            uploadOptions = previousEntry.uploadOptions,
            isRigged = previousEntry.isRigged,
            jointCount = previousEntry.jointCount,
            unknownJointCount = previousEntry.unknownJointCount,
            boundsSize = previousEntry.boundsSize,
            sourceUri = previousEntry.sourceUri,
            lastModifiedMs = previousEntry.lastModifiedMs,
        )
        if (evictedIds.isNotEmpty()) {
            evictLocalMeshIds(evictedIds)
            releaseEvictedSourceUris(evictedIds, uriByIdBefore)
        }
        for (restore in restores) {
            if (restore.isPlaceholder) {
                val _ = rezLocalMeshPlaceholder(restored.id)
            } else {
                val _ = applyLocalMeshOverride(restore.localId, restored.id)
            }
        }
        return restored
    }

    /**
     * Route an active session Local Mesh into Upload Studio (`AssetUploadScreen`) pre-populated
     * with its source bytes, custom LOD overrides, and rigging options for L$ fee quoting.
     */
    fun promoteLocalMeshToUpload(localMeshId: UUID): Boolean {
        val entry = host.session.localMeshes.get(localMeshId) ?: return false
        host.cleanupStagedPendingUpload(host.pendingInboundUpload.value)
        host.pendingInboundUpload.value = PendingInboundUpload.LocalMeshPromotion(
            localMeshId = entry.id,
            displayName = entry.displayName,
        )
        host.requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
        return true
    }

    /** Evict specific synthetic Local Mesh UUIDs from all active GPU render engines. */
    fun evictLocalMeshIds(ids: Collection<UUID>) {
        if (ids.isEmpty()) return
        val _ = host.activeRenderEngineRegistry.dispatchEvictMeshes(ids)
    }

    /**
     * Synchronize [ViewerSession.localMeshes] budget with [tier] and active memory profile,
     * evicting stale GPU mesh buffers and releasing unreferenced SAF URI grants for any entries
     * evicted by the tightened cap.
     */
    fun syncLocalMeshBudget(tier: DeviceTier) {
        val uriByIdBefore = snapshotActiveSourceUris()
        val budget = LocalMeshRegistry.budgetForTier(tier)
        val trimResult = host.session.localMeshes.updateBudget(
            maxEntries = budget.maxEntries,
            maxTotalBytes = minOf(budget.maxTotalBytes, host.memoryBudgetProfile.localMeshCacheBytes),
        )
        if (trimResult.evictedMeshIds.isNotEmpty()) {
            evictLocalMeshIds(trimResult.evictedMeshIds)
            releaseEvictedSourceUris(trimResult.evictedMeshIds, uriByIdBefore)
        }
    }

    /**
     * Trim session-scoped Local Meshes under OS memory pressure, evicting stale GPU mesh buffers
     * and releasing unreferenced SAF URI grants for any evicted entries.
     */
    fun trimLocalMeshes(aggressive: Boolean) {
        val uriByIdBefore = snapshotActiveSourceUris()
        val evictedIds = host.session.trimLocalMeshes(aggressive = aggressive)
        if (evictedIds.isNotEmpty()) {
            evictLocalMeshIds(evictedIds)
            releaseEvictedSourceUris(evictedIds, uriByIdBefore)
        }
    }

    /** Clear transient object bindings and GPU caches on region change (preserving registered entries). */
    fun clearSessionLocalMeshBindings() {
        val _ = host.session.clearLocalMeshBindings()
        val _ = host.activeRenderEngineRegistry.dispatchEvictLocalMeshes()
    }

    /** Clear all session-scoped Local Meshes and evict GPU allocations on logout/grid switch. */
    fun clearAllLocalMeshes() {
        val activeUris = host.session.localMeshes.activeEntries.value
            .mapNotNull { it.sourceUri }
            .distinct()
        val _ = host.session.clearLocalMeshes()
        val _ = host.activeRenderEngineRegistry.dispatchEvictLocalMeshes()
        for (uri in activeUris) {
            val _ = host.safUriGrantReleaser.releaseIfUnreferenced(uri)
        }
    }

    private fun snapshotActiveSourceUris(): Map<UUID, String?> {
        val entries = host.session.localMeshes.activeEntries.value
        val result = HashMap<UUID, String?>(entries.size)
        for (entry in entries) {
            result[entry.id] = entry.sourceUri
        }
        return result
    }

    private fun releaseEvictedSourceUris(
        evictedIds: Collection<UUID>,
        uriByIdBefore: Map<UUID, String?>,
    ) {
        val seen = HashSet<String>()
        for (id in evictedIds) {
            val uri = uriByIdBefore[id] ?: continue
            if (seen.add(uri)) {
                val _ = host.safUriGrantReleaser.releaseIfUnreferenced(uri)
            }
        }
    }

    private fun buildUploadOptions(
        parsed: MeshUploadEncoder.ParsedModel,
        customLodSources: Map<MeshLodTier, Pair<String, ByteArray>>,
    ): MeshUploadOptions {
        var opts = MeshUploadOptions(
            includeSkinWeights = parsed.isRigged,
            includeJointPositions = false,
            skin = parsed.skin,
        )
        for ((tier, pair) in customLodSources) {
            val (name, bytes) = pair
            val parsedLod = MeshUploadEncoder.parseModel(bytes, name)
            opts = opts.withLodOption(
                tier,
                MeshLodLevelOption(
                    mode = MeshLodSourceMode.LOAD_FROM_FILE,
                    customFileName = name,
                    customModel = parsedLod,
                ),
            )
        }
        return opts
    }
}

internal fun ViewerHost.clearSessionLocalPreviewBindings() {
    clearSessionLocalTextureBindings()
    localMeshController.clearSessionLocalMeshBindings()
}

internal fun ViewerHost.clearAllSessionLocalPreviews() {
    clearSessionLocalTextureBindings()
    localMeshController.clearAllLocalMeshes()
}

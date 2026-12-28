package app.linkpoint.core

import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.LocalMeshBudgetExceededException
import app.linkpoint.core.scene.LocalMeshEntry
import app.linkpoint.core.scene.LocalMeshObjectRestore
import app.linkpoint.core.scene.LocalMeshRegistry
import app.linkpoint.core.scene.MeshLodLevelOption
import app.linkpoint.core.scene.MeshLodSourceMode
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.putObjectLocal
import java.util.UUID

/**
 * Apply a client-only Local Mesh preview ([localMeshId]) onto live prim or worn attachment
 * [localId] strictly inside [SceneStore] without transmitting any simulator packet.
 */
fun ViewerSession.applyLocalMeshOverride(
    localId: Long,
    localMeshId: UUID,
): Boolean {
    if (!LocalMeshRegistry.isLocalMeshId(localMeshId)) return false
    val obj = scene.get(localId) ?: return false
    if (localMeshes.get(localMeshId) == null) return false
    val isPlaceholder = LocalMeshRegistry.isPlaceholderLocalId(localId)
    val bound = localMeshes.bindObject(
        localId = localId,
        localMeshId = localMeshId,
        originalSculpt = obj.sculpt,
        originalScale = obj.scale,
        isPlaceholder = isPlaceholder,
    )
    if (!bound) return false
    scene.updateObjectLocal(localId) {
        it.copy(sculpt = SculptInfo(localMeshId, LocalMeshRegistry.SCULPT_TYPE_MESH))
    }
    return true
}

/**
 * Revert a client-only Local Mesh preview on [localId] back to its original server [SculptInfo]
 * (or remove it if it is a client-only placeholder) strictly locally without sending packets.
 */
fun ViewerSession.clearLocalMeshOverride(localId: Long): Boolean {
    val restore = localMeshes.unbindObject(localId) ?: return false
    restoreLocalMeshObjects(listOf(restore))
    return true
}

/**
 * Re-parse and re-encode an existing registered Local Mesh ([localMeshId]) in place (preserving
 * its synthetic UUID and all live object bindings), updating [SceneStore] revisions for bound
 * prims and attachments so the renderer rebuilds geometry with zero stale cache artifacts.
 */
fun ViewerSession.reloadLocalMesh(
    localMeshId: UUID,
    sourceBytes: ByteArray? = null,
    customLodModels: Map<MeshLodTier, Pair<String, MeshUploadEncoder.ParsedModel>>? = null,
    lastModifiedMs: Long? = null,
    sourceFileName: String? = null,
    sourceUri: String? = null,
    expectedContentVersion: Long? = null,
): Pair<LocalMeshEntry, List<UUID>>? {
    val existing = localMeshes.get(localMeshId) ?: return null
    if (expectedContentVersion != null && existing.contentVersion != expectedContentVersion) return null
    require(sourceFileName == null || sourceBytes != null) { "A new source identity requires source bytes" }
    val replacementFileName = sourceFileName ?: customLodModels?.get(MeshLodTier.HIGH)?.first?.takeIf { sourceBytes != null }
    val effectiveBytes = sourceBytes ?: existing.sourceBytes
    val effectiveFileName = replacementFileName ?: existing.sourceFileName
    val activeMaxBytes = localMeshes.maxTotalBytes
    if (effectiveBytes.size.toLong() > activeMaxBytes) {
        throw LocalMeshBudgetExceededException(activeMaxBytes, "Local mesh source exceeds resident mesh budget")
    }
    val parsed = MeshUploadEncoder.parseModel(effectiveBytes, effectiveFileName)
    MeshUploadEncoder.validateModelGeometry(parsed, label = existing.displayName)
    var options = existing.uploadOptions.copy(
        includeSkinWeights = parsed.isRigged,
        skin = parsed.skin,
    )
    val customNames = LinkedHashMap(existing.lodCustomFileNames)
    if (customLodModels != null) {
        for ((tier, pair) in customLodModels) {
            val (lodFileName, lodModel) = pair
            options = options.withLodOption(
                tier,
                MeshLodLevelOption(
                    mode = MeshLodSourceMode.LOAD_FROM_FILE,
                    customModel = lodModel,
                    customFileName = lodFileName,
                ),
            )
            customNames[tier] = lodFileName
        }
    }
    if (MeshLodTier.HIGH in customNames && sourceBytes != null) {
        options = options.withLodOption(
            MeshLodTier.HIGH,
            MeshLodLevelOption(
                mode = MeshLodSourceMode.LOAD_FROM_FILE,
                customModel = parsed,
                customFileName = effectiveFileName,
            ),
        )
        customNames[MeshLodTier.HIGH] = effectiveFileName
    }
    val pkg = MeshUploadEncoder.encodeMultiLodPackage(parsed, options)
    val maxInflatedBytes = AssetStreamingTier.fromDeviceTier(deviceTier).meshMaxInflatedBytes
    val decodedLods = MeshUploadEncoder.decodeAllLods(
        llMeshBytes = pkg.llMeshBytes,
        maxInflatedBytes = maxInflatedBytes,
        maxTotalDecodedBytes = activeMaxBytes,
    )
    val lodTriangles = mapOf(
        MeshLodTier.HIGH to pkg.highTriangles,
        MeshLodTier.MEDIUM to pkg.mediumTriangles,
        MeshLodTier.LOW to pkg.lowTriangles,
        MeshLodTier.LOWEST to pkg.lowestTriangles,
    )
    val updatedPair = localMeshes.updateInPlace(
        localMeshId = localMeshId,
        sourceBytes = effectiveBytes,
        decodedLods = decodedLods,
        lodTriangleCounts = lodTriangles,
        lodCustomFileNames = customNames,
        uploadOptions = options,
        isRigged = parsed.isRigged,
        jointCount = parsed.skin?.jointNames?.size ?: 0,
        unknownJointCount = parsed.skin?.unknownJoints?.size ?: 0,
        boundsSize = pkg.boundsSize,
        lastModifiedMs = lastModifiedMs,
        sourceFileName = replacementFileName,
        sourceUri = sourceUri,
        expectedContentVersion = existing.contentVersion,
    ) ?: return null
    val oldPlaceholderScale = localMeshPlaceholderScale(existing.boundsSize)
    val newPlaceholderScale = localMeshPlaceholderScale(updatedPair.first.boundsSize)
    for (binding in localMeshes.bindingsForMesh(localMeshId)) {
        scene.updateObjectLocal(binding.localId) {
            // A natural-size local placeholder follows the reloaded mesh bounds.
            // Keep deliberate local resizing and live prim/attachment scales unchanged.
            val followsNaturalSize = binding.isPlaceholder &&
                LocalMeshRegistry.isPlaceholderLocalId(it.localId) &&
                it.sculpt?.assetId == localMeshId && it.scale == oldPlaceholderScale
            it.copy(
                sculpt = SculptInfo(localMeshId, LocalMeshRegistry.SCULPT_TYPE_MESH),
                scale = if (followsNaturalSize) newPlaceholderScale else it.scale,
            )
        }
    }
    return updatedPair
}

/**
 * Rez a strictly client-only placeholder mesh prim 2 meters in front of the avatar displaying
 * [localMeshId] without transmitting `ObjectAdd` or any other simulator packet.
 */
fun ViewerSession.rezLocalMeshPlaceholder(localMeshId: UUID): Long? {
    if (!LocalMeshRegistry.isLocalMeshId(localMeshId)) return null
    val entry = localMeshes.get(localMeshId) ?: return null
    val p = _agentPosition.value
    val ox = p?.x ?: 128f
    val oy = p?.y ?: 128f
    val oz = p?.z ?: 30f
    val dx = kotlin.math.cos(bodyYaw) * 2.0f
    val dy = kotlin.math.sin(bodyYaw) * 2.0f
    val targetPos = Vec3(ox + dx, oy + dy, oz)
    val placeholderId = localMeshes.nextPlaceholderLocalId()
    val placeholderObj = SimObject(
        localId = placeholderId,
        fullId = localMeshId,
        pcode = PCode.PRIM,
        position = targetPos,
        scale = localMeshPlaceholderScale(entry.boundsSize),
        sculpt = SculptInfo(localMeshId, LocalMeshRegistry.SCULPT_TYPE_MESH),
    )
    scene.putObjectLocal(placeholderObj)
    val bound = localMeshes.bindObject(
        localId = placeholderId,
        localMeshId = localMeshId,
        originalSculpt = null,
        originalScale = placeholderObj.scale,
        isPlaceholder = true,
    )
    if (!bound) {
        val _ = scene.removeObjectLocal(placeholderId)
        return null
    }
    return placeholderId
}

/** Apply the same local-only placeholder size limits at creation and reload. */
private fun localMeshPlaceholderScale(boundsSize: FloatArray): Vec3 = Vec3(
    boundsSize.getOrElse(0) { 1f }.coerceIn(0.05f, 10f),
    boundsSize.getOrElse(1) { 1f }.coerceIn(0.05f, 10f),
    boundsSize.getOrElse(2) { 1f }.coerceIn(0.05f, 10f),
)

/** Remove a registered Local Mesh and restore/remove all bound live objects locally. */
fun ViewerSession.removeLocalMesh(localMeshId: UUID): List<LocalMeshObjectRestore> {
    val restores = localMeshes.removeMesh(localMeshId)
    restoreLocalMeshObjects(restores)
    return restores
}

/** Restore bound objects back to their original server [SculptInfo] or remove local placeholders. */
internal fun ViewerSession.restoreLocalMeshObjects(restores: List<LocalMeshObjectRestore>) {
    for (restore in restores) {
        if (restore.isPlaceholder || LocalMeshRegistry.isPlaceholderLocalId(restore.localId)) {
            val _ = scene.removeObjectLocal(restore.localId)
        } else {
            scene.updateObjectLocal(restore.localId) { obj ->
                obj.copy(
                    sculpt = restore.originalSculpt,
                    scale = restore.originalScale ?: obj.scale,
                )
            }
        }
    }
}

/** Clear all active local mesh bindings (restoring bound objects and removing placeholders). */
fun ViewerSession.clearLocalMeshBindings(): Set<UUID> {
    val activeIds = localMeshes.activeBindings.value.map { it.localMeshId }.toSet()
    val restores = localMeshes.clearObjectBindings()
    restoreLocalMeshObjects(restores)
    return activeIds
}

/**
 * Release session-scoped Local Mesh memory under OS memory pressure and return evicted synthetic
 * mesh UUIDs so callers can evict GPU buffers and release unreferenced SAF URI grants.
 */
fun ViewerSession.trimLocalMeshes(aggressive: Boolean): List<UUID> = localMeshes.trimMemory(aggressive = aggressive).evictedMeshIds

/** Synchronize [ViewerSession.localMeshes] budget with [newTier]. */
internal fun ViewerSession.syncLocalMeshBudgetForTier(newTier: DeviceTier) {
    val budget = LocalMeshRegistry.budgetForTier(newTier)
    val _ = localMeshes.updateBudget(
        maxEntries = budget.maxEntries,
        maxTotalBytes = budget.maxTotalBytes,
    )
}

/** Clear all session-scoped Local Meshes and bindings (e.g. on logout or grid switch). */
fun ViewerSession.clearLocalMeshes(): Set<UUID> {
    val result = localMeshes.clear()
    restoreLocalMeshObjects(result.objectRestores)
    return result.evictedMeshIds.toSet()
}

/** Clear transient local textures/bindings and all session-scoped local meshes on logout. */
internal fun ViewerSession.clearSessionLocalPreviewAssets() {
    val _ = if (studioLocalAssets != null) {
        clearLocalTextureBindings()
    } else {
        clearLocalTextures()
    }
    val _ = clearLocalMeshes()
}

internal fun ViewerSession.tryLocalPlaceholderObjectEdit(
    localId: Long,
    transform: (SimObject) -> SimObject,
): Boolean {
    if (!LocalMeshRegistry.isPlaceholderLocalId(localId)) return false
    scene.updateObjectLocal(localId, transform)
    return true
}

internal fun isBlockedLocalMeshSculpt(localId: Long, sculpt: SculptInfo?): Boolean = LocalMeshRegistry.isPlaceholderLocalId(localId) || LocalMeshRegistry.containsSyntheticUuid(sculpt)

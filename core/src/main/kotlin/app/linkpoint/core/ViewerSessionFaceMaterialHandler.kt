package app.linkpoint.core

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MAX_MATERIAL_UPDATES
import app.linkpoint.core.scene.MaterialUpdate
import app.linkpoint.core.scene.applyMaterialIdUpdates
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Queue a PBR material modification for one face (the `gltf_json` form —
 * the official viewer's queueModify). False when the update is invalid
 * (null object id, negative side, empty JSON) — nothing is queued. The
 * server echoes the change back through the inbound 0x4175 / 0x80 paths.
 */
internal fun ViewerSession.queueFaceMaterialModifyImpl(objectId: UUID, side: Int, material: GltfMaterial): Boolean {
    if (app.linkpoint.core.image.LocalTextureRegistry.containsSyntheticUuid(material)) {
        return false
    }
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(objectId = objectId)) return false
    return materialWriter.queueModify(objectId, side, material.toGltfJson())
}

/**
 * Queue applying a base material asset to one face (the `asset_id` form —
 * the official viewer's queueApply). A null UUID blanks the override (the
 * viewer's blank form). False when the update is invalid — nothing is queued.
 */
internal fun ViewerSession.queueFaceMaterialApplyImpl(objectId: UUID, side: Int, assetId: UUID): Boolean {
    if (app.linkpoint.core.image.LocalTextureRegistry.isLocalTextureId(assetId)) {
        return false
    }
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(objectId = objectId)) return false
    return materialWriter.queueApply(objectId, side, assetId)
}

/**
 * Flush queued material updates to the region's ModifyMaterialParams cap
 * (explicit flush — the core has no per-frame idle hook; the shell calls
 * this, and [materialFlushNeeded] marks the 255-update trigger). False
 * when the cap is absent, the transport fails, or the reply's `success`
 * is not true; the queue is cleared either way — no retry, no re-queue
 * (the official viewer's rule).
 */
internal suspend fun ViewerSession.flushMaterialUpdatesImpl(): Boolean {
    requireConnected()
    if (rlva.enabled) {
        val pendingIds = materialWriter.pendingObjectIds()
        if (pendingIds.isEmpty()) {
            if (!worldInteractionRlvaGate.requireRlvaEditAllowed()) return false
        } else {
            for (objectId in pendingIds) {
                if (!worldInteractionRlvaGate.requireRlvaEditAllowed(objectId = objectId)) {
                    materialWriter.clear()
                    return false
                }
            }
        }
    }
    val applied = materialWriter.flushAndReturnApplied() ?: return false
    applyOptimisticMaterialIds(applied)
    return true
}

private fun ViewerSession.applyOptimisticMaterialIds(updates: List<MaterialUpdate>) {
    if (updates.isEmpty()) return
    val byObject = LinkedHashMap<UUID, ArrayList<Pair<Int, UUID>>>()
    for (update in updates) {
        if (update is MaterialUpdate.Apply) {
            byObject.getOrPut(update.objectId) { ArrayList() } += update.side to update.assetId
        }
    }
    for ((objectId, faceUpdates) in byObject) {
        val liveObj = scene.findByFullId(objectId) ?: continue
        scene.updateObjectLocal(liveObj.localId) { obj ->
            obj.copy(materialIds = applyMaterialIdUpdates(obj.materialIds, faceUpdates))
        }
    }
}

/**
 * Commit one live material edit across multiple [sides] in a single batched
 * `ModifyMaterialParams` HTTP POST: filters to distinct non-negative face indices,
 * queues all valid face updates into [materialWriter], and executes one
 * [flushMaterialUpdates] call. Returns false while another commit is in flight,
 * when no valid sides are provided, or when the flush fails.
 */
internal suspend fun ViewerSession.commitFacesMaterialEditImpl(objectId: UUID, sides: Collection<Int>, material: GltfMaterial): Boolean {
    if (app.linkpoint.core.image.LocalTextureRegistry.containsSyntheticUuid(material)) {
        return false
    }
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(objectId = objectId)) return false
    if (materialEditInFlight) return false
    val validSides = sides.asSequence().filter { it >= 0 }.distinct().toList()
    if (validSides.isEmpty()) return false
    materialEditInFlight = true
    try {
        val gltfJson = material.toGltfJson()
        var queuedAny = false
        for (side in validSides) {
            if (materialWriter.queueModify(objectId, side, gltfJson)) {
                queuedAny = true
            }
        }
        if (!queuedAny) return false
        return flushMaterialUpdates()
    } finally {
        materialEditInFlight = false
    }
}

/**
 * Commit one live PBR material edit across multiple `(objectId, side)` targets spanning one or
 * more prims by chunking deduplicated valid targets into sequential `ModifyMaterialParams` POSTs
 * of up to [MAX_MATERIAL_UPDATES] (255) entries each.
 *
 * Mirrors [commitFacesMaterialEditImpl] and [commitLegacyFaceMaterialsBatchImpl]: rejects
 * synthetic local texture UUIDs, verifies connection state, checks RLVa edit permissions for all
 * distinct target object IDs, and enforces the single-flight [ViewerSession.materialEditInFlight]
 * guard. Returns the total count of faces applied across succeeded chunks.
 */
internal suspend fun ViewerSession.commitFacesMaterialEditBatchImpl(
    targets: Collection<Pair<UUID, Int>>,
    material: GltfMaterial,
): Int {
    if (LocalTextureRegistry.containsSyntheticUuid(material)) {
        return 0
    }
    requireConnected()
    val validTargets = targets.asSequence()
        .filter { (objectId, side) -> objectId != Llsd.NIL_UUID && side >= 0 }
        .distinct()
        .toList()
    if (validTargets.isEmpty()) return 0
    val distinctObjectIds = validTargets.asSequence().map { it.first }.distinct().toList()
    for (objectId in distinctObjectIds) {
        if (!worldInteractionRlvaGate.requireRlvaEditAllowed(objectId = objectId)) return 0
    }
    if (materialEditInFlight) return 0
    materialEditInFlight = true
    try {
        val gltfJson = material.toGltfJson()
        var appliedCount = 0
        for (chunk in validTargets.chunked(MAX_MATERIAL_UPDATES)) {
            var queuedInChunk = 0
            for ((objectId, side) in chunk) {
                if (materialWriter.queueModify(objectId, side, gltfJson)) {
                    queuedInChunk++
                }
            }
            if (queuedInChunk == 0) continue
            if (flushMaterialUpdates()) {
                appliedCount += queuedInChunk
            }
        }
        return appliedCount
    } finally {
        materialEditInFlight = false
    }
}

/**
 * Commit a legacy Blinn-Phong material update for [faceIndices] on [localId] via HTTP `PUT`
 * to the region's `RenderMaterials` capability URL (preserved verbatim with its original
 * `http://` or `https://` scheme).
 *
 * Delegates to [commitLegacyFaceMaterialsBatch] so single-prim and cross-prim callers share
 * synthetic-UUID rejection, verbatim capability URL handling, [ViewerSession.legacyMaterialEditInFlight]
 * single-flight guarding, and [legacyMaterialFetcher] cache updates.
 */
internal suspend fun ViewerSession.commitLegacyFaceMaterialsImpl(
    localId: Long,
    faceIndices: Collection<Int>,
    material: app.linkpoint.core.scene.LegacyMaterial?,
    legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher? = null,
): Boolean {
    if (material != null && app.linkpoint.core.image.LocalTextureRegistry.containsSyntheticUuid(material)) {
        return false
    }
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(localId = localId)) return false
    return commitLegacyFaceMaterialsBatch(
        entries = faceIndices.map { face ->
            app.linkpoint.core.scene.LegacyMaterialPutEntry(
                localId = localId,
                face = face,
                material = material,
            )
        },
        legacyMaterialFetcher = legacyMaterialFetcher,
    )
}

/**
 * Commit a batch of legacy Blinn-Phong material updates across one or more prims via a single
 * HTTP `PUT` (`FullMaterialsPerFace`) to the region's `RenderMaterials` capability URL
 * (preserved verbatim with its original `http://` or `https://` scheme).
 *
 * Rejects any batch containing synthetic local-only texture UUIDs via
 * [app.linkpoint.core.image.LocalTextureRegistry.containsSyntheticUuid], prevents concurrent
 * overlapping commits via [ViewerSession.legacyMaterialEditInFlight], and updates or invalidates
 * [legacyMaterialFetcher] cache entries on success.
 */
internal suspend fun ViewerSession.commitLegacyFaceMaterialsBatchImpl(
    entries: List<app.linkpoint.core.scene.LegacyMaterialPutEntry>,
    legacyMaterialFetcher: app.linkpoint.core.scene.LegacyMaterialFetcher? = null,
): Boolean {
    if (
        entries.any { entry ->
            val mat = entry.material
            mat != null && app.linkpoint.core.image.LocalTextureRegistry.containsSyntheticUuid(mat)
        }
    ) {
        return false
    }
    requireConnected()
    if (!worldInteractionRlvaGate.requireRlvaEditAllowed(entries.map { it.localId }.distinct())) return false
    val expectedGeneration = legacyMaterialFetcher?.currentGeneration()
    val capUrl = _capabilities.value["RenderMaterials"]?.takeIf { it.isNotBlank() } ?: return false
    val validEntries = entries.asSequence()
        .filter { it.face >= 0 }
        .distinctBy { it.localId to it.face }
        .toList()
    if (validEntries.isEmpty()) return false
    if (legacyMaterialEditInFlight) return false
    legacyMaterialEditInFlight = true
    return try {
        val previousMaterialIds = if (legacyMaterialFetcher != null) {
            validEntries.asSequence()
                .mapNotNull { entry ->
                    scene.get(entry.localId)?.textures?.face(entry.face)?.materialId
                }
                .filter { it != app.linkpoint.core.scene.FaceAppearance.NULL_ID }
                .distinct()
                .toList()
        } else {
            emptyList()
        }
        val body = app.linkpoint.core.scene.LegacyMaterialCodec.encodePutRequest(validEntries)
        val resp = http.put(
            capUrl,
            body,
            "application/llsd+xml",
            mapOf("Accept" to "application/llsd+xml"),
            30_000,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
        if (!resp.ok) return false
        if (legacyMaterialFetcher != null) {
            for (prevId in previousMaterialIds) {
                legacyMaterialFetcher.invalidate(prevId, expectedGeneration = expectedGeneration)
            }
            val decoded = runCatching {
                app.linkpoint.core.scene.LegacyMaterialCodec.decodeResponse(resp.body)
            }.getOrDefault(emptyMap())
            for ((id, mat) in decoded) {
                legacyMaterialFetcher.put(id, mat, expectedGeneration = expectedGeneration)
            }
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        false
    } finally {
        legacyMaterialEditInFlight = false
    }
}

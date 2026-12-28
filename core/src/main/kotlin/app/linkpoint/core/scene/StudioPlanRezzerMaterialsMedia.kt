package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.sim.LocalScenePrim
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.Instant
import java.util.UUID

internal const val MAX_LEGACY_MATERIAL_PUT_ENTRIES: Int = 255

internal data class PendingPbrApply(
    val projectPrimId: Long,
    val objectId: UUID,
    val side: Int,
    val assetId: UUID,
)

internal data class PendingPbrOverride(
    val projectPrimId: Long,
    val objectId: UUID,
    val side: Int,
    val material: GltfMaterial,
)

internal data class PendingLegacyMaterial(
    val projectPrimId: Long,
    val entry: LegacyMaterialPutEntry,
)

internal class PendingMaterialBatches {
    val pbrApplies = ArrayList<PendingPbrApply>()
    val pbrOverrides = ArrayList<PendingPbrOverride>()
    val legacyMaterials = ArrayList<PendingLegacyMaterial>()

    fun isNotEmpty(): Boolean = pbrApplies.isNotEmpty() || pbrOverrides.isNotEmpty() || legacyMaterials.isNotEmpty()
}

internal data class PrimPropertyApplyResult(
    val immediatePropertiesApplied: Boolean,
    val hasDeferredMaterials: Boolean,
)

internal suspend fun StudioPlanRezCoordinator.flushPendingMaterialBatches(
    pendingMaterials: PendingMaterialBatches,
    deferredSyncHashTargets: Map<Long, String>,
    manifestPrims: MutableMap<Long, StudioBuildSyncPrimRecord>,
    liveLocalIdsByProjectPrim: Map<Long, Long>,
    regionId: String,
    rezzedCount: Int,
    trackedLocalIds: List<Long>,
    totalPrims: Int,
    markManifestDirty: () -> Unit,
    persistManifestIfDirty: suspend () -> Unit,
): StudioPlanRezOutcome.Interrupted? {
    fun refreshDeferredLiveHashes() {
        for (projectPrimId in deferredSyncHashTargets.keys) {
            val existingRecord = manifestPrims[projectPrimId] ?: continue
            val liveObj = liveLocalIdsByProjectPrim[projectPrimId]?.let { session.scene.get(it) } ?: continue
            val refreshedProps = liveObj.fullId?.let { session.objectProperties.value[it] }
            val refreshedLiveHash = computeLiveObjectHash(liveObj, session.scene, refreshedProps)
            if (existingRecord.lastLivePropertyHash != refreshedLiveHash) {
                manifestPrims[projectPrimId] = existingRecord.copy(
                    lastLivePropertyHash = refreshedLiveHash,
                    updatedAtUtc = Instant.now().toString(),
                )
                markManifestDirty()
            }
        }
    }

    fun disconnectedOutcome(): StudioPlanRezOutcome.Interrupted {
        refreshDeferredLiveHashes()
        return StudioPlanRezOutcome.Interrupted(
            rezzedCount = rezzedCount,
            localIds = trackedLocalIds,
            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                rezzedCount = rezzedCount,
                totalPrims = totalPrims,
            ),
        )
    }

    val failedMaterialPrimIds = HashSet<Long>()
    for (chunk in pendingMaterials.pbrApplies.chunked(MAX_MATERIAL_UPDATES)) {
        currentCoroutineContext().ensureActive()
        if (session.state.value != ConnectionState.CONNECTED ||
            canonicalRegionIdentity(session.region.value) != regionId
        ) {
            return disconnectedOutcome()
        }
        val chunkQueuedPrimIds = LinkedHashSet<Long>()
        for (entry in chunk) {
            if (session.queueFaceMaterialApply(entry.objectId, entry.side, entry.assetId)) {
                val _ = chunkQueuedPrimIds.add(entry.projectPrimId)
            } else {
                val _ = failedMaterialPrimIds.add(entry.projectPrimId)
            }
        }
        if (chunkQueuedPrimIds.isNotEmpty() && !session.flushMaterialUpdates()) {
            val _ = failedMaterialPrimIds.addAll(chunkQueuedPrimIds)
        }
    }

    for (chunk in pendingMaterials.pbrOverrides.chunked(MAX_MATERIAL_UPDATES)) {
        currentCoroutineContext().ensureActive()
        if (session.state.value != ConnectionState.CONNECTED ||
            canonicalRegionIdentity(session.region.value) != regionId
        ) {
            return disconnectedOutcome()
        }
        val chunkQueuedPrimIds = LinkedHashSet<Long>()
        for (entry in chunk) {
            if (session.queueFaceMaterialModify(entry.objectId, entry.side, entry.material)) {
                val _ = chunkQueuedPrimIds.add(entry.projectPrimId)
            } else {
                val _ = failedMaterialPrimIds.add(entry.projectPrimId)
            }
        }
        if (chunkQueuedPrimIds.isNotEmpty() && !session.flushMaterialUpdates()) {
            val _ = failedMaterialPrimIds.addAll(chunkQueuedPrimIds)
        }
    }

    for (chunk in pendingMaterials.legacyMaterials.chunked(MAX_LEGACY_MATERIAL_PUT_ENTRIES)) {
        currentCoroutineContext().ensureActive()
        if (session.state.value != ConnectionState.CONNECTED ||
            canonicalRegionIdentity(session.region.value) != regionId
        ) {
            return disconnectedOutcome()
        }
        val committed = session.commitLegacyFaceMaterialsBatch(chunk.map { it.entry })
        if (!committed) {
            for (itemEntry in chunk) {
                val _ = failedMaterialPrimIds.add(itemEntry.projectPrimId)
            }
        }
    }

    for ((projectPrimId, targetHash) in deferredSyncHashTargets) {
        if (projectPrimId in failedMaterialPrimIds) continue
        val existingRecord = manifestPrims[projectPrimId] ?: continue
        val liveObj = liveLocalIdsByProjectPrim[projectPrimId]?.let { session.scene.get(it) }
        val refreshedProps = liveObj?.fullId?.let { session.objectProperties.value[it] }
        manifestPrims[projectPrimId] = existingRecord.copy(
            lastSyncedPropertyHash = targetHash,
            lastLivePropertyHash = liveObj?.let {
                computeLiveObjectHash(it, session.scene, refreshedProps)
            } ?: existingRecord.lastLivePropertyHash,
            updatedAtUtc = Instant.now().toString(),
        )
        markManifestDirty()
    }
    persistManifestIfDirty()
    return null
}

internal suspend fun StudioPlanRezCoordinator.enqueuePrimMaterialsAndApplyMedia(
    localId: Long,
    fullId: UUID?,
    prim: LocalScenePrim,
    liveObjBeforeApply: SimObject?,
    liveOverridesBeforeApply: Map<Int, MaterialOverride>,
    liveLegacyBeforeApply: Map<Int, LegacyMaterial>,
    promotedTextureMap: Map<UUID, UUID>,
    promotedMaterialMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
    bundledMaterialIds: Set<UUID>,
    projectPbrMaterials: Map<UUID, GltfMaterial>,
    isInPlaceUpdate: Boolean,
    pendingMaterials: PendingMaterialBatches,
): PrimPropertyApplyResult {
    var immediatePropertiesApplied = true
    var hasDeferredMaterials = false

    // 1. Base PBR materials first (also resets faces whose overrides were removed on in-place updates).
    if (fullId != null && session.hasModifyMaterialParamsCapability) {
        val liveMaterialIds = liveObjBeforeApply?.materialIds.orEmpty()
        val maxLiveOverrideFace = liveOverridesBeforeApply.keys.maxOrNull() ?: -1
        val faceCount = maxOf(prim.materialIds.size, liveMaterialIds.size, maxLiveOverrideFace + 1)
        for (faceIdx in 0 until faceCount) {
            val rawMatId = prim.materialIds.getOrNull(faceIdx) ?: Llsd.NIL_UUID
            val promotedMatId = promotedMaterialMap[rawMatId]
            val resolvedMatId = promotedMatId ?: rawMatId
            if (resolvedMatId == Llsd.NIL_UUID) {
                if (isInPlaceUpdate) {
                    val hadLiveMaterial = liveMaterialIds.getOrNull(faceIdx)
                        .let { it != null && it != Llsd.NIL_UUID }
                    val hadLiveOverride = liveOverridesBeforeApply[faceIdx] != null
                    if (hadLiveMaterial || hadLiveOverride || faceIdx < prim.materialIds.size) {
                        pendingMaterials.pbrApplies += PendingPbrApply(
                            projectPrimId = prim.localId,
                            objectId = fullId,
                            side = faceIdx,
                            assetId = Llsd.NIL_UUID,
                        )
                        hasDeferredMaterials = true
                    }
                }
                continue
            }
            if (LocalTextureRegistry.isLocalTextureId(resolvedMatId) ||
                (promotedMatId == null && rawMatId in bundledMaterialIds)
            ) {
                StudioPlanRezCoordinator.logger.warning(
                    "Skipping unresolved local or unpromoted bundled PBR material UUID $resolvedMatId on prim '${prim.name}' face $faceIdx",
                )
                continue
            }
            pendingMaterials.pbrApplies += PendingPbrApply(
                projectPrimId = prim.localId,
                objectId = fullId,
                side = faceIdx,
                assetId = resolvedMatId,
            )
            hasDeferredMaterials = true
        }

        // 2. Per-face PBR overrides after base PBR materials (flushed in separate Modify batches).
        for ((faceIdx, override) in prim.faceMaterialOverrides.entries.sortedBy { it.key }) {
            if (faceIdx < 0) continue
            val baseMaterial = prim.materialIds.getOrNull(faceIdx)
                ?.let { projectPbrMaterials[it] }
                ?.let {
                    sanitizeGltfMaterialTexturesForWire(
                        material = it,
                        promotedTextureMap = promotedTextureMap,
                        bundledTextureIds = bundledTextureIds,
                        primName = prim.name,
                        faceIdx = faceIdx,
                    )
                }
            val sanitizedOverride = sanitizeMaterialOverrideForWire(
                override = override,
                promotedTextureMap = promotedTextureMap,
                bundledTextureIds = bundledTextureIds,
                primName = prim.name,
                faceIdx = faceIdx,
            )
            val resolvedMaterial = buildWireOverrideGltfMaterial(baseMaterial, sanitizedOverride)
            if (LocalTextureRegistry.containsSyntheticUuid(resolvedMaterial)) {
                StudioPlanRezCoordinator.logger.warning(
                    "Skipping PBR override with synthetic local texture UUID on prim '${prim.name}' face $faceIdx",
                )
                continue
            }
            pendingMaterials.pbrOverrides += PendingPbrOverride(
                projectPrimId = prim.localId,
                objectId = fullId,
                side = faceIdx,
                material = resolvedMaterial,
            )
            hasDeferredMaterials = true
        }
    }

    // 3. Legacy Blinn-Phong materials (clear removed faces on in-place updates, then apply current faces grouped by material).
    if (session.hasRenderMaterialsCapability) {
        val facesByLegacyMaterial = LinkedHashMap<LegacyMaterial, MutableList<Int>>()
        val desiredLegacyFaces = HashSet<Int>(prim.faceLegacyMaterials.size)
        for ((faceIdx, legacyMat) in prim.faceLegacyMaterials.entries.sortedBy { it.key }) {
            if (faceIdx < 0) continue
            val _ = desiredLegacyFaces.add(faceIdx)
            val sanitizedLegacy = sanitizeLegacyMaterialForWire(
                material = legacyMat,
                promotedTextureMap = promotedTextureMap,
                bundledTextureIds = bundledTextureIds,
                primName = prim.name,
                faceIdx = faceIdx,
            )
            if (LocalTextureRegistry.containsSyntheticUuid(sanitizedLegacy)) {
                StudioPlanRezCoordinator.logger.warning(
                    "Skipping legacy material with synthetic local texture UUID on prim '${prim.name}' face $faceIdx",
                )
                continue
            }
            facesByLegacyMaterial.getOrPut(sanitizedLegacy) { ArrayList() } += faceIdx
        }
        if (isInPlaceUpdate) {
            val facesToClear = LinkedHashSet<Int>()
            val liveTe = liveObjBeforeApply?.textures
            if (liveObjBeforeApply != null && liveTe != null) {
                val _ = facesToClear.addAll(
                    collectLegacyMaterialFacesToClear(
                        liveObj = liveObjBeforeApply,
                        liveTe = liveTe,
                        desiredLegacyFaces = desiredLegacyFaces,
                    ),
                )
            }
            for (faceIdx in liveLegacyBeforeApply.keys) {
                if (faceIdx >= 0 && faceIdx !in desiredLegacyFaces) {
                    val _ = facesToClear.add(faceIdx)
                }
            }
            for (faceIdx in facesToClear.sorted()) {
                pendingMaterials.legacyMaterials += PendingLegacyMaterial(
                    projectPrimId = prim.localId,
                    entry = LegacyMaterialPutEntry(
                        localId = localId,
                        face = faceIdx,
                        material = null,
                    ),
                )
                hasDeferredMaterials = true
            }
        }
        for ((sanitizedLegacy, faces) in facesByLegacyMaterial) {
            for (faceIdx in faces) {
                pendingMaterials.legacyMaterials += PendingLegacyMaterial(
                    projectPrimId = prim.localId,
                    entry = LegacyMaterialPutEntry(
                        localId = localId,
                        face = faceIdx,
                        material = sanitizedLegacy,
                    ),
                )
                hasDeferredMaterials = true
            }
        }
    }

    // 4. Per-face prim media (consolidate all configured and cleared faces into a single ObjectMedia POST per prim).
    if (session.hasObjectMediaCapability) {
        val liveMedia = liveObjBeforeApply?.mediaEntries.orEmpty()
        val mediaFaceCount = maxOf(prim.mediaEntries.size, liveMedia.size)
        val mediaFaceUpdates = LinkedHashMap<Int, MediaEntry?>()
        for (faceIdx in 0 until mediaFaceCount) {
            val desired = prim.mediaEntries.getOrNull(faceIdx)
            val live = liveMedia.getOrNull(faceIdx)
            if (desired != null) {
                mediaFaceUpdates[faceIdx] = desired
            } else if (isInPlaceUpdate && live != null) {
                mediaFaceUpdates[faceIdx] = null
            }
        }
        if (mediaFaceUpdates.isNotEmpty()) {
            val result = session.updateObjectMedia(localId, mediaFaceUpdates)
            if (result.isFailure) {
                immediatePropertiesApplied = false
            }
        }
    }

    return PrimPropertyApplyResult(
        immediatePropertiesApplied = immediatePropertiesApplied,
        hasDeferredMaterials = hasDeferredMaterials,
    )
}

private fun sanitizeGltfMaterialTexturesForWire(
    material: GltfMaterial,
    promotedTextureMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
    primName: String,
    faceIdx: Int,
): GltfMaterial {
    val rewrittenTextures = LinkedHashMap<TextureSlot, UUID>(material.textures.size)
    for ((slot, texId) in material.textures) {
        val resolved = resolveOptionalTextureUuidForWire(
            uuid = texId,
            promotedMap = promotedTextureMap,
            bundledTextureIds = bundledTextureIds,
            primName = primName,
            faceIdx = faceIdx,
            contextLabel = "PBR base $slot",
        )
        if (resolved != null) {
            rewrittenTextures[slot] = resolved
        }
    }
    val rewrittenSpec = material.specularTextureId?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base specular")
    }
    val rewrittenSpecColor = material.specularColorTextureId?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base specular color")
    }
    val rewrittenTransmission = material.transmissionTextureId?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base transmission")
    }
    val rewrittenThickness = material.thicknessTextureId?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR base thickness")
    }
    return material.copy(
        textures = rewrittenTextures,
        specularTextureId = rewrittenSpec,
        specularColorTextureId = rewrittenSpecColor,
        transmissionTextureId = rewrittenTransmission,
        thicknessTextureId = rewrittenThickness,
    )
}

private fun sanitizeMaterialOverrideForWire(
    override: MaterialOverride,
    promotedTextureMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
    primName: String,
    faceIdx: Int,
): MaterialOverride {
    if (override.textures.isEmpty()) return override
    val sanitizedTextures = override.textures.mapIndexed { slotIdx, texId ->
        texId?.let {
            resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "PBR override slot $slotIdx")
        }
    }
    return override.copy(textures = sanitizedTextures)
}

private fun sanitizeLegacyMaterialForWire(
    material: LegacyMaterial,
    promotedTextureMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
    primName: String,
    faceIdx: Int,
): LegacyMaterial {
    val resolvedNorm = material.normMap?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "legacy normal map")
    }
    val resolvedSpec = material.specMap?.let {
        resolveOptionalTextureUuidForWire(it, promotedTextureMap, bundledTextureIds, primName, faceIdx, "legacy specular map")
    }
    return material.copy(
        normMap = resolvedNorm,
        specMap = resolvedSpec,
    )
}

private fun resolveOptionalTextureUuidForWire(
    uuid: UUID,
    promotedMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
    primName: String,
    faceIdx: Int,
    contextLabel: String,
): UUID? {
    if (uuid == Llsd.NIL_UUID) return null
    promotedMap[uuid]?.let { promoted ->
        return promoted.takeUnless { it == Llsd.NIL_UUID || LocalTextureRegistry.isLocalTextureId(it) }
    }
    if (LocalTextureRegistry.isLocalTextureId(uuid) || uuid in bundledTextureIds) {
        StudioPlanRezCoordinator.logger.warning(
            "Skipping unresolved local or unpromoted bundled texture UUID $uuid ($contextLabel) on prim '$primName' face $faceIdx",
        )
        return null
    }
    return uuid
}

private fun buildWireOverrideGltfMaterial(
    base: GltfMaterial?,
    override: MaterialOverride,
): GltfMaterial = ResolvedPbr.resolve(base, override).toGltfMaterial()

private fun collectLegacyMaterialFacesToClear(
    liveObj: SimObject,
    liveTe: TextureEntry,
    desiredLegacyFaces: Set<Int>,
): List<Int> {
    val candidateFaces = if (liveTe.default.materialId != FaceAppearance.NULL_ID) {
        val faceCount = liveObj.resolvedFaceCount()
        val set = LinkedHashSet<Int>(faceCount + liveTe.explicitFaces.size)
        for (faceIdx in 0 until faceCount) {
            val _ = set.add(faceIdx)
        }
        for (faceIdx in liveTe.explicitFaces) {
            if (faceIdx >= 0) {
                val _ = set.add(faceIdx)
            }
        }
        set.sorted()
    } else {
        liveTe.explicitFaces.filter { it >= 0 }.sorted()
    }
    val toClear = ArrayList<Int>()
    for (faceIdx in candidateFaces) {
        if (faceIdx !in desiredLegacyFaces && liveTe.face(faceIdx).materialId != FaceAppearance.NULL_ID) {
            toClear += faceIdx
        }
    }
    return toClear
}

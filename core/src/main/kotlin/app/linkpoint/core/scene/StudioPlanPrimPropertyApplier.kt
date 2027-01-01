package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.sim.LocalScenePrim
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.UUID
import java.util.logging.Logger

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
    val fetchedGridBaseMaterials = HashMap<UUID, GltfMaterial?>()

    fun isNotEmpty(): Boolean = pbrApplies.isNotEmpty() || pbrOverrides.isNotEmpty() || legacyMaterials.isNotEmpty()
}

internal data class PrimPropertyApplyResult(
    val immediatePropertiesApplied: Boolean,
    val hasDeferredMaterials: Boolean,
    val pbrBaseFetchFailed: Boolean = false,
    val mediaUpdateFailed: Boolean = false,
)

internal sealed interface MaterialBatchFlushResult {
    data class Flushed(val failedMaterialPrimIds: Set<Long>) : MaterialBatchFlushResult
    data object Disconnected : MaterialBatchFlushResult
}

internal fun resolveStudioTextureUuidForWire(
    uuid: UUID,
    promotedMap: Map<UUID, UUID>,
    bundledTextureIds: Set<UUID>,
): UUID {
    promotedMap[uuid]?.let { promoted ->
        return promoted.takeUnless { LocalTextureRegistry.isLocalTextureId(it) } ?: Llsd.NIL_UUID
    }
    return if (LocalTextureRegistry.isLocalTextureId(uuid) || uuid in bundledTextureIds) {
        Llsd.NIL_UUID
    } else {
        uuid
    }
}

internal class StudioPlanPrimPropertyApplier(
    private val session: StudioPlanRezSession,
) {
    suspend fun applyPrimProperties(
        localId: Long,
        fullId: UUID?,
        prim: LocalScenePrim,
        targetPosition: Vec3,
        targetRotation: Quat,
        promotedTextureMap: Map<UUID, UUID>,
        promotedMaterialMap: Map<UUID, UUID>,
        bundledTextureIds: Set<UUID>,
        bundledMaterialIds: Set<UUID>,
        projectPbrMaterials: Map<UUID, GltfMaterial>,
        isInPlaceUpdate: Boolean,
        pendingMaterials: PendingMaterialBatches,
        parentWorldTransformOverrides: Map<Long, Pair<Vec3, Quat>> = emptyMap(),
        bundledSculptIds: Set<UUID> = emptySet(),
    ): PrimPropertyApplyResult {
        val liveObjBeforeApply = if (isInPlaceUpdate) session.scene.get(localId) else null
        val liveOverridesBeforeApply = if (isInPlaceUpdate) {
            session.scene.overridesFor(localId).orEmpty()
        } else {
            emptyMap()
        }
        val liveLegacyBeforeApply = if (isInPlaceUpdate) {
            session.scene.localLegacyMaterialsFor(localId).orEmpty()
        } else {
            emptyMap()
        }

        if (PCode.isFoliage(prim.pcode)) {
            val (wirePosition, wireRotation) = resolveWireTransform(
                localId = localId,
                targetWorldPosition = targetPosition,
                targetWorldRotation = targetRotation,
                parentWorldTransformOverrides = parentWorldTransformOverrides,
            )
            session.editObjectTransform(
                localId = localId,
                position = wirePosition,
                rotationXyz = wireRotation.toPackedXyz(),
                scale = Vec3(prim.sx, prim.sy, prim.sz),
            )
            session.renameObject(
                localId,
                prim.name.take(63),
                prim.inspectInfo?.description?.take(127).orEmpty(),
            )
            return PrimPropertyApplyResult(
                immediatePropertiesApplied = true,
                hasDeferredMaterials = false,
            )
        }

        session.updateObjectShape(localId, prim.params)
        val (wirePosition, wireRotation) = resolveWireTransform(
            localId = localId,
            targetWorldPosition = targetPosition,
            targetWorldRotation = targetRotation,
            parentWorldTransformOverrides = parentWorldTransformOverrides,
        )
        session.editObjectTransform(
            localId = localId,
            position = wirePosition,
            rotationXyz = wireRotation.toPackedXyz(),
            scale = Vec3(prim.sx, prim.sy, prim.sz),
        )
        session.renameObject(
            localId,
            prim.name.take(63),
            prim.inspectInfo?.description?.take(127).orEmpty(),
        )
        val flags = StudioPlanFlags.fromUpdateFlags(prim.updateFlags)
        session.updateObjectFlags(
            localId = localId,
            usePhysics = false,
            isTemporary = false,
            isPhantom = flags.isPhantom,
            castShadows = flags.castShadows,
        )
        val sculpt = prim.sculpt
        if (sculpt != null) {
            if (sculpt.kind == SculptKind.SCULPT && liveObjBeforeApply?.sculpt?.kind != SculptKind.MESH) {
                val resolvedSculptId = resolveStudioTextureUuidForWire(
                    uuid = sculpt.assetId,
                    promotedMap = promotedTextureMap,
                    bundledTextureIds = if (bundledSculptIds.isEmpty()) bundledTextureIds else bundledTextureIds + bundledSculptIds,
                )
                if (resolvedSculptId != Llsd.NIL_UUID && !LocalMeshRegistry.isLocalMeshId(resolvedSculptId)) {
                    session.updateObjectSculpt(localId, sculpt.copy(assetId = resolvedSculptId))
                } else {
                    logger.warning(
                        "Skipping unresolved local, nil, or unpromoted bundled sculpt UUID ${sculpt.assetId} on prim '${prim.name}'",
                    )
                }
            }
        } else if (isInPlaceUpdate && liveObjBeforeApply?.sculpt?.kind != SculptKind.MESH) {
            session.updateObjectSculpt(localId, null)
        }
        if (prim.light != null || isInPlaceUpdate) {
            session.updateObjectLight(localId, prim.light)
        }
        val lightImage = prim.lightImage
        if (lightImage != null) {
            val resolvedTex = resolveStudioTextureUuidForWire(
                uuid = lightImage.texture,
                promotedMap = promotedTextureMap,
                bundledTextureIds = bundledTextureIds,
            )
            val safeLightImage = lightImage.copy(texture = resolvedTex)
            if (safeLightImage.isSpotlight) {
                session.updateObjectLightImage(localId, safeLightImage)
            } else if (isInPlaceUpdate) {
                session.updateObjectLightImage(localId, null)
            }
        } else if (isInPlaceUpdate) {
            session.updateObjectLightImage(localId, null)
        }
        if (prim.flexible != null || isInPlaceUpdate) {
            session.updateObjectFlexible(localId, prim.flexible)
        }
        val rawTe = prim.textures
        if (rawTe != null) {
            val resolvedTe = applyPromotedTextures(rawTe, promotedTextureMap)
            val disallowedBundledTextureIds = bundledTextureIds - promotedTextureMap.values.toSet()
            val sanitizedTe = session.localTextures.sanitizeForSimulator(
                localId = localId,
                textureEntry = resolvedTe,
                disallowedIds = disallowedBundledTextureIds,
            )
            session.updateObjectTextureEntry(localId, sanitizedTe)
        } else if (isInPlaceUpdate) {
            session.updateObjectTextureEntry(localId, defaultBlankTextureEntry())
        }
        if (prim.physicsData != null || isInPlaceUpdate) {
            session.updateObjectPhysics(localId, prim.physicsData ?: ObjectPhysicsData.DEFAULT)
        }
        if (prim.reflectionProbe != null || isInPlaceUpdate) {
            session.updateObjectReflectionProbe(localId, prim.reflectionProbe)
        }
        if (prim.isAnimesh || isInPlaceUpdate) {
            session.updateObjectAnimesh(localId, prim.isAnimesh)
        }
        val physicalMaterial = prim.physicalMaterial and PhysicalMaterial.MASK
        if (physicalMaterial != PhysicalMaterial.WOOD || isInPlaceUpdate) {
            session.updateObjectMaterial(localId, physicalMaterial)
        }
        if (prim.clickAction != ClickAction.TOUCH || isInPlaceUpdate) {
            session.updateObjectClickAction(localId, prim.clickAction)
        }

        var immediatePropertiesApplied = true
        var hasDeferredMaterials = false
        var pbrBaseFetchFailed = false
        var mediaUpdateFailed = false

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
                    logger.warning(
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
                val rawMatId = prim.materialIds.getOrNull(faceIdx)
                val promotedMatId = rawMatId?.let { promotedMaterialMap[it] }
                val resolvedMatId = promotedMatId ?: rawMatId
                val bundledBase = rawMatId?.let { projectPbrMaterials[it] }
                    ?: promotedMatId?.let { projectPbrMaterials[it] }
                val rawBaseMaterial = if (bundledBase != null) {
                    bundledBase
                } else {
                    val isGridHostedBase = resolvedMatId != null &&
                        !MaterialFetcher.isSentinelMaterialId(resolvedMatId) &&
                        !LocalTextureRegistry.isLocalTextureId(resolvedMatId) &&
                        !(promotedMatId == null && rawMatId in bundledMaterialIds)
                    if (isGridHostedBase) {
                        val fetchedBase = if (pendingMaterials.fetchedGridBaseMaterials.containsKey(resolvedMatId)) {
                            pendingMaterials.fetchedGridBaseMaterials[resolvedMatId]
                        } else {
                            currentCoroutineContext().ensureActive()
                            session.fetchBasePbrMaterial(resolvedMatId).also {
                                pendingMaterials.fetchedGridBaseMaterials[resolvedMatId] = it
                            }
                        }
                        if (fetchedBase == null) {
                            logger.warning(
                                "Skipping PBR override on prim '${prim.name}' face $faceIdx: failed to fetch grid base material $resolvedMatId",
                            )
                            pbrBaseFetchFailed = true
                            immediatePropertiesApplied = false
                            continue
                        }
                        fetchedBase
                    } else {
                        null
                    }
                }
                val baseMaterial = rawBaseMaterial?.let {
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
                    logger.warning(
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
                    logger.warning(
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
                    mediaUpdateFailed = true
                    immediatePropertiesApplied = false
                }
            }
        }

        return PrimPropertyApplyResult(
            immediatePropertiesApplied = immediatePropertiesApplied,
            hasDeferredMaterials = hasDeferredMaterials,
            pbrBaseFetchFailed = pbrBaseFetchFailed,
            mediaUpdateFailed = mediaUpdateFailed,
        )
    }

    suspend fun flushPendingMaterials(
        pendingMaterials: PendingMaterialBatches,
        expectedRegionId: String,
        onChunkFlushed: suspend (touchedProjectPrimIds: Set<Long>) -> Unit = {},
    ): MaterialBatchFlushResult {
        val failedMaterialPrimIds = HashSet<Long>()
        for (chunk in pendingMaterials.pbrApplies.chunked(MAX_MATERIAL_UPDATES)) {
            currentCoroutineContext().ensureActive()
            if (session.state.value != ConnectionState.CONNECTED ||
                canonicalRegionIdentity(session.region.value) != expectedRegionId
            ) {
                return MaterialBatchFlushResult.Disconnected
            }
            val chunkQueuedPrimIds = LinkedHashSet<Long>()
            for (entry in chunk) {
                if (session.queueFaceMaterialApply(entry.objectId, entry.side, entry.assetId)) {
                    val _ = chunkQueuedPrimIds.add(entry.projectPrimId)
                } else {
                    val _ = failedMaterialPrimIds.add(entry.projectPrimId)
                }
            }
            if (chunkQueuedPrimIds.isNotEmpty()) {
                if (session.flushMaterialUpdates()) {
                    onChunkFlushed(chunkQueuedPrimIds)
                } else {
                    val _ = failedMaterialPrimIds.addAll(chunkQueuedPrimIds)
                }
            }
        }

        for (chunk in pendingMaterials.pbrOverrides.chunked(MAX_MATERIAL_UPDATES)) {
            currentCoroutineContext().ensureActive()
            if (session.state.value != ConnectionState.CONNECTED ||
                canonicalRegionIdentity(session.region.value) != expectedRegionId
            ) {
                return MaterialBatchFlushResult.Disconnected
            }
            val chunkQueuedPrimIds = LinkedHashSet<Long>()
            for (entry in chunk) {
                if (session.queueFaceMaterialModify(entry.objectId, entry.side, entry.material)) {
                    val _ = chunkQueuedPrimIds.add(entry.projectPrimId)
                } else {
                    val _ = failedMaterialPrimIds.add(entry.projectPrimId)
                }
            }
            if (chunkQueuedPrimIds.isNotEmpty()) {
                if (session.flushMaterialUpdates()) {
                    onChunkFlushed(chunkQueuedPrimIds)
                } else {
                    val _ = failedMaterialPrimIds.addAll(chunkQueuedPrimIds)
                }
            }
        }

        for (chunk in pendingMaterials.legacyMaterials.chunked(MAX_LEGACY_MATERIAL_PUT_ENTRIES)) {
            currentCoroutineContext().ensureActive()
            if (session.state.value != ConnectionState.CONNECTED ||
                canonicalRegionIdentity(session.region.value) != expectedRegionId
            ) {
                return MaterialBatchFlushResult.Disconnected
            }
            val committed = session.commitLegacyFaceMaterialsBatch(chunk.map { it.entry })
            if (committed) {
                val chunkTouchedPrimIds = LinkedHashSet<Long>(chunk.size)
                for (itemEntry in chunk) {
                    val _ = chunkTouchedPrimIds.add(itemEntry.projectPrimId)
                }
                if (chunkTouchedPrimIds.isNotEmpty()) {
                    onChunkFlushed(chunkTouchedPrimIds)
                }
            } else {
                for (itemEntry in chunk) {
                    val _ = failedMaterialPrimIds.add(itemEntry.projectPrimId)
                }
            }
        }

        return MaterialBatchFlushResult.Flushed(failedMaterialPrimIds)
    }

    internal fun sanitizeGltfMaterialTexturesForWire(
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

    internal fun sanitizeMaterialOverrideForWire(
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

    internal fun sanitizeLegacyMaterialForWire(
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
            logger.warning(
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

    internal fun resolveWireTransform(
        localId: Long,
        targetWorldPosition: Vec3,
        targetWorldRotation: Quat,
        parentWorldTransformOverrides: Map<Long, Pair<Vec3, Quat>> = emptyMap(),
    ): Pair<Vec3, Quat> {
        val liveObj = session.scene.get(localId)
        if (liveObj != null && liveObj.parentId != 0L) {
            val parentWorld = parentWorldTransformOverrides[liveObj.parentId]
                ?: session.scene.get(liveObj.parentId)?.let { session.scene.worldTransform(it) }
            if (parentWorld != null) {
                val (pPos, pRot) = parentWorld
                val pRotInv = pRot.normalized().inverse()
                val localPos = pRotInv.rotate(targetWorldPosition - pPos)
                val localRot = (pRotInv * targetWorldRotation.normalized()).normalized()
                return localPos to localRot
            }
        }
        return targetWorldPosition to targetWorldRotation.normalized()
    }

    internal fun applyPromotedTextures(
        entry: TextureEntry,
        promotedMap: Map<UUID, UUID>,
    ): TextureEntry {
        if (promotedMap.isEmpty()) return entry
        val nextDefaultTex = promotedMap[entry.default.textureId] ?: entry.default.textureId
        val nextDefault = if (nextDefaultTex != entry.default.textureId) {
            entry.default.copy(textureId = nextDefaultTex)
        } else {
            entry.default
        }
        val nextFaces = HashMap<Int, FaceAppearance>(entry.explicitFaces.size)
        var changed = nextDefault !== entry.default
        for (faceIdx in entry.explicitFaces) {
            val face = entry.face(faceIdx)
            val promoted = promotedMap[face.textureId]
            if (promoted != null && promoted != face.textureId) {
                nextFaces[faceIdx] = face.copy(textureId = promoted)
                changed = true
            } else {
                nextFaces[faceIdx] = face
            }
        }
        return if (changed) TextureEntry(default = nextDefault, faces = nextFaces) else entry
    }

    internal fun collectLegacyMaterialFacesToClear(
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

    private fun defaultBlankTextureEntry(): TextureEntry = TextureEntry(
        default = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        ),
        faces = emptyMap(),
    )

    companion object {
        private val logger: Logger = Logger.getLogger(StudioPlanRezCoordinator::class.java.name)
        private const val MAX_LEGACY_MATERIAL_PUT_ENTRIES: Int = 255
    }
}

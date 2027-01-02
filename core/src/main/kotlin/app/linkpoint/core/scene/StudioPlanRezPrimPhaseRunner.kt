package app.linkpoint.core.scene

import app.linkpoint.core.model.ConnectionState
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.Instant
import java.util.UUID

internal class StudioPlanRezPrimPhaseState(
    val pendingMaterials: PendingMaterialBatches,
    val deferredSyncHashTargets: LinkedHashMap<Long, String>,
    val pendingPhase4SyncHashTargets: LinkedHashMap<Long, String>,
    val phase4DeferredTopologyPrimIds: HashSet<Long>,
    val compensatedUnchangedLocalIds: HashSet<Long>,
    val failedMaterialPrimIds: LinkedHashSet<Long>,
    val failedMediaPrimIds: LinkedHashSet<Long>,
)

internal sealed interface StudioPlanRezPrimPhaseResult {
    data class EarlyOutcome(val outcome: StudioPlanRezOutcome) : StudioPlanRezPrimPhaseResult
    data class Completed(val state: StudioPlanRezPrimPhaseState) : StudioPlanRezPrimPhaseResult
}

/**
 * Executes Studio Plan Rez Phase 3 (sequential prim rezzing and in-place reconciliation).
 */
internal class StudioPlanRezPrimPhaseRunner(
    private val session: StudioPlanRezSession,
    private val primCorrelator: RezzedPrimCorrelator,
    private val propertyApplier: StudioPlanPrimPropertyApplier,
    private val linksetReconciler: StudioPlanLinksetReconciler,
) {
    suspend fun run(
        ctx: StudioPlanRezExecutionContext,
        reconcilePlan: StudioBuildReconcilePlan,
        targetTopologyByProjectPrim: Map<Long, ProjectPrimLinksetTopology>,
    ): StudioPlanRezPrimPhaseResult = with(ctx) {
        val knownLocalIds = HashSet<Long>()
        session.scene.forEachObject { obj -> val _ = knownLocalIds.add(obj.localId) }

        // Phase 3: Sequential prim rez / in-place reconciliation.
        val pendingMaterials = PendingMaterialBatches()
        val deferredSyncHashTargets = LinkedHashMap<Long, String>()
        val pendingPhase4SyncHashTargets = LinkedHashMap<Long, String>()
        val phase4DeferredTopologyPrimIds = HashSet<Long>()
        val updatedLiveWorldTransforms = HashMap<Long, Pair<Vec3, Quat>>()
        val movedOrRotatedLiveParentIds = HashSet<Long>()
        val compensatedUnchangedLocalIds = HashSet<Long>()

        fun hasMovedLiveAncestor(localId: Long): Boolean {
            var depth = 0
            val visited = HashSet<Long>()
            val _ = visited.add(localId)
            var parentId = session.scene.get(localId)?.parentId ?: 0L
            while (parentId != 0L && visited.add(parentId) && depth < 8) {
                if (parentId in movedOrRotatedLiveParentIds) return true
                parentId = session.scene.get(parentId)?.parentId ?: 0L
                depth += 1
            }
            return false
        }

        fun hasWorldTransformChanged(
            previousPosition: Vec3,
            previousRotation: Quat,
            targetPosition: Vec3,
            targetRotation: Quat,
        ): Boolean {
            val dx = targetPosition.x - previousPosition.x
            val dy = targetPosition.y - previousPosition.y
            val dz = targetPosition.z - previousPosition.z
            if (dx * dx + dy * dy + dz * dz > 1e-10f) return true
            val prevRot = previousRotation.normalized()
            val nextRot = targetRotation.normalized()
            val dot = prevRot.x * nextRot.x +
                prevRot.y * nextRot.y +
                prevRot.z * nextRot.z +
                prevRot.w * nextRot.w
            val sign = if (dot < 0f) -1f else 1f
            return kotlin.math.abs(prevRot.x - nextRot.x * sign) > 1e-5f ||
                kotlin.math.abs(prevRot.y - nextRot.y * sign) > 1e-5f ||
                kotlin.math.abs(prevRot.z - nextRot.z * sign) > 1e-5f ||
                kotlin.math.abs(prevRot.w - nextRot.w * sign) > 1e-5f
        }

        val failedMaterialPrimIds = LinkedHashSet<Long>()
        val failedMediaPrimIds = LinkedHashSet<Long>()
        val phase3Items = linksetReconciler.orderPhase3Items(
            items = reconcilePlan.items,
            conflictResolution = conflictResolution,
        )
        for (item in phase3Items) {
            val prim = item.prim
            val isRoot = prim.parentId == 0L

            when (item.kind) {
                StudioBuildReconcileActionKind.SKIP_UNCHANGED -> {
                    item.existingLocalId?.let { existingId ->
                        if (hasMovedLiveAncestor(existingId)) {
                            currentCoroutineContext().ensureActive()
                            if (session.state.value != ConnectionState.CONNECTED) {
                                return StudioPlanRezPrimPhaseResult.EarlyOutcome(
                                    StudioPlanRezOutcome.Interrupted(
                                        rezzedCount = rezzedCount,
                                        localIds = trackedLocalIds.toList(),
                                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                                            rezzedCount = rezzedCount,
                                            totalPrims = project.prims.size,
                                        ),
                                    ),
                                )
                            }
                            val (wirePosition, wireRotation) = propertyApplier.resolveWireTransform(
                                localId = existingId,
                                targetWorldPosition = item.targetPosition,
                                targetWorldRotation = item.targetRotation,
                                parentWorldTransformOverrides = updatedLiveWorldTransforms,
                            )
                            session.editObjectTransform(
                                localId = existingId,
                                position = wirePosition,
                                rotationXyz = wireRotation.toPackedXyz(),
                                scale = null,
                            )
                            updatedLiveWorldTransforms[existingId] =
                                item.targetPosition to item.targetRotation.normalized()
                            val _ = compensatedUnchangedLocalIds.add(existingId)
                        }
                        trackedLocalIds += existingId
                        liveLocalIdsByProjectPrim[prim.localId] = existingId
                    }
                    skippedCount += 1
                    continue
                }

                StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT -> {
                    if (conflictResolution != StudioBuildConflictResolution.OVERWRITE_REMOTE) {
                        item.existingLocalId?.let { existingId ->
                            trackedLocalIds += existingId
                            liveLocalIdsByProjectPrim[prim.localId] = existingId
                        }
                        skippedCount += 1
                        continue
                    }
                }

                StudioBuildReconcileActionKind.UPDATE_IN_PLACE,
                StudioBuildReconcileActionKind.REZ_NEW,
                -> Unit
            }

            currentCoroutineContext().ensureActive()
            if (session.state.value != ConnectionState.CONNECTED) {
                return StudioPlanRezPrimPhaseResult.EarlyOutcome(
                    StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                            rezzedCount = rezzedCount,
                            totalPrims = project.prims.size,
                        ),
                    ),
                )
            }

            val isInPlaceUpdate = !item.requiresReplacement && (
                item.kind == StudioBuildReconcileActionKind.UPDATE_IN_PLACE ||
                    item.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT
                )
            val isReplacement = item.requiresReplacement && item.existingLocalId != null && (
                item.kind == StudioBuildReconcileActionKind.UPDATE_IN_PLACE ||
                    item.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT
                )

            if (isInPlaceUpdate && item.existingLocalId != null) {
                val existingLocalId = item.existingLocalId
                val previousWorldTransform = session.scene.get(existingLocalId)?.let { liveObj ->
                    session.scene.worldTransform(liveObj) ?: (liveObj.position to liveObj.rotation.normalized())
                }
                onProgress(
                    StudioPlanRezProgress(
                        phase = StudioPlanRezPhase.UPDATING_PRIMS,
                        currentStep = completedSteps + 1,
                        totalSteps = totalSteps,
                        rezzedPrimsCount = rezzedCount,
                        totalPrimsCount = project.prims.size,
                        uploadedTexturesCount = uploadedTexturesCount,
                        totalTexturesCount = textureUploadQueue.size,
                        activeLabel = prim.name,
                        updatedPrimsCount = updatedCount,
                        uploadedMaterialsCount = uploadedMaterialsCount,
                        totalMaterialsCount = materialUploadQueue.size,
                    ),
                )
                val applyResult = propertyApplier.applyPrimProperties(
                    localId = existingLocalId,
                    fullId = item.existingFullId,
                    prim = prim,
                    targetPosition = item.targetPosition,
                    targetRotation = item.targetRotation,
                    promotedTextureMap = promotedTextureMap,
                    promotedMaterialMap = promotedMaterialMap,
                    bundledTextureIds = bundledTextureIds,
                    bundledMaterialIds = bundledMaterialIds,
                    projectPbrMaterials = uploadPlan.resolvedPbrMaterials,
                    isInPlaceUpdate = true,
                    pendingMaterials = pendingMaterials,
                    parentWorldTransformOverrides = updatedLiveWorldTransforms,
                    bundledSculptIds = bundledSculptIds,
                )
                updatedLiveWorldTransforms[existingLocalId] =
                    item.targetPosition to item.targetRotation.normalized()
                if (previousWorldTransform != null &&
                    hasWorldTransformChanged(
                        previousPosition = previousWorldTransform.first,
                        previousRotation = previousWorldTransform.second,
                        targetPosition = item.targetPosition,
                        targetRotation = item.targetRotation,
                    )
                ) {
                    val _ = movedOrRotatedLiveParentIds.add(existingLocalId)
                }
                if (applyResult.pbrBaseFetchFailed) {
                    val _ = failedMaterialPrimIds.add(prim.localId)
                }
                if (applyResult.mediaUpdateFailed) {
                    val _ = failedMediaPrimIds.add(prim.localId)
                }
                if (!PCode.isFoliage(prim.pcode)) {
                    val flags = StudioPlanFlags.fromUpdateFlags(prim.updateFlags)
                    if (flags.usePhysics || flags.isTemporary) {
                        deferredFlagFinalizations += existingLocalId to flags
                    }
                }
                trackedLocalIds += existingLocalId
                liveLocalIdsByProjectPrim[prim.localId] = existingLocalId
                val _ = syncedProjectPrimIds.add(prim.localId)
                updatedCount += 1
                completedSteps += 1

                val updatedLiveObj = session.scene.get(existingLocalId)
                val resolvedFullId = updatedLiveObj?.fullId ?: item.existingFullId
                if (resolvedFullId != null) {
                    val updatedProps = resolveAppliedObjectProperties(
                        fullId = resolvedFullId,
                        prim = prim,
                        cachedProps = session.objectProperties.value[resolvedFullId],
                    )
                    val priorRecord = manifestPrims[prim.localId]
                    val targetTopo = targetTopologyByProjectPrim.getValue(prim.localId)
                    val topologyChanged = priorRecord == null ||
                        priorRecord.lastSyncedLinksetRootProjectId != targetTopo.rootProjectId ||
                        priorRecord.lastSyncedLinkOrderIndex != targetTopo.childOrderIndex
                    val targetRootLiveId = if (targetTopo.isRoot) {
                        existingLocalId
                    } else {
                        liveLocalIdsByProjectPrim[targetTopo.rootProjectId]
                            ?: reconcilePlan.items.firstOrNull { it.prim.localId == targetTopo.rootProjectId }?.existingLocalId
                    }
                    val liveLinkMismatch = updatedLiveObj != null && (
                        (targetTopo.isRoot && updatedLiveObj.parentId != 0L) ||
                            (!targetTopo.isRoot && (targetRootLiveId == null || updatedLiveObj.parentId != targetRootLiveId))
                        )
                    val deferTopologyCommit = topologyChanged || liveLinkMismatch
                    val syncedHash = if (deferTopologyCommit) {
                        priorRecord?.lastSyncedPropertyHash.orEmpty()
                    } else if (applyResult.immediatePropertiesApplied && !applyResult.hasDeferredMaterials) {
                        item.projectPropertyHash
                    } else {
                        ""
                    }
                    if (applyResult.immediatePropertiesApplied) {
                        if (applyResult.hasDeferredMaterials) {
                            deferredSyncHashTargets[prim.localId] = item.projectPropertyHash
                            if (deferTopologyCommit) {
                                val _ = phase4DeferredTopologyPrimIds.add(prim.localId)
                            }
                        } else if (deferTopologyCommit) {
                            pendingPhase4SyncHashTargets[prim.localId] = item.projectPropertyHash
                        }
                    }
                    manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                        localPrimId = prim.localId,
                        gridFullId = resolvedFullId.toString(),
                        lastGridLocalId = existingLocalId,
                        lastSyncedPropertyHash = syncedHash,
                        lastLivePropertyHash = updatedLiveObj?.let {
                            computeLiveObjectHash(it, session.scene, updatedProps)
                        },
                        isLinksetRoot = if (deferTopologyCommit && priorRecord != null) {
                            priorRecord.isLinksetRoot
                        } else {
                            targetTopo.isRoot
                        },
                        updatedAtUtc = Instant.now().toString(),
                        lastSyncedLinksetRootProjectId = if (deferTopologyCommit) {
                            priorRecord?.lastSyncedLinksetRootProjectId
                        } else {
                            targetTopo.rootProjectId
                        },
                        lastSyncedLinkOrderIndex = if (deferTopologyCommit) {
                            priorRecord?.lastSyncedLinkOrderIndex
                        } else {
                            targetTopo.childOrderIndex
                        },
                    )
                    manifestDirty = true
                    persistManifestSnapshot()
                }
            } else {
                onProgress(
                    StudioPlanRezProgress(
                        phase = StudioPlanRezPhase.REZZING_PRIMS,
                        currentStep = completedSteps + 1,
                        totalSteps = totalSteps,
                        rezzedPrimsCount = rezzedCount,
                        totalPrimsCount = project.prims.size,
                        uploadedTexturesCount = uploadedTexturesCount,
                        totalTexturesCount = textureUploadQueue.size,
                        activeLabel = prim.name,
                        updatedPrimsCount = updatedCount,
                        uploadedMaterialsCount = uploadedMaterialsCount,
                        totalMaterialsCount = materialUploadQueue.size,
                    ),
                )
                val isFoliage = PCode.isFoliage(prim.pcode)
                val preset = if (isFoliage) null else inferPrimPreset(prim.params)
                val rezTarget = if (isFoliage) {
                    primCorrelator.rezFoliage(
                        pcode = prim.pcode,
                        speciesId = prim.treeSpecies,
                        addFlags = SimObject.FLAGS_CREATE_SELECTED,
                    )
                } else {
                    primCorrelator.rezPrim(
                        preset = preset!!,
                        addFlags = SimObject.FLAGS_CREATE_SELECTED,
                    )
                } ?: return StudioPlanRezPrimPhaseResult.EarlyOutcome(
                    StudioPlanRezOutcome.Failed(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        failureReason = StudioPlanRezFailureReason.RezBlockedBySession(primName = prim.name),
                    ),
                )

                val matched = if (isFoliage) {
                    primCorrelator.awaitNextRezzedFoliage(
                        knownLocalIds = knownLocalIds,
                        rezTarget = rezTarget,
                        pcode = prim.pcode,
                        speciesId = prim.treeSpecies,
                    )
                } else {
                    primCorrelator.awaitNextRezzedPrim(
                        knownLocalIds = knownLocalIds,
                        rezTarget = rezTarget,
                        preset = preset!!,
                    )
                } ?: return StudioPlanRezPrimPhaseResult.EarlyOutcome(
                    if (session.state.value != ConnectionState.CONNECTED) {
                        StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAwaitingObjectUpdate(
                                primName = prim.name,
                            ),
                        )
                    } else {
                        StudioPlanRezOutcome.Failed(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            failureReason = StudioPlanRezFailureReason.ObjectUpdateTimedOut(primName = prim.name),
                        )
                    },
                )

                val assignedLocalId = matched.localId
                val _ = knownLocalIds.add(assignedLocalId)
                trackedLocalIds += assignedLocalId
                liveLocalIdsByProjectPrim[prim.localId] = assignedLocalId
                val _ = newlyRezzedLocalIds.add(assignedLocalId)
                rezzedCount += 1

                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    val liveObj = session.scene.get(assignedLocalId)
                    liveObj?.fullId?.let { fullId ->
                        manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                            localPrimId = prim.localId,
                            gridFullId = fullId.toString(),
                            lastGridLocalId = assignedLocalId,
                            lastSyncedPropertyHash = "",
                            lastLivePropertyHash = computeLiveObjectHash(
                                liveObj,
                                session.scene,
                                session.objectProperties.value[fullId],
                            ),
                            isLinksetRoot = isRoot,
                            updatedAtUtc = Instant.now().toString(),
                        )
                        manifestDirty = true
                        persistManifestSnapshot()
                    }
                    return StudioPlanRezPrimPhaseResult.EarlyOutcome(
                        StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrim(
                                primName = prim.name,
                            ),
                        ),
                    )
                }

                val liveBeforeApply = session.scene.get(assignedLocalId)
                val preApplyFullId = liveBeforeApply?.fullId
                if (!isFoliage &&
                    preApplyFullId != null &&
                    session.hasObjectMediaCapability &&
                    prim.mediaEntries.any { it != null }
                ) {
                    manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                        localPrimId = prim.localId,
                        gridFullId = preApplyFullId.toString(),
                        lastGridLocalId = assignedLocalId,
                        lastSyncedPropertyHash = "",
                        lastLivePropertyHash = null,
                        isLinksetRoot = isRoot,
                        updatedAtUtc = Instant.now().toString(),
                    )
                    manifestDirty = true
                    persistManifestSnapshot()
                }
                val applyResult = propertyApplier.applyPrimProperties(
                    localId = assignedLocalId,
                    fullId = liveBeforeApply?.fullId,
                    prim = prim,
                    targetPosition = item.targetPosition,
                    targetRotation = item.targetRotation,
                    promotedTextureMap = promotedTextureMap,
                    promotedMaterialMap = promotedMaterialMap,
                    bundledTextureIds = bundledTextureIds,
                    bundledMaterialIds = bundledMaterialIds,
                    projectPbrMaterials = uploadPlan.resolvedPbrMaterials,
                    isInPlaceUpdate = false,
                    pendingMaterials = pendingMaterials,
                    bundledSculptIds = bundledSculptIds,
                )
                if (applyResult.pbrBaseFetchFailed) {
                    val _ = failedMaterialPrimIds.add(prim.localId)
                }
                if (applyResult.mediaUpdateFailed) {
                    val _ = failedMediaPrimIds.add(prim.localId)
                }
                if (!isFoliage) {
                    val flags = StudioPlanFlags.fromUpdateFlags(prim.updateFlags)
                    if (flags.usePhysics || flags.isTemporary) {
                        deferredFlagFinalizations += assignedLocalId to flags
                    }
                }
                if (matched.needsDeselect) {
                    pendingDeselectLocalIds += assignedLocalId
                }

                val _ = syncedProjectPrimIds.add(prim.localId)
                val liveAfterApply = session.scene.get(assignedLocalId)
                val confirmedFullId = liveAfterApply?.fullId ?: liveBeforeApply?.fullId
                if (confirmedFullId != null) {
                    val confirmedProps = resolveAppliedObjectProperties(
                        fullId = confirmedFullId,
                        prim = prim,
                        cachedProps = session.objectProperties.value[confirmedFullId],
                    )
                    val targetTopo = targetTopologyByProjectPrim.getValue(prim.localId)
                    val deferTopologyCommit = !targetTopo.isRoot
                    val syncedHash = if (deferTopologyCommit) {
                        ""
                    } else if (applyResult.immediatePropertiesApplied && !applyResult.hasDeferredMaterials) {
                        item.projectPropertyHash
                    } else {
                        ""
                    }
                    if (applyResult.immediatePropertiesApplied) {
                        if (applyResult.hasDeferredMaterials) {
                            deferredSyncHashTargets[prim.localId] = item.projectPropertyHash
                            if (deferTopologyCommit) {
                                val _ = phase4DeferredTopologyPrimIds.add(prim.localId)
                            }
                        } else if (deferTopologyCommit) {
                            pendingPhase4SyncHashTargets[prim.localId] = item.projectPropertyHash
                        }
                    }
                    manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                        localPrimId = prim.localId,
                        gridFullId = confirmedFullId.toString(),
                        lastGridLocalId = assignedLocalId,
                        lastSyncedPropertyHash = syncedHash,
                        lastLivePropertyHash = liveAfterApply?.let {
                            computeLiveObjectHash(it, session.scene, confirmedProps)
                        },
                        isLinksetRoot = targetTopo.isRoot,
                        updatedAtUtc = Instant.now().toString(),
                        lastSyncedLinksetRootProjectId = if (deferTopologyCommit) null else targetTopo.rootProjectId,
                        lastSyncedLinkOrderIndex = if (deferTopologyCommit) null else targetTopo.childOrderIndex,
                    )
                    manifestDirty = true
                    persistManifestSnapshot()

                    if (isReplacement &&
                        session.state.value == ConnectionState.CONNECTED &&
                        canonicalRegionIdentity(session.region.value) == regionId
                    ) {
                        val supersededFullId = item.existingFullId?.takeUnless { it == UUID(0L, 0L) }
                        val supersededObj = supersededFullId?.let { fullId ->
                            session.scene.findByFullId(fullId)
                                ?.takeIf { it.fullId == fullId && session.scene.get(it.localId)?.fullId == fullId }
                        } ?: session.scene.get(item.existingLocalId)?.takeIf {
                            supersededFullId == null || it.fullId == supersededFullId
                        }
                        if (supersededObj != null && supersededObj.localId != assignedLocalId) {
                            val oldLiveId = supersededObj.localId
                            val expectedOldFullId = supersededObj.fullId
                            val survivingLiveIds = buildSet {
                                val _ = addAll(liveLocalIdsByProjectPrim.values)
                                for (planItem in reconcilePlan.items) {
                                    if (planItem.prim.localId != prim.localId && !planItem.requiresReplacement) {
                                        planItem.existingLocalId?.let { val _ = add(it) }
                                    }
                                }
                            }
                            val liveChildren = linksetReconciler.findLiveChildren(oldLiveId)
                            val isChild = supersededObj.parentId != 0L
                            if (isChild || liveChildren.isNotEmpty()) {
                                val idsToDelink = when {
                                    isChild && liveChildren.isNotEmpty() -> listOf(oldLiveId) + liveChildren
                                    isChild -> listOf(oldLiveId)
                                    else -> liveChildren
                                }
                                if (expectedOldFullId == null || session.scene.get(oldLiveId)?.fullId == expectedOldFullId) {
                                    session.delinkObjects(idsToDelink)
                                    val _ = linksetReconciler.awaitPrimSafeToDelete(oldLiveId, survivingLiveIds)
                                }
                            }
                            if (session.state.value == ConnectionState.CONNECTED &&
                                canonicalRegionIdentity(session.region.value) == regionId &&
                                (expectedOldFullId == null || session.scene.get(oldLiveId)?.fullId == expectedOldFullId) &&
                                linksetReconciler.isPrimSafeToDelete(oldLiveId, survivingLiveIds)
                            ) {
                                session.deleteObject(oldLiveId)
                                deletedCount += 1
                            }
                        }
                    }
                }
                completedSteps += 1
            }
        }

        return StudioPlanRezPrimPhaseResult.Completed(
            StudioPlanRezPrimPhaseState(
                pendingMaterials = pendingMaterials,
                deferredSyncHashTargets = deferredSyncHashTargets,
                pendingPhase4SyncHashTargets = pendingPhase4SyncHashTargets,
                phase4DeferredTopologyPrimIds = phase4DeferredTopologyPrimIds,
                compensatedUnchangedLocalIds = compensatedUnchangedLocalIds,
                failedMaterialPrimIds = failedMaterialPrimIds,
                failedMediaPrimIds = failedMediaPrimIds,
            ),
        )
    }
}

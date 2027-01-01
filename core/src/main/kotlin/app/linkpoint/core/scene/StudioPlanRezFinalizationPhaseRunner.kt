package app.linkpoint.core.scene

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.sim.LocalScenePrim
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.time.Instant
import java.util.UUID

/**
 * Executes Studio Plan Rez post-rez finalization phases:
 * Phase 3.25 (material batch flush), Phase 3.5 (deletions), Phase 4 (delink and link),
 * and Phase 5 (deferred physics/temporary flags).
 */
internal class StudioPlanRezFinalizationPhaseRunner(
    private val session: StudioPlanRezSession,
    private val propertyApplier: StudioPlanPrimPropertyApplier,
    private val linksetReconciler: StudioPlanLinksetReconciler,
) {
    suspend fun run(
        ctx: StudioPlanRezExecutionContext,
        reconcilePlan: StudioBuildReconcilePlan,
        projectPrimsById: Map<Long, LocalScenePrim>,
        targetTopologyByProjectPrim: Map<Long, ProjectPrimLinksetTopology>,
        phase3: StudioPlanRezPrimPhaseState,
    ): StudioPlanRezOutcome = with(ctx) {
        val pendingMaterials = phase3.pendingMaterials
        val deferredSyncHashTargets = phase3.deferredSyncHashTargets
        val pendingPhase4SyncHashTargets = phase3.pendingPhase4SyncHashTargets
        val phase4DeferredTopologyPrimIds = phase3.phase4DeferredTopologyPrimIds
        val compensatedUnchangedLocalIds = phase3.compensatedUnchangedLocalIds
        val failedMaterialPrimIds = phase3.failedMaterialPrimIds
        val failedMediaPrimIds = phase3.failedMediaPrimIds

        // Phase 3.25: Flush cross-prim material batches before Phase 4 delinking, linking, and
        // deferred physics/temporary flag finalization.
        if (pendingMaterials.isNotEmpty()) {
            fun refreshLiveHashesForPrims(projectPrimIds: Iterable<Long>) {
                for (projectPrimId in projectPrimIds) {
                    val existingRecord = manifestPrims[projectPrimId] ?: continue
                    val liveObj = liveLocalIdsByProjectPrim[projectPrimId]?.let { session.scene.get(it) } ?: continue
                    val cachedProps = liveObj.fullId?.let { session.objectProperties.value[it] }
                    val refreshedProps = resolveAppliedObjectPropertiesOrCached(
                        fullId = liveObj.fullId,
                        prim = projectPrimsById[projectPrimId],
                        cachedProps = cachedProps,
                    )
                    val refreshedLiveHash = computeLiveObjectHash(liveObj, session.scene, refreshedProps)
                    if (existingRecord.lastLivePropertyHash != refreshedLiveHash) {
                        manifestPrims[projectPrimId] = existingRecord.copy(
                            lastLivePropertyHash = refreshedLiveHash,
                            updatedAtUtc = Instant.now().toString(),
                        )
                        manifestDirty = true
                    }
                }
            }

            val flushResult = propertyApplier.flushPendingMaterials(
                pendingMaterials = pendingMaterials,
                expectedRegionId = regionId,
                onChunkFlushed = { touchedPrimIds ->
                    refreshLiveHashesForPrims(touchedPrimIds)
                    if (manifestDirty) {
                        persistManifestSnapshot()
                    }
                },
            )
            when (flushResult) {
                MaterialBatchFlushResult.Disconnected -> {
                    refreshLiveHashesForPrims(deferredSyncHashTargets.keys)
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                            rezzedCount = rezzedCount,
                            totalPrims = project.prims.size,
                        ),
                    )
                }

                is MaterialBatchFlushResult.Flushed -> {
                    val _ = failedMaterialPrimIds.addAll(flushResult.failedMaterialPrimIds)
                    for ((projectPrimId, targetHash) in deferredSyncHashTargets) {
                        if (projectPrimId in flushResult.failedMaterialPrimIds) continue
                        val existingRecord = manifestPrims[projectPrimId] ?: continue
                        val liveObj = liveLocalIdsByProjectPrim[projectPrimId]?.let { session.scene.get(it) }
                        val cachedProps = liveObj?.fullId?.let { session.objectProperties.value[it] }
                        val refreshedProps = resolveAppliedObjectPropertiesOrCached(
                            fullId = liveObj?.fullId,
                            prim = projectPrimsById[projectPrimId],
                            cachedProps = cachedProps,
                        )
                        if (projectPrimId in phase4DeferredTopologyPrimIds) {
                            pendingPhase4SyncHashTargets[projectPrimId] = targetHash
                            manifestPrims[projectPrimId] = existingRecord.copy(
                                lastLivePropertyHash = liveObj?.let {
                                    computeLiveObjectHash(it, session.scene, refreshedProps)
                                } ?: existingRecord.lastLivePropertyHash,
                                updatedAtUtc = Instant.now().toString(),
                            )
                        } else {
                            manifestPrims[projectPrimId] = existingRecord.copy(
                                lastSyncedPropertyHash = targetHash,
                                lastLivePropertyHash = liveObj?.let {
                                    computeLiveObjectHash(it, session.scene, refreshedProps)
                                } ?: existingRecord.lastLivePropertyHash,
                                updatedAtUtc = Instant.now().toString(),
                            )
                        }
                        manifestDirty = true
                    }
                    if (manifestDirty) {
                        persistManifestSnapshot()
                    }
                }
            }
        }

        // Phase 3.5: Process manifest prims removed from project.prims according to deletionPolicy.
        if (reconcilePlan.removedItems.isNotEmpty()) {
            val survivingLiveIds = liveLocalIdsByProjectPrim.values.toSet()
            when (deletionPolicy) {
                StudioBuildDeletionPolicy.UNTRACK_ONLY -> {
                    for (removed in reconcilePlan.removedItems) {
                        if (manifestPrims.remove(removed.localPrimId) != null) {
                            untrackedCount += 1
                            manifestDirty = true
                        }
                    }
                    if (manifestDirty) {
                        persistManifestSnapshot()
                    }
                }

                StudioBuildDeletionPolicy.DELETE_REMOTE -> {
                    for (removed in reconcilePlan.removedItems) {
                        currentCoroutineContext().ensureActive()
                        if (session.state.value != ConnectionState.CONNECTED || canonicalRegionIdentity(session.region.value) != regionId) {
                            return StudioPlanRezOutcome.Interrupted(
                                rezzedCount = rezzedCount,
                                localIds = trackedLocalIds.toList(),
                                interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                            )
                        }
                        val expectedFullId = removed.manifestRecord.gridFullUuidOrNull()
                            ?.takeUnless { it == UUID(0L, 0L) } ?: continue
                        val liveObj = session.scene.findByFullId(expectedFullId)
                            ?.takeIf { it.fullId == expectedFullId && session.scene.get(it.localId)?.fullId == expectedFullId }
                        if (liveObj == null) {
                            val localOccupant = removed.manifestRecord.lastGridLocalId?.let { session.scene.get(it) }
                            if (removed.isLiveInScene ||
                                (localOccupant != null && (localOccupant.fullId == null || localOccupant.fullId == expectedFullId))
                            ) {
                                continue
                            }
                            if (manifestPrims.remove(removed.localPrimId) != null) {
                                untrackedCount += 1
                                manifestDirty = true
                            }
                            persistManifestSnapshot()
                            continue
                        }
                        val liveId = liveObj.localId
                        val liveChildren = linksetReconciler.findLiveChildren(liveId)
                        val isChild = liveObj.parentId != 0L
                        if (isChild || liveChildren.isNotEmpty()) {
                            val idsToDelink = when {
                                isChild && liveChildren.isNotEmpty() -> listOf(liveId) + liveChildren
                                isChild -> listOf(liveId)
                                else -> liveChildren
                            }
                            if (session.scene.get(liveId)?.fullId != expectedFullId) continue
                            session.delinkObjects(idsToDelink)
                            val _ = linksetReconciler.awaitPrimSafeToDelete(liveId, survivingLiveIds)
                        }
                        if (session.state.value != ConnectionState.CONNECTED || canonicalRegionIdentity(session.region.value) != regionId) {
                            return StudioPlanRezOutcome.Interrupted(
                                rezzedCount = rezzedCount,
                                localIds = trackedLocalIds.toList(),
                                interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                            )
                        }
                        if (session.scene.get(liveId)?.fullId != expectedFullId) continue
                        if (!linksetReconciler.isPrimSafeToDelete(liveId, survivingLiveIds)) {
                            continue
                        }
                        if (session.scene.get(liveId)?.fullId != expectedFullId) continue
                        session.deleteObject(liveId)
                        val _ = manifestPrims.remove(removed.localPrimId)
                        deletedCount += 1
                        manifestDirty = true
                        persistManifestSnapshot()
                    }
                }
            }
        }

        // Phase 4: Delink detached or re-parented prims, then partition project.prims into
        // independent linksets by parentId and link every unlinked linkset.
        // Region-local IDs may be recycled while waiting for simulator confirmation.
        // Reuse the global UUIDs already recorded during this sync; missing identity is not confirmation.
        val expectedPhase4Ids = liveLocalIdsByProjectPrim.mapNotNull { (projectId, liveId) ->
            manifestPrims[projectId]?.gridFullUuidOrNull()
                ?.takeUnless { it == UUID(0L, 0L) }
                ?.let { liveId to it }
        }.toMap()
        val orderDivergentRoots = linksetReconciler.findOrderDivergentLinksetRoots(
            prims = project.prims,
            liveLocalIdsByProjectPrim = liveLocalIdsByProjectPrim,
            expectedIds = expectedPhase4Ids,
            syncedRecordsByProjectPrim = manifestPrims,
        )
        val orderDivergentRootLiveIds = orderDivergentRoots.mapNotNull { liveLocalIdsByProjectPrim[it] }.toSet()
        val delinkIds = linksetReconciler.collectDelinkIds(
            prims = project.prims,
            liveLocalIdsByProjectPrim = liveLocalIdsByProjectPrim,
            expectedIds = expectedPhase4Ids,
            syncedRecordsByProjectPrim = manifestPrims,
        )
        val delinkedLocalIds = HashSet<Long>(delinkIds.size)
        val unconfirmedDelinkLocalIds = HashSet<Long>()
        var emittedLinkingProgress = false
        if (delinkIds.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            if (session.state.value != ConnectionState.CONNECTED ||
                canonicalRegionIdentity(session.region.value) != regionId
            ) {
                return StudioPlanRezOutcome.Interrupted(
                    rezzedCount = rezzedCount,
                    localIds = trackedLocalIds.toList(),
                    interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                        rezzedCount = rezzedCount,
                    ),
                )
            }
            onProgress(
                StudioPlanRezProgress(
                    phase = StudioPlanRezPhase.LINKING,
                    currentStep = completedSteps + 1,
                    totalSteps = totalSteps,
                    rezzedPrimsCount = rezzedCount,
                    totalPrimsCount = project.prims.size,
                    uploadedTexturesCount = uploadedTexturesCount,
                    totalTexturesCount = textureUploadQueue.size,
                    activeLabel = project.manifest.projectName,
                    updatedPrimsCount = updatedCount,
                    uploadedMaterialsCount = uploadedMaterialsCount,
                    totalMaterialsCount = materialUploadQueue.size,
                ),
            )
            emittedLinkingProgress = true
            val eligibleDelinkIds = delinkIds.filter { id ->
                val expected = expectedPhase4Ids[id]
                expected != null && session.scene.get(id)?.fullId == expected
            }
            if (eligibleDelinkIds.isNotEmpty()) {
                session.delinkObjects(eligibleDelinkIds)
            }
            val confirmedDelinkIds = linksetReconciler.awaitPrimsDelinked(eligibleDelinkIds, regionId, expectedPhase4Ids)
            if (session.state.value != ConnectionState.CONNECTED ||
                canonicalRegionIdentity(session.region.value) != regionId
            ) {
                return StudioPlanRezOutcome.Interrupted(
                    rezzedCount = rezzedCount,
                    localIds = trackedLocalIds.toList(),
                    interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                        rezzedCount = rezzedCount,
                    ),
                )
            }
            val _ = delinkedLocalIds.addAll(confirmedDelinkIds)
            for (id in delinkIds) {
                if (id !in confirmedDelinkIds) {
                    val _ = unconfirmedDelinkLocalIds.add(id)
                }
            }
        }

        val linksetGroups = linksetReconciler.buildLinksetGroups(project.prims, liveLocalIdsByProjectPrim)
        val linksetsNeedingLink = linksetGroups.filter { group ->
            val rootLiveId = group.first()
            rootLiveId in orderDivergentRootLiveIds ||
                group.any { it in newlyRezzedLocalIds || it in delinkedLocalIds } ||
                group.drop(1).any { childLiveId ->
                    val liveChild = session.scene.get(childLiveId)
                    liveChild == null || liveChild.parentId != rootLiveId
                }
        }
        val eligibleLinksetsNeedingLink = linksetsNeedingLink.filterNot { group ->
            group.any { it in unconfirmedDelinkLocalIds } ||
                linksetReconciler.hasUnavailableLinksetMember(group, expectedPhase4Ids)
        }
        val skippedLinksetCount = linksetsNeedingLink.size - eligibleLinksetsNeedingLink.size
        val confirmedLinkedLocalIds = HashSet<Long>()
        val unconfirmedLinkLocalIds = HashSet<Long>()
        for (group in linksetsNeedingLink) {
            if (group !in eligibleLinksetsNeedingLink) {
                val _ = unconfirmedLinkLocalIds.addAll(group)
            }
        }
        var confirmedLinksetCount = 0
        var unconfirmedLinksetCount = 0
        if (eligibleLinksetsNeedingLink.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            if (session.state.value != ConnectionState.CONNECTED ||
                canonicalRegionIdentity(session.region.value) != regionId
            ) {
                return StudioPlanRezOutcome.Interrupted(
                    rezzedCount = rezzedCount,
                    localIds = trackedLocalIds.toList(),
                    interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                        rezzedCount = rezzedCount,
                    ),
                )
            }
            if (!emittedLinkingProgress) {
                onProgress(
                    StudioPlanRezProgress(
                        phase = StudioPlanRezPhase.LINKING,
                        currentStep = completedSteps + 1,
                        totalSteps = totalSteps,
                        rezzedPrimsCount = rezzedCount,
                        totalPrimsCount = project.prims.size,
                        uploadedTexturesCount = uploadedTexturesCount,
                        totalTexturesCount = textureUploadQueue.size,
                        activeLabel = project.manifest.projectName,
                        updatedPrimsCount = updatedCount,
                        uploadedMaterialsCount = uploadedMaterialsCount,
                        totalMaterialsCount = materialUploadQueue.size,
                    ),
                )
            }
            for (rootFirstIds in eligibleLinksetsNeedingLink) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(session.region.value) != regionId
                ) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                            rezzedCount = rezzedCount,
                        ),
                    )
                }
                if (linksetReconciler.hasUnavailableLinksetMember(rootFirstIds, expectedPhase4Ids)) {
                    val _ = unconfirmedLinkLocalIds.addAll(rootFirstIds)
                    continue
                }
                session.linkObjects(rootFirstIds)
                val linkConfirmed = linksetReconciler.awaitLinksetConfirmed(rootFirstIds, regionId, expectedPhase4Ids)
                if (session.state.value != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(session.region.value) != regionId
                ) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                    )
                }
                if (linkConfirmed) {
                    confirmedLinksetCount += 1
                    val _ = confirmedLinkedLocalIds.addAll(rootFirstIds)
                } else {
                    unconfirmedLinksetCount += 1
                    val _ = unconfirmedLinkLocalIds.addAll(rootFirstIds)
                }
            }
        }
        val linked = confirmedLinksetCount > 0 && unconfirmedLinksetCount == 0 &&
            skippedLinksetCount == 0 && confirmedLinkedLocalIds.isNotEmpty() &&
            unconfirmedLinkLocalIds.isEmpty()

        // Phase 5: Apply deferred physics/temporary flags after linking (or immediately for single-prim builds).
        val appliedFlagFinalizedLocalIds = HashSet<Long>()
        val skippedFlagFinalizationLocalIds = HashSet<Long>()
        for ((localId, flags) in deferredFlagFinalizations) {
            currentCoroutineContext().ensureActive()
            if (session.state.value != ConnectionState.CONNECTED ||
                canonicalRegionIdentity(session.region.value) != regionId
            ) {
                return StudioPlanRezOutcome.Interrupted(
                    rezzedCount = rezzedCount,
                    localIds = trackedLocalIds.toList(),
                    interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                )
            }
            if (localId in unconfirmedLinkLocalIds || localId in unconfirmedDelinkLocalIds) {
                val _ = skippedFlagFinalizationLocalIds.add(localId)
                continue
            }
            val expectedFullId = expectedPhase4Ids[localId]
            val liveFullId = session.scene.get(localId)?.fullId
            if (expectedFullId == null || liveFullId != expectedFullId) {
                val _ = skippedFlagFinalizationLocalIds.add(localId)
                continue
            }
            session.updateObjectFlags(
                localId = localId,
                usePhysics = flags.usePhysics,
                isTemporary = flags.isTemporary,
                isPhantom = flags.isPhantom,
                castShadows = flags.castShadows,
            )
            val _ = appliedFlagFinalizedLocalIds.add(localId)
        }

        // Capture final canonical world-space live hashes and commit confirmed Phase 4
        // linkset topology after Phase 4 delinking/linking and Phase 5 deferred flag
        // finalization complete, persisting only if any record changed.
        if (syncedProjectPrimIds.isNotEmpty() ||
            compensatedUnchangedLocalIds.isNotEmpty() ||
            confirmedLinkedLocalIds.isNotEmpty() ||
            delinkedLocalIds.isNotEmpty() ||
            appliedFlagFinalizedLocalIds.isNotEmpty() ||
            skippedFlagFinalizationLocalIds.isNotEmpty() ||
            pendingPhase4SyncHashTargets.isNotEmpty()
        ) {
            val flagFinalizedLocalIds = appliedFlagFinalizedLocalIds
            for ((projectPrimId, liveLocalId) in liveLocalIdsByProjectPrim) {
                if (liveLocalId in skippedFlagFinalizationLocalIds) {
                    val existingRecord = manifestPrims[projectPrimId]
                    if (existingRecord != null && existingRecord.lastSyncedPropertyHash.isNotEmpty()) {
                        manifestPrims[projectPrimId] = existingRecord.copy(
                            lastSyncedPropertyHash = "",
                            updatedAtUtc = Instant.now().toString(),
                        )
                        manifestDirty = true
                    }
                    continue
                }
                if (liveLocalId in unconfirmedDelinkLocalIds || liveLocalId in unconfirmedLinkLocalIds) {
                    continue
                }
                val shouldRefresh = projectPrimId in syncedProjectPrimIds ||
                    projectPrimId in pendingPhase4SyncHashTargets ||
                    liveLocalId in compensatedUnchangedLocalIds ||
                    liveLocalId in confirmedLinkedLocalIds ||
                    liveLocalId in delinkedLocalIds ||
                    liveLocalId in flagFinalizedLocalIds
                if (!shouldRefresh) continue
                val existingRecord = manifestPrims[projectPrimId] ?: continue
                val liveObj = session.scene.get(liveLocalId) ?: continue
                val liveFullId = liveObj.fullId ?: continue
                if (expectedPhase4Ids[liveLocalId] != liveFullId) continue
                val cachedProps = session.objectProperties.value[liveFullId]
                val finalProps = if (projectPrimId in syncedProjectPrimIds) {
                    resolveAppliedObjectPropertiesOrCached(
                        fullId = liveFullId,
                        prim = projectPrimsById[projectPrimId],
                        cachedProps = cachedProps,
                    )
                } else {
                    cachedProps
                }
                val finalLiveHash = computeLiveObjectHash(liveObj, session.scene, finalProps)
                val targetTopo = targetTopologyByProjectPrim[projectPrimId]
                val liveTopologyConfirmed = targetTopo != null && if (targetTopo.isRoot) {
                    liveObj.parentId == 0L
                } else {
                    val targetRootLiveId = liveLocalIdsByProjectPrim[targetTopo.rootProjectId]
                    targetRootLiveId != null && liveObj.parentId == targetRootLiveId
                }
                val nextSyncedHash = if (liveTopologyConfirmed &&
                    projectPrimId in pendingPhase4SyncHashTargets &&
                    projectPrimId !in failedMaterialPrimIds &&
                    projectPrimId !in failedMediaPrimIds
                ) {
                    pendingPhase4SyncHashTargets.getValue(projectPrimId)
                } else {
                    existingRecord.lastSyncedPropertyHash
                }
                val nextRootProjectId = if (liveTopologyConfirmed) {
                    targetTopo.rootProjectId
                } else {
                    existingRecord.lastSyncedLinksetRootProjectId
                }
                val nextOrderIndex = if (liveTopologyConfirmed) {
                    targetTopo.childOrderIndex
                } else {
                    existingRecord.lastSyncedLinkOrderIndex
                }
                val nextIsRoot = if (liveTopologyConfirmed) {
                    targetTopo.isRoot
                } else {
                    existingRecord.isLinksetRoot
                }
                if (existingRecord.lastLivePropertyHash != finalLiveHash ||
                    existingRecord.lastSyncedPropertyHash != nextSyncedHash ||
                    existingRecord.lastSyncedLinksetRootProjectId != nextRootProjectId ||
                    existingRecord.lastSyncedLinkOrderIndex != nextOrderIndex ||
                    existingRecord.isLinksetRoot != nextIsRoot
                ) {
                    manifestPrims[projectPrimId] = existingRecord.copy(
                        lastSyncedPropertyHash = nextSyncedHash,
                        lastLivePropertyHash = finalLiveHash,
                        isLinksetRoot = nextIsRoot,
                        lastSyncedLinksetRootProjectId = nextRootProjectId,
                        lastSyncedLinkOrderIndex = nextOrderIndex,
                        updatedAtUtc = Instant.now().toString(),
                    )
                    manifestDirty = true
                }
            }
            if (manifestDirty) {
                persistManifestSnapshot()
            }
        }

        // Deselect create-selected/inspected prims only after linking and flag finalization complete.
        for (localId in pendingDeselectLocalIds) {
            currentCoroutineContext().ensureActive()
            if (session.state.value != ConnectionState.CONNECTED) {
                break
            }
            session.deselectObject(localId)
        }

        return StudioPlanRezOutcome.Completed(
            rezzedCount = rezzedCount,
            linked = linked,
            uploadedTexturesCount = uploadedTexturesCount,
            localIds = trackedLocalIds.toList(),
            updatedCount = updatedCount,
            skippedCount = skippedCount,
            uploadedMaterialsCount = uploadedMaterialsCount,
            deletedCount = deletedCount,
            untrackedCount = untrackedCount,
            unconfirmedDelinkCount = unconfirmedDelinkLocalIds.size,
            unconfirmedLinksetCount = unconfirmedLinksetCount,
            skippedLinksetCount = skippedLinksetCount,
            failedMaterialPrimCount = failedMaterialPrimIds.size,
            failedMediaPrimCount = failedMediaPrimIds.size,
            skippedFlagFinalizationCount = skippedFlagFinalizationLocalIds.size,
        )
    }
}

package app.linkpoint.core

import app.linkpoint.core.model.EstateAccessState
import app.linkpoint.core.model.EstateSettingsState
import app.linkpoint.core.model.MediaPlayback
import app.linkpoint.core.model.ParcelOverlayGrid
import app.linkpoint.core.model.TelehubState
import java.util.UUID

internal fun ViewerSession.flushDeferredCofRemovals(additionalItemIds: Set<UUID> = emptySet()) {
    if (additionalItemIds.isNotEmpty()) {
        attachmentStateReconciler.enqueueDeferredCofRemovals(additionalItemIds)
    }
    if (!attachmentStateReconciler.hasPendingDeferredCofRemovals()) return
    if (!groupNotecardHandler.canMutateCofFromSimulatorLifecycle()) return
    val cofId = currentOutfitFolderId() ?: return
    val candidateItemIds = attachmentStateReconciler.drainDeferredCofRemovals()
    if (candidateItemIds.isEmpty()) return

    val inv = _inventory.value
    val cofLoaded = cofId in inv.loaded
    val selfLocalId = agentIdBacking?.let { scene.findByFullId(it)?.localId }
    val wornIds = attachmentStateReconciler.snapshotAttachedItemIds()
    val visited = HashSet<UUID>()
    val cofIdsToRemove = LinkedHashSet<UUID>()
    for (itemId in candidateItemIds) {
        if (itemId in visited) continue
        val expanded = expandAttachmentItemIds(setOf(itemId))
        visited.addAll(expanded)
        val stillWorn = expanded.any { id ->
            id in wornIds ||
                (
                    selfLocalId != null &&
                        scene.findByAttachItemId(id, ownerLocalId = selfLocalId)?.let { obj ->
                            !obj.isTemporaryOnRez && obj.parentId == selfLocalId && obj.attachmentPoint > 0
                        } == true
                    )
        }
        if (stillWorn) continue
        val alreadyRemovedOptimistically = expanded.any {
            attachmentStateReconciler.consumeOptimisticCofRemoval(it)
        }
        if (!alreadyRemovedOptimistically && (!cofLoaded || expanded.any { isItemLinkedInCof(cofId, it) })) {
            cofIdsToRemove.addAll(expanded)
        }
    }
    if (cofIdsToRemove.isNotEmpty()) {
        appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
            val _ = cofCoordinator.removeLinksMatching(cofId, cofIdsToRemove)
        }
    }
}

internal fun ViewerSession.resetTransientRegionStateForEntry(
    isRegionCrossing: Boolean,
    survivingFollowCamIds: Set<UUID>,
) {
    resetObjectMetadataState(clearKnownNames = false)
    requestedObjectProps.clear()
    clearTaskInventoryCaches()
    heightmap.clear()
    _terrainVersion.value = heightmap.version
    clearParcelOverlayState()
    _nearby.value = emptyList()
    clearLocalTypingPeers()
    coarse = null
    radarPresenceTracker.reset()
    lastFetchedMediaVersion.clear()
    mediaFetchJobs.values.forEach { it.cancel() }
    mediaFetchJobs.clear()
    mediaFetchCooldownUntil.clear()
    _waterPrims.value = emptyMap()
    waterPrimTracker.clear()
    _parcel.value = null
    _parcelOverlay.value = ParcelOverlayGrid.EMPTY
    _parcelMedia.value = null
    _estateCovenant.value = null
    _estateAccess.value = EstateAccessState()
    _estateSettings.value = EstateSettingsState()
    _telehubState.value = TelehubState()
    pathfindingHandler.reset()
    clearLandStatState()
    _parcelAllowsFly.value = true
    _mediaPlayback.value = MediaPlayback() // the old parcel's stream must not follow us
    if (isRegionCrossing) {
        retainFollowCamObjects(survivingFollowCamIds)
    } else {
        clearScriptControlState()
        clearFollowCamState()
    }
    _cameraConstraintPlane.value = null
    mediaImpls.clear()
    clearMediaFrameQueue()
    clearGroupSessionReadiness()
    resetInventoryRepository()
}

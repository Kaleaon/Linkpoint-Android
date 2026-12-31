package app.linkpoint.core

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.RlvaEffect
import java.util.UUID

/** Dispatch `@findfolders:<criteria>=<ch>`, hydrating `#RLV` descendants first so all matches are returned. */
internal suspend fun ViewerSession.dispatchRlvaFindSharedFolders(
    c: Circuit,
    eff: RlvaEffect.FindSharedFolders,
) {
    val _ = hydrateSharedFolderPath("", includeDescendants = true)
    val reply = rlva.findSharedFolderPaths(_inventory.value, eff.criteria).joinToString(",")
    c.send(Messages.chatFromViewer(agentId, sessionId, reply, 1, eff.channel))
}

/** Dispatch `@getpath[:<option>]=<ch>` and `@getpathnew[:<option>]=<ch>`. */
internal suspend fun ViewerSession.dispatchRlvaQuerySharedPath(
    c: Circuit,
    eff: RlvaEffect.QuerySharedPath,
) {
    val paths = withOutfitMutationLock {
        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock null
        resolveSharedFolderPathsForTarget(eff.sourceObjectId, eff.option)
    } ?: return
    val reply = if (eff.returnAll) {
        paths.joinToString(",")
    } else {
        paths.firstOrNull().orEmpty()
    }
    c.send(Messages.chatFromViewer(agentId, sessionId, reply, 1, eff.channel))
}

/** Dispatch `@attachthis`, `@attachoverthis`, `@attachallthis`, and `@attachalloverthis`. */
internal suspend fun ViewerSession.dispatchRlvaAttachThisSharedFolder(
    eff: RlvaEffect.AttachThisSharedFolder,
) {
    withOutfitMutationLock {
        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
        val paths = resolveSharedFolderPathsForTarget(eff.sourceObjectId, eff.option)
            .filter { it.isNotEmpty() }
        for (path in paths) {
            if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
            dispatchRlvaSharedAttachLocked(
                RlvaEffect.AttachSharedFolder(
                    subPath = path,
                    recursive = eff.recursive,
                    replaceExisting = eff.replaceExisting,
                ),
            )
        }
    }
}

/** Dispatch `@detachthis` and `@detachallthis`. */
internal suspend fun ViewerSession.dispatchRlvaDetachThisSharedFolder(
    eff: RlvaEffect.DetachThisSharedFolder,
) {
    withOutfitMutationLock {
        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
        val paths = resolveSharedFolderPathsForTarget(eff.sourceObjectId, eff.option)
            .filter { it.isNotEmpty() }
        for (path in paths) {
            if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
            dispatchRlvaSharedDetachLocked(
                RlvaEffect.DetachSharedFolder(
                    subPath = path,
                    recursive = eff.recursive,
                ),
            )
        }
    }
}

/**
 * Dispatch non-force `@attachthis`, `@attachoverthis`, `@attachallthis`, `@attachalloverthis`,
 * `@detachthis`, and `@detachallthis` lock/unlock commands by resolving target `#RLV` paths and
 * registering or releasing the equivalent canonical folder locks owned by [eff.sourceObjectId].
 */
internal suspend fun ViewerSession.dispatchRlvaSharedFolderThisLock(
    eff: RlvaEffect.SharedFolderThisLock,
) {
    withOutfitMutationLock {
        val isRelease = eff.param.equals("y", ignoreCase = true) || eff.param.equals("rem", ignoreCase = true)
        val paths = if (isConnectedForOutfitAction()) {
            resolveSharedFolderPathsForTarget(eff.sourceObjectId, eff.option)
                .filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        if (isRelease || paths.isNotEmpty()) {
            val result = rlva.applyResolvedThisFolderLockWithEffects(
                objectId = eff.sourceObjectId,
                sourceBehaviour = eff.behaviour,
                sourceOption = eff.option,
                canonicalBehaviour = eff.canonicalBehaviour,
                resolvedPaths = paths,
                param = eff.param,
                globalEpoch = eff.globalEpoch,
                objectEpoch = eff.objectEpoch,
                commandSeq = eff.commandSeq,
            )
            if (result.changed) {
                publishRlvaRestrictionsState()
            }
            if (result.effects.isNotEmpty()) {
                dispatchRlvaEffects(result.effects)
            }
        }
    }
}

/**
 * Resolve visible (non-dot) `#RLV` relative folder path(s) for either:
 * - the issuing object ([sourceObjectId]) when [option] is empty,
 * - attachments worn on a named attachment point, or
 * - wearables worn on a named clothing/body-part layer.
 */
internal suspend fun ViewerSession.resolveSharedFolderPathsForTarget(
    sourceObjectId: UUID,
    option: String,
): List<String> {
    val _ = hydrateSharedFolderPath("", includeDescendants = true)
    if (!isConnectedForOutfitAction()) return emptyList()
    ensureCurrentOutfitFolderLoaded()
    if (!isConnectedForOutfitAction()) return emptyList()

    val trimmed = option.trim()
    if (trimmed.isEmpty()) {
        val selfLocalId = agentIdBacking?.let { scene.findByFullId(it)?.localId }
        val sceneObj = scene.findByFullId(sourceObjectId)
            ?: scene.findByAttachItemId(sourceObjectId, ownerLocalId = selfLocalId)
        val rootObj = sceneObj?.let { scene.attachmentRoot(it) } ?: sceneObj
        val seedIds = LinkedHashSet<UUID>()
        val _ = seedIds.add(sourceObjectId)
        sceneObj?.fullId?.let { val _ = seedIds.add(it) }
        sceneObj?.attachItemId?.let { val _ = seedIds.add(it) }
        rootObj?.fullId?.let { val _ = seedIds.add(it) }
        rootObj?.attachItemId?.let { val _ = seedIds.add(it) }
        val expandedIds = expandAttachmentItemIds(seedIds)
        return rlva.findSharedFolderPathsForItemIds(_inventory.value, expandedIds)
    }

    val pointId = WornAttachmentTracker.pointIdForName(trimmed)
    if (pointId != null) {
        val selfId = agentIdBacking
        val wornIds = wornAttachmentTracker.itemIdsAtPoint(pointId, scene, selfId)
            .filterTo(LinkedHashSet()) { !attachmentStateReconciler.isRecentlyDetached(it) }
        if (wornIds.isEmpty()) return emptyList()
        val expandedIds = expandAttachmentItemIds(wornIds)
        return rlva.findSharedFolderPathsForItemIds(_inventory.value, expandedIds)
    }

    val lowerOption = trimmed.lowercase()
    val wearableSlot = WearableType.entries.firstOrNull { it.rlvaName == lowerOption }
    if (wearableSlot != null) {
        val _ = awaitWearablesSyncedFromServer()
        if (!isConnectedForOutfitAction()) return emptyList()
        val wornIds = wornWearables.value[wearableSlot]
            .orEmpty()
            .mapTo(LinkedHashSet()) { it.itemId }
        if (wornIds.isEmpty()) return emptyList()
        return rlva.findSharedFolderPathsForItemIds(_inventory.value, wornIds)
    }

    return emptyList()
}

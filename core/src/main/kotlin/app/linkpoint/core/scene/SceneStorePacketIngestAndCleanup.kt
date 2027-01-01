package app.linkpoint.core.scene

import app.linkpoint.core.net.Received
import kotlinx.coroutines.flow.update
import java.util.UUID

private const val MAX_ATTACHMENT_LIFECYCLE_EVENTS = 512

internal data class DescendantCleanupResult(
    val structuralChanged: Boolean,
    val appearanceChanged: Boolean,
    val lightChanged: Boolean,
    val removedFullIds: Set<UUID> = emptySet(),
)

internal data class DescendantFrontierEntry(
    val localId: Long,
    val parentWorldTransform: Pair<Vec3, Quat>?,
    val ancestorAttached: Boolean,
)

internal fun SceneStore.enqueueAttachmentLifecycleEventHelper(event: SceneStore.AttachmentLifecycleEvent) {
    if (attachmentLifecycleEvents.size >= MAX_ATTACHMENT_LIFECYCLE_EVENTS) {
        attachmentLifecycleEvents.poll()
    }
    attachmentLifecycleEvents.add(event)
}

internal fun SceneStore.recordKilledFullIdHelper(fullId: UUID, isAttached: Boolean) {
    val _ = killedFullIds.merge(fullId, isAttached) { prev, next -> prev || next }
}

internal fun SceneStore.processPacketHelper(
    rx: Received,
    maxObjects: Int = Int.MAX_VALUE,
): List<Long> {
    if (rx.id !in ObjectDecoder.MESSAGE_IDS) return emptyList()
    val effectiveMaxObjects = maxObjects.coerceAtLeast(0)
    val now = clockNanos()
    var need: LinkedHashSet<Long>? = null
    fun addNeed(localId: Long) {
        val set = need ?: LinkedHashSet<Long>().also { need = it }
        val _ = set.add(localId)
    }
    fun hasRoomForNewObject(): Boolean = effectiveMaxObjects == Int.MAX_VALUE || objects.size < effectiveMaxObjects
    fun hasRoomForUnknownRequest(): Boolean = effectiveMaxObjects == Int.MAX_VALUE || objects.size + (need?.size ?: 0) < effectiveMaxObjects
    var structuralChanged = false
    var selfAttachmentChanged = false
    var appearanceChanged = false
    var mediaChanged = false
    var lightChanged = false
    val selfId = currentSelfAvatarId()
    for (c in ObjectDecoder.decode(rx.id, rx.body)) {
        when (c) {
            is ObjectChange.Full -> {
                val prev = objects[c.obj.localId]
                if (prev == null && !hasRoomForNewObject()) {
                    continue
                }
                structuralChanged = true
                val prevSelfLocalId = currentSelfLocalId(selfId)
                val affectsSelfBefore = !selfAttachmentChanged && isSelfAvatarOrDescendant(prev, selfId, prevSelfLocalId)
                val animStartNanos = resolveTextureAnimStartNanos(prev, c.obj, now)
                val preservedAttachItemId = if (
                    c.obj.attachItemId == null &&
                    prev?.attachItemId != null &&
                    prev.parentId == c.obj.parentId
                ) {
                    prev.attachItemId
                } else {
                    c.obj.attachItemId
                }
                val preservedGroupTitle = if (
                    c.obj.isAvatar &&
                    c.obj.avatarGroupTitle == null &&
                    prev?.avatarGroupTitle != null &&
                    prev.fullId == c.obj.fullId
                ) {
                    prev.avatarGroupTitle
                } else {
                    c.obj.avatarGroupTitle
                }
                val preservedOwnerId = if (
                    c.obj.ownerId == null &&
                    prev?.ownerId != null &&
                    c.obj.fullId != null &&
                    prev.fullId == c.obj.fullId
                ) {
                    prev.ownerId
                } else {
                    c.obj.ownerId
                }
                val baseIncoming = c.obj.copy(
                    attachItemId = preservedAttachItemId,
                    avatarGroupTitle = preservedGroupTitle,
                    ownerId = preservedOwnerId,
                    motionTimestampNanos = now,
                    textureAnimStartNanos = animStartNanos,
                )
                val existingAuthState = if (baseIncoming.isAvatar && baseIncoming.fullId != null) {
                    avatarStates[baseIncoming.fullId]?.takeIf { it.authoritativeTexturesReceived }
                } else {
                    null
                }
                val incoming = if (existingAuthState != null) {
                    baseIncoming.copy(textures = existingAuthState.textures)
                } else {
                    baseIncoming
                }
                objects[incoming.localId] = incoming
                if (captureObjectUpdateBlips) {
                    recordObjectUpdateBlipForObject(incoming, ObjectUpdateBlipKind.FULL, now)
                }
                recordMotionStateHelper(prev, incoming, now)
                onObjectReplaced(prev, incoming)
                if (!selfAttachmentChanged && (affectsSelfBefore || isSelfAvatarOrDescendant(incoming, selfId, currentSelfLocalId(selfId)))) {
                    selfAttachmentChanged = true
                }
                if (!lightChanged && isLightRelevantReplacement(prev, incoming)) {
                    lightChanged = true
                }
                recordMediaAndWaterDirtyHelper(prev, incoming)
                emitAttachmentLifecycleEventsHelper(prev, incoming)
                if (incoming.isAvatar && incoming.fullId != null && incoming.textures != null && existingAuthState == null) {
                    val id = incoming.fullId
                    val te = incoming.textures
                    var updatedState = false
                    avatarStates.compute(id) { _, prevState ->
                        if (prevState?.authoritativeTexturesReceived == true) {
                            return@compute prevState
                        }
                        updatedState = true
                        val merged = AvatarAppearanceResolver.mergeTextureEntries(
                            previous = prevState?.textures,
                            incoming = te,
                            authoritative = false,
                        )
                        (prevState ?: AvatarAppearanceState(id)).copy(textures = merged, revision = (prevState?.revision ?: 0L) + 1L)
                    }
                    if (updatedState) appearanceChanged = true
                }
                // A cap response that arrived before the object did: apply it
                // only when its version matches the one the Full update carries.
                pendingMedia.remove(incoming.fullId)?.let { pending ->
                    if (pending.version == incoming.mediaVersion) applyMediaTo(incoming, pending.entries, pending.version)
                }
            }

            is ObjectChange.Motion -> {
                if (c.textures != null) structuralChanged = true
                var prevObj: SimObject? = null
                val updatedObj = objects.computeIfPresent(c.localId) { _, o ->
                    prevObj = o
                    val authState = if (o.isAvatar && o.fullId != null) {
                        avatarStates[o.fullId]?.takeIf { it.authoritativeTexturesReceived }
                    } else {
                        null
                    }
                    val mergedObjTe = if (o.isAvatar) {
                        when {
                            authState != null -> authState.textures
                            c.textures != null -> AvatarAppearanceResolver.mergeTextureEntries(o.textures, c.textures, authoritative = false)
                            else -> o.textures
                        }
                    } else {
                        c.textures ?: o.textures
                    }
                    val updated = o.copy(
                        attachmentPoint = if (o.isAvatar) o.attachmentPoint else c.attachmentPoint,
                        position = c.position,
                        rotation = c.rotation,
                        velocity = c.velocity,
                        acceleration = c.acceleration,
                        angularVelocity = c.angularVelocity,
                        collisionPlane = if (c.isAvatar) (c.collisionPlane ?: o.collisionPlane) else o.collisionPlane,
                        motionTimestampNanos = now,
                        textures = mergedObjTe,
                    )
                    if (updated.isAvatar && updated.fullId != null && c.textures != null && authState == null) {
                        val id = updated.fullId
                        var updatedState = false
                        avatarStates.compute(id) { _, prev ->
                            if (prev?.authoritativeTexturesReceived == true) {
                                return@compute prev
                            }
                            updatedState = true
                            val merged = AvatarAppearanceResolver.mergeTextureEntries(
                                previous = prev?.textures,
                                incoming = c.textures,
                                authoritative = false,
                            )
                            (prev ?: AvatarAppearanceState(id)).copy(textures = merged, revision = (prev?.revision ?: 0L) + 1L)
                        }
                        if (updatedState) appearanceChanged = true
                    }
                    updated
                }
                if (updatedObj != null) {
                    if (captureObjectUpdateBlips) {
                        recordObjectUpdateBlipForObject(updatedObj, ObjectUpdateBlipKind.TERSE, now)
                    }
                    val prev = prevObj
                    val attachPointChanged = prev != null && !prev.isAvatar && prev.attachmentPoint != updatedObj.attachmentPoint
                    if (attachPointChanged) {
                        structuralChanged = true
                        recordMediaAndWaterDirtyHelper(prev, updatedObj)
                        emitAttachmentLifecycleEventsHelper(prev, updatedObj)
                    }
                    if (!selfAttachmentChanged && (attachPointChanged || c.textures != null)) {
                        val selfLocalId = currentSelfLocalId(selfId)
                        if (isSelfAvatarOrDescendant(prev, selfId, selfLocalId) ||
                            isSelfAvatarOrDescendant(updatedObj, selfId, selfLocalId)
                        ) {
                            selfAttachmentChanged = true
                        }
                    }
                    recordMotionStateHelper(prevObj, updatedObj, now)
                    val movedIds = ArrayList<Long>(4)
                    if (attachPointChanged) {
                        reindexSingleAndDescendants(updatedObj, movedIds)
                    } else {
                        updateSpatialSubtree(updatedObj, movedIds)
                    }
                    for (q in motionQueues) q.addAll(movedIds)
                    if (
                        !lightChanged &&
                        lightIds.isNotEmpty() &&
                        (prev == null || prev.position != updatedObj.position || prev.rotation != updatedObj.rotation)
                    ) {
                        for (i in 0 until movedIds.size) {
                            if (movedIds[i] in lightIds) {
                                lightChanged = true
                                break
                            }
                        }
                    }
                } else if (hasRoomForUnknownRequest()) {
                    addNeed(c.localId) // motion for an object we never heard of: ask for it
                }
            }

            is ObjectChange.Killed -> {
                val existing = objects[c.localId]
                val killedSelfLocalId = currentSelfLocalId(selfId)
                val killedAffectsSelf = !selfAttachmentChanged && (
                    isSelfAvatarOrDescendant(existing, selfId, killedSelfLocalId) ||
                        (killedSelfLocalId != null && c.localId == killedSelfLocalId)
                    )
                val rootWorldTransform = existing?.let(::worldTransform)
                val wasAttached = existing != null && isAttached(existing)
                val removed = objects.remove(c.localId)
                motionStates.remove(c.localId)
                activeMovingIds.remove(c.localId)
                overrides.remove(c.localId)
                if (removed != null) {
                    if (captureObjectUpdateBlips) {
                        val killPos = rootWorldTransform?.first ?: removed.position
                        recordObjectUpdateBlip(killPos.x, killPos.y, killPos.z, ObjectUpdateBlipKind.KILL, now)
                    }
                    structuralChanged = true
                    mediaChanged = true
                    if (killedAffectsSelf) selfAttachmentChanged = true
                    val cleanup = removeObjectAndDescendantsHelper(
                        removed = removed,
                        rootWorldTransform = rootWorldTransform,
                        nowNanos = now,
                        wasAttached = wasAttached,
                    )
                    if (cleanup.appearanceChanged) appearanceChanged = true
                    if (cleanup.lightChanged) lightChanged = true
                } else {
                    // Clean up any orphaned child entries if the root was already removed.
                    val cleanup = removeOrphanedDescendantsHelper(
                        rootLocalId = c.localId,
                        rootWorldTransform = null,
                        nowNanos = now,
                        ancestorAttached = false,
                    )
                    if (cleanup.structuralChanged) {
                        structuralChanged = true
                        mediaChanged = true
                        if (killedAffectsSelf) selfAttachmentChanged = true
                    }
                    if (cleanup.appearanceChanged) appearanceChanged = true
                    if (cleanup.lightChanged) lightChanged = true
                }
            }

            is ObjectChange.NeedsFull -> {
                for (entry in c.entries) {
                    val existing = objects[entry.localId]
                    if (existing == null) {
                        if (hasRoomForUnknownRequest()) {
                            addNeed(entry.localId)
                        }
                    } else if (existing.crc != entry.crc) {
                        addNeed(entry.localId)
                        if (captureObjectUpdateBlips) {
                            recordObjectUpdateBlipForObject(existing, ObjectUpdateBlipKind.FULL, now)
                        }
                    } else if (existing.updateFlags != entry.updateFlags) {
                        // Official probeCache semantics: CRC alone decides a
                        // cache hit; the probe's UpdateFlags are the object's
                        // current flags and are adopted, never compared -- a
                        // flag-only change must not request a full update.
                        val updated = existing.copy(updateFlags = entry.updateFlags)
                        objects[entry.localId] = updated
                        if (captureObjectUpdateBlips) {
                            recordObjectUpdateBlipForObject(updated, ObjectUpdateBlipKind.FULL, now)
                        }
                        structuralChanged = true
                        if (!selfAttachmentChanged && isSelfAvatarOrDescendant(existing, selfId, currentSelfLocalId(selfId))) {
                            selfAttachmentChanged = true
                        }
                    }
                }
            }
        }
    }
    if (appearanceChanged) _appearanceRevision.update { it + 1L }
    if (mediaChanged) bumpMediaRevision()
    if (lightChanged) lightVersion++
    if (structuralChanged) bumpStructuralVersion()
    if (selfAttachmentChanged) bumpSelfAttachmentRevision()
    version++
    return need?.toList() ?: emptyList()
}

internal fun SceneStore.removeObjectAndDescendantsHelper(
    removed: SimObject,
    rootWorldTransform: Pair<Vec3, Quat>?,
    nowNanos: Long,
    wasAttached: Boolean,
): DescendantCleanupResult {
    val removedLight = removed.light != null
    if (removed.parentId != 0L) {
        removeChildLink(removed.parentId, removed.localId)
    }
    val descendants = removeOrphanedDescendantsHelper(
        rootLocalId = removed.localId,
        rootWorldTransform = rootWorldTransform,
        nowNanos = nowNanos,
        ancestorAttached = wasAttached,
    )
    val removedAppearance = cleanUpRemovedObject(
        removed = removed,
        isAttached = wasAttached,
        descendantFullIds = descendants.removedFullIds,
    )
    return DescendantCleanupResult(
        structuralChanged = true,
        appearanceChanged = removedAppearance || descendants.appearanceChanged,
        lightChanged = removedLight || descendants.lightChanged,
        removedFullIds = descendants.removedFullIds,
    )
}

internal fun SceneStore.removeOrphanedDescendantsHelper(
    rootLocalId: Long,
    rootWorldTransform: Pair<Vec3, Quat>?,
    nowNanos: Long,
    ancestorAttached: Boolean,
): DescendantCleanupResult {
    val initialChildren = childrenByParent.remove(rootLocalId)?.toList().orEmpty()
    if (initialChildren.isEmpty()) {
        return DescendantCleanupResult(
            structuralChanged = false,
            appearanceChanged = false,
            lightChanged = false,
        )
    }
    var structuralChanged = false
    var appearanceChanged = false
    var lightChanged = false
    val removedFullIds = LinkedHashSet<UUID>()
    val visited = HashSet<Long>()
    var frontier = initialChildren.map { DescendantFrontierEntry(it, rootWorldTransform, ancestorAttached) }
    var depth = 0
    while (frontier.isNotEmpty() && depth++ <= 8) {
        val next = ArrayList<DescendantFrontierEntry>()
        for (entry in frontier) {
            val cid = entry.localId
            if (!visited.add(cid)) continue
            val existing = objects[cid]
            if (existing != null && existing.isAvatar) {
                val parentWorld = entry.parentWorldTransform
                val (bakedPos, bakedRot) = if (parentWorld != null) {
                    val (pPos, pRot) = parentWorld
                    (pPos + pRot.rotate(existing.position)) to (pRot * existing.rotation).normalized()
                } else {
                    existing.position to existing.rotation
                }
                objects[cid] = existing.copy(
                    parentId = 0L,
                    position = bakedPos,
                    rotation = bakedRot,
                    velocity = Vec3.ZERO,
                    acceleration = Vec3.ZERO,
                    angularVelocity = Vec3.ZERO,
                    motionTimestampNanos = nowNanos,
                )
                motionStates.remove(cid)
                activeMovingIds.remove(cid)
                structuralChanged = true
                if (parentWorld == null && hasLightDescendant(cid)) {
                    lightChanged = true
                }
                continue
            }
            val childWorldTransform = if (entry.parentWorldTransform != null && existing != null) {
                val (pPos, pRot) = entry.parentWorldTransform
                (pPos + pRot.rotate(existing.position)) to (pRot * existing.rotation).normalized()
            } else {
                null
            }
            val childObj = objects.remove(cid)
            motionStates.remove(cid)
            activeMovingIds.remove(cid)
            overrides.remove(cid)
            dirtyMediaLocalIds.remove(cid)
            dirtyWaterLocalIds.remove(cid)
            avatarIds.remove(cid)
            val removedLightId = lightIds.remove(cid)
            if (removedLightId || childObj?.light != null) {
                lightChanged = true
            }
            reflectionProbeIds.remove(cid)
            particleIds.remove(cid)
            animeshIds.remove(cid)
            soundIds.remove(cid)
            hoverTextIds.remove(cid)
            worldSpatialIndex.remove(cid)
            structuralChanged = true
            val childAttached = entry.ancestorAttached || (childObj != null && childObj.attachmentPoint != 0)
            if (childObj != null) {
                childObj.fullId?.let { removedFullIds.add(it) }
                if (cleanUpRemovedObject(childObj, isAttached = childAttached)) {
                    appearanceChanged = true
                }
            }
            childrenByParent.remove(cid)?.forEach { grandChildId ->
                next.add(DescendantFrontierEntry(grandChildId, childWorldTransform, childAttached))
            }
        }
        frontier = next
    }
    return DescendantCleanupResult(
        structuralChanged = structuralChanged,
        appearanceChanged = appearanceChanged,
        lightChanged = lightChanged,
        removedFullIds = removedFullIds,
    )
}

private fun SceneStore.cleanUpRemovedObject(
    removed: SimObject,
    isAttached: Boolean,
    descendantFullIds: Set<UUID> = emptySet(),
): Boolean {
    removed.fullId?.let { fullId ->
        fullIdToLocalId.remove(fullId, removed.localId)
        pendingMedia.remove(fullId)
        objectAnimations.remove(fullId)
        recordKilledFullIdHelper(fullId, isAttached)
    }
    removed.attachItemId?.let { attachId ->
        attachItemToLocalId.remove(SceneStore.AttachItemKey(removed.parentId, attachId), removed.localId)
    }
    avatarIds.remove(removed.localId)
    lightIds.remove(removed.localId)
    reflectionProbeIds.remove(removed.localId)
    particleIds.remove(removed.localId)
    animeshIds.remove(removed.localId)
    soundIds.remove(removed.localId)
    hoverTextIds.remove(removed.localId)
    dirtyMediaLocalIds.remove(removed.localId)
    dirtyWaterLocalIds.remove(removed.localId)
    worldSpatialIndex.remove(removed.localId)
    val removedAttachItemId = removed.attachItemId
    if ((removedAttachItemId != null || removed.isTemporaryOnRez) && removed.parentId != 0L && removed.attachmentPoint > 0) {
        enqueueAttachmentLifecycleEventHelper(
            SceneStore.AttachmentLifecycleEvent.Detached(
                localId = removed.localId,
                fullId = removed.fullId,
                parentId = removed.parentId,
                attachmentPoint = removed.attachmentPoint,
                attachItemId = removedAttachItemId,
                isTemporary = removed.isTemporaryOnRez,
                descendantFullIds = descendantFullIds,
            ),
        )
    }
    if (removed.isAvatar && removed.fullId != null) {
        serverAvatarAnimations.remove(removed.fullId)
        avatarAnimationCorrelations.remove(removed.fullId)
        localPreviewAnimations.remove(removed.fullId)
        val removedRecent = recentAvatarAnimations.remove(removed.fullId) != null
        return avatarStates.remove(removed.fullId) != null || removedRecent
    }
    return false
}

private fun SceneStore.collectDescendantFullIds(rootLocalId: Long): Set<UUID> {
    val initial = childrenByParent[rootLocalId] ?: return emptySet()
    if (initial.isEmpty()) return emptySet()
    val result = LinkedHashSet<UUID>()
    var frontier = initial.toList()
    var depth = 0
    while (frontier.isNotEmpty() && depth++ < 8) {
        val next = ArrayList<Long>()
        for (cid in frontier) {
            objects[cid]?.fullId?.let { result.add(it) }
            childrenByParent[cid]?.let { next.addAll(it) }
        }
        frontier = next
    }
    return result
}

internal fun SceneStore.emitAttachmentLifecycleEventsHelper(prev: SimObject?, incoming: SimObject) {
    val prevAttachItemId = prev?.attachItemId
    if (
        prev != null &&
        (prevAttachItemId != null || prev.isTemporaryOnRez) &&
        prev.parentId != 0L &&
        prev.attachmentPoint > 0 &&
        (
            incoming.attachmentPoint == 0 ||
                incoming.attachItemId != prevAttachItemId ||
                incoming.parentId != prev.parentId
            )
    ) {
        enqueueAttachmentLifecycleEventHelper(
            SceneStore.AttachmentLifecycleEvent.Detached(
                localId = prev.localId,
                fullId = prev.fullId,
                parentId = prev.parentId,
                attachmentPoint = prev.attachmentPoint,
                attachItemId = prevAttachItemId,
                isTemporary = prev.isTemporaryOnRez,
                descendantFullIds = collectDescendantFullIds(prev.localId),
            ),
        )
    }
    val incomingAttachItemId = incoming.attachItemId
    if (
        (incomingAttachItemId != null || incoming.isTemporaryOnRez) &&
        incoming.parentId != 0L &&
        incoming.attachmentPoint > 0 &&
        (
            prev == null ||
                prev.attachItemId != incomingAttachItemId ||
                prev.parentId != incoming.parentId ||
                prev.attachmentPoint != incoming.attachmentPoint ||
                prev.isTemporaryOnRez != incoming.isTemporaryOnRez
            )
    ) {
        enqueueAttachmentLifecycleEventHelper(
            SceneStore.AttachmentLifecycleEvent.Attached(
                localId = incoming.localId,
                fullId = incoming.fullId,
                parentId = incoming.parentId,
                attachmentPoint = incoming.attachmentPoint,
                attachItemId = incomingAttachItemId,
                isTemporary = incoming.isTemporaryOnRez,
            ),
        )
    }
}

internal fun SceneStore.recordMediaAndWaterDirtyHelper(prev: SimObject?, next: SimObject) {
    if (prev?.fullId != null && prev.fullId != next.fullId) {
        recordKilledFullIdHelper(prev.fullId, isAttached = isAttached(prev))
    }
    val mediaChanged = if (prev == null) {
        next.mediaVersion != null
    } else {
        prev.mediaVersion != next.mediaVersion || (prev.fullId != next.fullId && next.mediaVersion != null)
    }
    if (mediaChanged) {
        dirtyMediaLocalIds.add(next.localId)
    }

    val attachmentLinkChanged = prev != null && (
        prev.parentId != next.parentId ||
            prev.attachmentPoint != next.attachmentPoint ||
            prev.isAvatar != next.isAvatar
        )
    val waterChanged = if (prev == null) {
        next.text != null
    } else {
        prev.text != next.text || attachmentLinkChanged || prev.fullId != next.fullId
    }
    if (waterChanged) {
        dirtyWaterLocalIds.add(next.localId)
    }
    if (attachmentLinkChanged) {
        var frontier = childrenByParent[next.localId]?.toList().orEmpty()
        var depth = 0
        while (frontier.isNotEmpty() && depth++ < 8) {
            val nextFrontier = ArrayList<Long>()
            for (cid in frontier) {
                val child = objects[cid] ?: continue
                if (child.text != null) dirtyWaterLocalIds.add(cid)
                childrenByParent[cid]?.let { nextFrontier.addAll(it) }
            }
            frontier = nextFrontier
        }
    }
}

internal fun SceneStore.trimToMaxObjectsHelper(maxObjects: Int): Int {
    val limit = maxObjects.coerceAtLeast(0)
    if (objects.size <= limit) return 0
    if (limit == 0) {
        val count = objects.size
        clear()
        return count
    }
    val toRemoveCount = objects.size - limit
    val victims = ArrayList<SimObject>(toRemoveCount)
    // Prefer evicting non-avatar prims first so remote avatars stay visible as long as possible.
    for (obj in objects.values) {
        if (!obj.isAvatar) {
            val _ = victims.add(obj)
            if (victims.size >= toRemoveCount) break
        }
    }
    if (victims.size < toRemoveCount) {
        for (obj in objects.values) {
            if (obj.isAvatar) {
                val _ = victims.add(obj)
                if (victims.size >= toRemoveCount) break
            }
        }
    }
    var removedCount = 0
    val now = clockNanos()
    var appearanceChanged = false
    var lightChanged = false
    for (victim in victims) {
        val removed = objects.remove(victim.localId) ?: continue
        motionStates.remove(victim.localId)
        val _ = activeMovingIds.remove(victim.localId)
        overrides.remove(victim.localId)
        val cleanup = removeObjectAndDescendantsHelper(
            removed = removed,
            rootWorldTransform = null,
            nowNanos = now,
            wasAttached = false,
        )
        if (cleanup.appearanceChanged) appearanceChanged = true
        if (cleanup.lightChanged) lightChanged = true
        removedCount++
    }
    if (removedCount > 0) {
        bumpStructuralVersion()
        if (appearanceChanged) _appearanceRevision.update { it + 1L }
        if (lightChanged) lightVersion++
        version++
    }
    return removedCount
}

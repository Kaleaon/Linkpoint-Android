package app.linkpoint.core

import app.linkpoint.core.ViewerSession.ChatSessionRequestResult
import app.linkpoint.core.ViewerSession.Companion.TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS
import app.linkpoint.core.ViewerSession.RlvaTouchReach
import app.linkpoint.core.chat.ChatOutboundPipeline
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.tools.MapTiles
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put
import java.util.UUID

/** Request names for a batch of group UUIDs (nil and already-cached UUIDs skipped). */
internal fun ViewerSession.requestGroupNamesImpl(ids: Collection<UUID>) {
    if (_state.value != ConnectionState.CONNECTED || ids.isEmpty()) return
    requestGroupNamesImpl(ids.toList())
}

/** Request an agent's display/legacy name via `UUIDNameRequest` if not yet cached. */
internal fun ViewerSession.requestAgentNameImpl(id: UUID) {
    if (_state.value != ConnectionState.CONNECTED) return
    if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) return
    requestNames(listOf(id))
}

/**
 * Request simulator metadata (name, description, owner, touch/sit labels) for an in-world
 * object. Sends `ObjectSelect` + `ObjectDeselect` for [localId] (and
 * `RequestObjectPropertiesFamily` when [fullId] is known) once per object unless [force] is set.
 */
internal fun ViewerSession.requestObjectPropertiesImpl(localId: Long, fullId: UUID? = null, force: Boolean = false) {
    if (_state.value != ConnectionState.CONNECTED || localId <= 0L) return
    val c = circuit ?: return
    val resolvedFullId = fullId ?: scene.get(localId)?.fullId
    scene.get(localId)?.ownerId?.let { requestAgentName(it) }
    if (!force && !requestedObjectProps.add(localId)) return
    c.send(Messages.objectSelect(agentId, sessionId, listOf(localId)))
    c.send(Messages.objectDeselect(agentId, sessionId, listOf(localId)))
    if (resolvedFullId != null && (resolvedFullId.mostSignificantBits != 0L || resolvedFullId.leastSignificantBits != 0L)) {
        c.send(Messages.requestObjectPropertiesFamily(agentId, sessionId, resolvedFullId))
    }
}

/** Lookup cached [ObjectPropertiesInfo] for an object by its full UUID or localId. */
internal fun ViewerSession.objectPropertiesForImpl(localId: Long, fullId: UUID? = null): ObjectPropertiesInfo? {
    val id = fullId ?: scene.get(localId)?.fullId ?: return null
    return objectPropertiesBacking[id]
}

internal fun ViewerSession.handleObjectProperties(m: Incoming.ObjectProperties) {
    if (m.items.isEmpty()) return
    val missingAgents = ArrayList<UUID>()
    val missingGroups = ArrayList<UUID>()
    var namesChanged = false
    var ownersChanged = false
    var groupOwnedChanged = false
    for (item in m.items) {
        val merged = objectPropertiesBacking.compute(item.objectId) { _, existing ->
            if (existing == null) {
                item
            } else {
                val hasAuthoritativeMasks = item.baseMask != 0L || item.ownerMask != 0L
                item.copy(
                    name = item.name.ifBlank { existing.name },
                    description = item.description.ifBlank { existing.description },
                    ownerId = when {
                        item.ownerId != null -> item.ownerId
                        item.groupId != null -> null
                        else -> existing.ownerId
                    },
                    creatorId = item.creatorId ?: existing.creatorId,
                    groupId = if (item.groupId != null || hasAuthoritativeMasks) item.groupId else existing.groupId,
                    lastOwnerId = item.lastOwnerId ?: existing.lastOwnerId,
                    baseMask = if (hasAuthoritativeMasks) item.baseMask else existing.baseMask,
                    ownerMask = if (hasAuthoritativeMasks) item.ownerMask else existing.ownerMask,
                    groupMask = if (hasAuthoritativeMasks) item.groupMask else existing.groupMask,
                    everyoneMask = if (hasAuthoritativeMasks) item.everyoneMask else existing.everyoneMask,
                    nextOwnerMask = if (hasAuthoritativeMasks) item.nextOwnerMask else existing.nextOwnerMask,
                    saleType = item.saleType,
                    salePrice = item.salePrice,
                    touchName = item.touchName,
                    sitName = item.sitName,
                    creationDate = if (item.creationDate != 0L) item.creationDate else existing.creationDate,
                )
            }
        }!!
        if (merged.name.isNotBlank() && names[item.objectId] != merged.name) {
            names[item.objectId] = merged.name
            namesChanged = true
        }
        val validOwner = merged.ownerId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
        val validGroup = merged.groupId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
        if (validOwner != null) {
            if (objectOwnersBacking.put(item.objectId, validOwner) != validOwner) ownersChanged = true
            if (groupOwnedObjectsBacking.remove(item.objectId)) groupOwnedChanged = true
            scene.applyObjectOwner(item.objectId, validOwner)
            if (!names.containsKey(validOwner)) missingAgents += validOwner
        } else if (validGroup != null) {
            if (objectOwnersBacking.put(item.objectId, validGroup) != validGroup) ownersChanged = true
            if (groupOwnedObjectsBacking.add(item.objectId)) groupOwnedChanged = true
            missingGroups += validGroup
        }
        merged.creatorId?.let { cid ->
            if ((cid.mostSignificantBits != 0L || cid.leastSignificantBits != 0L) && !names.containsKey(cid)) {
                missingAgents += cid
            }
        }
        merged.lastOwnerId?.let { lid ->
            if ((lid.mostSignificantBits != 0L || lid.leastSignificantBits != 0L) && !names.containsKey(lid)) {
                missingAgents += lid
            }
        }
    }
    objectPropertiesDirty.set(false)
    _objectProperties.value = objectPropertiesBacking.toMap()
    if (ownersChanged) {
        objectOwnersDirty.set(false)
        _objectOwners.value = objectOwnersBacking.toMap()
    }
    if (groupOwnedChanged) {
        groupOwnedObjectsDirty.set(false)
        _groupOwnedObjects.value = groupOwnedObjectsBacking.toSet()
    }
    if (namesChanged) {
        knownNamesDirty.set(false)
        _knownNames.value = names.toMap()
    }
    if (missingGroups.isNotEmpty()) requestGroupNames(missingGroups.distinct())
    if (missingAgents.isNotEmpty()) requestNames(missingAgents.distinct())
}

internal fun ViewerSession.handleObjectPropertiesFamily(m: Incoming.ObjectPropertiesFamily) {
    val nilId = UUID(0, 0)
    var anyDirty = false
    if (m.objectId != nilId) {
        val ownerOrNull = m.ownerId.takeIf { it != nilId }
        val groupOrNull = m.groupId.takeIf { it != nilId }
        val lastOwnerOrNull = m.lastOwnerId.takeIf { it != nilId }
        objectPropertiesBacking.compute(m.objectId) { _, existing ->
            if (existing == null) {
                ObjectInspectInfo(
                    objectId = m.objectId,
                    ownerId = ownerOrNull,
                    groupId = groupOrNull,
                    lastOwnerId = lastOwnerOrNull,
                    baseMask = m.baseMask,
                    ownerMask = m.ownerMask,
                    groupMask = m.groupMask,
                    everyoneMask = m.everyoneMask,
                    nextOwnerMask = m.nextOwnerMask,
                    saleType = m.saleType,
                    salePrice = m.salePrice,
                    name = m.name,
                    description = m.description,
                )
            } else {
                existing.copy(
                    name = m.name.ifBlank { existing.name },
                    description = m.description.ifBlank { existing.description },
                    ownerId = ownerOrNull ?: existing.ownerId,
                    groupId = groupOrNull ?: existing.groupId,
                    lastOwnerId = lastOwnerOrNull ?: existing.lastOwnerId,
                    baseMask = if (m.baseMask != 0L) m.baseMask else existing.baseMask,
                    ownerMask = if (m.ownerMask != 0L) m.ownerMask else existing.ownerMask,
                    groupMask = if (m.groupMask != 0L) m.groupMask else existing.groupMask,
                    everyoneMask = if (m.everyoneMask != 0L) m.everyoneMask else existing.everyoneMask,
                    nextOwnerMask = if (m.nextOwnerMask != 0L) m.nextOwnerMask else existing.nextOwnerMask,
                    saleType = m.saleType,
                    salePrice = m.salePrice,
                )
            }
        }
        objectPropertiesDirty.set(true)
        anyDirty = true
    }
    if (m.name.isNotBlank()) {
        val trimmed = m.name.trim()
        if (names.put(m.objectId, trimmed) != trimmed) {
            knownNamesDirty.set(true)
            anyDirty = true
        }
    }
    // Killer Frost water prims: a marked prim's description carries
    // its water settings; parse them only for objects whose marker
    // the tracker saw (replies for other objects are ignored here).
    if (waterPrimTracker.isMarked(m.objectId)) {
        _waterPrims.update { it + (m.objectId to WaterPrim.parseDescription(m.description)) }
    }
    if (m.ownerId != nilId) {
        if (objectOwnersBacking.put(m.objectId, m.ownerId) != m.ownerId) {
            objectOwnersDirty.set(true)
            anyDirty = true
        }
        if (groupOwnedObjectsBacking.remove(m.objectId)) {
            groupOwnedObjectsDirty.set(true)
            anyDirty = true
        }
        scene.applyObjectOwner(m.objectId, m.ownerId)
        if (!names.containsKey(m.ownerId) && !requestedNames.contains(m.ownerId)) {
            pendingOwnerNameRequests.add(m.ownerId)
            anyDirty = true
        }
    } else if (m.groupId != nilId) {
        if (objectOwnersBacking.put(m.objectId, m.groupId) != m.groupId) {
            objectOwnersDirty.set(true)
            anyDirty = true
        }
        if (groupOwnedObjectsBacking.add(m.objectId)) {
            groupOwnedObjectsDirty.set(true)
            anyDirty = true
        }
        if (!groupNames.containsKey(m.groupId) && !requestedGroupNames.contains(m.groupId)) {
            pendingGroupNameRequests.add(m.groupId)
            anyDirty = true
        }
    }
    if (anyDirty) {
        scheduleObjectMetadataFlush()
    }
}

internal fun ViewerSession.scheduleObjectMetadataFlush() {
    if (!objectMetadataFlushScheduled.compareAndSet(false, true)) return
    synchronized(objectMetadataFlushLock) {
        if (!objectMetadataFlushScheduled.get()) return
        objectMetadataFlushJob?.cancel()
        objectMetadataFlushJob = scope.launch {
            delay(objectMetadataFlushWindowMs)
            flushPendingObjectMetadata(fromScheduledJob = true)
        }
    }
}

internal fun ViewerSession.flushPendingObjectMetadata(fromScheduledJob: Boolean) {
    synchronized(objectMetadataFlushLock) {
        if (fromScheduledJob && !objectMetadataFlushScheduled.get()) return
        objectMetadataFlushScheduled.set(false)
        if (!fromScheduledJob) {
            objectMetadataFlushJob?.cancel()
        }
        objectMetadataFlushJob = null
    }
    if (objectPropertiesDirty.getAndSet(false)) {
        _objectProperties.value = objectPropertiesBacking.toMap()
    }
    if (knownNamesDirty.getAndSet(false)) {
        _knownNames.value = names.toMap()
    }
    if (avatarNamesDirty.getAndSet(false)) {
        _avatarNames.value = displayNameCache.snapshot()
    }
    if (objectOwnersDirty.getAndSet(false)) {
        _objectOwners.value = objectOwnersBacking.toMap()
    }
    if (groupOwnedObjectsDirty.getAndSet(false)) {
        _groupOwnedObjects.value = groupOwnedObjectsBacking.toSet()
    }
    if (pendingOwnerNameRequests.isNotEmpty()) {
        val batch = ArrayList<UUID>(pendingOwnerNameRequests.size)
        val iterator = pendingOwnerNameRequests.iterator()
        while (iterator.hasNext()) {
            val id = iterator.next()
            iterator.remove()
            batch += id
        }
        if (batch.isNotEmpty()) requestNames(batch)
    }
    if (pendingGroupNameRequests.isNotEmpty()) {
        val batch = ArrayList<UUID>(pendingGroupNameRequests.size)
        val iterator = pendingGroupNameRequests.iterator()
        while (iterator.hasNext()) {
            val id = iterator.next()
            iterator.remove()
            batch += id
        }
        if (batch.isNotEmpty()) requestGroupNames(batch)
    }
}

internal fun ViewerSession.resetObjectMetadataState(clearKnownNames: Boolean = true) {
    synchronized(objectMetadataFlushLock) {
        objectMetadataFlushScheduled.set(false)
        objectMetadataFlushJob?.cancel()
        objectMetadataFlushJob = null
    }
    objectPropertiesDirty.set(false)
    knownNamesDirty.set(false)
    avatarNamesDirty.set(false)
    objectOwnersDirty.set(false)
    groupOwnedObjectsDirty.set(false)
    pendingOwnerNameRequests.clear()
    pendingGroupNameRequests.clear()
    objectPropertiesBacking.clear()
    objectOwnersBacking.clear()
    groupOwnedObjectsBacking.clear()
    synchronized(payPricesLock) {
        payPricesBacking.clear()
        _payPrices.value = emptyMap()
    }
    _objectProperties.value = emptyMap()
    _objectOwners.value = emptyMap()
    _groupOwnedObjects.value = emptySet()
    if (clearKnownNames) {
        _knownNames.value = emptyMap()
        _avatarNames.value = emptyMap()
    }
}

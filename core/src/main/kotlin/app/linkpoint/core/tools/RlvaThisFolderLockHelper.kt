package app.linkpoint.core.tools

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal data class RlvaResolvedThisLockKey(
    val objectId: UUID,
    val behaviour: String,
    val option: String,
)

internal data class RlvaFilteredClearRecord(
    val commandSeq: Long,
    val filter: String,
)

internal fun applyResolvedThisFolderLockLocked(
    enabled: Boolean,
    store: RlvaRestrictionStore,
    notifyStore: RlvaNotifyStore,
    resolvedThisFolderLocks: ConcurrentHashMap<RlvaResolvedThisLockKey, MutableSet<String>>,
    globalClearEpoch: Long,
    objectClearEpochs: Map<UUID, Long>,
    filteredClearsByObject: Map<UUID, ArrayDeque<RlvaFilteredClearRecord>>,
    filteredClearFloorSeqByObject: Map<UUID, Long>,
    objectId: UUID,
    normSourceBehaviour: String,
    normSourceOption: String,
    normCanonical: String,
    normalizedPaths: List<String>,
    normParam: String,
    globalEpoch: Long?,
    objectEpoch: Long?,
    commandSeq: Long?,
    collectEffects: Boolean,
): RlvaResolvedThisFolderLockResult {
    if (globalEpoch != null && globalEpoch != globalClearEpoch) {
        return RlvaResolvedThisFolderLockResult(changed = false)
    }
    if (objectEpoch != null && objectEpoch != (objectClearEpochs[objectId] ?: 0L)) {
        return RlvaResolvedThisFolderLockResult(changed = false)
    }
    val key = RlvaResolvedThisLockKey(objectId, normSourceBehaviour, normSourceOption)
    val notifyMessages = if (collectEffects && enabled && !notifyStore.isEmpty()) ArrayList<String>() else null

    val changed = when (normParam) {
        "n", "add" -> {
            if (!enabled || normalizedPaths.isEmpty()) return RlvaResolvedThisFolderLockResult(changed = false)
            val eligiblePaths = if (commandSeq != null) {
                val floorSeq = filteredClearFloorSeqByObject[objectId] ?: 0L
                if (commandSeq <= floorSeq) return RlvaResolvedThisFolderLockResult(changed = false)
                val laterClears = filteredClearsByObject[objectId]
                    ?.filter { it.commandSeq > commandSeq }
                    .orEmpty()
                if (laterClears.isNotEmpty()) {
                    val sourceSpec = if (normSourceOption.isEmpty()) {
                        normSourceBehaviour
                    } else {
                        "$normSourceBehaviour:$normSourceOption"
                    }
                    if (laterClears.any { sourceSpec.contains(it.filter, ignoreCase = true) }) {
                        return RlvaResolvedThisFolderLockResult(changed = false)
                    }
                    normalizedPaths.filter { path ->
                        val canonicalKey = "$normCanonical:$path"
                        laterClears.none { canonicalKey.contains(it.filter, ignoreCase = true) }
                    }
                } else {
                    normalizedPaths
                }
            } else {
                normalizedPaths
            }
            if (eligiblePaths.isEmpty()) return RlvaResolvedThisFolderLockResult(changed = false)
            var mutated = false
            val _ = resolvedThisFolderLocks.compute(key) { _, existing ->
                val set = existing ?: ConcurrentHashMap.newKeySet()
                for (path in eligiblePaths) {
                    if (store.applyAndReportChange(objectId, normCanonical, path, "n")) {
                        mutated = true
                        notifyMessages?.add("/$normCanonical:$path=$normParam")
                    }
                    val _ = set.add("$normCanonical:$path")
                }
                set
            }
            mutated
        }

        "y", "rem" -> {
            var mutated = false
            val recorded = resolvedThisFolderLocks.remove(key).orEmpty()
            for (canonicalKey in recorded) {
                val sepIdx = canonicalKey.indexOf(':')
                if (sepIdx > 0) {
                    val beh = canonicalKey.substring(0, sepIdx)
                    val opt = canonicalKey.substring(sepIdx + 1)
                    if (store.applyAndReportChange(objectId, beh, opt, "y")) {
                        mutated = true
                        notifyMessages?.add("/$beh:$opt=$normParam")
                    }
                }
            }
            for (path in normalizedPaths) {
                if (store.applyAndReportChange(objectId, normCanonical, path, "y")) {
                    mutated = true
                    notifyMessages?.add("/$normCanonical:$path=$normParam")
                }
            }
            mutated
        }

        else -> false
    }

    if (!changed || notifyMessages.isNullOrEmpty() || !enabled) {
        return RlvaResolvedThisFolderLockResult(changed = changed)
    }
    val effects = ArrayList<RlvaEffect>()
    for (msg in notifyMessages) {
        notifyStore.emitEffects(effects, msg)
    }
    return RlvaResolvedThisFolderLockResult(changed = true, effects = effects)
}

internal fun RlvaEngine.bumpObjectClearEpochLocked(objectId: UUID) {
    val next = (objectClearEpochs[objectId] ?: 0L) + 1L
    objectClearEpochs[objectId] = next
    val _ = pendingThisLockObjects.remove(objectId)
    val _ = filteredClearsByObject.remove(objectId)
    val _ = filteredClearFloorSeqByObject.remove(objectId)
}

internal fun RlvaEngine.recordFilteredClearLocked(objectId: UUID, filter: String) {
    val seq = ++nextCommandSeq
    val history = filteredClearsByObject.getOrPut(objectId) { ArrayDeque() }
    if (history.size >= RlvaEngine.MAX_FILTERED_CLEARS_PER_OBJECT) {
        val evicted = history.removeFirst()
        val prevFloor = filteredClearFloorSeqByObject[objectId] ?: 0L
        if (evicted.commandSeq > prevFloor) {
            filteredClearFloorSeqByObject[objectId] = evicted.commandSeq
        }
    }
    history.addLast(RlvaFilteredClearRecord(commandSeq = seq, filter = filter))
}

internal fun RlvaEngine.applyResolvedThisFolderLockInternal(
    objectId: UUID,
    sourceBehaviour: String,
    sourceOption: String,
    canonicalBehaviour: String,
    resolvedPaths: Collection<String>,
    param: String,
    globalEpoch: Long?,
    objectEpoch: Long?,
    commandSeq: Long?,
    collectEffects: Boolean,
): RlvaResolvedThisFolderLockResult {
    val normParam = param.trim().lowercase()
    val normSourceBehaviour = sourceBehaviour.trim().lowercase()
    val normSourceOption = normalizeOption(sourceOption)
    val normCanonical = canonicalBehaviour.trim().lowercase()
    val normalizedPaths = resolvedPaths
        .map { normalizeOption(it) }
        .filter { it.isNotEmpty() }
        .distinct()
    return synchronized(thisLockStateLock) {
        applyResolvedThisFolderLockLocked(
            enabled = enabled,
            store = store,
            notifyStore = notifyStore,
            resolvedThisFolderLocks = resolvedThisFolderLocks,
            globalClearEpoch = globalClearEpoch,
            objectClearEpochs = objectClearEpochs,
            filteredClearsByObject = filteredClearsByObject,
            filteredClearFloorSeqByObject = filteredClearFloorSeqByObject,
            objectId = objectId,
            normSourceBehaviour = normSourceBehaviour,
            normSourceOption = normSourceOption,
            normCanonical = normCanonical,
            normalizedPaths = normalizedPaths,
            normParam = normParam,
            globalEpoch = globalEpoch,
            objectEpoch = objectEpoch,
            commandSeq = commandSeq,
            collectEffects = collectEffects,
        )
    }
}

internal fun RlvaEngine.clearResolvedThisLocksForObject(objectId: UUID) {
    val _ = resolvedThisFolderLocks.keys.removeIf { it.objectId == objectId }
}

internal fun RlvaEngine.clearResolvedThisLocksMatching(
    objectId: UUID,
    filter: String,
    alreadyRemovedCanonicalKeys: List<String>,
) {
    val removedSet = if (alreadyRemovedCanonicalKeys.isEmpty()) emptySet() else alreadyRemovedCanonicalKeys.toSet()
    val keysToClearFromStore = HashSet<String>()
    val iter = resolvedThisFolderLocks.entries.iterator()
    while (iter.hasNext()) {
        val (lockKey, canonicalKeys) = iter.next()
        if (lockKey.objectId != objectId) continue
        val sourceSpec = if (lockKey.option.isEmpty()) lockKey.behaviour else "${lockKey.behaviour}:${lockKey.option}"
        if (sourceSpec.contains(filter, ignoreCase = true)) {
            val _ = keysToClearFromStore.addAll(canonicalKeys)
            iter.remove()
        } else if (removedSet.isNotEmpty()) {
            val _ = canonicalKeys.removeAll(removedSet)
            if (canonicalKeys.isEmpty()) {
                iter.remove()
            }
        }
    }
    if (keysToClearFromStore.isNotEmpty()) {
        store.clearRestrictionsMatching(objectId) { it in keysToClearFromStore }
    }
}

internal fun RlvaEngine.emitNotifyEffects(effects: MutableList<RlvaEffect>, notificationMessage: String) {
    if (!enabled) return
    notifyStore.emitEffects(effects, notificationMessage)
}

internal fun RlvaEngine.releaseObjectInternal(objectId: UUID, collectEffects: Boolean): List<RlvaEffect> {
    val hadActiveLocks = synchronized(thisLockStateLock) {
        val _ = notifyStore.clearObject(objectId)
        val removedFromStore = store.clearObjectAndReport(objectId)
        val removedThisLocks = resolvedThisFolderLocks.keys.removeIf { it.objectId == objectId }
        bumpObjectClearEpochLocked(objectId)
        val _ = objectNames.remove(objectId)
        val _ = objectOwners.remove(objectId)
        val removedSphere = sphereParamsByObject.remove(objectId) != null
        val removedDebug = debugSettingsByObject.remove(objectId)?.isNotEmpty() == true
        removedFromStore || removedThisLocks || removedSphere || removedDebug
    }
    debugSettingBridge?.restoreForObject(objectId)
    if (!collectEffects || !enabled || !hadActiveLocks || notifyStore.isEmpty()) {
        return emptyList()
    }
    val effects = ArrayList<RlvaEffect>()
    emitNotifyEffects(effects, "/clear")
    return effects
}

internal fun RlvaEngine.trackedObjectIdsLocked(): Set<UUID> {
    val out = LinkedHashSet<UUID>()
    val _ = out.addAll(store.trackedObjectIds())
    val _ = out.addAll(notifyStore.trackedObjectIds())
    val _ = out.addAll(objectNames.keys)
    val _ = out.addAll(objectOwners.keys)
    val _ = out.addAll(sphereParamsByObject.keys)
    val _ = out.addAll(debugSettingsByObject.keys)
    val _ = out.addAll(pendingThisLockObjects)
    return out
}

internal fun RlvaEngine.releaseObjectsInternal(
    objectIds: Collection<UUID>,
    collectEffects: Boolean,
): Pair<Boolean, List<RlvaEffect>> {
    if (objectIds.isEmpty()) return false to emptyList()
    val idSet = objectIds.toSet()
    var hadActiveLocks = false
    val removed = synchronized(thisLockStateLock) {
        val removedFromStore = store.clearObjects(idSet)
        val removedThisLocks = resolvedThisFolderLocks.keys.removeIf { it.objectId in idSet }
        var anyRemoved = removedFromStore || removedThisLocks
        var removedSphere = false
        var removedDebug = false
        for (objectId in idSet) {
            if (objectId in pendingThisLockObjects) anyRemoved = true
            bumpObjectClearEpochLocked(objectId)
            if (notifyStore.clearObject(objectId)) anyRemoved = true
            if (objectNames.remove(objectId) != null) anyRemoved = true
            if (objectOwners.remove(objectId) != null) anyRemoved = true
            if (sphereParamsByObject.remove(objectId) != null) {
                anyRemoved = true
                removedSphere = true
            }
            val removedDebugEntries = debugSettingsByObject.remove(objectId)
            if (removedDebugEntries != null) {
                anyRemoved = true
                if (removedDebugEntries.isNotEmpty()) removedDebug = true
            }
        }
        hadActiveLocks = removedFromStore || removedThisLocks || removedSphere || removedDebug
        anyRemoved
    }
    for (objectId in idSet) {
        debugSettingBridge?.restoreForObject(objectId)
    }
    if (!collectEffects || !enabled || !hadActiveLocks || notifyStore.isEmpty()) {
        return removed to emptyList()
    }
    val effects = ArrayList<RlvaEffect>()
    emitNotifyEffects(effects, "/clear")
    return removed to effects
}

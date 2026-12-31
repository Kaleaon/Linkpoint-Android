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

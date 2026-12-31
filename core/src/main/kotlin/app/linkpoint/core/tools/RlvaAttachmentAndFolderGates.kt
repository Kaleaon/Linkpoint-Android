package app.linkpoint.core.tools

import app.linkpoint.core.WornAttachmentTracker
import java.util.UUID

/** True if any UUID in [objectIds] holds a bare `@detach=n` self-lock while RLVa is enabled. */
internal fun RlvaEngine.isAnyObjectDetachLockedHelper(objectIds: Collection<UUID>): Boolean {
    if (!enabled || objectIds.isEmpty()) return false
    for (id in objectIds) {
        if (store.hasRestrictionKeyForObject(id, "detach")) return true
    }
    return false
}

/** True if any object currently holds a bare `@detach=n` self-lock while RLVa is enabled. */
internal fun RlvaEngine.hasAnySelfDetachLockHelper(): Boolean {
    if (!enabled) return false
    return store.hasRestrictionKey("detach")
}

/** Snapshot of object UUIDs currently holding a bare `@detach=n` self-lock. */
internal fun RlvaEngine.selfDetachLockedObjectIdsHelper(): Set<UUID> {
    if (!enabled) return emptySet()
    return store.objectIdsHoldingRestrictionKey("detach")
}

/**
 * True if any active `@remattach:<point>=n` or `@detach:<point>=n` restriction targets a
 * recognized attachment point (distinguishing point locks from `#RLV` folder locks).
 */
internal fun RlvaEngine.hasAnyPointDetachLockHelper(isKnownPointName: (String) -> Boolean): Boolean {
    if (!enabled) return false
    var found = false
    store.forEachRestrictionKey { key ->
        if (found) return@forEachRestrictionKey
        val option = when {
            key.startsWith("remattach:") -> key.substringAfter(':')
            key.startsWith("detach:") -> key.substringAfter(':')
            else -> return@forEachRestrictionKey
        }
        if (option.isNotEmpty() && isKnownPointName(option)) found = true
    }
    return found
}

/**
 * True if detaching is permitted by global `@remattach=n`, per-object `@detach=n` self-locks
 * matching [objectIds], and per-point `@remattach:<point>=n` / `@detach:<point>=n` locks.
 */
internal fun RlvaEngine.canDetachHelper(
    attachPointName: String = "",
    objectIds: Collection<UUID> = emptyList(),
): Boolean {
    if (!enabled) return true
    if (isRestricted("remattach")) return false
    if (isAnyObjectDetachLocked(objectIds)) return false
    if (attachPointName.isNotBlank() && !canDetachPoint(attachPointName)) return false
    return true
}

/** True if global `@remattach=n` and optional per-point `@remattach:<point>=n` / `@detach:<point>=n` allow detaching. */
internal fun RlvaEngine.canRemoveAttachHelper(attachPointName: String = ""): Boolean {
    if (!enabled) return true
    if (isRestricted("remattach")) return false
    if (attachPointName.isNotBlank() && !canDetachPoint(attachPointName)) return false
    return true
}

/**
 * True if [attachPointName] has no per-point `@remattach:<point>=n` or `@detach:<point>=n` lock
 * owned by an object outside [excludedObjectIds]. Used by `@detachme=force` so an issuing object
 * bypasses only its own restrictions while still respecting locks held by other objects.
 */
internal fun RlvaEngine.canDetachPointExcludingHelper(
    attachPointName: String,
    excludedObjectIds: Set<UUID>,
): Boolean {
    if (!enabled) return true
    val normOpt = normalizeOption(attachPointName)
    if (normOpt.isEmpty()) return true
    return !isRestrictedKeyExcluding("remattach:$normOpt", excludedObjectIds) &&
        !isRestrictedKeyExcluding("detach:$normOpt", excludedObjectIds)
}

/** True if [attachPointName] has no per-point `@addattach:<point>=n` or `@attach:<point>=n` lock. */
internal fun RlvaEngine.canAddAttachPointHelper(attachPointName: String): Boolean {
    if (!enabled) return true
    if (attachPointName.isBlank()) return true
    return !isRestrictedExact("addattach", attachPointName) && !isRestrictedExact("attach", attachPointName)
}

/** True if attaching/adding attachments is permitted by `@addattach=n`, `@addattach:<point>=n`, and `@attach:<point>=n`. */
internal fun RlvaEngine.canAddAttachHelper(attachPointName: String = ""): Boolean {
    if (!enabled) return true
    if (isRestricted("addattach")) return false
    if (attachPointName.isNotBlank()) {
        if (isRestrictedExact("addattach", attachPointName) || isRestrictedExact("attach", attachPointName)) {
            return false
        }
    }
    return true
}

/** True if [layerName] has no per-layer `@addoutfit:<layer>=n` lock. */
internal fun RlvaEngine.canAddOutfitLayerHelper(layerName: String): Boolean {
    if (!enabled) return true
    if (layerName.isBlank()) return true
    return !isRestrictedExact("addoutfit", layerName)
}

/** True if [layerName] has no per-layer `@remoutfit:<layer>=n` lock. */
internal fun RlvaEngine.canRemoveOutfitLayerHelper(layerName: String): Boolean {
    if (!enabled) return true
    if (layerName.isBlank()) return true
    return !isRestrictedExact("remoutfit", layerName)
}

/**
 * True if attaching items from `#RLV/<folderPath>` is permitted for [origin].
 *
 * Always evaluates bare `@attach=n` / `@attachover=n` / `@attachall=n` / `@attachallover=n`,
 * exact-folder `@attach` and `@attachover`, and recursive `@attachall` / `@attachallover`
 * ancestor locks. Global and per-prefix `@sharedwear` locks apply only to
 * [RlvaMutationOrigin.USER] so scripted `#RLV` commands can still attach unlocked folders.
 */
internal fun RlvaEngine.canAttachSharedFolderHelper(
    folderPath: String,
    origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
): Boolean {
    if (!enabled) return true
    val enforceManualSharedLocks = origin == RlvaMutationOrigin.USER
    if (
        (enforceManualSharedLocks && isRestricted("sharedwear")) ||
        isRestricted("attach") ||
        isRestricted("attachover") ||
        isRestricted("attachall") ||
        isRestricted("attachallover")
    ) {
        return false
    }
    val prefixes = folderPathPrefixes(folderPath)
    if (prefixes.isNotEmpty()) {
        val exact = prefixes.last()
        if (isRestrictedExact("attach", exact) || isRestrictedExact("attachover", exact)) {
            return false
        }
        for (prefix in prefixes) {
            if (
                isRestrictedExact("attachall", prefix) ||
                isRestrictedExact("attachallover", prefix) ||
                (enforceManualSharedLocks && isRestrictedExact("sharedwear", prefix))
            ) {
                return false
            }
        }
    }
    return true
}

/**
 * True if detaching items from `#RLV/<folderPath>` is permitted for [origin], evaluating
 * bare `@detachall=n`, exact-folder `@detach`, recursive `@detachall` ancestor locks, and
 * (for [RlvaMutationOrigin.USER] only) global and per-prefix `@sharedunwear` locks.
 */
internal fun RlvaEngine.canDetachSharedFolderHelper(
    folderPath: String,
    origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
): Boolean = canDetachSharedFolderExcluding(folderPath, emptySet(), origin = origin)

/**
 * True if detaching items from `#RLV/<folderPath>` is permitted for [origin] when ignoring
 * restrictions owned by [excludedObjectIds]. Used by `@detachme=force` so an object bypasses
 * only its own locks while still respecting `#RLV` folder locks held by other objects.
 */
internal fun RlvaEngine.canDetachSharedFolderExcludingHelper(
    folderPath: String,
    excludedObjectIds: Set<UUID>,
    origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
): Boolean {
    if (!enabled) return true
    val enforceManualSharedLocks = origin == RlvaMutationOrigin.USER
    if (
        (enforceManualSharedLocks && isRestrictedKeyExcluding("sharedunwear", excludedObjectIds)) ||
        isRestrictedKeyExcluding("detachall", excludedObjectIds)
    ) {
        return false
    }
    val prefixes = folderPathPrefixes(folderPath)
    if (prefixes.isNotEmpty()) {
        val exact = prefixes.last()
        if (isRestrictedKeyExcluding("detach:$exact", excludedObjectIds)) {
            return false
        }
        for (prefix in prefixes) {
            if (
                isRestrictedKeyExcluding("detachall:$prefix", excludedObjectIds) ||
                (enforceManualSharedLocks && isRestrictedKeyExcluding("sharedunwear:$prefix", excludedObjectIds))
            ) {
                return false
            }
        }
    }
    return true
}

/** True if any global or folder-targeted `#RLV` shared-folder lock is currently active. */
internal fun RlvaEngine.hasAnySharedFolderLockHelper(): Boolean {
    if (!enabled || store.isRestrictionsEmpty()) return false
    if (isFolderLocked("")) return true
    var found = false
    store.forEachRestrictionKey { key ->
        if (found) return@forEachRestrictionKey
        val sepIdx = key.indexOf(':')
        if (sepIdx <= 0) return@forEachRestrictionKey
        val beh = key.substring(0, sepIdx)
        val opt = key.substring(sepIdx + 1)
        if (opt.isEmpty()) return@forEachRestrictionKey
        when (beh) {
            "attachover", "attachall", "attachallover", "detachall", "sharedwear", "sharedunwear" -> {
                found = true
            }

            "attach", "detach" -> {
                if (!WornAttachmentTracker.isKnownPointName(opt)) {
                    found = true
                }
            }
        }
    }
    return found
}

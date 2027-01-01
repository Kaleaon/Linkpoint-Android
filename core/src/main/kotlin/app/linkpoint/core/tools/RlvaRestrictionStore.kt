package app.linkpoint.core.tools

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe storage separating RLVa restrictions (bare commands and non-exception parameterized
 * behaviors) from per-option exceptions (`@behaviour:option=n` / `=add` / `=y` / `=rem` on
 * [EXCEPTION_CAPABLE_BEHAVIOURS]) with canonical RLVa alias parity.
 */
internal class RlvaRestrictionStore {
    private val restrictionsByObject = ConcurrentHashMap<UUID, MutableSet<String>>()
    private val exceptionsByObject = ConcurrentHashMap<UUID, MutableSet<String>>()

    fun apply(objectId: UUID, behaviour: String, normOption: String, param: String) {
        val _ = applyAndReportChange(objectId, behaviour, normOption, param)
    }

    fun applyAndReportChange(objectId: UUID, behaviour: String, normOption: String, param: String): Boolean {
        val b = behaviour.lowercase()
        val normParam = param.lowercase()
        val key = if (normOption.isEmpty()) b else "$b:$normOption"
        val isExceptionParam = normOption.isNotEmpty() &&
            b in EXCEPTION_CAPABLE_BEHAVIOURS &&
            (normParam == "n" || normParam == "y" || normParam == "add" || normParam == "rem")
        val targetMap = if (isExceptionParam) exceptionsByObject else restrictionsByObject
        var changed = false
        when (normParam) {
            "n", "add" -> {
                val _ = targetMap.compute(objectId) { _, existing ->
                    val set = existing ?: ConcurrentHashMap.newKeySet()
                    if (set.add(key)) changed = true
                    set
                }
            }

            "y", "rem" -> {
                val _ = targetMap.computeIfPresent(objectId) { _, set ->
                    if (set.remove(key)) changed = true
                    if (set.isEmpty()) null else set
                }
            }
        }
        return changed
    }

    fun clearObject(objectId: UUID) {
        val _ = clearObjectAndReport(objectId)
    }

    fun clearObjectAndReport(objectId: UUID): Boolean {
        val removedRestrictions = restrictionsByObject.remove(objectId) != null
        val removedExceptions = exceptionsByObject.remove(objectId) != null
        return removedRestrictions || removedExceptions
    }

    fun trackedObjectIds(): Set<UUID> {
        val out = LinkedHashSet<UUID>(restrictionsByObject.size + exceptionsByObject.size)
        val _ = out.addAll(restrictionsByObject.keys)
        val _ = out.addAll(exceptionsByObject.keys)
        return out
    }

    fun clearObjects(objectIds: Collection<UUID>): Boolean {
        if (objectIds.isEmpty()) return false
        var removed = false
        for (objectId in objectIds) {
            if (restrictionsByObject.remove(objectId) != null) removed = true
            if (exceptionsByObject.remove(objectId) != null) removed = true
        }
        return removed
    }

    fun clearMatching(objectId: UUID, predicate: (String) -> Boolean) {
        removeMatchingFrom(restrictionsByObject, objectId, predicate)
        removeMatchingFrom(exceptionsByObject, objectId, predicate)
    }

    fun clearMatchingAndCollect(objectId: UUID, predicate: (String) -> Boolean): List<String> {
        val removed = ArrayList<String>()
        removeMatchingFrom(restrictionsByObject, objectId, predicate, removed)
        removeMatchingFrom(exceptionsByObject, objectId, predicate, removed)
        return removed
    }

    fun clearRestrictionsMatching(objectId: UUID, predicate: (String) -> Boolean) {
        removeMatchingFrom(restrictionsByObject, objectId, predicate)
    }

    fun clearRestrictionsMatchingAndReport(objectId: UUID, predicate: (String) -> Boolean): Boolean {
        val removed = ArrayList<String>()
        removeMatchingFrom(restrictionsByObject, objectId, predicate, removed)
        return removed.isNotEmpty()
    }

    fun retainObjects(keepIds: Set<UUID>): Boolean {
        val removedRestrictions = restrictionsByObject.keys.removeIf { it !in keepIds }
        val removedExceptions = exceptionsByObject.keys.removeIf { it !in keepIds }
        return removedRestrictions || removedExceptions
    }

    fun clearAll() {
        restrictionsByObject.clear()
        exceptionsByObject.clear()
    }

    fun isRestrictionsEmpty(): Boolean = restrictionsByObject.isEmpty()

    fun hasRestriction(behaviour: String, normOption: String): Boolean {
        val b = behaviour.lowercase()
        val exact = if (normOption.isEmpty()) b else "$b:$normOption"
        for (set in restrictionsByObject.values) {
            if (b in set || exact in set) return true
        }
        return false
    }

    fun hasRestrictionExact(behaviour: String, normOption: String): Boolean {
        if (normOption.isEmpty()) return false
        val exact = "${behaviour.lowercase()}:$normOption"
        for (set in restrictionsByObject.values) {
            if (exact in set) return true
        }
        return false
    }

    fun hasRestrictionKey(key: String): Boolean {
        for (set in restrictionsByObject.values) {
            if (key in set) return true
        }
        return false
    }

    fun hasRestrictionKeyExcluding(key: String, excludedObjectIds: Set<UUID>): Boolean {
        for ((ownerId, set) in restrictionsByObject) {
            if (ownerId !in excludedObjectIds && key in set) return true
        }
        return false
    }

    fun hasRestrictionKeyForObject(objectId: UUID, key: String): Boolean = restrictionsByObject[objectId]?.contains(key) == true

    fun hasRestrictionMatchingForObject(objectId: UUID, predicate: (String) -> Boolean): Boolean = restrictionsByObject[objectId]?.any(predicate) == true

    fun restrictionKeysForObject(objectId: UUID): List<String> = restrictionsByObject[objectId]?.sorted() ?: emptyList()

    fun objectIdsHoldingRestrictionKey(key: String): Set<UUID> {
        val out = LinkedHashSet<UUID>()
        for ((id, set) in restrictionsByObject) {
            if (key in set) {
                val _ = out.add(id)
            }
        }
        return out
    }

    fun objectIdsHoldingRestrictionMatching(predicate: (String) -> Boolean): Set<UUID> {
        val out = LinkedHashSet<UUID>()
        for ((id, set) in restrictionsByObject) {
            if (set.any(predicate)) {
                val _ = out.add(id)
            }
        }
        return out
    }

    fun hasException(behaviour: String, normOption: String): Boolean {
        if (normOption.isEmpty()) return false
        val exact = "${behaviour.lowercase()}:$normOption"
        for (set in exceptionsByObject.values) {
            if (exact in set) return true
        }
        return false
    }

    fun hasExceptionForObject(objectId: UUID, behaviour: String, normOption: String): Boolean {
        if (normOption.isEmpty()) return false
        val exact = "${behaviour.lowercase()}:$normOption"
        return exceptionsByObject[objectId]?.contains(exact) == true
    }

    fun isPermissiveRestricted(): Boolean = hasRestrictionKey("permissive")

    /**
     * Evaluate an exception-capable behaviour with RLVa 2.4.2 per-object security scoping:
     * 1. Directional denials (`@<directionalDenyBehaviour>:<target>=n`) and exact targeted denials
     *    (`@<behaviour>:<target>=n`) always deny the matching target before any allow check.
     * 2. For any object holding `@<b_sec>=n` (for [behaviour] or any [compositeRestrictBehaviours]),
     *    or holding plain `@<b>=n` while `@permissive=n` is active, require that same object to
     *    hold a matching exception (`@<e>:<target>=add`) for at least one key in [targetKeys].
     * 3. When `@permissive=n` is inactive and any plain `@<b>=n` is active, fall back to global
     *    exception matching across all objects.
     */
    fun canPerformExceptable(
        behaviour: String,
        targetKeys: List<String>,
        directionalDenyBehaviour: String? = null,
        compositeRestrictBehaviours: List<String> = emptyList(),
        additionalExceptionBehaviours: List<String> = emptyList(),
    ): Boolean {
        val base = behaviour.lowercase()
        val dirDeny = directionalDenyBehaviour?.lowercase()
        if (targetKeys.isNotEmpty()) {
            for (target in targetKeys) {
                if (target.isEmpty()) continue
                if (dirDeny != null && hasRestrictionExact(dirDeny, target)) return false
                if (hasRestrictionExact(base, target)) return false
            }
        }
        if (restrictionsByObject.isEmpty()) return true
        val permissiveRestricted = isPermissiveRestricted()
        var hasPlainGlobalLock = false
        for ((objId, set) in restrictionsByObject) {
            val holdsSecLock = "${base}_sec" in set ||
                compositeRestrictBehaviours.any { "${it.lowercase()}_sec" in set }
            val holdsPlainLock = base in set ||
                compositeRestrictBehaviours.any { it.lowercase() in set }
            if (holdsSecLock || (permissiveRestricted && holdsPlainLock)) {
                if (!objectHasAnyException(objId, base, additionalExceptionBehaviours, targetKeys)) {
                    return false
                }
            } else if (holdsPlainLock) {
                hasPlainGlobalLock = true
            }
        }
        if (hasPlainGlobalLock) {
            return hasAnyGlobalException(base, additionalExceptionBehaviours, targetKeys)
        }
        return true
    }

    /**
     * Evaluate `@sendchannel`, `@sendchannel_sec`, `@sendchannel:<ch>=add`, and
     * `@sendchannel_except:<ch>=n/add` with per-object scoping for `*_sec` and `@permissive=n`.
     */
    fun canSendChannel(channel: Int): Boolean {
        if (restrictionsByObject.isEmpty()) return true
        val ch = channel.toString()
        val permissiveRestricted = isPermissiveRestricted()
        var hasPlainGlobalLock = false
        for ((objId, set) in restrictionsByObject) {
            val holdsSec = "sendchannel_sec" in set
            val holdsPlain = "sendchannel" in set
            if (holdsSec || (permissiveRestricted && holdsPlain)) {
                val allowedByObj = hasExceptionForObject(objId, "sendchannel", ch) ||
                    hasExceptionForObject(objId, "sendchannel_except", ch) ||
                    hasRestrictionKeyForObject(objId, "sendchannel_except:$ch")
                if (!allowedByObj) return false
            } else if (holdsPlain) {
                hasPlainGlobalLock = true
            }
        }
        if (hasPlainGlobalLock) {
            return hasException("sendchannel", ch) ||
                hasException("sendchannel_except", ch) ||
                hasRestrictionExact("sendchannel_except", ch)
        }
        return true
    }

    /**
     * Evaluate `@accepttp` / `@accepttp_sec` (paired with `tplure`) or `@accepttprequest` /
     * `@accepttprequest_sec` (paired with `tprequest`) with per-object security scoping.
     */
    fun shouldAutoAccept(
        acceptBehaviour: String,
        restrictBehaviour: String,
        senderKey: String,
    ): Boolean {
        val acceptBase = acceptBehaviour.lowercase()
        val acceptSec = "${acceptBase}_sec"
        val restrictBase = restrictBehaviour.lowercase()
        val restrictSec = "${restrictBase}_sec"
        val permissiveRestricted = isPermissiveRestricted()

        val acceptSecHolders = objectIdsHoldingRestrictionKey(acceptSec)
        val hasAcceptGrant = if (acceptSecHolders.isNotEmpty()) {
            acceptSecHolders.all { objId -> hasExceptionForObject(objId, acceptBase, senderKey) }
        } else {
            hasRestriction(acceptBase, "") || hasException(acceptBase, senderKey)
        }
        if (!hasAcceptGrant) return false

        // An object holding @<restrict>_sec=n (or @<restrict>=n under @permissive=n) must itself
        // grant either @<restrict>:<sender>=add or @<accept>:<sender>=add (or bare @<accept>=n).
        for ((objId, set) in restrictionsByObject) {
            val holdsStrictLock = restrictSec in set || (permissiveRestricted && restrictBase in set)
            if (holdsStrictLock) {
                val permittedByLocker = hasExceptionForObject(objId, restrictBase, senderKey) ||
                    hasExceptionForObject(objId, acceptBase, senderKey) ||
                    acceptBase in set
                if (!permittedByLocker) return false
            }
        }
        return true
    }

    fun uuidExceptionTargets(behaviour: String): Set<UUID> {
        val prefix = "${behaviour.lowercase()}:"
        val out = LinkedHashSet<UUID>()
        for (set in exceptionsByObject.values) {
            for (key in set) {
                if (!key.startsWith(prefix)) continue
                val option = key.substringAfter(':')
                if (option.isNotEmpty()) {
                    runCatching { UUID.fromString(option) }.getOrNull()?.let { val _ = out.add(it) }
                }
            }
        }
        return out
    }

    private fun objectHasAnyException(
        objectId: UUID,
        base: String,
        additionalExceptionBehaviours: List<String>,
        targetKeys: List<String>,
    ): Boolean {
        if (targetKeys.isEmpty()) return false
        for (target in targetKeys) {
            if (target.isEmpty()) continue
            if (hasExceptionForObject(objectId, base, target)) return true
            for (extra in additionalExceptionBehaviours) {
                if (hasExceptionForObject(objectId, extra, target)) return true
            }
        }
        return false
    }

    private fun hasAnyGlobalException(
        base: String,
        additionalExceptionBehaviours: List<String>,
        targetKeys: List<String>,
    ): Boolean {
        if (targetKeys.isEmpty()) return false
        for (target in targetKeys) {
            if (target.isEmpty()) continue
            if (hasException(base, target)) return true
            for (extra in additionalExceptionBehaviours) {
                if (hasException(extra, target)) return true
            }
        }
        return false
    }

    fun hasUuidException(behaviour: String): Boolean {
        val prefix = "${behaviour.lowercase()}:"
        for (set in exceptionsByObject.values) {
            for (key in set) {
                if (!key.startsWith(prefix)) continue
                val option = key.substringAfter(':')
                if (option.isNotEmpty() && runCatching { UUID.fromString(option) }.isSuccess) {
                    return true
                }
            }
        }
        return false
    }

    inline fun forEachRestrictionKey(action: (String) -> Unit) {
        for (set in restrictionsByObject.values) {
            for (key in set) {
                action(key)
            }
        }
    }

    fun statusKeysForObject(objectId: UUID, filterLower: String): List<String> {
        val combined = LinkedHashSet<String>()
        restrictionsByObject[objectId]?.let { val _ = combined.addAll(it) }
        exceptionsByObject[objectId]?.let { val _ = combined.addAll(it) }
        return combined
            .filter { filterLower.isEmpty() || it.contains(filterLower) }
            .sorted()
    }

    fun allStatusKeys(filterLower: String): List<String> {
        val combined = LinkedHashSet<String>()
        for (set in restrictionsByObject.values) {
            val _ = combined.addAll(set)
        }
        for (set in exceptionsByObject.values) {
            val _ = combined.addAll(set)
        }
        return combined
            .filter { filterLower.isEmpty() || it.contains(filterLower) }
            .sorted()
    }

    fun activeEntries(
        objectNames: Map<UUID, String>,
        objectOwners: Map<UUID, UUID>,
        nullUuid: UUID,
    ): List<RlvaRestriction> {
        val out = ArrayList<RlvaRestriction>()
        appendEntriesFrom(restrictionsByObject, isException = false, objectNames, objectOwners, nullUuid, out)
        appendEntriesFrom(exceptionsByObject, isException = true, objectNames, objectOwners, nullUuid, out)
        return out
    }

    val totalEntryCount: Int
        get() = restrictionsByObject.values.sumOf { it.size } + exceptionsByObject.values.sumOf { it.size }

    private fun removeMatchingFrom(
        map: ConcurrentHashMap<UUID, MutableSet<String>>,
        objectId: UUID,
        predicate: (String) -> Boolean,
        removedOut: MutableList<String>? = null,
    ) {
        val _ = map.computeIfPresent(objectId) { _, set ->
            val _ = set.removeIf { key ->
                val matches = predicate(key)
                if (matches) {
                    val _ = removedOut?.add(key)
                }
                matches
            }
            if (set.isEmpty()) null else set
        }
    }

    private fun appendEntriesFrom(
        map: ConcurrentHashMap<UUID, MutableSet<String>>,
        isException: Boolean,
        objectNames: Map<UUID, String>,
        objectOwners: Map<UUID, UUID>,
        nullUuid: UUID,
        out: MutableList<RlvaRestriction>,
    ) {
        for ((objId, set) in map) {
            val name = objectNames[objId] ?: objId.toString().take(8)
            val ownerId = objectOwners[objId] ?: nullUuid
            for (k in set.sorted()) {
                val parts = k.split(':', limit = 2)
                val _ = out.add(
                    RlvaRestriction(
                        objectId = objId,
                        objectName = name,
                        behaviour = parts[0],
                        option = parts.getOrElse(1) { "" },
                        ownerId = ownerId,
                        isException = isException,
                    ),
                )
            }
        }
    }

    companion object {
        val EXCEPTION_CAPABLE_BEHAVIOURS: Set<String> = setOf(
            "accepttp",
            "accepttprequest",
            "tplure",
            "tprequest",
            "sendchannel",
            "sendchannel_except",
            "recvchat",
            "recvemote",
            "sendim",
            "recvim",
            "startim",
            "shownames",
            "shownametags",
            "share",
            "touchhud",
            "touchworld",
            "touchattachself",
            "touchattach",
            "touchattachother",
            "edit",
            "editworld",
            "editattach",
        )
    }
}

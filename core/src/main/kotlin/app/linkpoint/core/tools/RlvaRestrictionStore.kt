package app.linkpoint.core.tools

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe storage separating RLVa restrictions (`=n` / `=y`, plus `=add` / `=rem` for bare or
 * non-exception behaviors) from per-option exceptions (`@behaviour:option=add` / `=rem` on
 * [EXCEPTION_CAPABLE_BEHAVIOURS]) so targeted `=n` rules never collide with exception lookups.
 */
internal class RlvaRestrictionStore {
    private val restrictionsByObject = ConcurrentHashMap<UUID, MutableSet<String>>()
    private val exceptionsByObject = ConcurrentHashMap<UUID, MutableSet<String>>()

    fun apply(objectId: UUID, behaviour: String, normOption: String, param: String) {
        val b = behaviour.lowercase()
        val normParam = param.lowercase()
        val key = if (normOption.isEmpty()) b else "$b:$normOption"
        val isExceptionParam = normOption.isNotEmpty() &&
            b in EXCEPTION_CAPABLE_BEHAVIOURS &&
            (normParam == "add" || normParam == "rem")
        val targetMap = if (isExceptionParam) exceptionsByObject else restrictionsByObject
        when (normParam) {
            "n", "add" -> {
                val _ = targetMap.compute(objectId) { _, existing ->
                    val set = existing ?: ConcurrentHashMap.newKeySet()
                    val _ = set.add(key)
                    set
                }
            }

            "y", "rem" -> {
                val _ = targetMap.computeIfPresent(objectId) { _, set ->
                    val _ = set.remove(key)
                    if (set.isEmpty()) null else set
                }
            }
        }
    }

    fun clearObject(objectId: UUID) {
        val _ = restrictionsByObject.remove(objectId)
        val _ = exceptionsByObject.remove(objectId)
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
            "tplure",
            "sendchannel",
            "sendchannel_except",
            "recvchat",
            "recvemote",
            "sendim",
            "recvim",
            "share",
            "touchhud",
            "touchworld",
            "touchattachself",
            "touchattach",
            "touchattachother",
            "edit",
        )
    }
}

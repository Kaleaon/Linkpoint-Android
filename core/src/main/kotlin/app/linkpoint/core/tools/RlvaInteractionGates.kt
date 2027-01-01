package app.linkpoint.core.tools

import java.util.UUID

private const val ALL_GROUPS_KEY = "allgroups"

internal fun RlvaEngine.canPerformExceptable(
    behaviour: String,
    targetId: UUID?,
    directionalDenyBehaviour: String? = null,
    compositeRestrictBehaviours: List<String> = emptyList(),
    additionalExceptionBehaviours: List<String> = emptyList(),
): Boolean = canPerformExceptable(
    behaviour = behaviour,
    targetKeys = targetId?.let { listOf(it.toString()) } ?: emptyList(),
    directionalDenyBehaviour = directionalDenyBehaviour,
    compositeRestrictBehaviours = compositeRestrictBehaviours,
    additionalExceptionBehaviours = additionalExceptionBehaviours,
)

internal fun RlvaEngine.canPerformExceptable(
    behaviour: String,
    targetKeys: Collection<String>,
    directionalDenyBehaviour: String? = null,
    compositeRestrictBehaviours: List<String> = emptyList(),
    additionalExceptionBehaviours: List<String> = emptyList(),
): Boolean {
    if (!enabled) return true
    val targets = if (targetKeys.isEmpty()) {
        emptyList()
    } else {
        buildList(targetKeys.size) {
            for (raw in targetKeys) {
                val key = raw.trim().lowercase()
                if (key.isNotEmpty() && key !in this) {
                    val _ = add(key)
                }
            }
        }
    }
    return store.canPerformExceptable(
        behaviour = behaviour,
        targetKeys = targets,
        directionalDenyBehaviour = directionalDenyBehaviour,
        compositeRestrictBehaviours = compositeRestrictBehaviours,
        additionalExceptionBehaviours = additionalExceptionBehaviours,
    )
}

internal fun RlvaEngine.imTargetKeys(
    targetId: UUID?,
    isGroup: Boolean,
    groupName: String?,
): List<String> {
    if (!isGroup) {
        return targetId?.let { listOf(it.toString()) } ?: emptyList()
    }
    return buildList(3) {
        if (targetId != null) {
            val _ = add(targetId.toString())
        }
        val normalizedName = groupName?.let(::normalizeOption)?.takeIf { it.isNotEmpty() }
        if (normalizedName != null && normalizedName != ALL_GROUPS_KEY) {
            val _ = add(normalizedName)
        }
        val _ = add(ALL_GROUPS_KEY)
    }
}

internal fun RlvaEngine.collectPositiveOptionChannels(behaviour: String): Set<Int> {
    if (!enabled || store.isRestrictionsEmpty()) return emptySet()
    val prefix = "$behaviour:"
    val result = sortedSetOf<Int>()
    store.forEachRestrictionKey { key ->
        if (key.startsWith(prefix)) {
            val ch = key.substring(prefix.length).toIntOrNull()
            if (ch != null && ch > 0) result += ch
        }
    }
    return result
}

/**
 * True if a `@setgroup:...=force` command issued by [issuerObjectId] is allowed under active
 * `@setgroup=n` locks (returns true when RLVa is disabled or when no object other than
 * [issuerObjectId] holds `"setgroup"`).
 */
internal fun RlvaEngine.canForceSetGroupByHelper(issuerObjectId: UUID?): Boolean {
    if (!enabled) return true
    return store.objectIdsHoldingRestrictionKey("setgroup").none { it != issuerObjectId }
}

/**
 * True if in-world object `llSetText` hovertext may be displayed.
 * Blocked while `@showhovertext=n`, `@showhovertextall=n`, or `@showhovertextworld=n` is active.
 * Allocation-free fast path for per-frame render checks.
 */
internal fun RlvaEngine.canShowHoverTextWorldHelper(): Boolean {
    if (!enabled || store.isRestrictionsEmpty()) return true
    return !store.hasRestrictionKey("showhovertextworld") &&
        !store.hasRestrictionKey("showhovertextall") &&
        !store.hasRestrictionKey("showhovertext")
}

/**
 * True if worn HUD `llSetText` hovertext may be displayed.
 * Blocked while `@showhovertext=n`, `@showhovertextall=n`, or `@showhovertexthud=n` is active.
 * Allocation-free fast path for per-frame render checks.
 */
internal fun RlvaEngine.canShowHoverTextHudHelper(): Boolean {
    if (!enabled || store.isRestrictionsEmpty()) return true
    return !store.hasRestrictionKey("showhovertexthud") &&
        !store.hasRestrictionKey("showhovertextall") &&
        !store.hasRestrictionKey("showhovertext")
}

/**
 * True if `llSetText` hovertext for [objectId] may be displayed.
 * Checks the global world or HUD gate first, then rejects per-object
 * `@showhovertext:<uuid>=n` locks.
 */
internal fun RlvaEngine.canShowHoverTextForObjectHelper(objectId: UUID?, isHud: Boolean = false): Boolean {
    if (!enabled || store.isRestrictionsEmpty()) return true
    val globalAllowed = if (isHud) canShowHoverTextHud() else canShowHoverTextWorld()
    if (!globalAllowed) return false
    if (objectId == null) return true
    return !isRestricted("showhovertext", objectId.toString())
}

/** True if rezzing or dropping objects is permitted (`@rez=n` and `@interact=n` inactive). */
internal fun RlvaEngine.canRezHelper(): Boolean {
    if (!enabled) return true
    return canInteract() && !isRestricted("rez")
}

/** True if general world interaction is permitted (`@interact=n` inactive). */
internal fun RlvaEngine.canInteractHelper(): Boolean {
    if (!enabled) return true
    return !isRestricted("interact")
}

/** True if paying objects or residents is permitted (`@pay=n` and `@interact=n` inactive). */
internal fun RlvaEngine.canPayHelper(): Boolean {
    if (!enabled) return true
    return canInteract() && !isRestricted("pay")
}

/** True if buying in-world objects is permitted (`@buy=n` and `@interact=n` inactive). */
internal fun RlvaEngine.canBuyHelper(): Boolean {
    if (!enabled) return true
    return canInteract() && !isRestricted("buy")
}

/**
 * True if inventory sharing is unrestricted (`@share=n` inactive) or if at least one
 * per-resident `@share:<uuid>=add` exception is active so the user can still choose an
 * exempted recipient.
 */
internal fun RlvaEngine.canShareWithAnyResidentHelper(): Boolean {
    if (!enabled) return true
    if (canShare(null)) return true
    return store.uuidExceptionTargets("share").any { canShare(it) }
}

/**
 * True if worn HUDs may be displayed (`@showhud=n` hides all worn HUDs).
 * Allocation-free fast path for per-frame render checks.
 */
internal fun RlvaEngine.canShowHudHelper(): Boolean {
    if (!enabled || store.isRestrictionsEmpty()) return true
    return !store.hasRestrictionKey("showhud")
}

/**
 * True if the user may touch a target identified by one or more candidate UUIDs in [targetIds]
 * (such as a child prim UUID and its linkset/attachment root UUID) under the given [scope].
 *
 * Enforces `@interact=n`, `@showhud=n` for [RlvaEngine.TouchScope.HUD], and per-prim `@touchme=n` plus
 * `@touchthis:<uuid>=n` across every candidate UUID before evaluating the scoped behaviour,
 * composite restrictions (`@touchall`, plus `@touchattach` for attachments), and `*_sec` /
 * `@permissive=n` per-object exception ownership across all candidate UUIDs in one pass.
 */
internal fun RlvaEngine.canTouchTargetHelper(
    scope: RlvaEngine.TouchScope,
    targetIds: Collection<UUID>,
): Boolean {
    if (!enabled) return true
    if (!canInteract()) return false
    if (scope.requiresShowHud && !canShowHud()) return false
    val targetKeys = if (targetIds.isEmpty()) {
        emptyList()
    } else {
        buildList(targetIds.size) {
            for (id in targetIds) {
                val key = id.toString()
                if (key !in this) {
                    if (!canTouchMe(id) || !canTouchThis(id)) return false
                    val _ = add(key)
                }
            }
        }
    }
    return store.canPerformExceptable(
        behaviour = scope.behaviour,
        targetKeys = targetKeys,
        compositeRestrictBehaviours = scope.compositeRestrictBehaviours,
        additionalExceptionBehaviours = scope.additionalExceptionBehaviours,
    )
}

/**
 * True if the user may touch a worn HUD prim identified by [childId] whose attachment root is
 * [rootId]. Rejects exact per-HUD `@touchhud:<uuid>=n`, `@touchthis:<uuid>=n`, and
 * `@touchme=n` restrictions targeting either prim before evaluating `@interact=n`,
 * `@touchhud` / `@touchall` (and `*_sec`) locks, and `@touchhud:<uuid>=add` exceptions.
 */
internal fun RlvaEngine.canTouchHudHelper(childId: UUID?, rootId: UUID?): Boolean {
    if (!enabled) return true
    val targets = when {
        childId == null && rootId == null -> emptyList()
        childId == null -> listOf(rootId!!)
        rootId == null || rootId == childId -> listOf(childId)
        else -> listOf(childId, rootId)
    }
    return canTouchTarget(RlvaEngine.TouchScope.HUD, targets)
}

/** True if [objectId] is not self-locked against touch via `@touchme=n`. */
internal fun RlvaEngine.canTouchMeHelper(objectId: UUID?): Boolean {
    if (!enabled || objectId == null) return true
    return !store.hasRestrictionKeyForObject(objectId, "touchme")
}

/**
 * True if [objectId] is not blocked by a per-object `@touchthis:<uuid>=n` restriction.
 */
internal fun RlvaEngine.canTouchThisHelper(objectId: UUID?): Boolean {
    if (!enabled || objectId == null) return true
    return !isRestricted("touchthis", objectId.toString())
}

internal fun RlvaEngine.canEditScoped(
    scope: RlvaEngine.EditScope?,
    targetIds: Collection<UUID>,
): Boolean {
    if (!enabled) return true
    if (!canInteract()) return false
    val targetKeys = if (targetIds.isEmpty()) {
        emptyList()
    } else {
        buildList(targetIds.size) {
            for (id in targetIds) {
                val key = id.toString()
                if (key !in this) {
                    val _ = add(key)
                }
            }
        }
    }
    for (key in targetKeys) {
        if (isRestricted("editobj", key)) return false
    }
    return if (scope == null) {
        store.canPerformExceptable("edit", targetKeys)
    } else {
        store.canPerformExceptable(
            behaviour = scope.behaviour,
            targetKeys = targetKeys,
            compositeRestrictBehaviours = scope.compositeRestrictBehaviours,
            additionalExceptionBehaviours = scope.additionalExceptionBehaviours,
        )
    }
}

internal fun RlvaEngine.minDistanceLimitMeters(behaviour: String, defaultMeters: Float): Float? {
    if (!enabled) return null
    var limit: Float? = null
    val prefix = "$behaviour:"
    store.forEachRestrictionKey { k ->
        if (k == behaviour) {
            limit = minOf(limit ?: defaultMeters, defaultMeters)
        } else if (k.startsWith(prefix)) {
            val d = k.substringAfter(':').toFloatOrNull()
            if (d != null && d.isFinite() && d >= 0f) {
                limit = minOf(limit ?: d, d)
            }
        }
    }
    return limit
}

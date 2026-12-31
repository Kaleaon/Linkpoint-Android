package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.UUID

/** Filters [source] down to entries whose keys are in [ids] so unrelated map updates compare equal. */
internal fun <V> filterMapForIds(
    source: Map<UUID, V>,
    ids: Set<UUID>,
): Map<UUID, V> {
    if (ids.isEmpty() || source.isEmpty()) return emptyMap()
    val result = LinkedHashMap<UUID, V>(ids.size)
    for (id in ids) {
        val value = source[id]
        if (value != null) {
            result[id] = value
        }
    }
    return result
}

/** Collects non-null, non-zero UUIDs for [targetId] and every member of [linksetMembers]. */
internal fun collectInspectedObjectIds(
    targetId: UUID?,
    linksetMembers: List<SimObject>,
): Set<UUID> = buildSet {
    targetId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
    for (member in linksetMembers) {
        member.fullId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
    }
}

/**
 * Collects all non-null, non-zero agent/object UUIDs whose names may be displayed for an inspected
 * object and its [linksetMembers], preserving [propsLookup] fallbacks for local-ID property caches.
 */
internal fun collectInspectedNameIds(
    inspectedObjectIds: Set<UUID>,
    ownerId: UUID?,
    creatorId: UUID?,
    linksetMembers: List<SimObject>,
    propsMap: Map<UUID, ObjectPropertiesInfo>,
    propsLookup: (Long, UUID?) -> ObjectPropertiesInfo?,
): Set<UUID> = buildSet {
    addAll(inspectedObjectIds)
    ownerId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
    creatorId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
    for (member in linksetMembers) {
        val memberProps = member.fullId?.let { propsMap[it] }
            ?: propsLookup(member.localId, member.fullId)
        (memberProps?.ownerId ?: member.ownerId)?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
        memberProps?.creatorId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
    }
}

/**
 * Collects all non-null, non-zero group UUIDs referenced by an inspected object and its
 * [linksetMembers], preserving [propsLookup] fallbacks for local-ID property caches.
 */
internal fun collectInspectedGroupIds(
    groupId: UUID?,
    linksetMembers: List<SimObject>,
    propsMap: Map<UUID, ObjectPropertiesInfo>,
    propsLookup: (Long, UUID?) -> ObjectPropertiesInfo?,
): Set<UUID> = buildSet {
    groupId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
    for (member in linksetMembers) {
        val memberProps = member.fullId?.let { propsMap[it] }
            ?: propsLookup(member.localId, member.fullId)
        memberProps?.groupId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
    }
}

/**
 * Collects only entries for [ids] from [sourceFlow] using upstream [map] and [distinctUntilChanged],
 * avoiding recomposition when unrelated keys update.
 */
@Composable
internal fun <V> rememberScopedMapState(
    sourceFlow: StateFlow<Map<UUID, V>>,
    ids: Set<UUID>,
): State<Map<UUID, V>> {
    val initial = remember(sourceFlow, ids) {
        filterMapForIds(sourceFlow.value, ids)
    }
    val scopedFlow = remember(sourceFlow, ids) {
        sourceFlow.map { filterMapForIds(it, ids) }.distinctUntilChanged()
    }
    return scopedFlow.collectAsStateWithLifecycle(initialValue = initial)
}

/**
 * Collects only the entry for [key] from [sourceFlow] using upstream [map] and
 * [distinctUntilChanged], avoiding recomposition when unrelated keys update.
 */
@Composable
internal fun <V> rememberScopedValueState(
    sourceFlow: StateFlow<Map<UUID, V>>,
    key: UUID?,
): State<V?> {
    val initial = remember(sourceFlow, key) {
        key?.let { sourceFlow.value[it] }
    }
    val scopedFlow = remember(sourceFlow, key) {
        sourceFlow.map { map -> key?.let { map[it] } }.distinctUntilChanged()
    }
    return scopedFlow.collectAsStateWithLifecycle(initialValue = initial)
}

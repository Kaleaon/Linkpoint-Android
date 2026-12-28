package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import java.util.UUID

internal enum class BuildStudioOutlinerFilter {
    ALL,
    SCRIPTED,
    LOCKED,
}

internal data class BuildStudioOutlinerPart(
    val localId: Long,
    val fullId: UUID?,
    val linkIndex: Int,
    val isRoot: Boolean,
    val isChildInLinkset: Boolean,
    val groupRootLocalId: Long,
    val groupSize: Int,
    val name: String,
    val isScripted: Boolean,
    val isLocked: Boolean,
    val propertiesLoaded: Boolean,
    val inspectorItem: LinksetPartInspectorItem? = null,
)

internal data class OutlinerSelectionAction(
    val enableEditLinked: Boolean,
    val toggleMultiSelect: Boolean,
    val targetLocalId: Long,
)

/**
 * Builds deterministic root-first [BuildStudioOutlinerPart] entries for a live linkset by reusing
 * [buildLinksetPartInspectorItems] and enriching each row with locked-permission state and a
 * `#<localId>` fallback when unnamed.
 */
internal fun buildLiveOutlinerParts(
    members: List<SimObject>,
    propsMap: Map<UUID, ObjectPropertiesInfo>,
    propsLookup: (Long, UUID?) -> ObjectPropertiesInfo?,
    knownNames: Map<UUID, String>,
    knownGroupNames: Map<UUID, String> = emptyMap(),
): List<BuildStudioOutlinerPart> {
    if (members.isEmpty()) return emptyList()
    val inspectorItems = buildLinksetPartInspectorItems(
        members = members,
        propsMap = propsMap,
        propsLookup = propsLookup,
        knownNames = knownNames,
        knownGroupNames = knownGroupNames,
        unnamedLabel = "",
    )
    val rootLocalId = members.first().localId
    val groupSize = members.size
    return members.mapIndexed { index, member ->
        val item = inspectorItems[index]
        val resolvedName = item.name.ifBlank { "#${member.localId}" }
        val partProps = item.fullId?.let { propsMap[it] } ?: propsLookup(member.localId, item.fullId)
        val isLocked = ObjectPermissionsLogic.isObjectLocked(partProps?.ownerMask ?: 0L)
        BuildStudioOutlinerPart(
            localId = member.localId,
            fullId = item.fullId,
            linkIndex = item.linkIndex,
            isRoot = item.isRoot,
            isChildInLinkset = !item.isRoot,
            groupRootLocalId = rootLocalId,
            groupSize = groupSize,
            name = resolvedName,
            isScripted = item.isScripted,
            isLocked = isLocked,
            propertiesLoaded = item.propertiesLoaded,
            inspectorItem = item.copy(name = resolvedName),
        )
    }
}

/**
 * Groups offline [prims] into deterministic linksets (ordered by root `localId`, with children
 * ordered deterministically via [SceneStore.linksetMembers]) while preserving standalone prims
 * as root-level single-member entries.
 */
internal fun buildOfflineOutlinerParts(
    scene: SceneStore,
    prims: List<SimObject>,
    nameResolver: (SimObject) -> String,
    isScriptedResolver: (Long) -> Boolean,
    isLockedResolver: (Long) -> Boolean,
): List<BuildStudioOutlinerPart> {
    if (prims.isEmpty()) return emptyList()
    val primsById = LinkedHashMap<Long, SimObject>(prims.size)
    for (prim in prims) {
        primsById[prim.localId] = prim
    }
    val rootsById = LinkedHashMap<Long, SimObject>()
    for (prim in prims) {
        val resolvedRoot = scene.linksetRoot(prim) ?: prim
        val root = primsById[resolvedRoot.localId] ?: resolvedRoot
        if (root.localId !in rootsById) {
            rootsById[root.localId] = root
        }
    }
    val orderedRoots = rootsById.values.sortedBy { it.localId }
    val out = ArrayList<BuildStudioOutlinerPart>(prims.size)
    val emittedIds = HashSet<Long>(prims.size)

    for (root in orderedRoots) {
        val members = scene.linksetMembers(root).ifEmpty { listOf(root) }
        val groupSize = members.size
        members.forEachIndexed { index, member ->
            if (!emittedIds.add(member.localId)) return@forEachIndexed
            val resolvedName = nameResolver(member).ifBlank { "#${member.localId}" }
            out += BuildStudioOutlinerPart(
                localId = member.localId,
                fullId = member.fullId,
                linkIndex = index + 1,
                isRoot = index == 0,
                isChildInLinkset = index > 0,
                groupRootLocalId = root.localId,
                groupSize = groupSize,
                name = resolvedName,
                isScripted = isScriptedResolver(member.localId),
                isLocked = isLockedResolver(member.localId),
                propertiesLoaded = true,
                inspectorItem = null,
            )
        }
    }
    return out
}

/**
 * Filters [parts] by inline [query] (matching name, `#linkIndex`, `linkIndex`, `#localId`, or
 * `localId`) and quick [filter] (`All`, `Scripted`, `Locked`). When no search or chip filter is
 * active, children whose [BuildStudioOutlinerPart.groupRootLocalId] is in [collapsedGroupRoots]
 * are hidden so multi-linkset offline scenes can collapse individual linksets.
 */
internal fun filterBuildStudioOutlinerParts(
    parts: List<BuildStudioOutlinerPart>,
    query: String,
    filter: BuildStudioOutlinerFilter,
    collapsedGroupRoots: Set<Long> = emptySet(),
): List<BuildStudioOutlinerPart> {
    val trimmed = query.trim()
    val isFiltering = trimmed.isNotEmpty() || filter != BuildStudioOutlinerFilter.ALL
    return parts.filter { part ->
        if (!isFiltering && part.isChildInLinkset && part.groupRootLocalId in collapsedGroupRoots) {
            return@filter false
        }
        val matchesChip = when (filter) {
            BuildStudioOutlinerFilter.ALL -> true
            BuildStudioOutlinerFilter.SCRIPTED -> part.isScripted
            BuildStudioOutlinerFilter.LOCKED -> part.isLocked
        }
        if (!matchesChip) return@filter false
        if (trimmed.isEmpty()) return@filter true
        part.name.contains(trimmed, ignoreCase = true) ||
            "#${part.linkIndex}".contains(trimmed, ignoreCase = true) ||
            part.linkIndex.toString().contains(trimmed) ||
            "#${part.localId}".contains(trimmed, ignoreCase = true) ||
            part.localId.toString().contains(trimmed)
    }
}

/**
 * Resolves the selection state transition when a user taps [part] in the outliner.
 * Selecting a child prim automatically enables `Edit linked` so edits target that child prim
 * rather than the root.
 */
internal fun resolveOutlinerSelectionAction(
    part: BuildStudioOutlinerPart,
    editLinkedEnabled: Boolean,
    multiSelectEnabled: Boolean,
): OutlinerSelectionAction = if (part.isChildInLinkset) {
    OutlinerSelectionAction(
        enableEditLinked = !editLinkedEnabled,
        toggleMultiSelect = false,
        targetLocalId = part.localId,
    )
} else {
    OutlinerSelectionAction(
        enableEditLinked = false,
        toggleMultiSelect = multiSelectEnabled,
        targetLocalId = part.localId,
    )
}

package app.linkpoint.core.scene

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.sim.LocalScenePrim
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal class StudioPlanLinksetReconciler(
    private val session: StudioPlanRezSession,
    private val rezObjectTimeoutMs: Long,
) {
    fun orderPhase3Items(
        items: List<StudioBuildReconcileItem>,
        conflictResolution: StudioBuildConflictResolution,
    ): List<StudioBuildReconcileItem> {
        fun isInPlaceUpdateItem(item: StudioBuildReconcileItem): Boolean = item.existingLocalId != null && (
            item.kind == StudioBuildReconcileActionKind.UPDATE_IN_PLACE ||
                (
                    item.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT &&
                        conflictResolution == StudioBuildConflictResolution.OVERWRITE_REMOTE
                    )
            )

        if (items.size < 2 || items.none(::isInPlaceUpdateItem)) return items

        val primsByLocalId = HashMap<Long, LocalScenePrim>(items.size)
        for (item in items) {
            primsByLocalId[item.prim.localId] = item.prim
        }

        fun liveLinksetDepth(item: StudioBuildReconcileItem): Int {
            val existingLocalId = item.existingLocalId ?: return 0
            var depth = 0
            val visited = HashSet<Long>()
            val _ = visited.add(existingLocalId)
            var liveId = session.scene.get(existingLocalId)?.parentId ?: 0L
            while (liveId != 0L && visited.add(liveId) && depth < 8) {
                depth += 1
                liveId = session.scene.get(liveId)?.parentId ?: 0L
            }
            return depth
        }

        fun projectLinksetDepth(item: StudioBuildReconcileItem): Int {
            if (item.existingLocalId == null) return 0
            var depth = 0
            var cur = item.prim
            val visited = HashSet<Long>()
            while (cur.parentId != 0L && visited.add(cur.localId) && depth < 8) {
                depth += 1
                cur = primsByLocalId[cur.parentId] ?: break
            }
            return depth
        }

        return items.sortedWith(compareBy(::liveLinksetDepth, ::projectLinksetDepth))
    }

    fun collectDelinkIds(
        prims: List<LocalScenePrim>,
        liveLocalIdsByProjectPrim: Map<Long, Long>,
        expectedIds: Map<Long, UUID>,
    ): List<Long> {
        val primsByLocalId = LinkedHashMap<Long, LocalScenePrim>(prims.size)
        for (prim in prims) {
            primsByLocalId[prim.localId] = prim
        }
        val delinkIds = ArrayList<Long>()
        for (prim in prims) {
            val liveId = liveLocalIdsByProjectPrim[prim.localId] ?: continue
            val liveObj = session.scene.get(liveId) ?: continue
            if (expectedIds[liveId] != liveObj.fullId || liveObj.fullId == null) continue
            if (liveObj.parentId == 0L) continue
            val targetRootProjectId = LinksetRules.resolveProjectLinksetRootId(prim, primsByLocalId)
            if (targetRootProjectId == prim.localId) {
                // Detached (parentId == 0L) or promoted to root: must delink from stale parent.
                delinkIds += liveId
            } else {
                val targetRootLiveId = liveLocalIdsByProjectPrim[targetRootProjectId]
                if (targetRootLiveId == null || liveObj.parentId != targetRootLiveId) {
                    // Re-parented to a different linkset root: must delink before re-linking.
                    delinkIds += liveId
                }
            }
        }
        return delinkIds
    }

    fun buildLinksetGroups(
        prims: List<LocalScenePrim>,
        liveLocalIdsByProjectPrim: Map<Long, Long>,
    ): List<List<Long>> {
        if (prims.size < 2 || liveLocalIdsByProjectPrim.size < 2) return emptyList()
        val primsByLocalId = LinkedHashMap<Long, LocalScenePrim>(prims.size)
        for (prim in prims) {
            primsByLocalId[prim.localId] = prim
        }
        val childrenByRoot = LinkedHashMap<Long, ArrayList<LocalScenePrim>>()
        for (prim in prims) {
            if (prim.localId !in liveLocalIdsByProjectPrim) continue
            val rootLocalId = LinksetRules.resolveProjectLinksetRootId(prim, primsByLocalId)
            val members = childrenByRoot.getOrPut(rootLocalId) { ArrayList() }
            if (prim.localId != rootLocalId) {
                members += prim
            }
        }
        val groups = ArrayList<List<Long>>()
        for ((rootLocalId, childPrims) in childrenByRoot) {
            if (childPrims.isEmpty()) continue
            val rootLiveId = liveLocalIdsByProjectPrim[rootLocalId] ?: continue
            // Stable ascending sort by linkOrder preserves original project.prims order on ties
            // (including legacy projects where all prims use the default linkOrder == 0).
            val orderedChildren = childPrims.sortedBy { it.linkOrder }
            val group = ArrayList<Long>(orderedChildren.size + 1)
            group += rootLiveId
            for (childPrim in orderedChildren) {
                liveLocalIdsByProjectPrim[childPrim.localId]?.let { group += it }
            }
            if (group.size >= 2) {
                groups += group
            }
        }
        return groups
    }

    fun findLiveChildren(parentLocalId: Long): List<Long> {
        val children = ArrayList<Long>()
        session.scene.forEachObject { obj ->
            if (obj.parentId == parentLocalId) {
                children += obj.localId
            }
        }
        return children
    }

    fun isPrimSafeToDelete(targetLocalId: Long, survivingLiveIds: Set<Long>): Boolean {
        val live = session.scene.get(targetLocalId) ?: return true
        if (live.parentId != 0L) return false
        var hasLinkedChild = false
        session.scene.forEachObject { obj ->
            if (obj.parentId == targetLocalId) {
                if (obj.localId in survivingLiveIds || obj.localId != targetLocalId) {
                    hasLinkedChild = true
                }
            }
        }
        return !hasLinkedChild
    }

    suspend fun awaitPrimSafeToDelete(targetLocalId: Long, survivingLiveIds: Set<Long>): Boolean {
        if (isPrimSafeToDelete(targetLocalId, survivingLiveIds)) return true
        return withTimeoutOrNull(rezObjectTimeoutMs) {
            val _ = combine(
                session.state,
                session.scene.structuralRevision,
            ) { connState, _ ->
                connState
            }.first { connState ->
                connState != ConnectionState.CONNECTED || isPrimSafeToDelete(targetLocalId, survivingLiveIds)
            }
            session.state.value == ConnectionState.CONNECTED && isPrimSafeToDelete(targetLocalId, survivingLiveIds)
        } ?: false
    }

    fun isPrimDelinkedInScene(localId: Long, expectedIds: Map<Long, UUID>): Boolean {
        val expected = expectedIds[localId] ?: return false
        val live = session.scene.get(localId) ?: return false
        return live.fullId == expected && live.parentId == 0L
    }

    suspend fun awaitPrimsDelinked(
        localIds: Collection<Long>,
        expectedRegionId: String,
        expectedIds: Map<Long, UUID>,
    ): Set<Long> {
        if (localIds.isEmpty()) return emptySet()
        val allDelinked = { localIds.all { isPrimDelinkedInScene(it, expectedIds) } }
        if (!allDelinked()) {
            val _ = withTimeoutOrNull(rezObjectTimeoutMs) {
                val _ = combine(
                    session.state,
                    session.region,
                    session.scene.structuralRevision,
                ) { connState, regionInfo, _ ->
                    connState to regionInfo
                }.first { (connState, regionInfo) ->
                    connState != ConnectionState.CONNECTED ||
                        canonicalRegionIdentity(regionInfo) != expectedRegionId ||
                        allDelinked()
                }
            }
        }
        if (session.state.value != ConnectionState.CONNECTED ||
            canonicalRegionIdentity(session.region.value) != expectedRegionId
        ) {
            return emptySet()
        }
        return localIds.filterTo(HashSet()) { isPrimDelinkedInScene(it, expectedIds) }
    }

    fun hasUnavailableLinksetMember(rootFirstIds: List<Long>, expectedIds: Map<Long, UUID>): Boolean {
        val rootLiveId = rootFirstIds.firstOrNull() ?: return true
        val liveRoot = session.scene.get(rootLiveId) ?: return true
        val rootExpected = expectedIds[rootLiveId] ?: return true
        if (liveRoot.fullId != rootExpected || liveRoot.parentId != 0L) return true
        for (childLiveId in rootFirstIds.drop(1)) {
            val liveChild = session.scene.get(childLiveId) ?: return true
            val childExpected = expectedIds[childLiveId] ?: return true
            if (liveChild.fullId != childExpected || (liveChild.parentId != 0L && liveChild.parentId != rootLiveId)) {
                return true
            }
        }
        return false
    }

    fun isLinksetConfirmedInScene(rootFirstIds: List<Long>, expectedIds: Map<Long, UUID>): Boolean {
        if (hasUnavailableLinksetMember(rootFirstIds, expectedIds)) return false
        val rootLiveId = rootFirstIds.first()
        return rootFirstIds.drop(1).all { childLiveId ->
            val child = session.scene.get(childLiveId)
            child != null && child.fullId == expectedIds[childLiveId] && child.parentId == rootLiveId
        }
    }

    suspend fun awaitLinksetConfirmed(
        rootFirstIds: List<Long>,
        expectedRegionId: String,
        expectedIds: Map<Long, UUID>,
    ): Boolean {
        if (isLinksetConfirmedInScene(rootFirstIds, expectedIds)) return true
        return withTimeoutOrNull(rezObjectTimeoutMs) {
            val _ = combine(
                session.state,
                session.region,
                session.scene.structuralRevision,
            ) { connState, regionInfo, _ ->
                connState to regionInfo
            }.first { (connState, regionInfo) ->
                connState != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(regionInfo) != expectedRegionId ||
                    isLinksetConfirmedInScene(rootFirstIds, expectedIds)
            }
            session.state.value == ConnectionState.CONNECTED &&
                canonicalRegionIdentity(session.region.value) == expectedRegionId &&
                isLinksetConfirmedInScene(rootFirstIds, expectedIds)
        } ?: false
    }
}

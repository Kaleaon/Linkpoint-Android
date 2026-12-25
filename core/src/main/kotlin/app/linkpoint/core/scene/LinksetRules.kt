package app.linkpoint.core.scene

import app.linkpoint.core.sim.LocalScenePrim
import kotlin.math.sqrt

/**
 * Canonical Second Life linkset hierarchy and limit rules shared across offline Build Studio
 * editing, `.pfs` project pre-rez preflight, and `.oxp` archive import.
 *
 * Intentionally pure-Kotlin with zero Android UI dependencies so JVM tests in `:core` and `:app`
 * exercise the exact same traversal and validation logic.
 */
object LinksetRules {

    /** Second Life maximum number of prims permitted in a single linkset. */
    const val MAX_LINKSET_PRIMS: Int = 255

    /** Second Life maximum center-to-center distance (meters) between any two prims in a linkset. */
    const val MAX_LINK_DISTANCE_METERS: Float = 54f

    /**
     * Maximum parent-chain depth traversed when resolving a linkset root or composing nested
     * transforms, matching [SceneStore.worldTransform].
     */
    const val MAX_PARENT_DEPTH: Int = 8

    /**
     * Walks up [parentIdOf] starting at [localId] to find the linkset root ID, guarding against
     * missing parents, cycles, and excessive nesting depth ([maxDepth]).
     */
    fun resolveRootId(
        localId: Long,
        parentIdOf: (Long) -> Long?,
        maxDepth: Int = MAX_PARENT_DEPTH,
    ): Long {
        var current = localId
        var depth = 0
        val visited = HashSet<Long>()
        while (depth < maxDepth && visited.add(current)) {
            val parentId = parentIdOf(current) ?: break
            if (parentId == 0L || parentIdOf(parentId) == null) break
            current = parentId
            depth++
        }
        return current
    }

    /** Resolves the linkset root [LocalScenePrim.localId] for [prim] within [primsByLocalId]. */
    fun resolveProjectLinksetRootId(
        prim: LocalScenePrim,
        primsByLocalId: Map<Long, LocalScenePrim>,
    ): Long = resolveRootId(
        localId = prim.localId,
        parentIdOf = { id -> primsByLocalId[id]?.parentId },
    )

    /**
     * Collects all transitive descendants of [seedIds] from [entries] using cycle-safe BFS.
     *
     * When [includeSeeds] is `true`, the returned set starts with [seedIds] followed by every
     * reachable descendant; when `false`, only strictly reachable descendants are included
     * (unless a seed is itself a descendant of another seed).
     */
    fun <T> collectTransitiveDescendants(
        seedIds: Collection<Long>,
        entries: Collection<T>,
        localIdOf: (T) -> Long,
        parentIdOf: (T) -> Long,
        includeSeeds: Boolean = true,
    ): LinkedHashSet<Long> {
        val result = LinkedHashSet<Long>()
        if (seedIds.isEmpty()) return result

        val childrenByParent = HashMap<Long, MutableList<Long>>()
        for (entry in entries) {
            val parentId = parentIdOf(entry)
            if (parentId != 0L) {
                val _ = childrenByParent.getOrPut(parentId) { ArrayList() }.add(localIdOf(entry))
            }
        }

        val queue = ArrayDeque<Long>(seedIds.size)
        val visited = HashSet<Long>(seedIds.size)
        for (seed in seedIds) {
            if (visited.add(seed)) {
                queue.addLast(seed)
                if (includeSeeds) {
                    val _ = result.add(seed)
                }
            }
        }

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val children = childrenByParent[current] ?: continue
            for (childId in children) {
                if (visited.add(childId)) {
                    val _ = result.add(childId)
                    queue.addLast(childId)
                }
            }
        }
        return result
    }

    /** Convenience overload of [collectTransitiveDescendants] for [SimObject] snapshots. */
    fun collectTransitiveDescendants(
        seedIds: Collection<Long>,
        objects: Collection<SimObject>,
        includeSeeds: Boolean = true,
    ): LinkedHashSet<Long> = collectTransitiveDescendants(
        seedIds = seedIds,
        entries = objects,
        localIdOf = { it.localId },
        parentIdOf = { it.parentId },
        includeSeeds = includeSeeds,
    )

    /**
     * Expands [seedIds] to all transitive members of the linkset(s) they belong to within
     * [objects]: for every existing seed prim, resolves its linkset root and collects all
     * transitive descendants of both the resolved root and the seed itself.
     */
    fun collectLinksetMembers(
        seedIds: Collection<Long>,
        objects: Collection<SimObject>,
    ): LinkedHashSet<Long> {
        if (seedIds.isEmpty() || objects.isEmpty()) return LinkedHashSet()
        val byId = HashMap<Long, SimObject>(objects.size)
        for (obj in objects) {
            byId[obj.localId] = obj
        }
        val expandedSeeds = LinkedHashSet<Long>(seedIds.size)
        for (seedId in seedIds) {
            if (seedId !in byId) continue
            val rootId = resolveRootId(
                localId = seedId,
                parentIdOf = { id -> byId[id]?.parentId },
            )
            val _ = expandedSeeds.add(rootId)
            val _ = expandedSeeds.add(seedId)
        }
        return collectTransitiveDescendants(
            seedIds = expandedSeeds,
            objects = objects,
            includeSeeds = true,
        )
    }

    /** Groups [prims] by their resolved linkset root ID, preserving insertion order. */
    fun groupProjectPrimsByLinksetRoot(
        prims: List<LocalScenePrim>,
    ): Map<Long, List<LocalScenePrim>> {
        if (prims.isEmpty()) return emptyMap()
        val primsByLocalId = LinkedHashMap<Long, LocalScenePrim>(prims.size)
        for (prim in prims) {
            primsByLocalId[prim.localId] = prim
        }
        val groups = LinkedHashMap<Long, ArrayList<LocalScenePrim>>()
        for (prim in prims) {
            val rootId = resolveProjectLinksetRootId(prim, primsByLocalId)
            val _ = groups.getOrPut(rootId) { ArrayList() }.add(prim)
        }
        return groups
    }

    /**
     * Returns the maximum pairwise Euclidean distance (in meters) across [positions], or `0f`
     * when fewer than two positions are provided. Returns [Float.POSITIVE_INFINITY] if any
     * coordinate is non-finite.
     */
    fun maxLinkDistanceMeters(positions: List<Vec3>): Float {
        if (positions.size < 2) {
            for (p in positions) {
                if (!p.x.isFinite() || !p.y.isFinite() || !p.z.isFinite()) {
                    return Float.POSITIVE_INFINITY
                }
            }
            return 0f
        }
        for (p in positions) {
            if (!p.x.isFinite() || !p.y.isFinite() || !p.z.isFinite()) {
                return Float.POSITIVE_INFINITY
            }
        }
        var maxDistSq = 0f
        for (i in 0 until positions.lastIndex) {
            val a = positions[i]
            for (j in i + 1 until positions.size) {
                val b = positions[j]
                val dx = b.x - a.x
                val dy = b.y - a.y
                val dz = b.z - a.z
                val distSq = dx * dx + dy * dy + dz * dz
                if (!distSq.isFinite()) return Float.POSITIVE_INFINITY
                if (distSq > maxDistSq) {
                    maxDistSq = distSq
                }
            }
        }
        return sqrt(maxDistSq)
    }

    /**
     * Measures the effective span (in meters) of a [LocalScenePrim] linkset.
     *
     * Supports both parent-local child coordinates (as exported from [SceneStore] via
     * [LocalScenePrimMapper]) and direct region-space coordinates (as used by legacy
     * [StudioPlanRezzer] fixtures) by evaluating both coordinate interpretations and taking the
     * minimum valid span.
     */
    fun measureProjectLinksetSpanMeters(
        members: List<LocalScenePrim>,
        primsByLocalId: Map<Long, LocalScenePrim>,
    ): Float {
        if (members.size < 2) return 0f
        val directPositions = ArrayList<Vec3>(members.size)
        val composedPositions = ArrayList<Vec3>(members.size)
        for (prim in members) {
            val directPos = Vec3(prim.x, prim.y, prim.z)
            val _ = directPositions.add(directPos)
            val _ = composedPositions.add(composeProjectWorldPosition(prim, primsByLocalId))
        }
        val directSpan = maxLinkDistanceMeters(directPositions)
        val composedSpan = maxLinkDistanceMeters(composedPositions)
        return minOf(directSpan, composedSpan)
    }

    private fun composeProjectWorldPosition(
        prim: LocalScenePrim,
        primsByLocalId: Map<Long, LocalScenePrim>,
    ): Vec3 {
        var pos = Vec3(prim.x, prim.y, prim.z)
        var cur = prim
        var depth = 0
        val visited = HashSet<Long>()
        while (cur.parentId != 0L && depth < MAX_PARENT_DEPTH && visited.add(cur.localId)) {
            val parent = primsByLocalId[cur.parentId] ?: break
            pos = Vec3(parent.x, parent.y, parent.z) + parent.rotation.rotate(pos)
            cur = parent
            depth++
        }
        return pos
    }
}

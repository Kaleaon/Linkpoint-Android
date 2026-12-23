package app.linkpoint.core.scene

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.PrimPreset
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * Shared pure-Kotlin session contract for rezzing prims and correlating newly arriving
 * `ObjectUpdate` and `ObjectProperties` packets back to the current session's rez request.
 */
interface PrimRezSession {
    val state: StateFlow<ConnectionState>
    val selfId: UUID?
    val scene: SceneStore
    val objectProperties: StateFlow<Map<UUID, ObjectPropertiesInfo>>

    fun rezPrim(preset: PrimPreset, addFlags: Long = 0L): Vec3?
    fun inspectObject(localId: Long)
    fun deselectObject(localId: Long)
}

/** Result of correlating a newly rezzed prim in [SceneStore]. */
data class MatchedRezzedPrim(
    val localId: Long,
    val needsDeselect: Boolean,
)

/**
 * Shared prim rez correlator used by Studio and OXP build coordinators.
 *
 * Matches newly arrived root prims against the requested rez target, [SimObject.FLAGS_CREATE_SELECTED],
 * ownership (`selfId`), and preset shape curve, inspecting nearby unknown-owner root prims when
 * the simulator omits or clears `FLAGS_CREATE_SELECTED`.
 */
class RezzedPrimCorrelator(
    private val session: PrimRezSession,
    private val rezObjectTimeoutMs: Long = DEFAULT_REZ_OBJECT_TIMEOUT_MS,
    private val matchRadiusMeters: Float = DEFAULT_REZ_MATCH_RADIUS_METERS,
) {
    /**
     * Request a new prim of [preset] with [addFlags] (defaulting to [SimObject.FLAGS_CREATE_SELECTED])
     * and return the expected world-space rez target, or `null` if blocked by the session.
     */
    fun rezPrim(
        preset: PrimPreset,
        addFlags: Long = SimObject.FLAGS_CREATE_SELECTED,
    ): Vec3? = session.rezPrim(preset = preset, addFlags = addFlags)

    /** Deselect [matched] if it was created selected or inspected during fallback correlation. */
    fun deselectIfNeeded(matched: MatchedRezzedPrim) {
        if (matched.needsDeselect) {
            session.deselectObject(matched.localId)
        }
    }

    /**
     * Await the next newly rezzed root prim matching [rezTarget] and [preset] that is not in
     * [knownLocalIds], returning `null` on timeout or disconnect.
     */
    suspend fun awaitNextRezzedPrim(
        knownLocalIds: Set<Long>,
        rezTarget: Vec3,
        preset: PrimPreset,
    ): MatchedRezzedPrim? {
        val inspectedLocalIds = HashSet<Long>()
        findMatchingRezzedPrim(
            knownLocalIds = knownLocalIds,
            rezTarget = rezTarget,
            preset = preset,
            objectProperties = session.objectProperties.value,
            inspectedLocalIds = inspectedLocalIds,
        )?.let { return it }
        return try {
            withTimeout(rezObjectTimeoutMs) {
                var matched: MatchedRezzedPrim? = null
                val _ = combine(
                    session.state,
                    session.scene.structuralRevision,
                    session.objectProperties,
                ) { connState, _, props ->
                    connState to props
                }.first { (connState, props) ->
                    if (connState != ConnectionState.CONNECTED) {
                        true
                    } else {
                        matched = findMatchingRezzedPrim(
                            knownLocalIds = knownLocalIds,
                            rezTarget = rezTarget,
                            preset = preset,
                            objectProperties = props,
                            inspectedLocalIds = inspectedLocalIds,
                        )
                        matched != null
                    }
                }
                matched
            }
        } catch (_: TimeoutCancellationException) {
            null
        }
    }

    /**
     * Inspect current [SceneStore] and [objectProperties] to locate a matching newly rezzed prim.
     * Requests [PrimRezSession.inspectObject] at most once per nearby unknown-owner root prim.
     */
    fun findMatchingRezzedPrim(
        knownLocalIds: Set<Long>,
        rezTarget: Vec3,
        preset: PrimPreset,
        objectProperties: Map<UUID, ObjectPropertiesInfo>,
        inspectedLocalIds: MutableSet<Long>,
    ): MatchedRezzedPrim? {
        val selfId = session.selfId
        val maxDistSq = matchRadiusMeters * matchRadiusMeters

        var bestCreateSelected: SimObject? = null
        var bestCreateSelectedDistSq = Float.POSITIVE_INFINITY
        val nearbyUnknownOwner = ArrayList<SimObject>()
        var bestFallback: SimObject? = null
        var bestFallbackDistSq = Float.POSITIVE_INFINITY

        session.scene.forEachObject { obj ->
            if (
                obj.pcode != PCode.PRIM ||
                obj.parentId != 0L ||
                obj.attachmentPoint != 0 ||
                obj.localId in knownLocalIds
            ) {
                return@forEachObject
            }
            val distSq = distanceSquared(obj.position, rezTarget)
            if (distSq > maxDistSq) return@forEachObject

            val knownOwner = resolveKnownOwner(obj, objectProperties)
            if (knownOwner != null && knownOwner != selfId) return@forEachObject

            if ((obj.updateFlags and SimObject.FLAGS_CREATE_SELECTED) != 0L) {
                if (distSq < bestCreateSelectedDistSq) {
                    bestCreateSelected = obj
                    bestCreateSelectedDistSq = distSq
                }
                return@forEachObject
            }

            if (knownOwner == null) {
                val _ = nearbyUnknownOwner.add(obj)
            } else if (selfId != null && knownOwner == selfId && matchesPresetShapeCurve(obj.params, preset)) {
                if (distSq < bestFallbackDistSq) {
                    bestFallback = obj
                    bestFallbackDistSq = distSq
                }
            }
        }

        bestCreateSelected?.let { matched ->
            return MatchedRezzedPrim(localId = matched.localId, needsDeselect = true)
        }
        bestFallback?.let { matched ->
            return MatchedRezzedPrim(
                localId = matched.localId,
                needsDeselect = matched.localId in inspectedLocalIds,
            )
        }

        if (selfId != null && nearbyUnknownOwner.isNotEmpty()) {
            var inspectedAny = false
            for (candidate in nearbyUnknownOwner) {
                if (inspectedLocalIds.add(candidate.localId)) {
                    session.inspectObject(candidate.localId)
                    inspectedAny = true
                }
            }
            if (inspectedAny) {
                val updatedProps = session.objectProperties.value
                var bestAfterInspect: SimObject? = null
                var bestAfterInspectDistSq = Float.POSITIVE_INFINITY
                for (candidate in nearbyUnknownOwner) {
                    val refreshed = session.scene.get(candidate.localId) ?: candidate
                    if (
                        refreshed.pcode != PCode.PRIM ||
                        refreshed.parentId != 0L ||
                        refreshed.attachmentPoint != 0 ||
                        refreshed.localId in knownLocalIds
                    ) {
                        continue
                    }
                    val distSq = distanceSquared(refreshed.position, rezTarget)
                    if (distSq > maxDistSq) continue
                    val knownOwner = resolveKnownOwner(refreshed, updatedProps)
                    if (knownOwner == selfId && matchesPresetShapeCurve(refreshed.params, preset)) {
                        if (distSq < bestAfterInspectDistSq) {
                            bestAfterInspect = refreshed
                            bestAfterInspectDistSq = distSq
                        }
                    }
                }
                bestAfterInspect?.let { matched ->
                    return MatchedRezzedPrim(
                        localId = matched.localId,
                        needsDeselect = matched.localId in inspectedLocalIds,
                    )
                }
            }
        }
        return null
    }

    private fun resolveKnownOwner(
        obj: SimObject,
        objectProperties: Map<UUID, ObjectPropertiesInfo>,
    ): UUID? {
        val propsOwner = obj.fullId?.let { objectProperties[it]?.ownerId }
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
        val sceneOwner = obj.ownerId
            ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
        return propsOwner ?: sceneOwner
    }

    private fun matchesPresetShapeCurve(params: PrimParams, preset: PrimPreset): Boolean = params.pathCurve == preset.pathCurve &&
        (params.profileCurve and 0x0F) == (preset.profileCurve and 0x0F)

    private fun distanceSquared(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return dx * dx + dy * dy + dz * dz
    }

    companion object {
        const val DEFAULT_REZ_OBJECT_TIMEOUT_MS: Long = 10_000L
        const val DEFAULT_REZ_MATCH_RADIUS_METERS: Float = 6.0f
    }
}

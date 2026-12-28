package app.linkpoint.core.scene

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import java.util.UUID

/** Reason why a candidate prim was rejected by active Build Studio selection filters. */
enum class BuildSelectionRejectReason {
    NOT_OWNED,
    NOT_MOVABLE,
    OUT_OF_RANGE,
}

/** Result of evaluating a [SimObject] against [BuildGridSettings] selection filters. */
data class BuildSelectionEvaluation(
    val allowed: Boolean,
    val rejectReason: BuildSelectionRejectReason? = null,
    val distanceMeters: Float? = null,
    val needsPropertiesRequest: Boolean = false,
)

/**
 * Pure-Kotlin evaluator for Build Studio selection filters (`SelectOwnedOnly`,
 * `SelectMovableOnly`, and `LimitSelectDistance` / `MaxSelectDistance`), matching Firestorm
 * `LLSelectMgr` and the official Second Life Viewer `LLToolSelect`.
 */
object BuildSelectionFilterEvaluator {
    private val ZERO_UUID = UUID(0L, 0L)

    /**
     * Resolves the effective selection target for [obj]: the prim itself when [editLinkedMode] is
     * enabled, or its linkset root otherwise.
     */
    fun resolveTargetObject(
        obj: SimObject,
        scene: SceneStore,
        editLinkedMode: Boolean,
    ): SimObject {
        val liveObj = scene.get(obj.localId) ?: obj
        return if (editLinkedMode) {
            liveObj
        } else {
            scene.linksetRoot(liveObj) ?: liveObj
        }
    }

    /**
     * Evaluate whether [obj] is eligible for build-mode selection under [settings].
     *
     * @param obj Target [SimObject] (typically already resolved via [resolveTargetObject]).
     * @param settings Current [BuildGridSettings].
     * @param selfAgentId Logged-in resident agent UUID, or null if unavailable.
     * @param inspectInfo Cached [ObjectInspectInfo] for [obj], or null if not yet fetched.
     * @param originPosition Reference origin for distance checks (avatar position, or camera ray
     * origin fallback when avatar position is unavailable).
     * @param objectPosition World-space position of [obj].
     * @param isGroupMember True if the resident belongs to [inspectInfo]'s assigned group.
     */
    fun evaluate(
        obj: SimObject,
        settings: BuildGridSettings,
        selfAgentId: UUID?,
        inspectInfo: ObjectInspectInfo?,
        originPosition: Vec3?,
        objectPosition: Vec3 = obj.position,
        isGroupMember: Boolean = false,
    ): BuildSelectionEvaluation {
        val needsProperties = inspectInfo == null
        val distanceMeters = if (originPosition != null) {
            (objectPosition - originPosition).length()
        } else {
            null
        }

        if (settings.limitSelectDistance && distanceMeters != null) {
            val maxDistance = BuildGridSettings.sanitizeMaxSelectDistance(settings.maxSelectDistanceMeters)
            if (distanceMeters > maxDistance) {
                return BuildSelectionEvaluation(
                    allowed = false,
                    rejectReason = BuildSelectionRejectReason.OUT_OF_RANGE,
                    distanceMeters = distanceMeters,
                    needsPropertiesRequest = needsProperties,
                )
            }
        }

        val resolvedOwnerId = inspectInfo?.ownerId?.takeIf { it != ZERO_UUID }
            ?: obj.ownerId?.takeIf { it != ZERO_UUID }
        val isOwnedBySelf = selfAgentId != null &&
            selfAgentId != ZERO_UUID &&
            resolvedOwnerId != null &&
            resolvedOwnerId == selfAgentId

        if (settings.selectOwnedOnly && !isOwnedBySelf) {
            return BuildSelectionEvaluation(
                allowed = false,
                rejectReason = BuildSelectionRejectReason.NOT_OWNED,
                distanceMeters = distanceMeters,
                needsPropertiesRequest = needsProperties,
            )
        }

        if (settings.selectMovableOnly) {
            val movable = isMovable(
                isOwnedBySelf = isOwnedBySelf,
                inspectInfo = inspectInfo,
                isGroupMember = isGroupMember,
            )
            if (!movable) {
                return BuildSelectionEvaluation(
                    allowed = false,
                    rejectReason = BuildSelectionRejectReason.NOT_MOVABLE,
                    distanceMeters = distanceMeters,
                    needsPropertiesRequest = needsProperties,
                )
            }
        }

        return BuildSelectionEvaluation(
            allowed = true,
            rejectReason = null,
            distanceMeters = distanceMeters,
            needsPropertiesRequest = needsProperties,
        )
    }

    /** Convenience predicate returning true when [evaluate] allows selection. */
    fun isSelectable(
        obj: SimObject,
        settings: BuildGridSettings,
        selfAgentId: UUID?,
        inspectInfo: ObjectInspectInfo?,
        originPosition: Vec3?,
        objectPosition: Vec3 = obj.position,
        isGroupMember: Boolean = false,
    ): Boolean = evaluate(
        obj = obj,
        settings = settings,
        selfAgentId = selfAgentId,
        inspectInfo = inspectInfo,
        originPosition = originPosition,
        objectPosition = objectPosition,
        isGroupMember = isGroupMember,
    ).allowed

    private fun isMovable(
        isOwnedBySelf: Boolean,
        inspectInfo: ObjectInspectInfo?,
        isGroupMember: Boolean,
    ): Boolean {
        if (inspectInfo == null) {
            // When ObjectInspectInfo is not yet cached, treat unknown non-owned objects as
            // non-movable while allowing owned objects until properties arrive.
            return isOwnedBySelf
        }
        if (ObjectPermissionsLogic.isObjectLocked(inspectInfo.ownerMask)) {
            return false
        }
        if (isOwnedBySelf) {
            return inspectInfo.ownerMask == 0L ||
                (inspectInfo.ownerMask and ObjectPermissionsLogic.PERM_MOVE) != 0L
        }
        if ((inspectInfo.everyoneMask and ObjectPermissionsLogic.PERM_MOVE) != 0L) {
            return true
        }
        return isGroupMember && (inspectInfo.groupMask and ObjectPermissionsLogic.PERM_MOVE) != 0L
    }
}

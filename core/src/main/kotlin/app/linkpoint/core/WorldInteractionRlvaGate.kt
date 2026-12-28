package app.linkpoint.core

import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import java.util.UUID
import kotlin.math.sqrt

/**
 * Typed reason why [WorldInteractionRlvaGate.queryTouchReach] blocked a touch interaction.
 */
enum class RlvaTouchBlockReason {
    NONE,
    DISTANCE_EXCEEDED,
    MISSING_POSITION,
    TOUCH_RESTRICTED,
}

/**
 * Unified RLVa world-interaction policy gate for [ViewerSession], covering in-world, attachment,
 * and HUD touches (`@touchall`, `@touchworld`, `@touchattach`, `@touchattachself`,
 * `@touchattachother`, `@touchthis`, `@touchhud`, `@fartouch`) and object editing (`@edit`,
 * `@editobj`).
 *
 * Preserves the opt-in guarantee: when [RlvaEngine.enabled] is `false`, every gate returns
 * allowed immediately with zero scene traversal or allocations.
 */
internal class WorldInteractionRlvaGate(
    private val rlva: RlvaEngine,
    private val scene: SceneStore,
    private val resolveSelfAvatarAndPosition: () -> Pair<SimObject?, Vec3?>,
    private val emitNotice: (ViewerNotice.Error) -> Unit = {},
) {
    sealed class Decision {
        data object Allowed : Decision()

        data class Blocked(
            val reason: String,
            val typedReason: SessionNoticeReason,
        ) : Decision()

        val isAllowed: Boolean get() = this is Allowed
    }

    private enum class TargetKind {
        HUD,
        SELF_ATTACHMENT,
        OTHER_ATTACHMENT,
        WORLD_OBJECT,
    }

    /**
     * Side-effect-free evaluation of RLVa touch eligibility and `@fartouch` reachability.
     *
     * Avoids collection allocations on the hot path so quick-touch hover and drag handlers can
     * call this frequently.
     */
    fun queryTouchReach(
        localId: Long,
        position: Vec3 = Vec3.ZERO,
        rlvaEnabled: Boolean = rlva.enabled,
    ): ViewerSession.RlvaTouchReach {
        if (!rlvaEnabled || !rlva.enabled) return ALLOWED_TOUCH_REACH

        val sceneObj = scene.get(localId)
        val attachRoot = if (sceneObj != null) scene.attachmentRoot(sceneObj) else null
        val linksetRoot = if (sceneObj != null) scene.linksetRoot(sceneObj) else null
        val (selfAvatar, ownPos) = resolveSelfAvatarAndPosition()

        val targetKind = classifyTarget(sceneObj, attachRoot, selfAvatar)
        val childId = sceneObj?.fullId
        val rootId = (attachRoot ?: linksetRoot)?.fullId

        if (!isTouchBehaviourAllowed(targetKind, childId, rootId)) {
            return BLOCKED_TOUCH_RESTRICTED
        }

        val maxTouch = rlva.maxTouchDistanceMeters() ?: return ALLOWED_TOUCH_REACH
        if (targetKind == TargetKind.HUD || targetKind == TargetKind.SELF_ATTACHMENT) {
            return ViewerSession.RlvaTouchReach(
                allowed = true,
                maxDistanceMeters = maxTouch,
                exemptAsHudOrSelfAttachment = true,
                blockReason = RlvaTouchBlockReason.NONE,
            )
        }

        val targetPos = if (position != Vec3.ZERO) {
            position
        } else {
            sceneObj?.let { scene.worldTransform(it)?.first }
        }
        if (targetPos == null || ownPos == null) {
            return ViewerSession.RlvaTouchReach(
                allowed = false,
                maxDistanceMeters = maxTouch,
                blockReason = RlvaTouchBlockReason.MISSING_POSITION,
            )
        }

        val dx = targetPos.x - ownPos.x
        val dy = targetPos.y - ownPos.y
        val dz = targetPos.z - ownPos.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        if (dist > maxTouch + ViewerSession.RLVA_REACH_TOLERANCE_METERS) {
            return ViewerSession.RlvaTouchReach(
                allowed = false,
                maxDistanceMeters = maxTouch,
                avatarDistanceMeters = dist,
                blockReason = RlvaTouchBlockReason.DISTANCE_EXCEEDED,
            )
        }
        return ViewerSession.RlvaTouchReach(
            allowed = true,
            maxDistanceMeters = maxTouch,
            avatarDistanceMeters = dist,
            blockReason = RlvaTouchBlockReason.NONE,
        )
    }

    /**
     * Evaluate touch eligibility and emit the corresponding localized [ViewerNotice.Error] if blocked.
     */
    fun checkTouchAllowed(
        localId: Long,
        position: Vec3,
    ): Boolean {
        val reach = queryTouchReach(localId, position)
        if (reach.allowed) return true
        when (reach.blockReason) {
            RlvaTouchBlockReason.DISTANCE_EXCEEDED -> {
                val maxTouch = reach.maxDistanceMeters ?: 0f
                emitNotice(
                    ViewerNotice.Error(
                        "Object is too far to touch (RLVa limit: %.1f m)".format(maxTouch),
                        typedReason = SessionNoticeReason.RlvaTouchDistanceExceeded(maxTouch),
                    ),
                )
            }

            RlvaTouchBlockReason.MISSING_POSITION,
            RlvaTouchBlockReason.TOUCH_RESTRICTED,
            RlvaTouchBlockReason.NONE,
            -> {
                emitNotice(
                    ViewerNotice.Error(
                        TOUCH_RESTRICTED_MESSAGE,
                        typedReason = SessionNoticeReason.RlvaTouchRestricted,
                    ),
                )
            }
        }
        return false
    }

    /**
     * Evaluate whether editing the target object identified by [localId] and/or [objectId] is
     * permitted by RLVa (`@edit=n`, `@edit:<uuid>=add`, and `@editobj:<uuid>=n`).
     */
    fun canEditObject(
        localId: Long? = null,
        objectId: UUID? = null,
        rlvaEnabled: Boolean = rlva.enabled,
    ): Decision {
        if (!rlvaEnabled || !rlva.enabled) return Decision.Allowed
        val sceneObj = localId?.let { scene.get(it) }
            ?: objectId?.let { scene.findByFullId(it) }
        val rootObj = sceneObj?.let { scene.linksetRoot(it) }
        val childId = sceneObj?.fullId
        val rootId = rootObj?.fullId

        if (isBlockedByEditObj(objectId, childId, rootId)) {
            return BLOCKED_EDIT_DECISION
        }
        if (rlva.canEdit()) return Decision.Allowed
        val hasException =
            (objectId != null && rlva.hasException("edit", objectId.toString())) ||
                (childId != null && childId != objectId && rlva.hasException("edit", childId.toString())) ||
                (rootId != null && rootId != objectId && rootId != childId && rlva.hasException("edit", rootId.toString()))
        return if (hasException) Decision.Allowed else BLOCKED_EDIT_DECISION
    }

    /**
     * Evaluate whether editing every object in [localIds] is permitted by RLVa.
     */
    fun canEditObjects(
        localIds: Collection<Long>,
        rlvaEnabled: Boolean = rlva.enabled,
    ): Decision {
        if (!rlvaEnabled || !rlva.enabled) return Decision.Allowed
        if (localIds.isEmpty()) {
            return if (rlva.canEdit()) Decision.Allowed else BLOCKED_EDIT_DECISION
        }
        for (id in localIds) {
            val decision = canEditObject(localId = id, rlvaEnabled = rlvaEnabled)
            if (!decision.isAllowed) return decision
        }
        return Decision.Allowed
    }

    /**
     * Guard for single-object edit RPCs. Emits [SessionNoticeReason.RlvaEditRestricted] and
     * returns the [Decision] so callers can inspect the block reason when denied.
     */
    fun requireRlvaEditAllowedDecision(
        localId: Long? = null,
        objectId: UUID? = null,
    ): Decision {
        val decision = canEditObject(localId = localId, objectId = objectId)
        if (decision is Decision.Blocked) {
            emitNotice(ViewerNotice.Error(decision.reason, typedReason = decision.typedReason))
        }
        return decision
    }

    /**
     * Guard for single-object edit RPCs. Emits [SessionNoticeReason.RlvaEditRestricted] and
     * returns `false` when blocked.
     */
    fun requireRlvaEditAllowed(
        localId: Long? = null,
        objectId: UUID? = null,
    ): Boolean = requireRlvaEditAllowedDecision(localId = localId, objectId = objectId).isAllowed

    /**
     * Guard for multi-object edit RPCs (`linkObjects`, `delinkObjects`, `editObjectTransformsBatch`).
     * Emits [SessionNoticeReason.RlvaEditRestricted] and returns `false` if any target is blocked.
     */
    fun requireRlvaEditAllowed(localIds: Collection<Long>): Boolean {
        val decision = canEditObjects(localIds)
        if (decision is Decision.Blocked) {
            emitNotice(ViewerNotice.Error(decision.reason, typedReason = decision.typedReason))
            return false
        }
        return true
    }

    private fun classifyTarget(
        sceneObj: SimObject?,
        attachRoot: SimObject?,
        selfAvatar: SimObject?,
    ): TargetKind {
        if (sceneObj == null) return TargetKind.WORLD_OBJECT
        if (AttachmentPoints.isHud(sceneObj.attachmentPoint) ||
            (attachRoot != null && AttachmentPoints.isHud(attachRoot.attachmentPoint))
        ) {
            return TargetKind.HUD
        }
        if (selfAvatar != null &&
            (sceneObj.parentId == selfAvatar.localId || attachRoot?.parentId == selfAvatar.localId)
        ) {
            return TargetKind.SELF_ATTACHMENT
        }
        if (attachRoot != null || sceneObj.attachmentPoint > 0) {
            return TargetKind.OTHER_ATTACHMENT
        }
        return TargetKind.WORLD_OBJECT
    }

    private fun isTouchBehaviourAllowed(
        kind: TargetKind,
        childId: UUID?,
        rootId: UUID?,
    ): Boolean {
        if (!rlva.canTouchThis(childId)) return false
        if (rootId != null && rootId != childId && !rlva.canTouchThis(rootId)) return false
        val hasDistinctRoot = rootId != null && rootId != childId
        return when (kind) {
            TargetKind.HUD ->
                rlva.canTouchHud(childId) || (hasDistinctRoot && rlva.canTouchHud(rootId))

            TargetKind.SELF_ATTACHMENT ->
                rlva.canTouchAttachSelf(childId) || (hasDistinctRoot && rlva.canTouchAttachSelf(rootId))

            TargetKind.OTHER_ATTACHMENT ->
                rlva.canTouchAttachOther(childId) || (hasDistinctRoot && rlva.canTouchAttachOther(rootId))

            TargetKind.WORLD_OBJECT ->
                rlva.canTouchWorld(childId) || (hasDistinctRoot && rlva.canTouchWorld(rootId))
        }
    }

    private fun isBlockedByEditObj(
        objectId: UUID?,
        childId: UUID?,
        rootId: UUID?,
    ): Boolean {
        if (objectId != null && rlva.isRestricted("editobj", objectId.toString())) return true
        if (childId != null && childId != objectId && rlva.isRestricted("editobj", childId.toString())) return true
        if (rootId != null && rootId != objectId && rootId != childId && rlva.isRestricted("editobj", rootId.toString())) return true
        return false
    }

    companion object {
        private const val TOUCH_RESTRICTED_MESSAGE = "Touching objects is blocked by RLVa restrictions."
        private const val EDIT_RESTRICTED_MESSAGE = "Editing objects is blocked by RLVa restrictions."

        private val ALLOWED_TOUCH_REACH = ViewerSession.RlvaTouchReach(
            allowed = true,
            blockReason = RlvaTouchBlockReason.NONE,
        )

        private val BLOCKED_TOUCH_RESTRICTED = ViewerSession.RlvaTouchReach(
            allowed = false,
            blockReason = RlvaTouchBlockReason.TOUCH_RESTRICTED,
        )

        private val BLOCKED_EDIT_DECISION = Decision.Blocked(
            reason = EDIT_RESTRICTED_MESSAGE,
            typedReason = SessionNoticeReason.RlvaEditRestricted,
        )
    }
}

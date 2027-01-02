package app.linkpoint.core

import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.scene.ClickAction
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
 * `@touchattachother`, `@touchthis`, `@touchme`, `@touchhud`, `@fartouch`, `@interact`), object
 * editing (`@edit`, `@edit_sec`, `@editobj`, `@editworld`, `@editattach`, `@permissive`,
 * `@interact`), and commerce (`@pay`, `@buy`, `@interact`).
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
     * Evaluate touch eligibility, emit the corresponding localized [ViewerNotice.Error] if blocked,
     * and return a typed [Decision].
     */
    fun checkTouchAllowedDecision(
        localId: Long,
        position: Vec3,
    ): Decision {
        val reach = queryTouchReach(localId, position)
        if (reach.allowed) return Decision.Allowed
        val typedReason = touchBlockNoticeReason(reach) ?: SessionNoticeReason.RlvaTouchRestricted
        val message = when (typedReason) {
            is SessionNoticeReason.RlvaTouchDistanceExceeded ->
                "Object is too far to touch (RLVa limit: %.1f m)".format(typedReason.maxMeters)

            SessionNoticeReason.RlvaInteractRestricted -> INTERACT_RESTRICTED_MESSAGE

            else -> TOUCH_RESTRICTED_MESSAGE
        }
        emitNotice(ViewerNotice.Error(message, typedReason = typedReason))
        return Decision.Blocked(reason = message, typedReason = typedReason)
    }

    /**
     * Evaluate touch eligibility and emit the corresponding localized [ViewerNotice.Error] if blocked.
     */
    fun checkTouchAllowed(
        localId: Long,
        position: Vec3,
    ): Boolean = checkTouchAllowedDecision(localId, position).isAllowed

    fun touchBlockNoticeReason(reach: ViewerSession.RlvaTouchReach): SessionNoticeReason? {
        if (reach.allowed) return null
        return when (reach.blockReason) {
            RlvaTouchBlockReason.DISTANCE_EXCEEDED ->
                SessionNoticeReason.RlvaTouchDistanceExceeded(reach.maxDistanceMeters ?: 0f)

            RlvaTouchBlockReason.MISSING_POSITION,
            RlvaTouchBlockReason.TOUCH_RESTRICTED,
            RlvaTouchBlockReason.NONE,
            -> if (!rlva.canInteract()) {
                SessionNoticeReason.RlvaInteractRestricted
            } else {
                SessionNoticeReason.RlvaTouchRestricted
            }
        }
    }

    /**
     * Evaluate whether editing the target object identified by [localId] and/or [objectId] is
     * permitted by RLVa (`@interact=n`, `@edit=n`, `@edit_sec=n`, `@permissive=n`,
     * `@edit:<uuid>=add`, `@editobj:<uuid>=n`, `@editworld=n`, `@editworld:<uuid>=add`,
     * `@editattach=n`, and `@editattach:<uuid>=add`).
     */
    fun canEditObject(
        localId: Long? = null,
        objectId: UUID? = null,
        rlvaEnabled: Boolean = rlva.enabled,
    ): Decision {
        if (!rlvaEnabled || !rlva.enabled) return Decision.Allowed
        if (!rlva.canInteract()) return BLOCKED_EDIT_DECISION

        val sceneObj = localId?.let { scene.get(it) }
            ?: objectId?.let { scene.findByFullId(it) }
        val attachRoot = sceneObj?.let { scene.attachmentRoot(it) }
        val linksetRoot = sceneObj?.let { scene.linksetRoot(it) }
        val (selfAvatar, _) = resolveSelfAvatarAndPosition()
        val targetKind = classifyTarget(sceneObj, attachRoot, selfAvatar)
        val childId = sceneObj?.fullId
        val rootId = (attachRoot ?: linksetRoot)?.fullId

        val editScope = when (targetKind) {
            TargetKind.WORLD_OBJECT -> RlvaEngine.EditScope.WORLD

            TargetKind.HUD,
            TargetKind.SELF_ATTACHMENT,
            TargetKind.OTHER_ATTACHMENT,
            -> RlvaEngine.EditScope.ATTACHMENT
        }
        val candidateIds = if (objectId == null && childId == null && rootId == null) {
            emptyList()
        } else {
            buildList(3) {
                if (objectId != null) {
                    val _ = add(objectId)
                }
                if (childId != null && childId != objectId) {
                    val _ = add(childId)
                }
                if (rootId != null && rootId != objectId && rootId != childId) {
                    val _ = add(rootId)
                }
            }
        }
        return if (rlva.canEditTarget(editScope, candidateIds)) {
            Decision.Allowed
        } else {
            BLOCKED_EDIT_DECISION
        }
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

    /**
     * Evaluate whether L$ payments are permitted by RLVa (`@pay=n` and `@interact=n`).
     */
    fun canPay(rlvaEnabled: Boolean = rlva.enabled): Decision {
        if (!rlvaEnabled || !rlva.enabled) return Decision.Allowed
        if (rlva.isRestricted("pay")) return BLOCKED_PAY_DECISION
        if (!rlva.canInteract()) return BLOCKED_INTERACT_DECISION
        return Decision.Allowed
    }

    /**
     * Guard for L$ payment RPCs. Emits [SessionNoticeReason.RlvaPayRestricted] or
     * [SessionNoticeReason.RlvaInteractRestricted] when blocked and returns the [Decision].
     */
    fun requireRlvaPayAllowed(rlvaEnabled: Boolean = rlva.enabled): Decision {
        val decision = canPay(rlvaEnabled)
        if (decision is Decision.Blocked) {
            emitNotice(ViewerNotice.Error(decision.reason, typedReason = decision.typedReason))
        }
        return decision
    }

    /**
     * Evaluate whether buying in-world objects is permitted by RLVa (`@buy=n` and `@interact=n`).
     */
    fun canBuyObject(rlvaEnabled: Boolean = rlva.enabled): Decision {
        if (!rlvaEnabled || !rlva.enabled) return Decision.Allowed
        if (rlva.isRestricted("buy")) return BLOCKED_BUY_DECISION
        if (!rlva.canInteract()) return BLOCKED_INTERACT_DECISION
        return Decision.Allowed
    }

    /**
     * Guard for in-world object purchase RPCs. Emits [SessionNoticeReason.RlvaBuyRestricted] or
     * [SessionNoticeReason.RlvaInteractRestricted] when blocked and returns the [Decision].
     */
    fun requireRlvaBuyAllowed(rlvaEnabled: Boolean = rlva.enabled): Decision {
        val decision = canBuyObject(rlvaEnabled)
        if (decision is Decision.Blocked) {
            emitNotice(ViewerNotice.Error(decision.reason, typedReason = decision.typedReason))
        }
        return decision
    }

    /**
     * Side-effect-free unified evaluation of RLVa locks for viewport click actions and first-click
     * Shared Media taps.
     *
     * Preserves the opt-in fast path: when [rlvaEnabled] or [RlvaEngine.enabled] is `false`,
     * returns [RlvaClickActionDecision.ALLOWED] immediately with zero scene traversal or allocations.
     *
     * Mapping:
     * - First-click Shared Media (`isFirstClickMedia = true`), [ClickAction.PLAY],
     *   [ClickAction.OPEN_MEDIA], [ClickAction.TOUCH], and unknown actions: [queryTouchReach]
     * - [ClickAction.PAY]: [canPay]
     * - [ClickAction.BUY]: [canBuyObject]
     * - [ClickAction.OPEN]: [canEditObject] and [queryTouchReach]
     * - [ClickAction.ZOOM], [ClickAction.DISABLED], [ClickAction.IGNORE], [ClickAction.SIT]:
     *   unaffected here (camera focus is governed by camera restrictions; sit uses `queryRlvaSitReach`).
     */
    fun queryClickAction(
        clickAction: Int,
        localId: Long = 0L,
        objectId: UUID? = null,
        position: Vec3 = Vec3.ZERO,
        isFirstClickMedia: Boolean = false,
        rlvaEnabled: Boolean = rlva.enabled,
    ): RlvaClickActionDecision {
        if (!rlvaEnabled || !rlva.enabled) return RlvaClickActionDecision.ALLOWED
        if (isFirstClickMedia) {
            return touchReachToClickActionDecision(
                queryTouchReach(localId = localId, position = position, rlvaEnabled = rlvaEnabled),
            )
        }
        return when (clickAction) {
            ClickAction.ZOOM,
            ClickAction.DISABLED,
            ClickAction.IGNORE,
            ClickAction.SIT,
            -> RlvaClickActionDecision.ALLOWED

            ClickAction.PAY -> decisionToClickActionDecision(canPay(rlvaEnabled = rlvaEnabled))

            ClickAction.BUY -> decisionToClickActionDecision(canBuyObject(rlvaEnabled = rlvaEnabled))

            ClickAction.OPEN -> {
                val editDecision = canEditObject(
                    localId = localId,
                    objectId = objectId,
                    rlvaEnabled = rlvaEnabled,
                )
                if (editDecision is Decision.Blocked) {
                    decisionToClickActionDecision(editDecision)
                } else {
                    touchReachToClickActionDecision(
                        queryTouchReach(localId = localId, position = position, rlvaEnabled = rlvaEnabled),
                    )
                }
            }

            ClickAction.PLAY,
            ClickAction.OPEN_MEDIA,
            ClickAction.TOUCH,
            -> touchReachToClickActionDecision(
                queryTouchReach(localId = localId, position = position, rlvaEnabled = rlvaEnabled),
            )

            else -> touchReachToClickActionDecision(
                queryTouchReach(localId = localId, position = position, rlvaEnabled = rlvaEnabled),
            )
        }
    }

    private fun decisionToClickActionDecision(decision: Decision): RlvaClickActionDecision = when (decision) {
        Decision.Allowed -> RlvaClickActionDecision.ALLOWED

        is Decision.Blocked -> RlvaClickActionDecision(
            allowed = false,
            typedReason = decision.typedReason,
        )
    }

    private fun touchReachToClickActionDecision(reach: ViewerSession.RlvaTouchReach): RlvaClickActionDecision {
        val reason = touchBlockNoticeReason(reach) ?: return RlvaClickActionDecision.ALLOWED
        return RlvaClickActionDecision(allowed = false, typedReason = reason)
    }

    /**
     * Evaluate whether purchasing land or a parcel access pass is permitted by RLVa
     * (`@buy=n`, `@pay=n`, and `@interact=n`).
     */
    fun canBuyLandOrPass(rlvaEnabled: Boolean = rlva.enabled): Decision {
        if (!rlvaEnabled || !rlva.enabled) return Decision.Allowed
        if (rlva.isRestricted("buy")) return BLOCKED_BUY_DECISION
        if (rlva.isRestricted("pay")) return BLOCKED_PAY_DECISION
        if (!rlva.canInteract()) return BLOCKED_INTERACT_DECISION
        return Decision.Allowed
    }

    /**
     * Guard for parcel land and parcel access pass purchase RPCs. Emits
     * [SessionNoticeReason.RlvaBuyRestricted], [SessionNoticeReason.RlvaPayRestricted], or
     * [SessionNoticeReason.RlvaInteractRestricted] when blocked and returns the [Decision].
     */
    fun requireRlvaLandPurchaseAllowed(rlvaEnabled: Boolean = rlva.enabled): Decision {
        val decision = canBuyLandOrPass(rlvaEnabled)
        if (decision is Decision.Blocked) {
            emitNotice(ViewerNotice.Error(decision.reason, typedReason = decision.typedReason))
        }
        return decision
    }

    /**
     * Evaluate whether terraforming land or returning parcel/estate objects is permitted by RLVa
     * (`@interact=n`, `@edit=n`, `@edit_sec=n`, `@editworld=n`, `@editobj:<uuid>=n`, and
     * `@permissive=n` exception rules under [RlvaEngine.EditScope.WORLD]).
     *
     * Avoids scene traversal when neither [localId] nor [objectId] is supplied.
     */
    fun canModifyLandOrReturnObjects(
        localId: Long? = null,
        objectId: UUID? = null,
        rlvaEnabled: Boolean = rlva.enabled,
    ): Decision {
        if (!rlvaEnabled || !rlva.enabled) return Decision.Allowed
        if (!rlva.canInteract()) return BLOCKED_INTERACT_DECISION

        val effectiveLocalId = localId?.takeIf { it > 0L }
        val effectiveObjectId = objectId?.takeIf { it != NULL_UUID }
        val candidateIds = if (effectiveLocalId == null && effectiveObjectId == null) {
            emptyList()
        } else {
            val sceneObj = effectiveLocalId?.let { scene.get(it) }
                ?: effectiveObjectId?.let { scene.findByFullId(it) }
            val attachRoot = sceneObj?.let { scene.attachmentRoot(it) }
            val linksetRoot = sceneObj?.let { scene.linksetRoot(it) }
            val childId = sceneObj?.fullId
            val rootId = (attachRoot ?: linksetRoot)?.fullId
            if (effectiveObjectId == null && childId == null && rootId == null) {
                emptyList()
            } else {
                buildList(3) {
                    if (effectiveObjectId != null) {
                        val _ = add(effectiveObjectId)
                    }
                    if (childId != null && childId != effectiveObjectId) {
                        val _ = add(childId)
                    }
                    if (rootId != null && rootId != effectiveObjectId && rootId != childId) {
                        val _ = add(rootId)
                    }
                }
            }
        }
        return if (rlva.canEditTarget(RlvaEngine.EditScope.WORLD, candidateIds)) {
            Decision.Allowed
        } else {
            BLOCKED_EDIT_DECISION
        }
    }

    /**
     * Guard for terrain editing, terrain undo, and parcel/estate object return RPCs. Emits
     * [SessionNoticeReason.RlvaInteractRestricted] or [SessionNoticeReason.RlvaEditRestricted]
     * when blocked and returns the [Decision].
     */
    fun requireRlvaLandEditAllowed(
        localId: Long? = null,
        objectId: UUID? = null,
        rlvaEnabled: Boolean = rlva.enabled,
    ): Decision {
        val decision = canModifyLandOrReturnObjects(
            localId = localId,
            objectId = objectId,
            rlvaEnabled = rlvaEnabled,
        )
        if (decision is Decision.Blocked) {
            emitNotice(ViewerNotice.Error(decision.reason, typedReason = decision.typedReason))
        }
        return decision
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
        val scope = when (kind) {
            TargetKind.HUD -> RlvaEngine.TouchScope.HUD
            TargetKind.SELF_ATTACHMENT -> RlvaEngine.TouchScope.SELF_ATTACHMENT
            TargetKind.OTHER_ATTACHMENT -> RlvaEngine.TouchScope.OTHER_ATTACHMENT
            TargetKind.WORLD_OBJECT -> RlvaEngine.TouchScope.WORLD
        }
        val candidateIds = when {
            childId == null && rootId == null -> emptyList()
            childId == null -> listOf(rootId!!)
            rootId == null || rootId == childId -> listOf(childId)
            else -> listOf(childId, rootId)
        }
        return rlva.canTouchTarget(scope, candidateIds)
    }

    companion object {
        private val NULL_UUID = UUID(0L, 0L)
        private const val TOUCH_RESTRICTED_MESSAGE = "Touching objects is blocked by RLVa restrictions."
        private const val EDIT_RESTRICTED_MESSAGE = "Editing objects is blocked by RLVa restrictions."
        private const val PAY_RESTRICTED_MESSAGE = "Paying objects or residents is blocked by RLVa restrictions."
        private const val BUY_RESTRICTED_MESSAGE = "Buying objects is blocked by RLVa restrictions."
        private const val INTERACT_RESTRICTED_MESSAGE = "World interaction is blocked by RLVa restrictions."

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

        private val BLOCKED_PAY_DECISION = Decision.Blocked(
            reason = PAY_RESTRICTED_MESSAGE,
            typedReason = SessionNoticeReason.RlvaPayRestricted,
        )

        private val BLOCKED_BUY_DECISION = Decision.Blocked(
            reason = BUY_RESTRICTED_MESSAGE,
            typedReason = SessionNoticeReason.RlvaBuyRestricted,
        )

        private val BLOCKED_INTERACT_DECISION = Decision.Blocked(
            reason = INTERACT_RESTRICTED_MESSAGE,
            typedReason = SessionNoticeReason.RlvaInteractRestricted,
        )
    }
}

package app.linkpoint.core.scene

import java.util.UUID

/**
 * Pure client-side classifier and pick-boundary normalizer for worn attachments.
 *
 * Uses only replicated [SimObject] fields (`updateFlags`, `clickAction`, `parentId`,
 * `attachmentPoint`) in [SceneStore] without issuing extra simulator network requests:
 * - Unscripted / non-interactive attachments worn by another resident are promoted to the wearing
 *   avatar while retaining the original attachment in [PickHit.sourceAttachmentHit].
 * - Interactive attachments worn by another resident (`FLAG_HANDLE_TOUCH`, explicit actionable
 *   [ClickAction], or interactive first-click Shared Media) keep raw object targeting while
 *   retaining the wearing avatar in [PickHit.wearingAvatar].
 * - Avatars, world objects, HUD attachments, and self-worn attachments are returned unchanged.
 */
object AttachmentPickResolver {
    private const val MAX_PARENT_HOPS = 8

    /**
     * Resolves the effective [ClickAction] for [obj], inheriting any non-default [ClickAction]
     * from its linkset ancestors (stopping before an avatar parent).
     */
    fun resolveEffectiveClickAction(obj: SimObject, scene: SceneStore): Int {
        if (obj.clickAction != ClickAction.TOUCH) return obj.clickAction
        var cur = obj
        var hops = 0
        while (cur.parentId != 0L && hops++ < MAX_PARENT_HOPS) {
            val parent = scene.get(cur.parentId) ?: break
            if (parent.isAvatar) break
            if (parent.clickAction != ClickAction.TOUCH) return parent.clickAction
            cur = parent
        }
        return obj.clickAction
    }

    /**
     * Returns true when [clickAction] is an explicit non-default action that makes an attachment
     * interactive on click (`BUY`, `PAY`, `OPEN`, `PLAY`, `OPEN_MEDIA`, `ZOOM`), excluding
     * `TOUCH`, `SIT`, `DISABLED`, and `IGNORE`.
     */
    fun isActionableAttachmentClickAction(clickAction: Int): Boolean = clickAction != ClickAction.TOUCH &&
        clickAction != ClickAction.SIT &&
        clickAction != ClickAction.DISABLED &&
        clickAction != ClickAction.IGNORE

    /**
     * Returns true when [BeaconClassifier.FLAG_HANDLE_TOUCH] (`0x80`) is set on [obj] or any
     * non-avatar ancestor up through its attachment root.
     */
    fun hasTouchHandler(obj: SimObject, scene: SceneStore): Boolean {
        if ((obj.updateFlags and BeaconClassifier.FLAG_HANDLE_TOUCH) != 0L) return true
        var cur = obj
        var hops = 0
        while (cur.parentId != 0L && hops++ < MAX_PARENT_HOPS) {
            val parent = scene.get(cur.parentId) ?: break
            if (parent.isAvatar) break
            if ((parent.updateFlags and BeaconClassifier.FLAG_HANDLE_TOUCH) != 0L) return true
            cur = parent
        }
        return false
    }

    /**
     * Classifies whether a worn attachment prim [obj] should be treated as interactive rather
     * than promoted to its wearing avatar.
     */
    fun isInteractiveAttachment(
        obj: SimObject,
        scene: SceneStore,
        hasInteractiveSharedMedia: Boolean = false,
    ): Boolean {
        if (hasInteractiveSharedMedia) return true
        if (hasTouchHandler(obj, scene)) return true
        return isActionableAttachmentClickAction(resolveEffectiveClickAction(obj, scene))
    }

    /** Resolve a pick only while its simulator local ID still denotes the recorded global identity. */
    fun liveObjectForHit(hit: PickHit, scene: SceneStore): SimObject? {
        val live = scene.get(hit.obj.localId) ?: return null
        val targetId = hit.fullId ?: hit.obj.fullId
        return live.takeIf { targetId == null || it.fullId == targetId }
    }

    /**
     * Normalizes a raw [PickHit] at the shared viewport pick boundary.
     *
     * Preserves raw targeting for avatars, world objects, HUD attachments, and self-worn
     * attachments (matched via [selfAvatarLocalId] or [selfAvatarId]). For non-self body
     * attachments, checks [hasInteractiveSharedMedia] before promoting non-interactive
     * attachments to the wearing avatar.
     */
    fun resolvePickHit(
        hit: PickHit,
        scene: SceneStore,
        selfAvatarLocalId: Long? = null,
        selfAvatarId: UUID? = null,
        hasInteractiveSharedMedia: (PickHit, SimObject) -> Boolean = { _, _ -> false },
    ): PickHit {
        if (hit.isAvatar || hit.obj.isAvatar) return hit
        val liveObj = liveObjectForHit(hit, scene) ?: return hit
        val attachRoot = scene.attachmentRoot(liveObj) ?: return hit
        if (AttachmentPoint.isHud(attachRoot.attachmentPoint)) return hit
        val avatar = scene.wearingAvatar(liveObj) ?: return hit
        val isSelf = (selfAvatarLocalId != null && avatar.localId == selfAvatarLocalId) ||
            (selfAvatarId != null && avatar.fullId != null && avatar.fullId == selfAvatarId)
        if (isSelf) return hit

        val mediaInteractive = hasInteractiveSharedMedia(hit, liveObj)
        if (isInteractiveAttachment(liveObj, scene, hasInteractiveSharedMedia = mediaInteractive)) {
            return hit.copy(
                sourceAttachmentHit = null,
                wearingAvatar = avatar,
            )
        }

        val originalAttachmentHit = hit.copy(
            sourceAttachmentHit = null,
            wearingAvatar = avatar,
        )
        return PickHit(
            obj = avatar,
            distance = hit.distance,
            worldPoint = hit.worldPoint,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = true,
            fullId = avatar.fullId,
            st = Vec3.ZERO,
            normal = hit.normal,
            binormal = hit.binormal,
            screenX = hit.screenX,
            screenY = hit.screenY,
            sourceAttachmentHit = originalAttachmentHit,
            wearingAvatar = null,
        )
    }

    /**
     * Converts an interactive attachment [hit] carrying [PickHit.wearingAvatar] into a resident
     * [PickHit] for switching secondary menus to the wearing avatar while keeping [hit] available
     * as [PickHit.sourceAttachmentHit].
     */
    fun toWearingAvatarHit(hit: PickHit): PickHit? {
        val avatar = hit.wearingAvatar ?: return null
        val originalAttachmentHit = hit.copy(
            sourceAttachmentHit = null,
            wearingAvatar = avatar,
        )
        return PickHit(
            obj = avatar,
            distance = hit.distance,
            worldPoint = hit.worldPoint,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = true,
            fullId = avatar.fullId,
            st = Vec3.ZERO,
            normal = hit.normal,
            binormal = hit.binormal,
            screenX = hit.screenX,
            screenY = hit.screenY,
            sourceAttachmentHit = originalAttachmentHit,
            wearingAvatar = null,
        )
    }
}

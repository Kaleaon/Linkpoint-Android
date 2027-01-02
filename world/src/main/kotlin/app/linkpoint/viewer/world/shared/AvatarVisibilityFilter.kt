package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/**
 * Shared immutable visibility policy for avatars, worn body attachments, and avatar-sourced
 * 2D overlays across 3D culling, pose/crowd/morph budgeting, and projected world labels.
 *
 * Precedence:
 * 1. [isolatedLocalId] overrides both [renderFriendsOnly] and [maxAvatarDistanceMeters].
 * 2. Self ([selfLocalId] or [ownAvatarId]) is always exempt from [renderFriendsOnly] and
 *    [maxAvatarDistanceMeters].
 * 3. Avatars marked [AvatarRenderOverride.ALWAYS_RENDER] in [avatarOverrides] are exempt from
 *    both [renderFriendsOnly] and [maxAvatarDistanceMeters] (callers still enforce outer world
 *    draw distance caps). [AvatarRenderOverride.AUTO] and [AvatarRenderOverride.ALWAYS_JELLYDOLL]
 *    remain subject to both filters.
 * 4. Friends (present in [friendAvatarIds]) are exempt from [renderFriendsOnly], while remaining
 *    subject to [maxAvatarDistanceMeters].
 * 5. HUD attachments and world-rezzed objects are never hidden by this filter.
 */
data class AvatarVisibilityFilter(
    val renderFriendsOnly: Boolean = false,
    val friendAvatarIds: Set<UUID> = emptySet(),
    val maxAvatarDistanceMeters: Float? = null,
    val isolatedLocalId: Long? = null,
    val selfLocalId: Long? = null,
    val ownAvatarId: UUID? = null,
    val avatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap(),
) {
    val normalizedMaxAvatarDistanceMeters: Float? = maxAvatarDistanceMeters
        ?.takeIf { it.isFinite() && it >= 0f }
        ?.let { if (it == 0f) 0f else it }

    val maxAvatarDistanceSq: Float = normalizedMaxAvatarDistanceMeters
        ?.let { it * it }
        ?: Float.POSITIVE_INFINITY

    val hasMaxAvatarDistance: Boolean
        get() = maxAvatarDistanceSq.isFinite()

    fun isSelfAvatar(localId: Long?, fullId: UUID?): Boolean = (selfLocalId != null && localId != null && localId == selfLocalId) ||
        (ownAvatarId != null && fullId != null && fullId == ownAvatarId)

    fun isSelfAvatar(avatar: SimObject): Boolean = isSelfAvatar(avatar.localId, avatar.fullId)

    fun isFriendAvatar(fullId: UUID?): Boolean = fullId != null && fullId in friendAvatarIds

    fun isAlwaysRenderAvatar(fullId: UUID?): Boolean = fullId != null && avatarOverrides[fullId] == AvatarRenderOverride.ALWAYS_RENDER

    fun isAvatarIsolated(localId: Long?): Boolean = isolatedLocalId != null && localId != null && localId == isolatedLocalId

    /**
     * Returns true if [isolatedLocalId] matches [avatarLocalId] or (when [scene] is provided)
     * an attachment worn by [avatarLocalId].
     */
    fun isAvatarOrAttachmentIsolated(avatarLocalId: Long?, scene: SceneStore? = null): Boolean {
        val iso = isolatedLocalId ?: return false
        if (avatarLocalId == null) return false
        if (avatarLocalId == iso) return true
        if (scene == null) return false
        val isoObj = scene.get(iso) ?: return false
        if (isoObj.parentId == avatarLocalId) return true
        val root = scene.attachmentRoot(isoObj) ?: return false
        return root.parentId == avatarLocalId
    }

    fun isAttachmentIsolated(
        objLocalId: Long,
        attachRootLocalId: Long?,
        ownerLocalId: Long?,
    ): Boolean {
        val iso = isolatedLocalId ?: return false
        return objLocalId == iso || attachRootLocalId == iso || ownerLocalId == iso
    }

    /**
     * Returns true when an avatar is hidden solely due to [renderFriendsOnly], respecting
     * [isolatedLocalId], self, and friend precedence.
     */
    fun isHiddenByFriendsOnly(
        avatarLocalId: Long?,
        avatarFullId: UUID?,
        scene: SceneStore? = null,
    ): Boolean {
        if (!renderFriendsOnly) return false
        if (isAvatarOrAttachmentIsolated(avatarLocalId, scene)) return false
        if (isSelfAvatar(avatarLocalId, avatarFullId)) return false
        if (isAlwaysRenderAvatar(avatarFullId)) return false
        if (isFriendAvatar(avatarFullId)) return false
        return true
    }

    fun isHiddenByFriendsOnly(avatar: SimObject, scene: SceneStore? = null): Boolean = isHiddenByFriendsOnly(avatar.localId, avatar.fullId, scene)

    /**
     * Canonical visibility predicate for an avatar against both [renderFriendsOnly] and
     * [maxAvatarDistanceMeters] (when [distanceSq] is supplied).
     */
    fun isAvatarVisible(
        avatarLocalId: Long?,
        avatarFullId: UUID?,
        distanceSq: Float? = null,
        scene: SceneStore? = null,
    ): Boolean {
        if (isAvatarOrAttachmentIsolated(avatarLocalId, scene)) return true
        if (isSelfAvatar(avatarLocalId, avatarFullId)) return true
        if (isAlwaysRenderAvatar(avatarFullId)) return true
        if (renderFriendsOnly && !isFriendAvatar(avatarFullId)) return false
        if (distanceSq != null && maxAvatarDistanceSq.isFinite() && distanceSq > maxAvatarDistanceSq) {
            return false
        }
        return true
    }

    fun isAvatarVisible(
        avatar: SimObject,
        distanceSq: Float? = null,
        scene: SceneStore? = null,
    ): Boolean = isAvatarVisible(avatar.localId, avatar.fullId, distanceSq, scene)

    /**
     * Canonical visibility predicate for an object or worn attachment. World-rezzed objects
     * (`ownerAvatar == null`) and HUD attachments are never hidden by this filter.
     */
    fun isWornAttachmentVisible(
        objLocalId: Long,
        attachRootLocalId: Long?,
        attachmentPoint: Int,
        ownerAvatar: SimObject?,
        ownerDistanceSq: Float? = null,
    ): Boolean {
        if (ownerAvatar == null) return true
        if (AttachmentPoint.isHud(attachmentPoint)) return true
        if (isAttachmentIsolated(objLocalId, attachRootLocalId, ownerAvatar.localId)) return true
        if (isSelfAvatar(ownerAvatar)) return true
        if (isAlwaysRenderAvatar(ownerAvatar.fullId)) return true
        if (renderFriendsOnly && !isFriendAvatar(ownerAvatar.fullId)) return false
        if (ownerDistanceSq != null && maxAvatarDistanceSq.isFinite() && ownerDistanceSq > maxAvatarDistanceSq) {
            return false
        }
        return true
    }

    /**
     * Canonical visibility predicate for source-avatar overlays (LookAt crosshairs and PointAt
     * beams). Uses [sourceWorldPos] when the source avatar is present in the scene, or
     * [targetWorldPos] when the source avatar is absent.
     */
    fun isSourceAvatarOverlayVisible(
        sourceId: UUID,
        sourceAvatar: SimObject?,
        sourceWorldPos: Vec3?,
        targetWorldPos: Vec3,
        eye: Vec3,
    ): Boolean {
        if (isAvatarIsolated(sourceAvatar?.localId)) return true
        if (isSelfAvatar(sourceAvatar?.localId, sourceId)) return true
        if (isAlwaysRenderAvatar(sourceId)) return true
        if (renderFriendsOnly && !isFriendAvatar(sourceId)) return false
        if (maxAvatarDistanceSq.isFinite()) {
            val refPos = sourceWorldPos ?: targetWorldPos
            val dx = refPos.x - eye.x
            val dy = refPos.y - eye.y
            val dz = refPos.z - eye.z
            if (dx * dx + dy * dy + dz * dz > maxAvatarDistanceSq) {
                return false
            }
        }
        return true
    }

    companion object {
        val UNRESTRICTED: AvatarVisibilityFilter = AvatarVisibilityFilter()
    }
}

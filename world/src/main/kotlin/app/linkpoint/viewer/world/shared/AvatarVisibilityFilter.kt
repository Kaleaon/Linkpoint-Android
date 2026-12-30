package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import java.util.UUID

/**
 * Shared immutable avatar visibility policy enforced consistently across 3D frustum culling,
 * avatar pose/crowd/morph budgeting, and 2D projected world overlays.
 *
 * Precedence matches `RenderDebugFilter.shouldDrawObject`:
 * 1. [isolatedLocalId] overrides both [renderFriendsOnly] and [maxAvatarDistanceMeters].
 * 2. Self identity ([selfLocalId] or [ownAvatarId]) is always exempt from [renderFriendsOnly] and
 *    [maxAvatarDistanceMeters].
 * 3. Friends ([friendAvatarIds]) are exempt from [renderFriendsOnly] (but remain subject to
 *    [maxAvatarDistanceMeters] unless isolated).
 * 4. HUD attachments and world-rezzed objects are never hidden by [renderFriendsOnly].
 */
data class AvatarVisibilityFilter(
    val renderFriendsOnly: Boolean = false,
    val friendAvatarIds: Set<UUID> = emptySet(),
    val maxAvatarDistanceMeters: Float? = null,
    val isolatedLocalId: Long? = null,
    val selfLocalId: Long? = null,
    val ownAvatarId: UUID? = null,
) {
    /** Normalized finite non-negative avatar draw-distance limit in meters, or `null` if unrestricted. */
    val normalizedMaxAvatarDistanceMeters: Float? = maxAvatarDistanceMeters
        ?.takeIf { it.isFinite() && it >= 0f }
        ?.let { if (it == 0f) 0f else it }

    /** Precomputed squared avatar draw-distance limit, or [Float.POSITIVE_INFINITY] when unrestricted. */
    val maxAvatarDistanceSq: Float = normalizedMaxAvatarDistanceMeters
        ?.let { it * it }
        ?: Float.POSITIVE_INFINITY

    /** Returns true when `(localId, fullId)` identifies the local user's own avatar. */
    fun isSelfAvatar(localId: Long?, fullId: UUID?): Boolean = (selfLocalId != null && localId != null && localId == selfLocalId) ||
        (ownAvatarId != null && fullId != null && fullId == ownAvatarId)

    /** Returns true when [avatar] is the local user's own avatar. */
    fun isSelfAvatar(avatar: SimObject): Boolean = isSelfAvatar(avatar.localId, avatar.fullId)

    /** Returns true when [fullId] is in [friendAvatarIds]. */
    fun isFriendAvatar(fullId: UUID?): Boolean = fullId != null && fullId in friendAvatarIds

    /** Returns true when [avatarLocalId] is explicitly isolated by [isolatedLocalId]. */
    fun isAvatarIsolated(avatarLocalId: Long?): Boolean = isolatedLocalId != null && avatarLocalId != null && avatarLocalId == isolatedLocalId

    /**
     * Returns true when [isolatedLocalId] matches the attachment prim, its attachment root, or
     * its owner avatar.
     */
    fun isAttachmentIsolated(
        objectLocalId: Long,
        attachRootLocalId: Long,
        ownerAvatarLocalId: Long,
    ): Boolean {
        val isolated = isolatedLocalId ?: return false
        return objectLocalId == isolated || attachRootLocalId == isolated || ownerAvatarLocalId == isolated
    }

    /**
     * Canonical visibility predicate for an avatar in 3D culling, pose/crowd budgeting, and
     * avatar-anchored 2D overlays. Pass [distanceSq] (camera-to-avatar squared distance) to also
     * enforce [maxAvatarDistanceMeters].
     */
    fun isAvatarVisible(
        avatarLocalId: Long?,
        avatarFullId: UUID?,
        distanceSq: Float? = null,
    ): Boolean {
        if (isSelfAvatar(avatarLocalId, avatarFullId)) return true
        if (isAvatarIsolated(avatarLocalId)) return true
        if (renderFriendsOnly && !isFriendAvatar(avatarFullId)) return false
        if (distanceSq != null && maxAvatarDistanceSq.isFinite() && distanceSq > maxAvatarDistanceSq) {
            return false
        }
        return true
    }

    /** Overload of [isAvatarVisible] accepting a [SimObject] avatar. */
    fun isAvatarVisible(
        avatar: SimObject,
        distanceSq: Float? = null,
    ): Boolean = isAvatarVisible(
        avatarLocalId = avatar.localId,
        avatarFullId = avatar.fullId,
        distanceSq = distanceSq,
    )

    /**
     * Canonical visibility predicate for a worn attachment (including rigged meshes, worn animesh,
     * attachment hover text, and attachment script error badges). HUD attachments are always
     * allowed through this filter.
     */
    fun isWornAttachmentVisible(
        objectLocalId: Long,
        attachRootLocalId: Long,
        attachmentPoint: Int,
        ownerAvatarLocalId: Long,
        ownerAvatarFullId: UUID?,
        ownerDistanceSq: Float? = null,
    ): Boolean {
        if (AttachmentPoint.isHud(attachmentPoint)) return true
        if (isSelfAvatar(ownerAvatarLocalId, ownerAvatarFullId)) return true
        if (isAttachmentIsolated(objectLocalId, attachRootLocalId, ownerAvatarLocalId)) return true
        if (renderFriendsOnly && !isFriendAvatar(ownerAvatarFullId)) return false
        if (ownerDistanceSq != null && maxAvatarDistanceSq.isFinite() && ownerDistanceSq > maxAvatarDistanceSq) {
            return false
        }
        return true
    }

    /**
     * Canonical visibility predicate for source-avatar overlays such as LookAt crosshairs and
     * PointAt beams. [referenceDistanceSq] should be the camera-to-source-avatar squared distance
     * when the source avatar is present in [SceneStore], or the camera-to-target squared distance
     * when the source avatar is absent.
     */
    fun isSourceAvatarOverlayVisible(
        sourceAvatarId: UUID,
        sourceAvatarLocalId: Long? = null,
        referenceDistanceSq: Float? = null,
    ): Boolean {
        if (isSelfAvatar(sourceAvatarLocalId, sourceAvatarId)) return true
        if (isAvatarIsolated(sourceAvatarLocalId)) return true
        if (renderFriendsOnly && !isFriendAvatar(sourceAvatarId)) return false
        if (referenceDistanceSq != null && maxAvatarDistanceSq.isFinite() && referenceDistanceSq > maxAvatarDistanceSq) {
            return false
        }
        return true
    }

    /**
     * Resolves the owner avatar `localId` when [isolatedLocalId] targets either an avatar directly
     * or a worn body attachment in [scene]. Single O(1) lookup intended to run once per frame
     * outside hot loops.
     */
    fun resolveIsolatedOwnerAvatarLocalId(scene: SceneStore): Long? {
        val isolated = isolatedLocalId ?: return null
        val obj = scene.get(isolated) ?: return null
        if (obj.isAvatar) return obj.localId
        val attachRoot = scene.attachmentRoot(obj) ?: return null
        return scene.get(attachRoot.parentId)?.takeIf { it.isAvatar }?.localId
    }

    companion object {
        val UNRESTRICTED: AvatarVisibilityFilter = AvatarVisibilityFilter()

        /**
         * Resolves an effective [AvatarVisibilityFilter] by reusing [filter] when its optional
         * fallback fields already match, or filling missing identity/distance/isolation fields
         * without mutating the caller's snapshot.
         */
        fun resolve(
            filter: AvatarVisibilityFilter?,
            friendAvatarIds: Set<UUID> = emptySet(),
            maxAvatarDistanceMeters: Float? = null,
            isolatedLocalId: Long? = null,
            selfLocalId: Long? = null,
            ownAvatarId: UUID? = null,
        ): AvatarVisibilityFilter {
            if (filter == null) {
                return AvatarVisibilityFilter(
                    renderFriendsOnly = false,
                    friendAvatarIds = friendAvatarIds,
                    maxAvatarDistanceMeters = maxAvatarDistanceMeters,
                    isolatedLocalId = isolatedLocalId,
                    selfLocalId = selfLocalId,
                    ownAvatarId = ownAvatarId,
                )
            }
            val resolvedSelfLocalId = filter.selfLocalId ?: selfLocalId
            val resolvedOwnAvatarId = filter.ownAvatarId ?: ownAvatarId
            val resolvedMaxDist = filter.maxAvatarDistanceMeters ?: maxAvatarDistanceMeters
            val resolvedIsolated = filter.isolatedLocalId ?: isolatedLocalId
            return if (resolvedSelfLocalId == filter.selfLocalId &&
                resolvedOwnAvatarId == filter.ownAvatarId &&
                resolvedMaxDist == filter.maxAvatarDistanceMeters &&
                resolvedIsolated == filter.isolatedLocalId
            ) {
                filter
            } else {
                filter.copy(
                    maxAvatarDistanceMeters = resolvedMaxDist,
                    isolatedLocalId = resolvedIsolated,
                    selfLocalId = resolvedSelfLocalId,
                    ownAvatarId = resolvedOwnAvatarId,
                )
            }
        }
    }
}

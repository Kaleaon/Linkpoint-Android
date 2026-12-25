package app.linkpoint.core.scene

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import java.util.Collections
import java.util.UUID

/**
 * Immutable per-frame mouselook self-visibility policy snapshot shared across scene culling,
 * particle emission, projected world labels, and viewport raycast picking on both Filament
 * and OpenGL ES.
 *
 * Instances are immutable and safe to publish via `@Volatile` from the render thread and read
 * lock-free from background threads (such as the viewport pick executor).
 */
data class MouselookSelfVisibilitySnapshot(
    val isMouselook: Boolean,
    val visibility: MouselookSelfVisibility,
    val selfLocalId: Long? = null,
    val selfAvatarId: UUID? = null,
    val headRiggedAttachmentRootIds: Set<Long> = emptySet(),
) {
    /** Returns true when [localId] or [fullId] identifies the local self avatar. */
    fun isSelfAvatar(localId: Long, fullId: UUID? = null): Boolean = (selfLocalId != null && localId == selfLocalId) ||
        (selfAvatarId != null && fullId != null && fullId == selfAvatarId)

    /** Returns true when [attachRoot] belongs to the local self avatar. */
    fun isSelfAttachmentRoot(attachRoot: SimObject, scene: SceneStore): Boolean {
        if (selfLocalId != null && attachRoot.parentId == selfLocalId) return true
        val avatarId = selfAvatarId ?: return false
        val owner = scene.get(attachRoot.parentId) ?: return false
        return owner.isAvatar && owner.fullId == avatarId
    }

    /**
     * Returns true when [attachRootLocalId] belongs to a resolved head-rigged self attachment
     * linkset under active [MouselookSelfVisibility.HIDE_HEAD_ONLY] mouselook.
     */
    fun isHeadRiggedAttachmentRoot(attachRootLocalId: Long): Boolean = isMouselook &&
        visibility == MouselookSelfVisibility.HIDE_HEAD_ONLY &&
        headRiggedAttachmentRootIds.isNotEmpty() &&
        attachRootLocalId in headRiggedAttachmentRootIds

    /** Returns true when the self avatar mesh should be hidden from rendering in mouselook. */
    fun shouldHideSelfAvatarForRender(): Boolean = shouldHideSelfAvatarForRender(isMouselook, visibility)

    /**
     * Returns true when the self avatar bounding box should be excluded from viewport raycast picks.
     *
     * In all mouselook visibility modes ([MouselookSelfVisibility.HIDE_ALL],
     * [MouselookSelfVisibility.HIDE_HEAD_ONLY], and [MouselookSelfVisibility.SHOW_ALL]), the
     * mouselook eye lies inside the self avatar bounding box, so the box is skipped to let rays
     * pass through to visible worn attachments or background world prims.
     */
    fun shouldSkipSelfAvatarInPick(): Boolean = shouldSkipSelfAvatarInPick(isMouselook, visibility)

    /**
     * Returns true when a self body attachment at [attachmentPoint] with linkset root
     * [attachRootLocalId] should be hidden across rendering, particles, labels, and picking.
     */
    fun shouldHideSelfAttachment(attachmentPoint: Int, attachRootLocalId: Long): Boolean = shouldHideSelfAttachment(
        isMouselook = isMouselook,
        visibility = visibility,
        attachmentPoint = attachmentPoint,
        isRiggedHeadAttachment = isHeadRiggedAttachmentRoot(attachRootLocalId),
    )

    /**
     * Returns true when a self body attachment at [attachmentPoint] with pre-evaluated
     * [isRiggedHeadAttachment] should be hidden across rendering, particles, labels, and picking.
     */
    fun shouldHideSelfAttachment(attachmentPoint: Int, isRiggedHeadAttachment: Boolean): Boolean = shouldHideSelfAttachment(
        isMouselook = isMouselook,
        visibility = visibility,
        attachmentPoint = attachmentPoint,
        isRiggedHeadAttachment = isRiggedHeadAttachment,
    )

    companion object {
        /** Shared zero-allocation snapshot used whenever mouselook is inactive. */
        val INACTIVE = MouselookSelfVisibilitySnapshot(
            isMouselook = false,
            visibility = MouselookSelfVisibility.SHOW_ALL,
        )

        /**
         * Shared zero-allocation fallback snapshot used when mouselook is active with
         * [MouselookSelfVisibility.SHOW_ALL] and neither `selfLocalId` nor `selfAvatarId` is known.
         */
        val SHOW_ALL = MouselookSelfVisibilitySnapshot(
            isMouselook = true,
            visibility = MouselookSelfVisibility.SHOW_ALL,
        )

        /** Canonical render-hiding check for the self avatar in mouselook. */
        fun shouldHideSelfAvatarForRender(
            isMouselook: Boolean,
            visibility: MouselookSelfVisibility,
        ): Boolean = isMouselook && visibility == MouselookSelfVisibility.HIDE_ALL

        /** Canonical pick-skipping check for the self avatar bounding box in mouselook. */
        fun shouldSkipSelfAvatarInPick(
            isMouselook: Boolean,
            visibility: MouselookSelfVisibility,
        ): Boolean = isMouselook

        /**
         * Canonical mouselook self-attachment hiding rule shared by mesh culling, particle
         * emission, projected world labels, and viewport picking.
         */
        fun shouldHideSelfAttachment(
            isMouselook: Boolean,
            visibility: MouselookSelfVisibility,
            attachmentPoint: Int,
            isRiggedHeadAttachment: Boolean = false,
        ): Boolean {
            if (!isMouselook) return false
            return when (visibility) {
                MouselookSelfVisibility.HIDE_ALL -> true

                MouselookSelfVisibility.HIDE_HEAD_ONLY ->
                    AttachmentPoint.isHeadRegion(attachmentPoint) || isRiggedHeadAttachment

                MouselookSelfVisibility.SHOW_ALL -> false
            }
        }

        /**
         * Collects the [SimObject.localId] of every avatar-bound attachment linkset root in
         * [bodyAttachments] containing at least one head-rigged mesh prim so head-only mouselook
         * hides the entire linkset (including unrigged sibling prims and unrigged roots).
         *
         * Animesh linksets (`scene.animeshRoot(attObj) != null`) are excluded because they animate
         * on their own independent skeleton rather than the avatar's head joints; Animesh
         * attachments worn on head-region slots remain hidden via [AttachmentPoint.isHeadRegion].
         *
         * Returns [emptySet] without allocating when [isMouselook] is false or no prim matches.
         */
        fun headRiggedAttachmentRootIds(
            bodyAttachments: List<SimObject>,
            scene: SceneStore,
            isMouselook: Boolean,
            isHeadRiggedMesh: (UUID) -> Boolean,
        ): Set<Long> {
            if (!isMouselook || bodyAttachments.isEmpty()) return emptySet()
            var rootIds: HashSet<Long>? = null
            for (attObj in bodyAttachments) {
                val sculpt = attObj.sculpt ?: continue
                if (sculpt.kind != SculptKind.MESH) continue
                if (scene.animeshRoot(attObj) != null) continue
                if (!isHeadRiggedMesh(sculpt.assetId)) continue
                val attachRoot = scene.attachmentRoot(attObj) ?: continue
                val set = rootIds ?: HashSet<Long>(4).also { rootIds = it }
                val _ = set.add(attachRoot.localId)
            }
            return rootIds?.let { Collections.unmodifiableSet(it) } ?: emptySet()
        }

        /**
         * Resolve an immutable [MouselookSelfVisibilitySnapshot] for the current frame.
         *
         * Avoids heap allocations when mouselook is inactive, when [visibility] is
         * [MouselookSelfVisibility.SHOW_ALL] with both self IDs null, when no rigged-head
         * attachment is worn, or when [previous] already matches the resolved state.
         */
        fun resolve(
            scene: SceneStore,
            isMouselook: Boolean,
            visibility: MouselookSelfVisibility,
            selfLocalId: Long?,
            selfAvatarId: UUID? = null,
            isHeadRiggedMesh: (UUID) -> Boolean = { false },
            previous: MouselookSelfVisibilitySnapshot? = null,
        ): MouselookSelfVisibilitySnapshot {
            if (!isMouselook) return INACTIVE
            if (visibility == MouselookSelfVisibility.SHOW_ALL && selfLocalId == null && selfAvatarId == null) {
                return SHOW_ALL
            }
            val rootIds = if (visibility == MouselookSelfVisibility.HIDE_HEAD_ONLY && selfLocalId != null) {
                headRiggedAttachmentRootIds(
                    bodyAttachments = scene.bodyAttachmentsOf(selfLocalId),
                    scene = scene,
                    isMouselook = true,
                    isHeadRiggedMesh = isHeadRiggedMesh,
                )
            } else {
                emptySet()
            }
            if (previous != null &&
                previous.isMouselook &&
                previous.visibility == visibility &&
                previous.selfLocalId == selfLocalId &&
                previous.selfAvatarId == selfAvatarId &&
                previous.headRiggedAttachmentRootIds == rootIds
            ) {
                return previous
            }
            return MouselookSelfVisibilitySnapshot(
                isMouselook = true,
                visibility = visibility,
                selfLocalId = selfLocalId,
                selfAvatarId = selfAvatarId,
                headRiggedAttachmentRootIds = rootIds,
            )
        }
    }
}

package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3

/**
 * Shared world-layer light transform resolver and dynamic revision tracker used by both
 * Filament (`WorldRendererAvatarEffectsDelegate.syncLights`) and OpenGL ES
 * (`GlesWorldRenderer.syncLights`).
 *
 * - Excludes every HUD attachment light and projector ([AttachmentPoint.isHud]), including
 *   both root/child HUD prims and orphan HUD prims whose wearing avatar has not arrived yet.
 * - Composes body-attached root and linked-child light transforms allocation-free through
 *   [SharedAvatarPoseCoordinator.OwnerTransformCache] and
 *   [SharedAvatarPoseCoordinator.attachmentWorldTransformInto] (falling back to
 *   [app.linkpoint.core.scene.AvatarRig.computePose] only when no active pose exists).
 * - Resolves unattached world lights with [SceneStore.interpolatedWorldTransform] (falling back
 *   to [SceneStore.worldTransform]) so client-side kinematic motion and rotation apply.
 * - Computes a lightweight [computeDynamicLightRevision] combining [SceneStore.lightVersion],
 *   the `poseRevision` of avatars wearing non-HUD lights, and active kinematic motion on
 *   non-HUD light objects or their parent chains.
 */
object SharedWorldLightResolver {
    private const val GOLDEN_GAMMA = -7046029254386353131L // 0x9E3779B97F4A7C15

    internal fun mix64(value: Long): Long {
        var z = value + GOLDEN_GAMMA
        z = (z xor (z ushr 30)) * -4658895280553007687L // 0xBF58476D1CE4E5B9
        z = (z xor (z ushr 27)) * -7723592293110705685L // 0x94D049BB133111EB
        return z xor (z ushr 31)
    }

    /**
     * Returns `true` when [obj] belongs to a HUD attachment — either a normal HUD root/child prim
     * resolved via [SceneStore.attachmentRoot] or an orphan HUD root/child prim whose wearing
     * avatar has not arrived in [scene] yet.
     */
    fun isHudLightObject(scene: SceneStore, obj: SimObject): Boolean {
        if (obj.isAvatar) return false
        val attachRoot = scene.attachmentRoot(obj)
        if (attachRoot != null) {
            return AttachmentPoint.isHud(attachRoot.attachmentPoint)
        }
        var cur = obj
        var depth = 0
        while (true) {
            if (AttachmentPoint.isHud(cur.attachmentPoint)) return true
            if (cur.parentId == 0L) return false
            cur = scene.get(cur.parentId) ?: return false
            if (++depth > 8) return false
        }
    }

    /**
     * Computes a lightweight, allocation-free dynamic light revision from [SceneStore.lightVersion],
     * the `poseRevision` of avatars wearing non-HUD lights, and active kinematic motion on non-HUD
     * light objects or their parent chains.
     *
     * Stationary scenes with no light-bearing avatar pose changes and no active light kinematics
     * produce a constant value across frames so [app.linkpoint.core.scene.LightSyncGate] can skip
     * redundant rescans.
     */
    fun computeDynamicLightRevision(
        scene: SceneStore,
        poseCoordinator: SharedAvatarPoseCoordinator,
        nowNanos: Long,
        renderAttachedLights: Boolean = true,
    ): Long {
        var poseMix = 0L
        var hasActiveKinematics = false
        scene.forEachLightObject { o ->
            if (o.light == null || isHudLightObject(scene, o)) return@forEachLightObject
            val attachRoot = scene.attachmentRoot(o)
            if (attachRoot != null) {
                if (!renderAttachedLights) return@forEachLightObject
                val ownerId = attachRoot.parentId
                val ownerPoseRevision = poseCoordinator.stateFor(ownerId)?.poseRevision ?: -1L
                poseMix += mix64(
                    (o.localId * GOLDEN_GAMMA) xor mix64(ownerId) xor mix64(ownerPoseRevision),
                )
            }
            if (!hasActiveKinematics && scene.hasActiveWorldKinematics(o)) {
                hasActiveKinematics = true
            }
        }
        var rev = mix64(scene.lightVersion)
        rev = mix64(rev xor if (renderAttachedLights) 1L else 0L)
        rev = mix64(rev xor poseMix)
        if (hasActiveKinematics) {
            rev = mix64(rev xor nowNanos)
        }
        return rev
    }

    /**
     * Resolves a single world-space light transform for [obj] into [attachmentScratch].
     *
     * Returns `false` when [obj] has no light parameters, is a HUD attachment (root, child, or
     * orphan), is a body attachment while [renderAttachedLights] is `false`, or its parent/owner
     * transform cannot be resolved.
     */
    fun resolveLightTransformInto(
        obj: SimObject,
        scene: SceneStore,
        poseCoordinator: SharedAvatarPoseCoordinator,
        ownerTransformCache: SharedAvatarPoseCoordinator.OwnerTransformCache,
        attachmentScratch: SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch,
        nowNanos: Long,
        renderAttachedLights: Boolean = true,
    ): Boolean {
        if (obj.light == null || isHudLightObject(scene, obj)) return false
        val attachRoot = scene.attachmentRoot(obj)
        if (attachRoot != null) {
            if (AttachmentPoint.isHud(attachRoot.attachmentPoint)) return false
            if (!renderAttachedLights) return false
            val ownerEntry = ownerTransformCache.resolve(
                ownerLocalId = attachRoot.parentId,
                scene = scene,
                coordinator = poseCoordinator,
                nowNanos = nowNanos,
            ) ?: return false
            val owner = ownerEntry.avatar ?: return false
            return poseCoordinator.attachmentWorldTransformInto(
                avatar = owner,
                avatarWorldPos = ownerEntry.worldPos,
                avatarWorldRot = ownerEntry.worldRot,
                attachRoot = attachRoot,
                member = obj,
                scene = scene,
                isRigged = false,
                out = attachmentScratch,
                isAnimesh = false,
                nowNanos = nowNanos,
            )
        }
        val wt = scene.interpolatedWorldTransform(obj, nowNanos) ?: scene.worldTransform(obj) ?: return false
        val pos = wt.first
        val rot = wt.second
        attachmentScratch.px = pos.x
        attachmentScratch.py = pos.y
        attachmentScratch.pz = pos.z
        attachmentScratch.qx = rot.x
        attachmentScratch.qy = rot.y
        attachmentScratch.qz = rot.z
        attachmentScratch.qw = rot.w
        attachmentScratch.sx = obj.scale.x
        attachmentScratch.sy = obj.scale.y
        attachmentScratch.sz = obj.scale.z
        return true
    }

    /**
     * Iterates every non-HUD world light in [scene] (optionally excluding body-attached avatar
     * lights when [renderAttachedLights] is `false`) and invokes [action] with its resolved
     * world-space position and rotation, reusing [ownerTransformCache] and [attachmentScratch].
     */
    inline fun forEachResolvedWorldLight(
        scene: SceneStore,
        poseCoordinator: SharedAvatarPoseCoordinator,
        ownerTransformCache: SharedAvatarPoseCoordinator.OwnerTransformCache,
        attachmentScratch: SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch,
        nowNanos: Long,
        beginOwnerCacheFrame: Boolean = true,
        renderAttachedLights: Boolean = true,
        action: (
            obj: SimObject,
            light: LightParams,
            position: Vec3,
            rotation: Quat,
        ) -> Unit,
    ) {
        if (beginOwnerCacheFrame) {
            ownerTransformCache.beginFrame()
        }
        scene.forEachLightObject { o ->
            val light = o.light ?: return@forEachLightObject
            if (!resolveLightTransformInto(
                    obj = o,
                    scene = scene,
                    poseCoordinator = poseCoordinator,
                    ownerTransformCache = ownerTransformCache,
                    attachmentScratch = attachmentScratch,
                    nowNanos = nowNanos,
                    renderAttachedLights = renderAttachedLights,
                )
            ) {
                return@forEachLightObject
            }
            action(
                o,
                light,
                Vec3(attachmentScratch.px, attachmentScratch.py, attachmentScratch.pz),
                Quat(attachmentScratch.qx, attachmentScratch.qy, attachmentScratch.qz, attachmentScratch.qw),
            )
        }
    }
}

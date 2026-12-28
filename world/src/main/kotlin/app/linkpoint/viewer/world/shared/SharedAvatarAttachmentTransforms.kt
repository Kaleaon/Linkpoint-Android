package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.*
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

internal fun SharedAvatarPoseCoordinator.isClassicSlotHiddenImpl(avatarLocalId: Long, bakedSlot: Int): Boolean {
    val st = states[avatarLocalId] ?: return false
    if (st.jellyDolled) return false
    return st.hiddenClassicSlots.contains(bakedSlot)
}

/**
 * Recompute BoM hidden classic body slots against the currently drawn attachments using
 * [SceneStore]'s indexed per-avatar attachment buckets ($O(\text{avatars} + \text{attachments})$).
 */
internal fun SharedAvatarPoseCoordinator.refreshHiddenClassicSlotsImpl(
    scene: SceneStore,
    readyAttachmentIds: Set<Long>,
    pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
    readyAttachmentsVersion: Long = SharedAvatarPoseCoordinator.UNVERSIONED,
    materialVersion: Long = SharedAvatarPoseCoordinator.UNVERSIONED,
    baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
    faceCountLookup: ((SimObject) -> Int?)? = null,
    pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
    isRiggedLookup: ((SimObject) -> Boolean)? = null,
): Set<Long> {
    val changed = HashSet<Long>()
    val structuralVer = scene.structuralVersion
    val hasPbr = baseColorResolver != null || pbrResolver != null
    val effectiveMatVer = if (!hasPbr) SharedAvatarPoseCoordinator.NO_PBR_VERSION else materialVersion
    val hasOverrides: ((SimObject) -> Boolean)? = if (baseColorResolver != null) {
        { obj -> !scene.overridesFor(obj.localId).isNullOrEmpty() }
    } else {
        null
    }
    for ((avatarLocalId, st) in states) {
        val next = AvatarAppearanceResolver.hiddenClassicSlots(
            attachments = scene.bodyAttachmentsOf(avatarLocalId),
            readyAttachmentIds = readyAttachmentIds,
            pbrResolver = pbrResolver,
            baseColorResolver = baseColorResolver,
            hasPbrOverrides = hasOverrides,
            faceCountLookup = faceCountLookup,
            pbrFaceVisibleResolver = pbrFaceVisibleResolver,
            isRiggedLookup = isRiggedLookup,
        )
        st.cachedBomStructuralVersion = structuralVer
        st.cachedReadyAttachmentsVersion = readyAttachmentsVersion
        st.cachedMaterialVersion = effectiveMatVer
        if (next != st.hiddenClassicSlots) {
            st.hiddenClassicSlots = next
            changed += avatarLocalId
        }
    }
    return changed
}

/**
 * Recompute BoM hidden classic body slots against the currently drawn attachments and
 * return the localIds of avatars whose hidden-slot mask changed.
 */
internal fun SharedAvatarPoseCoordinator.refreshHiddenClassicSlotsImpl(
    all: List<SimObject>,
    scene: SceneStore,
    readyAttachmentIds: Set<Long>,
    pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
    readyAttachmentsVersion: Long = SharedAvatarPoseCoordinator.UNVERSIONED,
    materialVersion: Long = SharedAvatarPoseCoordinator.UNVERSIONED,
    baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
    faceCountLookup: ((SimObject) -> Int?)? = null,
    pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
    isRiggedLookup: ((SimObject) -> Boolean)? = null,
): Set<Long> {
    val bodyAttachments = HashMap<Long, ArrayList<SimObject>>()
    for (o in all) {
        if (o.isAvatar) continue
        val attachRoot = scene.attachmentRoot(o) ?: continue
        if (AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue
        val avatar = scene.get(attachRoot.parentId) ?: continue
        if (!avatar.isAvatar) continue
        bodyAttachments.getOrPut(avatar.localId) { ArrayList() }.add(o)
    }
    val changed = HashSet<Long>()
    val structuralVer = scene.structuralVersion
    val hasPbr = baseColorResolver != null || pbrResolver != null
    val effectiveMatVer = if (!hasPbr) SharedAvatarPoseCoordinator.NO_PBR_VERSION else materialVersion
    val hasOverrides: ((SimObject) -> Boolean)? = if (baseColorResolver != null) {
        { obj -> !scene.overridesFor(obj.localId).isNullOrEmpty() }
    } else {
        null
    }
    for ((avatarLocalId, st) in states) {
        val next = AvatarAppearanceResolver.hiddenClassicSlots(
            attachments = bodyAttachments[avatarLocalId].orEmpty(),
            readyAttachmentIds = readyAttachmentIds,
            pbrResolver = pbrResolver,
            baseColorResolver = baseColorResolver,
            hasPbrOverrides = hasOverrides,
            faceCountLookup = faceCountLookup,
            pbrFaceVisibleResolver = pbrFaceVisibleResolver,
            isRiggedLookup = isRiggedLookup,
        )
        st.cachedBomStructuralVersion = structuralVer
        st.cachedReadyAttachmentsVersion = readyAttachmentsVersion
        st.cachedMaterialVersion = effectiveMatVer
        if (next != st.hiddenClassicSlots) {
            st.hiddenClassicSlots = next
            changed += avatarLocalId
        }
    }
    return changed
}

internal fun SharedAvatarPoseCoordinator.attachmentWorldTransformImpl(
    avatar: SimObject,
    avatarWorldPos: Vec3,
    avatarWorldRot: Quat,
    attachRoot: SimObject,
    member: SimObject,
    scene: SceneStore,
    isRigged: Boolean,
    isAnimesh: Boolean = false,
    nowNanos: Long = scene.currentTimeNanos(),
): Triple<Vec3, Quat, Vec3>? {
    if (isRigged && !isAnimesh) return Triple(avatarWorldPos, avatarWorldRot, SharedAvatarPoseCoordinator.UNIT_SCALE)
    val pose = states[avatar.localId]?.pose ?: AvatarRig.computePose(avatar.scale.z)
    val (bonePos, boneRot) = pose.attachmentTransform(attachRoot.attachmentPoint)
    val (relPos, relRot) = if (isAnimesh || member.localId == attachRoot.localId) {
        scene.interpolatedRelativeTransform(attachRoot, attachRoot, nowNanos)
            ?: (attachRoot.position to attachRoot.rotation)
    } else {
        scene.interpolatedRelativeTransform(member, attachRoot, nowNanos) ?: return null
    }
    val finalLocalPos = bonePos + boneRot.rotate(relPos)
    val finalLocalRot = boneRot * relRot
    val worldPos = avatarWorldPos + avatarWorldRot.rotate(finalLocalPos)
    val worldRot = avatarWorldRot * finalLocalRot
    val scale = if (isAnimesh) {
        SharedAvatarPoseCoordinator.UNIT_SCALE
    } else {
        Vec3(abs(member.scale.x), abs(member.scale.y), abs(member.scale.z))
    }
    return Triple(worldPos, worldRot, scale)
}

/**
 * Allocation-free variant of [attachmentWorldTransform] writing the result into [out].
 * Returns `false` without mutating [out]'s output fields if [member]'s linkset parent chain
 * does not reach [attachRoot] within 8 hops.
 */
internal fun SharedAvatarPoseCoordinator.attachmentWorldTransformIntoImpl(
    avatar: SimObject,
    avatarWorldPos: Vec3,
    avatarWorldRot: Quat,
    attachRoot: SimObject,
    member: SimObject,
    scene: SceneStore,
    isRigged: Boolean,
    out: SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch,
    isAnimesh: Boolean = false,
    nowNanos: Long = scene.currentTimeNanos(),
): Boolean {
    if (isRigged && !isAnimesh) {
        out.px = avatarWorldPos.x
        out.py = avatarWorldPos.y
        out.pz = avatarWorldPos.z
        out.qx = avatarWorldRot.x
        out.qy = avatarWorldRot.y
        out.qz = avatarWorldRot.z
        out.qw = avatarWorldRot.w
        out.sx = 1f
        out.sy = 1f
        out.sz = 1f
        return true
    }
    val pose = states[avatar.localId]?.pose ?: AvatarRig.computePose(avatar.scale.z)
    val bone = out.boneScratch
    pose.attachmentTransformInto(attachRoot.attachmentPoint, bone)
    val bonePx = bone[0]
    val bonePy = bone[1]
    val bonePz = bone[2]
    val boneQx = bone[3]
    val boneQy = bone[4]
    val boneQz = bone[5]
    val boneQw = bone[6]

    val rel = out.relScratch
    val ok = if (isAnimesh || member.localId == attachRoot.localId) {
        scene.interpolatedRelativeTransformInto(attachRoot, attachRoot, rel, 0, nowNanos)
    } else {
        scene.interpolatedRelativeTransformInto(member, attachRoot, rel, 0, nowNanos)
    }
    if (!ok) return false
    val relPx = rel[0]
    val relPy = rel[1]
    val relPz = rel[2]
    val relQx = rel[3]
    val relQy = rel[4]
    val relQz = rel[5]
    val relQw = rel[6]

    val btx = 2f * (boneQy * relPz - boneQz * relPy)
    val bty = 2f * (boneQz * relPx - boneQx * relPz)
    val btz = 2f * (boneQx * relPy - boneQy * relPx)
    val localPx = bonePx + relPx + boneQw * btx + (boneQy * btz - boneQz * bty)
    val localPy = bonePy + relPy + boneQw * bty + (boneQz * btx - boneQx * btz)
    val localPz = bonePz + relPz + boneQw * btz + (boneQx * bty - boneQy * btx)

    val localQx = boneQw * relQx + boneQx * relQw + boneQy * relQz - boneQz * relQy
    val localQy = boneQw * relQy - boneQx * relQz + boneQy * relQw + boneQz * relQx
    val localQz = boneQw * relQz + boneQx * relQy - boneQy * relQx + boneQz * relQw
    val localQw = boneQw * relQw - boneQx * relQx - boneQy * relQy - boneQz * relQz

    val aqx = avatarWorldRot.x
    val aqy = avatarWorldRot.y
    val aqz = avatarWorldRot.z
    val aqw = avatarWorldRot.w
    val atx = 2f * (aqy * localPz - aqz * localPy)
    val aty = 2f * (aqz * localPx - aqx * localPz)
    val atz = 2f * (aqx * localPy - aqy * localPx)
    out.px = avatarWorldPos.x + localPx + aqw * atx + (aqy * atz - aqz * aty)
    out.py = avatarWorldPos.y + localPy + aqw * aty + (aqz * atx - aqx * atz)
    out.pz = avatarWorldPos.z + localPz + aqw * atz + (aqx * aty - aqy * atx)

    out.qx = aqw * localQx + aqx * localQw + aqy * localQz - aqz * localQy
    out.qy = aqw * localQy - aqx * localQz + aqy * localQw + aqz * localQx
    out.qz = aqw * localQz + aqx * localQy - aqy * localQx + aqz * localQw
    out.qw = aqw * localQw - aqx * localQx - aqy * localQy - aqz * localQz

    if (isAnimesh) {
        out.sx = 1f
        out.sy = 1f
        out.sz = 1f
    } else {
        out.sx = abs(member.scale.x)
        out.sy = abs(member.scale.y)
        out.sz = abs(member.scale.z)
    }
    return true
}

internal fun SharedAvatarPoseCoordinator.resolveSeatedMotion(
    avatar: SimObject,
    raw: AvatarMotionPose,
    activeAnimIds: List<UUID>,
): AvatarMotionPose {
    if (avatar.parentId == 0L) return raw
    return when (raw) {
        AvatarMotionPose.SIT -> {
            if (AvatarAnimations.classifyBuiltInOrNull(activeAnimIds, 0f) == AvatarMotionPose.SIT) {
                AvatarMotionPose.SIT
            } else {
                val hasCustomAnim = activeAnimIds.any {
                    (it.mostSignificantBits != 0L || it.leastSignificantBits != 0L) && !BundledAnims.contains(it)
                }
                if (hasCustomAnim) AvatarMotionPose.STAND else AvatarMotionPose.SIT
            }
        }

        AvatarMotionPose.STAND, AvatarMotionPose.WALK, AvatarMotionPose.RUN -> {
            val hasCustomAnim = activeAnimIds.any {
                (it.mostSignificantBits != 0L || it.leastSignificantBits != 0L) && !BundledAnims.contains(it)
            }
            if (hasCustomAnim) AvatarMotionPose.STAND else AvatarMotionPose.SIT
        }

        else -> raw
    }
}

/**
 * Resolve effective bone rotation and position overrides with strict precedence:
 * 1. Active Poser Studio edits ([avatarPoserOverrides] / [avatarPoserPositionOverrides], plus
 *    legacy [selfPoserOverrides] / [selfPoserPositionOverrides] on self) win per bone.
 * 2. Live camera facial tracking ([selfLiveFaceOverrides]) takes priority over voice lip-sync on self.
 * 3. Voice lip-sync ([voiceOverride]) drives self when camera tracking is idle/paused, and drives
 *    nearby visible in-range speakers directly on any bone not overridden by Poser Studio.
 */
internal fun SharedAvatarPoseCoordinator.resolveEffectiveBoneOverrides(
    avatarId: UUID?,
    isSelf: Boolean,
    voiceOverride: LiveFacialOverride?,
): Pair<Map<String, Quat>, Map<String, Vec3>> {
    // Self's legacy pose stream is authoritative (timeline, mocap and capture).
    // A mirrored per-avatar entry must never resurrect an old self bone.
    val poserRot = if (isSelf) selfPoserOverrides else avatarId?.let { avatarPoserOverrides[it] }.orEmpty()
    val poserPos = if (isSelf) selfPoserPositionOverrides else avatarId?.let { avatarPoserPositionOverrides[it] }.orEmpty()
    val activeLiveLayer = if (isSelf) {
        val liveFace = selfLiveFaceOverrides
        if (!liveFace.isEmpty) liveFace else (voiceOverride ?: LiveFacialOverride.EMPTY)
    } else {
        voiceOverride ?: LiveFacialOverride.EMPTY
    }
    if (activeLiveLayer.isEmpty) {
        return if (poserRot.isEmpty() && poserPos.isEmpty()) {
            SharedAvatarPoseCoordinator.EMPTY_ROT_OVERRIDES to SharedAvatarPoseCoordinator.EMPTY_POS_OVERRIDES
        } else {
            poserRot to poserPos
        }
    }
    if (poserRot.isEmpty() && poserPos.isEmpty()) {
        return activeLiveLayer.rotations to activeLiveLayer.positions
    }
    val mergedRot = if (activeLiveLayer.rotations.isEmpty()) {
        poserRot
    } else if (poserRot.isEmpty()) {
        activeLiveLayer.rotations
    } else {
        HashMap<String, Quat>(activeLiveLayer.rotations.size + poserRot.size).apply {
            putAll(activeLiveLayer.rotations)
            putAll(poserRot)
        }
    }
    val mergedPos = if (activeLiveLayer.positions.isEmpty()) {
        poserPos
    } else if (poserPos.isEmpty()) {
        activeLiveLayer.positions
    } else {
        HashMap<String, Vec3>(activeLiveLayer.positions.size + poserPos.size).apply {
            putAll(activeLiveLayer.positions)
            putAll(poserPos)
        }
    }
    return mergedRot to mergedPos
}

private const val FNV_OFFSET_BASIS = -3750763034362895579L
private const val FNV_PRIME = 1099511628211L

private fun mixInt(h: Long, v: Int): Long = (h xor (v.toLong() and 0xffffffffL)) * FNV_PRIME

private fun mixLong(h: Long, v: Long): Long = (h xor v) * FNV_PRIME

private fun mixFloat(h: Long, v: Float): Long = mixInt(h, if (v == 0f) 0 else v.toBits())

private fun mixVec3(h: Long, v: Vec3): Long = mixFloat(mixFloat(mixFloat(h, v.x), v.y), v.z)

private fun mixQuat(h: Long, q: Quat): Long = mixFloat(mixFloat(mixFloat(mixFloat(h, q.x), q.y), q.z), q.w)

/**
 * Compute a 64-bit input signature for [attachmentWorldTransformInto] covering the owner
 * avatar's interpolated world transform, [ownerPoseRevision], [attachRoot.attachmentPoint],
 * attachment local transform, and (for linkset child prims) all ancestor transforms up to
 * [attachRoot]. Returns [SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE] when a child prim's parent
 * chain is broken or exceeds 8 hops.
 */
internal fun attachmentTransformSignatureImpl(
    avatar: SimObject,
    avatarWorldPos: Vec3,
    avatarWorldRot: Quat,
    ownerPoseRevision: Long,
    attachRoot: SimObject,
    member: SimObject,
    scene: SceneStore,
    isRigged: Boolean,
    isAnimesh: Boolean = false,
    nowNanos: Long = scene.currentTimeNanos(),
): Long {
    var h = FNV_OFFSET_BASIS
    h = mixInt(h, (if (isRigged) 1 else 0) or (if (isAnimesh) 2 else 0))
    h = mixVec3(h, avatarWorldPos)
    h = mixQuat(h, avatarWorldRot)
    if (isRigged && !isAnimesh) {
        h = h xor (h ushr 33)
        return if (h == SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE) {
            SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE + 1L
        } else {
            h
        }
    }
    h = mixLong(h, ownerPoseRevision)
    if (ownerPoseRevision < 0L) {
        h = mixFloat(h, avatar.scale.z)
    }
    h = mixLong(h, attachRoot.localId)
    h = mixInt(h, attachRoot.attachmentPoint)
    var hasActiveKinematics = false
    if (isAnimesh || member.localId == attachRoot.localId) {
        h = mixVec3(h, attachRoot.position)
        h = mixQuat(h, attachRoot.rotation)
        h = mixVec3(h, attachRoot.angularVelocity)
        if (scene.hasActiveRelativeKinematics(attachRoot, attachRoot)) {
            h = mixLong(h, attachRoot.motionTimestampNanos)
            hasActiveKinematics = true
        }
    } else {
        var cur = member
        var depth = 0
        while (true) {
            h = mixLong(h, cur.localId)
            h = mixVec3(h, cur.position)
            h = mixQuat(h, cur.rotation)
            h = mixVec3(h, cur.angularVelocity)
            if (scene.hasActiveRelativeKinematics(cur, cur)) {
                h = mixLong(h, cur.motionTimestampNanos)
                hasActiveKinematics = true
            }
            if (cur.localId == attachRoot.localId) break
            val p = scene.get(cur.parentId) ?: return SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
            cur = p
            if (++depth > 8) return SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
        }
    }
    if (hasActiveKinematics) {
        h = mixLong(h, nowNanos)
    }
    if (!isAnimesh) {
        h = mixVec3(h, member.scale)
    }
    h = h xor (h ushr 33)
    return if (h == SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE) {
        SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE + 1L
    } else {
        h
    }
}

/**
 * Build a [SharedAvatarPoseCoordinator.RiggedSkinCandidate] for [localId] using [scene.get] to resolve its attachment point
 * and `fullId`, falling back to `Int.MAX_VALUE` / `localId` when either is unavailable.
 */
internal fun createRiggedSkinCandidateImpl(
    scene: SceneStore,
    localId: Long,
    skin: LlMesh.MeshSkin,
): SharedAvatarPoseCoordinator.RiggedSkinCandidate {
    val obj = scene.get(localId)
    val resolvedAttachmentPoint = obj?.let {
        it.attachmentPoint.takeIf { pt -> pt > 0 }
            ?: scene.attachmentRoot(it)?.attachmentPoint?.takeIf { pt -> pt > 0 }
    } ?: Int.MAX_VALUE
    return SharedAvatarPoseCoordinator.RiggedSkinCandidate(
        localId = localId,
        attachmentPoint = resolvedAttachmentPoint,
        fullId = obj?.fullId,
        skin = skin,
    )
}

/**
 * Deterministically sort each owner's [SharedAvatarPoseCoordinator.RiggedSkinCandidate] list by `(attachmentPoint, fullId ?: localId)`
 * and project to `List<LlMesh.MeshSkin>` for [updateJointOverrides].
 */
internal fun sortRiggedSkinsImpl(
    grouped: Map<Long, List<SharedAvatarPoseCoordinator.RiggedSkinCandidate>>,
): Map<Long, List<LlMesh.MeshSkin>> {
    if (grouped.isEmpty()) return emptyMap()
    val out = HashMap<Long, List<LlMesh.MeshSkin>>(grouped.size)
    for ((ownerId, candidates) in grouped) {
        out[ownerId] = if (candidates.size <= 1) {
            candidates.map { it.skin }
        } else {
            candidates.sorted().map { it.skin }
        }
    }
    return out
}

internal fun conservativeBoundingSphereRadiusImpl(
    cx: Float,
    cy: Float,
    cz: Float,
    hx: Float,
    hy: Float,
    hz: Float,
): Float {
    if (!cx.isFinite() || !cy.isFinite() || !cz.isFinite() || !hx.isFinite() || !hy.isFinite() || !hz.isFinite()) return 0f
    val radius = sqrt(cx * cx + cy * cy + cz * cz) + sqrt(hx * hx + hy * hy + hz * hz)
    return if (radius.isFinite() && radius > 0f) radius else 0f
}

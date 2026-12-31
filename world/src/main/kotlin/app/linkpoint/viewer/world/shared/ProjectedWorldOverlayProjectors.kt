package app.linkpoint.viewer.world.shared

import app.linkpoint.core.LookAtTargetState
import app.linkpoint.core.PointAtTargetState
import app.linkpoint.core.model.OverheadChatBuffer
import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.net.PointAtTargetType
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.viewer.world.WorldHostBridge
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

private const val SELF_POINTAT_BEAM_COLOR_ARGB: Int = 0xFF4CD7F6.toInt()
private val ZERO_UUID: UUID = UUID(0L, 0L)
private val LOOKAT_PALETTE_ARGB: IntArray = intArrayOf(
    0xFF57F1DB.toInt(), // Primary cyan (matches Stitch mockup)
    0xFFFFB95F.toInt(), // Secondary amber (matches Stitch mockup)
    0xFF8BE7FF.toInt(), // Tertiary sky
    0xFFC4B5FD.toInt(), // Soft violet
    0xFFFDA4AF.toInt(), // Coral rose
    0xFFBEF264.toInt(), // Lime accent
)
private const val SCRIPT_ERROR_Z_OFFSET: Float = 0.40f
private const val MAX_CHAT_FADE_WINDOW_MS: Long = 2_000L
private const val MAX_OBJECT_HALF_HEIGHT: Float = 4.0f
private const val MAX_HOVER_LINES: Int = 8
private const val MAX_HOVER_CHARS: Int = 256
private const val NDC_MARGIN: Float = 1.05f

internal data class ObjectLabelAnchor(
    val worldPos: Vec3,
    val halfHeight: Float,
)

internal data class ActiveChatBubble(
    val text: String,
    val alpha: Float,
    val chatType: Int,
)

internal fun WorldLabelProjector.projectScriptErrorBadgesImpl(
    scene: SceneStore,
    groups: List<ScriptDebugObjectGroup>,
    selfAvatarId: UUID?,
    pose: CameraPose,
    fovDegrees: Float,
    nearPlane: Float,
    farPlane: Float,
    selfLocalId: Long?,
    width: Int,
    height: Int,
    nowNanos: Long,
    derenderedIds: Set<UUID>,
    maxBadges: Int,
    maxDistanceMeters: Float,
    viewportOffsetX: Int,
    viewportWidth: Int,
    avatarPoseProvider: (Long) -> AvatarPose?,
    hideSelfAttachments: Boolean,
    hideSelfHeadOnly: Boolean,
    mouselookSelfVisibility: MouselookSelfVisibilitySnapshot?,
    isRiggedProvider: (SimObject) -> Boolean,
    riggedHalfExtentsProvider: (SimObject) -> Vec3?,
    maxAvatarDistanceMeters: Float?,
    isolatedLocalId: Long?,
    avatarVisibilityFilter: AvatarVisibilityFilter?,
): List<ProjectedScriptErrorBadge> {
    if (groups.isEmpty()) return emptyList()
    val vpWidth = viewportWidth.coerceAtMost(width - viewportOffsetX).coerceAtLeast(0)
    if (width <= 0 || height <= 0 || vpWidth <= 0 || maxBadges <= 0) return emptyList()

    val fwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
    val right = fwd.cross(pose.up).normalized(1e-6f, Vec3(0f, 1f, 0f))
    val camUp = right.cross(fwd).normalized(1e-6f, Vec3(0f, 0f, 1f))
    val tanHalfFov = tan(Math.toRadians((fovDegrees * 0.5).coerceIn(5.0, 85.0))).toFloat()
    val safeAspect = (vpWidth.toFloat() / height.coerceAtLeast(1).toFloat()).coerceAtLeast(0.2f)
    val maxDistSq = maxDistanceMeters * maxDistanceMeters
    val visibilityFilter = avatarVisibilityFilter ?: AvatarVisibilityFilter(
        renderFriendsOnly = false,
        friendAvatarIds = emptySet(),
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        selfLocalId = selfLocalId,
        ownAvatarId = selfAvatarId,
    )
    val effectiveFar = minOf(farPlane, maxDistanceMeters + 8f)

    val candidates = ArrayList<ProjectedScriptErrorBadge>(groups.size.coerceAtMost(maxBadges))
    for (group in groups) {
        val errorCount = group.errorCount
        if (errorCount <= 0) continue
        val obj = scene.findByFullId(group.objectId) ?: continue
        if (obj.isAvatar) continue
        if (obj.localId == selfLocalId) continue
        if (AssetBlacklistStore.isObjectDerendered(obj, scene, derenderedIds, selfAvatarId)) continue
        val attachRoot = scene.attachmentRoot(obj)
        if (attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue

        val resolved = resolveObjectLabelAnchor(
            obj = obj,
            attachRoot = attachRoot,
            scene = scene,
            selfLocalId = selfLocalId,
            selfAvatarId = selfAvatarId,
            nowNanos = nowNanos,
            avatarPoseProvider = avatarPoseProvider,
            hideSelfAttachments = hideSelfAttachments,
            hideSelfHeadOnly = hideSelfHeadOnly,
            mouselookSelfVisibility = mouselookSelfVisibility,
            isRiggedProvider = isRiggedProvider,
            riggedHalfExtentsProvider = riggedHalfExtentsProvider,
            eye = pose.eye,
            visibilityFilter = visibilityFilter,
        ) ?: continue
        val worldPos = resolved.worldPos

        val dx = worldPos.x - pose.eye.x
        val dy = worldPos.y - pose.eye.y
        val dz = worldPos.z - pose.eye.z
        val distSq = dx * dx + dy * dy + dz * dz
        if (distSq > maxDistSq) continue

        val anchor = Vec3(
            worldPos.x,
            worldPos.y,
            worldPos.z + resolved.halfHeight + SCRIPT_ERROR_Z_OFFSET,
        )
        val projected = projectPointWithBasis(
            worldPoint = anchor,
            eye = pose.eye,
            fwd = fwd,
            right = right,
            camUp = camUp,
            tanHalfFov = tanHalfFov,
            safeAspect = safeAspect,
            nearPlane = nearPlane,
            farPlane = effectiveFar,
            viewportOffsetX = viewportOffsetX,
            vpWidth = vpWidth,
            height = height,
        ) ?: continue

        candidates += ProjectedScriptErrorBadge(
            objectId = group.objectId,
            objectName = group.objectName,
            errorCount = errorCount,
            screenX = projected.x,
            screenY = projected.y,
            distanceMeters = sqrt(distSq),
        )
    }

    if (candidates.size <= 1) return candidates
    candidates.sortBy { it.distanceMeters }
    return if (candidates.size > maxBadges) {
        ArrayList(candidates.subList(0, maxBadges))
    } else {
        candidates
    }
}

internal fun WorldLabelProjector.resolveObjectLabelAnchor(
    obj: SimObject,
    attachRoot: SimObject?,
    scene: SceneStore,
    selfLocalId: Long?,
    selfAvatarId: UUID?,
    nowNanos: Long,
    avatarPoseProvider: (Long) -> AvatarPose?,
    hideSelfAttachments: Boolean,
    hideSelfHeadOnly: Boolean,
    mouselookSelfVisibility: MouselookSelfVisibilitySnapshot?,
    isRiggedProvider: (SimObject) -> Boolean,
    riggedHalfExtentsProvider: (SimObject) -> Vec3?,
    eye: Vec3,
    visibilityFilter: AvatarVisibilityFilter,
): ObjectLabelAnchor? {
    val animeshRoot = scene.animeshRoot(obj)
    if (attachRoot != null) {
        val ownerAv = scene.get(attachRoot.parentId)?.takeIf { it.isAvatar }
        if (ownerAv != null) {
            val isSelfOwner = visibilityFilter.isSelfAvatar(ownerAv) ||
                (selfLocalId != null && ownerAv.localId == selfLocalId) ||
                (selfAvatarId != null && ownerAv.fullId == selfAvatarId)
            if (shouldHideSelfAttachmentLabel(
                    isSelfOwner = isSelfOwner,
                    attachmentPoint = attachRoot.attachmentPoint,
                    attachRootLocalId = attachRoot.localId,
                    hideSelfAttachments = hideSelfAttachments,
                    hideSelfHeadOnly = hideSelfHeadOnly,
                    mouselookSelfVisibility = mouselookSelfVisibility,
                )
            ) {
                return null
            }
            if (!visibilityFilter.isWornAttachmentVisible(
                    objLocalId = obj.localId,
                    attachRootLocalId = attachRoot.localId,
                    attachmentPoint = attachRoot.attachmentPoint,
                    ownerAvatar = ownerAv,
                    ownerDistanceSq = null,
                )
            ) {
                return null
            }
            val (avPos, avRot) = scene.interpolatedWorldTransform(ownerAv, nowNanos) ?: return null
            if (visibilityFilter.hasMaxAvatarDistance) {
                val avDx = avPos.x - eye.x
                val avDy = avPos.y - eye.y
                val avDz = avPos.z - eye.z
                if (!visibilityFilter.isWornAttachmentVisible(
                        objLocalId = obj.localId,
                        attachRootLocalId = attachRoot.localId,
                        attachmentPoint = attachRoot.attachmentPoint,
                        ownerAvatar = ownerAv,
                        ownerDistanceSq = avDx * avDx + avDy * avDy + avDz * avDz,
                    )
                ) {
                    return null
                }
            }
            val isRigged = isRiggedProvider(obj)
            if (isRigged && animeshRoot == null) {
                val halfHeight = (
                    riggedHalfExtentsProvider(obj)?.z?.takeIf { it.isFinite() }
                        ?: (ownerAv.scale.z * 0.5f)
                    ).coerceIn(0.1f, MAX_OBJECT_HALF_HEIGHT)
                return ObjectLabelAnchor(worldPos = avPos, halfHeight = halfHeight)
            }
            val ownerPose = avatarPoseProvider(ownerAv.localId) ?: AvatarRig.computePose(ownerAv.scale.z)
            val (bonePos, boneRot) = ownerPose.attachmentTransform(attachRoot.attachmentPoint)
            val relPos = if ((isRigged && animeshRoot != null) || obj.localId == attachRoot.localId) {
                attachRoot.position
            } else {
                scene.relativeTransform(obj, attachRoot)?.first ?: return null
            }
            val worldPos = avPos + avRot.rotate(bonePos + boneRot.rotate(relPos))
            val halfHeight = (
                (if (isRigged && animeshRoot != null) riggedHalfExtentsProvider(obj)?.z?.takeIf { it.isFinite() } else null)
                    ?: (obj.scale.z * 0.5f)
                ).coerceIn(0.1f, MAX_OBJECT_HALF_HEIGHT)
            return ObjectLabelAnchor(worldPos = worldPos, halfHeight = halfHeight)
        }
        val worldPos = scene.interpolatedWorldTransform(obj, nowNanos)?.first ?: return null
        val halfHeight = (obj.scale.z * 0.5f).coerceIn(0.1f, MAX_OBJECT_HALF_HEIGHT)
        return ObjectLabelAnchor(worldPos = worldPos, halfHeight = halfHeight)
    }

    val isRiggedAnimesh = animeshRoot != null && isRiggedProvider(obj)
    val anchorTarget = if (isRiggedAnimesh) animeshRoot else obj
    val worldPos = scene.interpolatedWorldTransform(anchorTarget, nowNanos)?.first ?: return null
    val halfHeight = (
        (if (isRiggedAnimesh) riggedHalfExtentsProvider(obj)?.z?.takeIf { it.isFinite() } else null)
            ?: (obj.scale.z * 0.5f)
        ).coerceIn(0.1f, MAX_OBJECT_HALF_HEIGHT)
    return ObjectLabelAnchor(worldPos = worldPos, halfHeight = halfHeight)
}

internal fun WorldLabelProjector.shouldHideSelfAttachmentLabel(
    isSelfOwner: Boolean,
    attachmentPoint: Int,
    attachRootLocalId: Long,
    hideSelfAttachments: Boolean,
    hideSelfHeadOnly: Boolean,
    mouselookSelfVisibility: MouselookSelfVisibilitySnapshot?,
): Boolean {
    if (!isSelfOwner) return false
    if (mouselookSelfVisibility != null) {
        return mouselookSelfVisibility.shouldHideSelfAttachment(
            attachmentPoint = attachmentPoint,
            attachRootLocalId = attachRootLocalId,
        )
    }
    return if (hideSelfHeadOnly) {
        AttachmentPoint.isHeadRegion(attachmentPoint)
    } else {
        hideSelfAttachments
    }
}

internal fun WorldLabelProjector.scriptErrorBadgesChangedImpl(
    previous: List<ProjectedScriptErrorBadge>,
    next: List<ProjectedScriptErrorBadge>,
    positionChangeThresholdPx: Float,
): Boolean {
    if (previous.size != next.size) return true
    val thresholdPx = positionChangeThresholdPx.coerceAtLeast(0f)
    for (i in previous.indices) {
        val a = previous[i]
        val b = next[i]
        if (a.objectId != b.objectId || a.errorCount != b.errorCount || a.objectName != b.objectName) {
            return true
        }
        if (abs(a.screenX - b.screenX) >= thresholdPx ||
            abs(a.screenY - b.screenY) >= thresholdPx
        ) {
            return true
        }
    }
    return false
}

internal fun WorldLabelProjector.projectLookAtCrosshairsImpl(
    scene: SceneStore,
    targets: List<LookAtTargetState>,
    selfAvatarId: UUID?,
    regionHandle: Long,
    knownNameProvider: (UUID) -> String?,
    pose: CameraPose,
    fovDegrees: Float,
    nearPlane: Float,
    farPlane: Float,
    width: Int,
    height: Int,
    showNames: Boolean,
    allowAvatarNames: Boolean,
    hideOwnCrosshair: Boolean,
    showTargetLines: Boolean,
    nowNanos: Long,
    maxCrosshairs: Int,
    maxDistanceMeters: Float,
    viewportOffsetX: Int,
    viewportWidth: Int,
    selfLocalId: Long?,
    maxAvatarDistanceMeters: Float?,
    isolatedLocalId: Long?,
    avatarVisibilityFilter: AvatarVisibilityFilter?,
): List<ProjectedLookAtCrosshair> {
    if (targets.isEmpty() || maxCrosshairs <= 0) return emptyList()
    val vpWidth = viewportWidth.coerceAtMost(width - viewportOffsetX).coerceAtLeast(0)
    if (width <= 0 || height <= 0 || vpWidth <= 0) return emptyList()

    val fwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
    val right = fwd.cross(pose.up).normalized(1e-6f, Vec3(0f, 1f, 0f))
    val camUp = right.cross(fwd).normalized(1e-6f, Vec3(0f, 0f, 1f))
    val tanHalfFov = tan(Math.toRadians((fovDegrees * 0.5).coerceIn(5.0, 85.0))).toFloat()
    val safeAspect = (vpWidth.toFloat() / height.coerceAtLeast(1).toFloat()).coerceAtLeast(0.2f)
    val maxDistSq = maxDistanceMeters * maxDistanceMeters
    val visibilityFilter = avatarVisibilityFilter ?: AvatarVisibilityFilter(
        renderFriendsOnly = false,
        friendAvatarIds = emptySet(),
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        selfLocalId = selfLocalId,
        ownAvatarId = selfAvatarId,
    )
    val effectiveFar = minOf(farPlane, maxDistanceMeters + 8f)
    val regionOriginX = if (regionHandle != 0L) ((regionHandle ushr 32) and 0xFFFFFFFFL).toDouble() else 0.0
    val regionOriginY = if (regionHandle != 0L) (regionHandle and 0xFFFFFFFFL).toDouble() else 0.0
    val includeNames = showNames && allowAvatarNames

    val candidates = ArrayList<ProjectedLookAtCrosshair>(targets.size.coerceAtMost(maxCrosshairs))
    for (target in targets) {
        val sourceAv = scene.findByFullId(target.sourceId)
        val isSelf = visibilityFilter.isSelfAvatar(sourceAv?.localId, target.sourceId)
        if (isSelf && hideOwnCrosshair) continue
        if (visibilityFilter.isHiddenByFriendsOnly(sourceAv?.localId, target.sourceId)) continue

        val worldPoint = if (target.targetId != ZERO_UUID) {
            val targetObj = scene.findByFullId(target.targetId) ?: continue
            val (objPos, objRot) = scene.interpolatedWorldTransform(targetObj, nowNanos) ?: continue
            val offset = Vec3(
                target.targetOffsetX.toFloat(),
                target.targetOffsetY.toFloat(),
                target.targetOffsetZ.toFloat(),
            )
            objPos + objRot.rotate(offset)
        } else {
            val lx = (target.targetOffsetX - regionOriginX).toFloat()
            val ly = (target.targetOffsetY - regionOriginY).toFloat()
            val lz = target.targetOffsetZ.toFloat()
            if (!lx.isFinite() || !ly.isFinite() || !lz.isFinite()) continue
            Vec3(lx, ly, lz)
        }

        val dx = worldPoint.x - pose.eye.x
        val dy = worldPoint.y - pose.eye.y
        val dz = worldPoint.z - pose.eye.z
        val distSq = dx * dx + dy * dy + dz * dz
        if (distSq > maxDistSq) continue

        val sourceWt = if (sourceAv != null && (visibilityFilter.hasMaxAvatarDistance || showTargetLines)) {
            scene.interpolatedWorldTransform(sourceAv, nowNanos)
        } else {
            null
        }
        if (!visibilityFilter.isSourceAvatarOverlayVisible(
                sourceId = target.sourceId,
                sourceAvatar = sourceAv,
                sourceWorldPos = sourceWt?.first,
                targetWorldPos = worldPoint,
                eye = pose.eye,
            )
        ) {
            continue
        }

        val projected = projectPointWithBasis(
            worldPoint = worldPoint,
            eye = pose.eye,
            fwd = fwd,
            right = right,
            camUp = camUp,
            tanHalfFov = tanHalfFov,
            safeAspect = safeAspect,
            nearPlane = nearPlane,
            farPlane = effectiveFar,
            viewportOffsetX = viewportOffsetX,
            vpWidth = vpWidth,
            height = height,
        ) ?: continue

        var sourceScreenX: Float? = null
        var sourceScreenY: Float? = null
        if (showTargetLines && sourceAv != null && sourceWt != null) {
            val avatarHeight = sourceAv.scale.z.coerceIn(0.6f, 4.0f)
            val hoverZ = VisualParams.effectiveHoverHeightZ(scene.avatarAppearance(sourceAv.fullId))
            val eyeAnchor = Vec3(
                sourceWt.first.x,
                sourceWt.first.y,
                sourceWt.first.z + hoverZ + avatarHeight * 0.4f,
            )
            val srcProjected = projectPointWithBasis(
                worldPoint = eyeAnchor,
                eye = pose.eye,
                fwd = fwd,
                right = right,
                camUp = camUp,
                tanHalfFov = tanHalfFov,
                safeAspect = safeAspect,
                nearPlane = nearPlane,
                farPlane = effectiveFar,
                viewportOffsetX = viewportOffsetX,
                vpWidth = vpWidth,
                height = height,
            )
            if (srcProjected != null) {
                sourceScreenX = srcProjected.x
                sourceScreenY = srcProjected.y
            }
        }

        val resolvedName = if (includeNames) {
            knownNameProvider(target.sourceId)?.trim()?.takeIf { it.isNotEmpty() } ?: "Resident"
        } else {
            null
        }

        candidates += ProjectedLookAtCrosshair(
            sourceId = target.sourceId,
            displayName = resolvedName,
            colorArgb = resolveLookAtColorArgb(target.sourceId, target.colorArgb),
            screenX = projected.x,
            screenY = projected.y,
            sourceScreenX = sourceScreenX,
            sourceScreenY = sourceScreenY,
            distanceMeters = sqrt(distSq),
            isSelf = isSelf,
        )
    }

    if (candidates.size <= 1) return candidates
    candidates.sortBy { it.distanceMeters }
    return if (candidates.size > maxCrosshairs) {
        ArrayList(candidates.subList(0, maxCrosshairs))
    } else {
        candidates
    }
}

internal fun WorldLabelProjector.lookAtCrosshairsChangedImpl(
    previous: List<ProjectedLookAtCrosshair>,
    next: List<ProjectedLookAtCrosshair>,
): Boolean {
    if (previous.size != next.size) return true
    for (i in previous.indices) {
        val a = previous[i]
        val b = next[i]
        if (a.sourceId != b.sourceId ||
            a.displayName != b.displayName ||
            a.colorArgb != b.colorArgb ||
            a.isSelf != b.isSelf
        ) {
            return true
        }
        if (abs(a.screenX - b.screenX) >= WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX ||
            abs(a.screenY - b.screenY) >= WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX
        ) {
            return true
        }
        val aSrcX = a.sourceScreenX
        val aSrcY = a.sourceScreenY
        val bSrcX = b.sourceScreenX
        val bSrcY = b.sourceScreenY
        val aHasSrc = aSrcX != null && aSrcY != null
        val bHasSrc = bSrcX != null && bSrcY != null
        if (aHasSrc != bHasSrc) return true
        if (aSrcX != null && aSrcY != null && bSrcX != null && bSrcY != null) {
            if (abs(aSrcX - bSrcX) >= WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX ||
                abs(aSrcY - bSrcY) >= WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX
            ) {
                return true
            }
        }
    }
    return false
}

internal fun WorldLabelProjector.resolveLookAtColorArgbImpl(
    sourceId: UUID,
    packetColorArgb: Int,
): Int {
    val alpha = (packetColorArgb ushr 24) and 0xFF
    val rgb = packetColorArgb and 0x00FFFFFF
    if (alpha >= 0x80 && rgb != 0x00FFFFFF && rgb != 0x00000000) {
        return (0xFF shl 24) or rgb
    }
    val idx = ((sourceId.leastSignificantBits xor sourceId.mostSignificantBits).toInt() and Int.MAX_VALUE) % LOOKAT_PALETTE_ARGB.size
    return LOOKAT_PALETTE_ARGB[idx]
}

internal fun WorldLabelProjector.projectPointAtBeamsImpl(
    scene: SceneStore,
    targets: List<PointAtTargetState>,
    selfAvatarId: UUID?,
    regionHandle: Long,
    pose: CameraPose,
    fovDegrees: Float,
    nearPlane: Float,
    farPlane: Float,
    width: Int,
    height: Int,
    nowNanos: Long,
    maxBeams: Int,
    maxDistanceMeters: Float,
    viewportOffsetX: Int,
    viewportWidth: Int,
    selfLocalId: Long?,
    maxAvatarDistanceMeters: Float?,
    isolatedLocalId: Long?,
    avatarVisibilityFilter: AvatarVisibilityFilter?,
): List<ProjectedPointAtBeam> {
    if (targets.isEmpty() || maxBeams <= 0) return emptyList()
    val vpWidth = viewportWidth.coerceAtMost(width - viewportOffsetX).coerceAtLeast(0)
    if (width <= 0 || height <= 0 || vpWidth <= 0) return emptyList()

    val fwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
    val right = fwd.cross(pose.up).normalized(1e-6f, Vec3(0f, 1f, 0f))
    val camUp = right.cross(fwd).normalized(1e-6f, Vec3(0f, 0f, 1f))
    val tanHalfFov = tan(Math.toRadians((fovDegrees * 0.5).coerceIn(5.0, 85.0))).toFloat()
    val safeAspect = (vpWidth.toFloat() / height.coerceAtLeast(1).toFloat()).coerceAtLeast(0.2f)
    val maxDistSq = maxDistanceMeters * maxDistanceMeters
    val visibilityFilter = avatarVisibilityFilter ?: AvatarVisibilityFilter(
        renderFriendsOnly = false,
        friendAvatarIds = emptySet(),
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        selfLocalId = selfLocalId,
        ownAvatarId = selfAvatarId,
    )
    val effectiveFar = minOf(farPlane, maxDistanceMeters + 8f)
    val regionOriginX = if (regionHandle != 0L) ((regionHandle ushr 32) and 0xFFFFFFFFL).toDouble() else 0.0
    val regionOriginY = if (regionHandle != 0L) (regionHandle and 0xFFFFFFFFL).toDouble() else 0.0

    val candidates = ArrayList<ProjectedPointAtBeam>(targets.size.coerceAtMost(maxBeams))
    for (target in targets) {
        if (target.pointAtType == PointAtTargetType.CLEAR || target.pointAtType == PointAtTargetType.NONE) continue
        val sourceAv = scene.findByFullId(target.sourceId)
        val isSelf = visibilityFilter.isSelfAvatar(sourceAv?.localId, target.sourceId)
        if (visibilityFilter.isHiddenByFriendsOnly(sourceAv?.localId, target.sourceId)) continue

        val targetWorld = if (target.targetId != ZERO_UUID) {
            val targetObj = scene.findByFullId(target.targetId) ?: continue
            val (objPos, objRot) = scene.interpolatedWorldTransform(targetObj, nowNanos) ?: continue
            val offset = Vec3(
                target.targetOffsetX.toFloat(),
                target.targetOffsetY.toFloat(),
                target.targetOffsetZ.toFloat(),
            )
            objPos + objRot.rotate(offset)
        } else {
            val lx = (target.targetOffsetX - regionOriginX).toFloat()
            val ly = (target.targetOffsetY - regionOriginY).toFloat()
            val lz = target.targetOffsetZ.toFloat()
            if (!lx.isFinite() || !ly.isFinite() || !lz.isFinite()) continue
            Vec3(lx, ly, lz)
        }

        val dx = targetWorld.x - pose.eye.x
        val dy = targetWorld.y - pose.eye.y
        val dz = targetWorld.z - pose.eye.z
        val distSq = dx * dx + dy * dy + dz * dz
        if (distSq > maxDistSq) continue

        val sourceWt = if (sourceAv != null) scene.interpolatedWorldTransform(sourceAv, nowNanos) else null
        if (!visibilityFilter.isSourceAvatarOverlayVisible(
                sourceId = target.sourceId,
                sourceAvatar = sourceAv,
                sourceWorldPos = sourceWt?.first,
                targetWorldPos = targetWorld,
                eye = pose.eye,
            )
        ) {
            continue
        }

        val targetProjected = projectPointWithBasis(
            worldPoint = targetWorld,
            eye = pose.eye,
            fwd = fwd,
            right = right,
            camUp = camUp,
            tanHalfFov = tanHalfFov,
            safeAspect = safeAspect,
            nearPlane = nearPlane,
            farPlane = effectiveFar,
            viewportOffsetX = viewportOffsetX,
            vpWidth = vpWidth,
            height = height,
        ) ?: continue

        var sourceScreenX: Float? = null
        var sourceScreenY: Float? = null
        if (sourceAv != null && sourceWt != null) {
            val avatarHeight = sourceAv.scale.z.coerceIn(0.6f, 4.0f)
            val hoverZ = VisualParams.effectiveHoverHeightZ(scene.avatarAppearance(sourceAv.fullId))
            val handAnchor = Vec3(
                sourceWt.first.x,
                sourceWt.first.y,
                sourceWt.first.z + hoverZ + avatarHeight * 0.15f,
            )
            val srcProjected = projectPointWithBasis(
                worldPoint = handAnchor,
                eye = pose.eye,
                fwd = fwd,
                right = right,
                camUp = camUp,
                tanHalfFov = tanHalfFov,
                safeAspect = safeAspect,
                nearPlane = nearPlane,
                farPlane = effectiveFar,
                viewportOffsetX = viewportOffsetX,
                vpWidth = vpWidth,
                height = height,
            )
            if (srcProjected != null) {
                sourceScreenX = srcProjected.x
                sourceScreenY = srcProjected.y
            }
        }
        if (sourceScreenX == null || sourceScreenY == null) {
            if (isSelf) {
                sourceScreenX = viewportOffsetX + vpWidth * 0.5f
                sourceScreenY = height * 0.92f
            } else {
                continue
            }
        }

        val resolvedColor = if (isSelf && (target.colorArgb and 0x00FFFFFF) == 0x00FFFFFF) {
            SELF_POINTAT_BEAM_COLOR_ARGB
        } else {
            resolveLookAtColorArgb(target.sourceId, target.colorArgb)
        }

        candidates += ProjectedPointAtBeam(
            sourceId = target.sourceId,
            targetId = target.targetId,
            colorArgb = resolvedColor,
            sourceScreenX = sourceScreenX,
            sourceScreenY = sourceScreenY,
            targetScreenX = targetProjected.x,
            targetScreenY = targetProjected.y,
            distanceMeters = sqrt(distSq),
            pointAtType = target.pointAtType,
            isSelf = isSelf,
        )
    }

    if (candidates.size <= 1) return candidates
    candidates.sortBy { it.distanceMeters }
    return if (candidates.size > maxBeams) {
        ArrayList(candidates.subList(0, maxBeams))
    } else {
        candidates
    }
}

internal fun WorldLabelProjector.pointAtBeamsChangedImpl(
    previous: List<ProjectedPointAtBeam>,
    next: List<ProjectedPointAtBeam>,
): Boolean {
    if (previous.size != next.size) return true
    for (i in previous.indices) {
        val a = previous[i]
        val b = next[i]
        if (a.sourceId != b.sourceId ||
            a.targetId != b.targetId ||
            a.colorArgb != b.colorArgb ||
            a.pointAtType != b.pointAtType ||
            a.isSelf != b.isSelf
        ) {
            return true
        }
        if (abs(a.sourceScreenX - b.sourceScreenX) >= WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX ||
            abs(a.sourceScreenY - b.sourceScreenY) >= WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX ||
            abs(a.targetScreenX - b.targetScreenX) >= WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX ||
            abs(a.targetScreenY - b.targetScreenY) >= WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX
        ) {
            return true
        }
    }
    return false
}

internal fun WorldLabelProjector.computeChatBubbleAlphaImpl(
    ageMs: Long,
    durationMs: Long,
): Float {
    if (durationMs <= 0L || ageMs >= durationMs) return 0f
    if (ageMs <= 0L) return 1f
    val fadeWindowMs = minOf(MAX_CHAT_FADE_WINDOW_MS, (durationMs / 3L).coerceAtLeast(1L))
    val remainingMs = durationMs - ageMs
    return if (remainingMs >= fadeWindowMs) {
        1f
    } else {
        (remainingMs.toFloat() / fadeWindowMs.toFloat()).coerceIn(0f, 1f)
    }
}

internal fun WorldLabelProjector.maxChatBubbleDistanceMetersImpl(
    chatType: Int,
    maxDistanceMeters: Float,
): Float {
    val chatRange = when (chatType) {
        ChatType.WHISPER -> WorldLabelProjector.CHAT_WHISPER_MAX_DISTANCE_METERS
        ChatType.SHOUT -> WorldLabelProjector.CHAT_SHOUT_MAX_DISTANCE_METERS
        else -> WorldLabelProjector.CHAT_NORMAL_MAX_DISTANCE_METERS
    }
    return minOf(maxDistanceMeters, chatRange)
}

internal fun WorldLabelProjector.buildActiveChatBubble(
    utterances: List<OverheadChatUtterance>?,
    expectObject: Boolean,
    nowMs: Long,
    durationMs: Long,
): ActiveChatBubble? {
    if (utterances.isNullOrEmpty() || durationMs <= 0L) return null
    val active = utterances.filter { u ->
        u.isObject == expectObject &&
            computeChatBubbleAlpha(nowMs - u.timestampMs, durationMs) > 0f
    }
    if (active.isEmpty()) return null
    val capped = if (active.size > WorldLabelProjector.MAX_CHAT_BUBBLE_LINES) {
        active.subList(active.size - WorldLabelProjector.MAX_CHAT_BUBBLE_LINES, active.size)
    } else {
        active
    }
    val lines = capped.mapNotNull { OverheadChatBuffer.sanitizeLine(it.text) }
    if (lines.isEmpty()) return null
    val newest = capped.last()
    val alpha = computeChatBubbleAlpha(nowMs - newest.timestampMs, durationMs)
    if (alpha <= 0f) return null
    return ActiveChatBubble(
        text = lines.joinToString("\n"),
        alpha = alpha,
        chatType = newest.chatType,
    )
}

internal fun WorldLabelProjector.sanitizeHoverTextImpl(raw: String?): String? {
    if (raw.isNullOrBlank() || WaterPrim.isWaterMarker(raw)) return null
    val normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trimEnd()
    if (normalized.isBlank()) return null
    val lines = normalized.split('\n').take(MAX_HOVER_LINES)
    val joined = lines.joinToString("\n")
    return if (joined.length > MAX_HOVER_CHARS) {
        joined.take(MAX_HOVER_CHARS - 1) + "…"
    } else {
        joined
    }
}

internal fun WorldLabelProjector.formatDistanceMetersImpl(
    distanceMeters: Float,
    locale: Locale,
): String = WorldHostBridge.localeFormatter.formatMeters(distanceMeters.coerceAtLeast(0f), locale = locale)

internal fun WorldLabelProjector.projectPointWithBasis(
    worldPoint: Vec3,
    eye: Vec3,
    fwd: Vec3,
    right: Vec3,
    camUp: Vec3,
    tanHalfFov: Float,
    safeAspect: Float,
    nearPlane: Float,
    farPlane: Float,
    viewportOffsetX: Int,
    vpWidth: Int,
    height: Int,
): WorldLabelProjector.ScreenPoint? {
    val rel = worldPoint - eye
    val depth = rel.dot(fwd)
    if (depth <= nearPlane || depth > farPlane) return null
    val invScaleY = 1f / (depth * tanHalfFov)
    val ndcX = rel.dot(right) * invScaleY / safeAspect
    val ndcY = rel.dot(camUp) * invScaleY
    if (!ndcX.isFinite() || !ndcY.isFinite()) return null
    if (ndcX < -NDC_MARGIN || ndcX > NDC_MARGIN || ndcY < -NDC_MARGIN || ndcY > NDC_MARGIN) {
        return null
    }
    val sx = viewportOffsetX + (ndcX + 1f) * 0.5f * vpWidth
    val sy = (1f - ndcY) * 0.5f * height
    return WorldLabelProjector.ScreenPoint(x = sx, y = sy, depth = depth)
}

package app.linkpoint.viewer.world.shared

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.OverheadChatBuffer
import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

/** Visual category for a 2D projected world label. */
enum class ProjectedWorldLabelKind {
    HOVER_TEXT,
    AVATAR_NAMEPLATE,
    CHAT_BUBBLE,
}

/**
 * Screen-space projection of an in-world object hover text (`llSetText`), avatar nameplate, or
 * fading overhead chat bubble, produced by [WorldLabelProjector] for both Filament
 * (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`) and rendered by
 * `ProjectedWorldLabelOverlay`.
 */
data class ProjectedWorldLabel(
    val localId: Long,
    val kind: ProjectedWorldLabelKind,
    val text: String,
    val secondaryText: String? = null,
    val textColorArgb: Int = SimObject.DEFAULT_TEXT_COLOR,
    val screenX: Float,
    val screenY: Float,
    val distanceMeters: Float,
    val alpha: Float = 1f,
)

/**
 * Screen-space projection of a floating script error warning badge over a visible offending
 * in-world object, matching Second Life / Firestorm `script_error.j2c` object markers.
 */
data class ProjectedScriptErrorBadge(
    val objectId: UUID,
    val objectName: String,
    val errorCount: Int,
    val screenX: Float,
    val screenY: Float,
    val distanceMeters: Float,
)

/**
 * Shared pure-Kotlin 3D-to-2D world-label projection helper used alongside
 * [SharedSceneDiagnostics.buildVirtualAccessibilityNodes] by both Filament and OpenGL ES.
 */
object WorldLabelProjector {
    const val MAX_DISTANCE_METERS: Float = 40f
    const val MAX_VISIBLE_LABELS: Int = 32
    const val MAX_VISIBLE_SCRIPT_ERROR_BADGES: Int = 16
    const val MIN_UPDATE_INTERVAL_NANOS: Long = 33_000_000L
    const val MAX_CHAT_BUBBLE_LINES: Int = OverheadChatBuffer.MAX_UTTERANCES_PER_SPEAKER
    const val MAX_CHAT_BUBBLE_CHARS_PER_LINE: Int = OverheadChatBuffer.MAX_LINE_CHARS
    const val DEFAULT_CHAT_BUBBLE_OPACITY: Float = 0.80f
    const val MIN_CHAT_BUBBLE_OPACITY: Float = 0.40f
    const val MAX_CHAT_BUBBLE_OPACITY: Float = 1.00f
    const val DEFAULT_CHAT_BUBBLE_FADE_DURATION_MS: Long = OverheadChatBuffer.DEFAULT_FADE_DURATION_MS
    const val CHAT_WHISPER_MAX_DISTANCE_METERS: Float = 10f
    const val CHAT_NORMAL_MAX_DISTANCE_METERS: Float = 20f
    const val CHAT_SHOUT_MAX_DISTANCE_METERS: Float = 100f
    private const val HOVER_TEXT_Z_OFFSET: Float = 0.25f
    private const val SCRIPT_ERROR_Z_OFFSET: Float = 0.40f
    private const val AVATAR_HEAD_Z_OFFSET: Float = 0.35f
    private const val CHAT_BUBBLE_HEAD_EXTRA_Z: Float = 0.22f
    private const val CHAT_BUBBLE_OBJECT_EXTRA_Z: Float = 0.20f
    private const val MAX_CHAT_FADE_WINDOW_MS: Long = 2_000L
    private const val MAX_OBJECT_HALF_HEIGHT: Float = 4.0f
    private const val MAX_HOVER_LINES: Int = 8
    private const val MAX_HOVER_CHARS: Int = 256
    private const val NDC_MARGIN: Float = 1.05f
    const val POSITION_CHANGE_THRESHOLD_PX: Float = 0.75f
    private const val ALPHA_CHANGE_THRESHOLD: Float = 0.02f

    /** Screen-space projection result for a single 3D world point. */
    data class ScreenPoint(
        val x: Float,
        val y: Float,
        val depth: Float,
    )

    /**
     * Project a single region-space 3D [worldPoint] into pixel coordinates using [pose],
     * [fovDegrees], and viewport bounds (`viewportOffsetX`, `viewportWidth`, `height`).
     * Returns null when behind [nearPlane], beyond [farPlane], or outside the frustum margin.
     */
    fun projectWorldPoint(
        worldPoint: Vec3,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        width: Int,
        height: Int,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
    ): ScreenPoint? {
        val vpWidth = viewportWidth.coerceAtMost(width - viewportOffsetX).coerceAtLeast(0)
        if (width <= 0 || height <= 0 || vpWidth <= 0) return null
        val fwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val right = fwd.cross(pose.up).normalized(1e-6f, Vec3(0f, 1f, 0f))
        val camUp = right.cross(fwd).normalized(1e-6f, Vec3(0f, 0f, 1f))
        val tanHalfFov = tan(Math.toRadians((fovDegrees * 0.5).coerceIn(5.0, 85.0))).toFloat()
        val safeAspect = (vpWidth.toFloat() / height.coerceAtLeast(1).toFloat()).coerceAtLeast(0.2f)
        return projectPointWithBasis(
            worldPoint = worldPoint,
            eye = pose.eye,
            fwd = fwd,
            right = right,
            camUp = camUp,
            tanHalfFov = tanHalfFov,
            safeAspect = safeAspect,
            nearPlane = nearPlane,
            farPlane = farPlane,
            viewportOffsetX = viewportOffsetX,
            vpWidth = vpWidth,
            height = height,
        )
    }

    /**
     * Project nearby hover-text objects and avatar nameplates from [session] into a bounded list
     * of closest in-frustum [ProjectedWorldLabel]s. Iterates only [SceneStore.hoverTextObjects]
     * and [SceneStore.avatars] to stay fast in 15,000-object regions.
     */
    fun projectLabels(
        session: ViewerSession,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        selfLocalId: Long?,
        width: Int,
        height: Int,
        showHoverText: Boolean,
        showAvatarNameplates: Boolean,
        allowAvatarNames: Boolean,
        nowNanos: Long = System.nanoTime(),
        derenderedIds: Set<UUID> = emptySet(),
        maxLabels: Int = MAX_VISIBLE_LABELS,
        maxDistanceMeters: Float = MAX_DISTANCE_METERS,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
        avatarPoseProvider: (Long) -> AvatarPose? = { null },
        hideSelfAttachments: Boolean = false,
        hideSelfHeadOnly: Boolean = false,
        showChatBubbles: Boolean = false,
        allowChatBubbles: Boolean = true,
        showObjectChatBubbles: Boolean = false,
        chatBubbleFadeDurationMs: Long = DEFAULT_CHAT_BUBBLE_FADE_DURATION_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ProjectedWorldLabel> = projectLabels(
        scene = session.scene,
        selfAvatarId = session.selfId,
        knownNameProvider = { id -> session.knownName(id) },
        pose = pose,
        fovDegrees = fovDegrees,
        nearPlane = nearPlane,
        farPlane = farPlane,
        selfLocalId = selfLocalId,
        width = width,
        height = height,
        showHoverText = showHoverText,
        showAvatarNameplates = showAvatarNameplates,
        allowAvatarNames = allowAvatarNames,
        nowNanos = nowNanos,
        derenderedIds = derenderedIds,
        maxLabels = maxLabels,
        maxDistanceMeters = maxDistanceMeters,
        viewportOffsetX = viewportOffsetX,
        viewportWidth = viewportWidth,
        avatarPoseProvider = avatarPoseProvider,
        hideSelfAttachments = hideSelfAttachments,
        hideSelfHeadOnly = hideSelfHeadOnly,
        showChatBubbles = showChatBubbles,
        allowChatBubbles = allowChatBubbles,
        showObjectChatBubbles = showObjectChatBubbles,
        chatBubbleFadeDurationMs = chatBubbleFadeDurationMs,
        nowMs = nowMs,
        overheadChatUtterances = if (showChatBubbles && allowChatBubbles) {
            session.activeOverheadChatUtterances(
                nowMs = nowMs,
                maxAgeMs = chatBubbleFadeDurationMs,
                includeObjects = showObjectChatBubbles,
            )
        } else {
            emptyMap()
        },
    )

    /**
     * Pure [SceneStore] overload of [projectLabels] for deterministic JVM testing and shared
     * cross-backend projection without requiring a live network [ViewerSession].
     */
    fun projectLabels(
        scene: SceneStore,
        selfAvatarId: UUID?,
        knownNameProvider: (UUID) -> String?,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        selfLocalId: Long?,
        width: Int,
        height: Int,
        showHoverText: Boolean,
        showAvatarNameplates: Boolean,
        allowAvatarNames: Boolean,
        nowNanos: Long = System.nanoTime(),
        derenderedIds: Set<UUID> = emptySet(),
        maxLabels: Int = MAX_VISIBLE_LABELS,
        maxDistanceMeters: Float = MAX_DISTANCE_METERS,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
        avatarPoseProvider: (Long) -> AvatarPose? = { null },
        hideSelfAttachments: Boolean = false,
        hideSelfHeadOnly: Boolean = false,
        showChatBubbles: Boolean = false,
        allowChatBubbles: Boolean = true,
        showObjectChatBubbles: Boolean = false,
        chatBubbleFadeDurationMs: Long = DEFAULT_CHAT_BUBBLE_FADE_DURATION_MS,
        nowMs: Long = 0L,
        overheadChatUtterances: Map<UUID, List<OverheadChatUtterance>> = emptyMap(),
    ): List<ProjectedWorldLabel> {
        val includeNameplates = showAvatarNameplates && allowAvatarNames
        val includeChatBubbles = showChatBubbles &&
            allowChatBubbles &&
            overheadChatUtterances.isNotEmpty() &&
            chatBubbleFadeDurationMs > 0L
        if (!showHoverText && !includeNameplates && !includeChatBubbles) return emptyList()
        val vpWidth = viewportWidth.coerceAtMost(width - viewportOffsetX).coerceAtLeast(0)
        if (width <= 0 || height <= 0 || vpWidth <= 0 || maxLabels <= 0) return emptyList()

        val fwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val right = fwd.cross(pose.up).normalized(1e-6f, Vec3(0f, 1f, 0f))
        val camUp = right.cross(fwd).normalized(1e-6f, Vec3(0f, 0f, 1f))
        val tanHalfFov = tan(Math.toRadians((fovDegrees * 0.5).coerceIn(5.0, 85.0))).toFloat()
        val safeAspect = (vpWidth.toFloat() / height.coerceAtLeast(1).toFloat()).coerceAtLeast(0.2f)
        val maxDistSq = maxDistanceMeters * maxDistanceMeters
        val effectiveFar = minOf(farPlane, maxDistanceMeters + 8f)

        val candidates = ArrayList<ProjectedWorldLabel>(maxLabels.coerceAtMost(64))

        if (includeNameplates || includeChatBubbles) {
            for (avatar in scene.avatars()) {
                if (avatar.localId == selfLocalId) continue
                if (selfAvatarId != null && avatar.fullId == selfAvatarId) continue
                if (avatar.fullId != null && avatar.fullId in derenderedIds) continue
                val wt = scene.interpolatedWorldTransform(avatar, nowNanos) ?: continue
                val dx = wt.first.x - pose.eye.x
                val dy = wt.first.y - pose.eye.y
                val dz = wt.first.z - pose.eye.z
                val distSq = dx * dx + dy * dy + dz * dz
                if (distSq > maxDistSq) continue

                val distMeters = sqrt(distSq)
                val avatarHeight = avatar.scale.z.coerceIn(0.6f, 4.0f)
                val hoverZ = VisualParams.effectiveHoverHeightZ(scene.avatarAppearance(avatar.fullId))
                val baseHeadZ = wt.first.z + hoverZ + avatarHeight * 0.5f + AVATAR_HEAD_Z_OFFSET

                if (includeNameplates) {
                    val anchor = Vec3(wt.first.x, wt.first.y, baseHeadZ)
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
                    )
                    if (projected != null) {
                        val resolvedName = avatar.fullId?.let(knownNameProvider)?.trim()?.takeIf { it.isNotEmpty() }
                            ?: "Resident"
                        candidates += ProjectedWorldLabel(
                            localId = avatar.localId,
                            kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                            text = resolvedName,
                            secondaryText = formatDistanceMeters(distMeters),
                            textColorArgb = SimObject.DEFAULT_TEXT_COLOR,
                            screenX = projected.x,
                            screenY = projected.y,
                            distanceMeters = distMeters,
                        )
                    }
                }

                if (includeChatBubbles) {
                    val rawUtterances = avatar.fullId?.let { overheadChatUtterances[it] }
                    val bubble = buildActiveChatBubble(
                        utterances = rawUtterances,
                        expectObject = false,
                        nowMs = nowMs,
                        durationMs = chatBubbleFadeDurationMs,
                    )
                    if (bubble != null) {
                        val maxChatDist = maxChatBubbleDistanceMeters(bubble.chatType, maxDistanceMeters)
                        if (distMeters <= maxChatDist) {
                            val bubbleAnchor = Vec3(
                                wt.first.x,
                                wt.first.y,
                                baseHeadZ + CHAT_BUBBLE_HEAD_EXTRA_Z,
                            )
                            val projectedBubble = projectPointWithBasis(
                                worldPoint = bubbleAnchor,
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
                            if (projectedBubble != null) {
                                candidates += ProjectedWorldLabel(
                                    localId = avatar.localId,
                                    kind = ProjectedWorldLabelKind.CHAT_BUBBLE,
                                    text = bubble.text,
                                    secondaryText = null,
                                    textColorArgb = SimObject.DEFAULT_TEXT_COLOR,
                                    screenX = projectedBubble.x,
                                    screenY = projectedBubble.y,
                                    distanceMeters = distMeters,
                                    alpha = bubble.alpha,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (includeChatBubbles && showObjectChatBubbles) {
            for ((speakerId, rawUtterances) in overheadChatUtterances) {
                val bubble = buildActiveChatBubble(
                    utterances = rawUtterances,
                    expectObject = true,
                    nowMs = nowMs,
                    durationMs = chatBubbleFadeDurationMs,
                ) ?: continue
                val obj = scene.findByFullId(speakerId) ?: continue
                if (obj.isAvatar) continue
                if (obj.localId == selfLocalId) continue
                if (AssetBlacklistStore.isObjectDerendered(obj, scene, derenderedIds, selfAvatarId)) continue
                val attachRoot = scene.attachmentRoot(obj)
                if (attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue

                val worldPos = if (attachRoot != null) {
                    val ownerAv = scene.get(attachRoot.parentId)?.takeIf { it.isAvatar }
                    if (ownerAv != null) {
                        val isSelfOwner = (selfLocalId != null && ownerAv.localId == selfLocalId) ||
                            (selfAvatarId != null && ownerAv.fullId == selfAvatarId)
                        if (shouldHideSelfAttachmentLabel(
                                isSelfOwner = isSelfOwner,
                                attachmentPoint = attachRoot.attachmentPoint,
                                hideSelfAttachments = hideSelfAttachments,
                                hideSelfHeadOnly = hideSelfHeadOnly,
                            )
                        ) {
                            continue
                        }
                        val (avPos, avRot) = scene.interpolatedWorldTransform(ownerAv, nowNanos) ?: continue
                        val ownerPose = avatarPoseProvider(ownerAv.localId) ?: AvatarRig.computePose(ownerAv.scale.z)
                        val (bonePos, boneRot) = ownerPose.attachmentTransform(attachRoot.attachmentPoint)
                        val relPos = if (obj.localId == attachRoot.localId) {
                            attachRoot.position
                        } else {
                            scene.relativeTransform(obj, attachRoot)?.first ?: continue
                        }
                        avPos + avRot.rotate(bonePos + boneRot.rotate(relPos))
                    } else {
                        scene.interpolatedWorldTransform(obj, nowNanos)?.first ?: continue
                    }
                } else {
                    scene.interpolatedWorldTransform(obj, nowNanos)?.first ?: continue
                }

                val dx = worldPos.x - pose.eye.x
                val dy = worldPos.y - pose.eye.y
                val dz = worldPos.z - pose.eye.z
                val distSq = dx * dx + dy * dy + dz * dz
                val maxChatDist = maxChatBubbleDistanceMeters(bubble.chatType, maxDistanceMeters)
                if (distSq > maxChatDist * maxChatDist) continue

                val halfHeight = (obj.scale.z * 0.5f).coerceIn(0.1f, MAX_OBJECT_HALF_HEIGHT)
                val anchor = Vec3(
                    worldPos.x,
                    worldPos.y,
                    worldPos.z + halfHeight + HOVER_TEXT_Z_OFFSET + CHAT_BUBBLE_OBJECT_EXTRA_Z,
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

                candidates += ProjectedWorldLabel(
                    localId = obj.localId,
                    kind = ProjectedWorldLabelKind.CHAT_BUBBLE,
                    text = bubble.text,
                    secondaryText = null,
                    textColorArgb = SimObject.DEFAULT_TEXT_COLOR,
                    screenX = projected.x,
                    screenY = projected.y,
                    distanceMeters = sqrt(distSq),
                    alpha = bubble.alpha,
                )
            }
        }

        if (showHoverText) {
            for (obj in scene.hoverTextObjects()) {
                if (obj.isAvatar) continue
                if (obj.localId == selfLocalId) continue
                if (!obj.hasVisibleHoverText) continue
                if (WaterPrim.isWaterMarker(obj.text)) continue
                if (AssetBlacklistStore.isObjectDerendered(obj, scene, derenderedIds, selfAvatarId)) continue
                val attachRoot = scene.attachmentRoot(obj)
                if (attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue
                val sanitizedText = sanitizeHoverText(obj.text) ?: continue

                val worldPos = if (attachRoot != null) {
                    val ownerAv = scene.get(attachRoot.parentId)?.takeIf { it.isAvatar }
                    if (ownerAv != null) {
                        val isSelfOwner = (selfLocalId != null && ownerAv.localId == selfLocalId) ||
                            (selfAvatarId != null && ownerAv.fullId == selfAvatarId)
                        if (shouldHideSelfAttachmentLabel(
                                isSelfOwner = isSelfOwner,
                                attachmentPoint = attachRoot.attachmentPoint,
                                hideSelfAttachments = hideSelfAttachments,
                                hideSelfHeadOnly = hideSelfHeadOnly,
                            )
                        ) {
                            continue
                        }
                        val (avPos, avRot) = scene.interpolatedWorldTransform(ownerAv, nowNanos) ?: continue
                        val ownerPose = avatarPoseProvider(ownerAv.localId) ?: AvatarRig.computePose(ownerAv.scale.z)
                        val (bonePos, boneRot) = ownerPose.attachmentTransform(attachRoot.attachmentPoint)
                        val relPos = if (obj.localId == attachRoot.localId) {
                            attachRoot.position
                        } else {
                            scene.relativeTransform(obj, attachRoot)?.first ?: continue
                        }
                        avPos + avRot.rotate(bonePos + boneRot.rotate(relPos))
                    } else {
                        scene.interpolatedWorldTransform(obj, nowNanos)?.first ?: continue
                    }
                } else {
                    scene.interpolatedWorldTransform(obj, nowNanos)?.first ?: continue
                }
                val dx = worldPos.x - pose.eye.x
                val dy = worldPos.y - pose.eye.y
                val dz = worldPos.z - pose.eye.z
                val distSq = dx * dx + dy * dy + dz * dz
                if (distSq > maxDistSq) continue

                val halfHeight = (obj.scale.z * 0.5f).coerceIn(0.1f, MAX_OBJECT_HALF_HEIGHT)
                val anchor = Vec3(
                    worldPos.x,
                    worldPos.y,
                    worldPos.z + halfHeight + HOVER_TEXT_Z_OFFSET,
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

                candidates += ProjectedWorldLabel(
                    localId = obj.localId,
                    kind = ProjectedWorldLabelKind.HOVER_TEXT,
                    text = sanitizedText,
                    secondaryText = null,
                    textColorArgb = obj.textColor,
                    screenX = projected.x,
                    screenY = projected.y,
                    distanceMeters = sqrt(distSq),
                )
            }
        }

        if (candidates.size <= 1) return candidates
        candidates.sortBy { it.distanceMeters }
        return if (candidates.size > maxLabels) {
            ArrayList(candidates.subList(0, maxLabels))
        } else {
            candidates
        }
    }

    /**
     * Returns true when [next] differs visually from [previous] (count, identity, text, color, or
     * screen position delta >= [positionChangeThresholdPx]), preventing idle Compose redraws.
     */
    fun labelsChanged(
        previous: List<ProjectedWorldLabel>,
        next: List<ProjectedWorldLabel>,
        positionChangeThresholdPx: Float = POSITION_CHANGE_THRESHOLD_PX,
    ): Boolean {
        if (previous.size != next.size) return true
        val thresholdPx = positionChangeThresholdPx.coerceAtLeast(0f)
        for (i in previous.indices) {
            val a = previous[i]
            val b = next[i]
            if (a.localId != b.localId ||
                a.kind != b.kind ||
                a.textColorArgb != b.textColorArgb ||
                a.text != b.text ||
                a.secondaryText != b.secondaryText
            ) {
                return true
            }
            if (abs(a.screenX - b.screenX) >= thresholdPx ||
                abs(a.screenY - b.screenY) >= thresholdPx ||
                abs(a.alpha - b.alpha) >= ALPHA_CHANGE_THRESHOLD
            ) {
                return true
            }
        }
        return false
    }

    /**
     * Project active offending script objects in [groups] that are currently present in [scene]
     * into screen-space [ProjectedScriptErrorBadge] markers.
     */
    fun projectScriptErrorBadges(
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
        nowNanos: Long = System.nanoTime(),
        derenderedIds: Set<UUID> = emptySet(),
        maxBadges: Int = MAX_VISIBLE_SCRIPT_ERROR_BADGES,
        maxDistanceMeters: Float = MAX_DISTANCE_METERS,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
        avatarPoseProvider: (Long) -> AvatarPose? = { null },
        hideSelfAttachments: Boolean = false,
        hideSelfHeadOnly: Boolean = false,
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
        val effectiveFar = minOf(farPlane, maxDistanceMeters + 8f)

        val candidates = ArrayList<ProjectedScriptErrorBadge>(groups.size.coerceAtMost(maxBadges))
        for (group in groups) {
            if (group.entries.isEmpty()) continue
            val obj = scene.findByFullId(group.objectId) ?: continue
            if (obj.isAvatar) continue
            if (obj.localId == selfLocalId) continue
            if (AssetBlacklistStore.isObjectDerendered(obj, scene, derenderedIds, selfAvatarId)) continue
            val attachRoot = scene.attachmentRoot(obj)
            if (attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue

            val worldPos = if (attachRoot != null) {
                val ownerAv = scene.get(attachRoot.parentId)?.takeIf { it.isAvatar }
                if (ownerAv != null) {
                    val isSelfOwner = (selfLocalId != null && ownerAv.localId == selfLocalId) ||
                        (selfAvatarId != null && ownerAv.fullId == selfAvatarId)
                    if (shouldHideSelfAttachmentLabel(
                            isSelfOwner = isSelfOwner,
                            attachmentPoint = attachRoot.attachmentPoint,
                            hideSelfAttachments = hideSelfAttachments,
                            hideSelfHeadOnly = hideSelfHeadOnly,
                        )
                    ) {
                        continue
                    }
                    val (avPos, avRot) = scene.interpolatedWorldTransform(ownerAv, nowNanos) ?: continue
                    val ownerPose = avatarPoseProvider(ownerAv.localId) ?: AvatarRig.computePose(ownerAv.scale.z)
                    val (bonePos, boneRot) = ownerPose.attachmentTransform(attachRoot.attachmentPoint)
                    val relPos = if (obj.localId == attachRoot.localId) {
                        attachRoot.position
                    } else {
                        scene.relativeTransform(obj, attachRoot)?.first ?: continue
                    }
                    avPos + avRot.rotate(bonePos + boneRot.rotate(relPos))
                } else {
                    scene.interpolatedWorldTransform(obj, nowNanos)?.first ?: continue
                }
            } else {
                scene.interpolatedWorldTransform(obj, nowNanos)?.first ?: continue
            }

            val dx = worldPos.x - pose.eye.x
            val dy = worldPos.y - pose.eye.y
            val dz = worldPos.z - pose.eye.z
            val distSq = dx * dx + dy * dy + dz * dz
            if (distSq > maxDistSq) continue

            val halfHeight = (obj.scale.z * 0.5f).coerceIn(0.1f, MAX_OBJECT_HALF_HEIGHT)
            val anchor = Vec3(
                worldPos.x,
                worldPos.y,
                worldPos.z + halfHeight + SCRIPT_ERROR_Z_OFFSET,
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
                errorCount = group.entries.size,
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

    private fun shouldHideSelfAttachmentLabel(
        isSelfOwner: Boolean,
        attachmentPoint: Int,
        hideSelfAttachments: Boolean,
        hideSelfHeadOnly: Boolean,
    ): Boolean {
        if (!isSelfOwner) return false
        return if (hideSelfHeadOnly) {
            AttachmentPoint.isHeadRegion(attachmentPoint)
        } else {
            hideSelfAttachments
        }
    }

    /** Returns true when [next] differs visually from [previous] script error badges. */
    fun scriptErrorBadgesChanged(
        previous: List<ProjectedScriptErrorBadge>,
        next: List<ProjectedScriptErrorBadge>,
        positionChangeThresholdPx: Float = POSITION_CHANGE_THRESHOLD_PX,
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

    /**
     * Computes the normalized fade alpha (`0f..1f`) for an overhead chat bubble of age [ageMs]
     * under configured display duration [durationMs]. Bubbles stay opaque during the hold period
     * and fade linearly to `0f` over the final fade window (`min(2s, duration / 3)`).
     */
    fun computeChatBubbleAlpha(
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

    /** Returns the effective maximum culling distance in meters for [chatType]. */
    fun maxChatBubbleDistanceMeters(
        chatType: Int,
        maxDistanceMeters: Float = MAX_DISTANCE_METERS,
    ): Float {
        val chatRange = when (chatType) {
            ChatType.WHISPER -> CHAT_WHISPER_MAX_DISTANCE_METERS
            ChatType.SHOUT -> CHAT_SHOUT_MAX_DISTANCE_METERS
            else -> CHAT_NORMAL_MAX_DISTANCE_METERS
        }
        return minOf(maxDistanceMeters, chatRange)
    }

    private data class ActiveChatBubble(
        val text: String,
        val alpha: Float,
        val chatType: Int,
    )

    private fun buildActiveChatBubble(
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
        val capped = if (active.size > MAX_CHAT_BUBBLE_LINES) {
            active.subList(active.size - MAX_CHAT_BUBBLE_LINES, active.size)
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

    internal fun sanitizeHoverText(raw: String?): String? {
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

    internal fun formatDistanceMeters(
        distanceMeters: Float,
        locale: Locale = Locale.getDefault(),
    ): String = LocaleFormatters.formatMeters(distanceMeters.coerceAtLeast(0f), locale = locale)

    private fun projectPointWithBasis(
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
    ): ScreenPoint? {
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
        return ScreenPoint(x = sx, y = sy, depth = depth)
    }
}

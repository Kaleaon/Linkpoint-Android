@file:Suppress("ktlint:standard:filename")

package app.linkpoint.viewer.world.shared

import app.linkpoint.core.LookAtTargetState
import app.linkpoint.core.PointAtTargetState
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.model.OverheadChatBuffer
import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarGroupTitleMode
import app.linkpoint.core.scene.AvatarNameplateMode
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceSessionState
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Shared pure-Kotlin 3D-to-2D world-label projection helper used alongside
 * [SharedSceneDiagnostics.buildVirtualAccessibilityNodes] by both Filament and OpenGL ES.
 */
object WorldLabelProjector {
    const val MAX_DISTANCE_METERS: Float = 40f
    const val MAX_VISIBLE_LABELS: Int = 32
    const val MAX_VISIBLE_SPATIAL_PINS: Int = 12
    const val DEFAULT_SPATIAL_PIN_MAX_DISTANCE_METERS: Float = 96f
    const val MAX_VISIBLE_VOICE_CAPTION_BUBBLES: Int = 4
    const val DEFAULT_VOICE_CAPTION_FADE_DURATION_MS: Long = 6_000L
    const val MAX_VISIBLE_SCRIPT_ERROR_BADGES: Int = 16
    const val MAX_VISIBLE_LOOKAT_CROSSHAIRS: Int = 24
    const val MAX_VISIBLE_POINTAT_BEAMS: Int = 16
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
    private const val AVATAR_HEAD_Z_OFFSET: Float = 0.35f
    private const val CHAT_BUBBLE_HEAD_EXTRA_Z: Float = 0.22f
    private const val VOICE_CAPTION_BUBBLE_HEAD_EXTRA_Z: Float = 0.42f
    private const val CHAT_BUBBLE_OBJECT_EXTRA_Z: Float = 0.20f
    private const val MAX_VOICE_CAPTION_FADE_WINDOW_MS: Long = 1_800L
    private const val FINALIZED_VOICE_BUBBLE_BASE_ALPHA: Float = 0.86f
    const val POSITION_CHANGE_THRESHOLD_PX: Float = 0.75f
    private const val ALPHA_CHANGE_THRESHOLD: Float = 0.02f
    private const val VOICE_BAND_MEDIUM_THRESHOLD: Float = 0.35f
    private const val VOICE_BAND_LOUD_THRESHOLD: Float = 0.65f
    private const val VOICE_BAND_PEAK_THRESHOLD: Float = 0.88f

    /**
     * Quantizes a normalized voice audio level into discrete visual bands (`0..4`) so minor
     * mixer jitter within a band does not trigger unnecessary Compose recomposition.
     *
     * - `0`: muted or not speaking (no sound-wave arcs)
     * - `1`: quiet speaking (1 arc, `ok` token)
     * - `2`: normal speaking (2 arcs, `ok` token)
     * - `3`: loud speaking (3 arcs, `warn` token)
     * - `4`: peak/clipping speaking (3 arcs, `error` token)
     */
    fun voiceLevelBand(
        level: Float,
        speaking: Boolean,
        muted: Boolean,
    ): Int {
        if (muted || !speaking) return 0
        val clamped = if (level.isFinite()) level.coerceIn(0f, 1f) else 0f
        return when {
            clamped >= VOICE_BAND_PEAK_THRESHOLD -> 4
            clamped >= VOICE_BAND_LOUD_THRESHOLD -> 3
            clamped >= VOICE_BAND_MEDIUM_THRESHOLD -> 2
            else -> 1
        }
    }

    /** Returns the representative normalized level (`0f..1f`) for the discrete voice band. */
    fun quantizeVoiceLevel(
        level: Float,
        speaking: Boolean,
        muted: Boolean,
    ): Float = when (voiceLevelBand(level = level, speaking = speaking, muted = muted)) {
        0 -> 0f
        1 -> 0.25f
        2 -> 0.50f
        3 -> 0.75f
        else -> 1f
    }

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
        mouselookSelfVisibility: MouselookSelfVisibilitySnapshot? = null,
        showComplexityXRay: Boolean = false,
        avatarComplexityProvider: (Long) -> AvatarComplexityReport? = { null },
        maxAvatarComplexity: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
        showVoiceCaptionBubbles: Boolean = false,
        allowVoiceCaptionBubbles: Boolean = true,
        voiceCaptionInputs: Map<UUID, ProjectedVoiceCaptionInput> = emptyMap(),
        voiceCaptionFadeDurationMs: Long = DEFAULT_VOICE_CAPTION_FADE_DURATION_MS,
        maxVoiceCaptionBubbles: Int = MAX_VISIBLE_VOICE_CAPTION_BUBBLES,
        isRiggedProvider: (SimObject) -> Boolean = { false },
        riggedHalfExtentsProvider: (SimObject) -> Vec3? = { null },
        showSpatialPins: Boolean = true,
        spatialPins: List<SpatialPin> = emptyList(),
        maxSpatialPins: Int = MAX_VISIBLE_SPATIAL_PINS,
        spatialPinMaxDistanceMeters: Float = DEFAULT_SPATIAL_PIN_MAX_DISTANCE_METERS,
        showObjectBudgetXRay: Boolean = false,
        objectBudgetBadges: Map<Long, ObjectBudgetBadgeData> = emptyMap(),
        avatarNameplateConfig: AvatarNameplateRenderConfig = AvatarNameplateRenderConfig.DEFAULT,
        briefRevealTimestampsMs: Map<UUID, Long> = emptyMap(),
        renderMetadataMask: Int = 0,
        renderMetadataRangeMeters: Float = RenderDebugFilter.DEFAULT_RENDER_METADATA_RANGE_METERS,
        renderMetadataStrings: RenderMetadataOverlayStrings = RenderMetadataOverlayStrings.DEFAULT,
        maxAvatarDistanceMeters: Float? = null,
        isolatedLocalId: Long? = null,
        voiceParticipants: Map<UUID, VoiceParticipant> = if (session.voice.state.value == VoiceSessionState.CONNECTED) {
            session.voice.participants.value
        } else {
            emptyMap()
        },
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
        mouselookSelfVisibility = mouselookSelfVisibility,
        showComplexityXRay = showComplexityXRay,
        avatarComplexityProvider = avatarComplexityProvider,
        maxAvatarComplexity = maxAvatarComplexity,
        localTypingPeerIds = session.localTypingPeers.value.keys,
        showVoiceCaptionBubbles = showVoiceCaptionBubbles,
        allowVoiceCaptionBubbles = allowVoiceCaptionBubbles,
        voiceCaptionInputs = voiceCaptionInputs,
        voiceCaptionFadeDurationMs = voiceCaptionFadeDurationMs,
        maxVoiceCaptionBubbles = maxVoiceCaptionBubbles,
        isRiggedProvider = isRiggedProvider,
        riggedHalfExtentsProvider = riggedHalfExtentsProvider,
        showSpatialPins = showSpatialPins,
        spatialPins = spatialPins,
        maxSpatialPins = maxSpatialPins,
        spatialPinMaxDistanceMeters = spatialPinMaxDistanceMeters,
        showObjectBudgetXRay = showObjectBudgetXRay,
        objectBudgetBadges = objectBudgetBadges,
        avatarNameplateConfig = avatarNameplateConfig,
        briefRevealTimestampsMs = briefRevealTimestampsMs,
        renderMetadataMask = renderMetadataMask,
        renderMetadataRangeMeters = renderMetadataRangeMeters,
        renderMetadataStrings = renderMetadataStrings,
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        voiceParticipants = voiceParticipants,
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
        mouselookSelfVisibility: MouselookSelfVisibilitySnapshot? = null,
        showComplexityXRay: Boolean = false,
        avatarComplexityProvider: (Long) -> AvatarComplexityReport? = { null },
        maxAvatarComplexity: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
        localTypingPeerIds: Set<UUID> = emptySet(),
        showVoiceCaptionBubbles: Boolean = false,
        allowVoiceCaptionBubbles: Boolean = true,
        voiceCaptionInputs: Map<UUID, ProjectedVoiceCaptionInput> = emptyMap(),
        voiceCaptionFadeDurationMs: Long = DEFAULT_VOICE_CAPTION_FADE_DURATION_MS,
        maxVoiceCaptionBubbles: Int = MAX_VISIBLE_VOICE_CAPTION_BUBBLES,
        isRiggedProvider: (SimObject) -> Boolean = { false },
        riggedHalfExtentsProvider: (SimObject) -> Vec3? = { null },
        showSpatialPins: Boolean = true,
        spatialPins: List<SpatialPin> = emptyList(),
        maxSpatialPins: Int = MAX_VISIBLE_SPATIAL_PINS,
        spatialPinMaxDistanceMeters: Float = DEFAULT_SPATIAL_PIN_MAX_DISTANCE_METERS,
        showObjectBudgetXRay: Boolean = false,
        objectBudgetBadges: Map<Long, ObjectBudgetBadgeData> = emptyMap(),
        avatarNameplateConfig: AvatarNameplateRenderConfig = AvatarNameplateRenderConfig.DEFAULT,
        briefRevealTimestampsMs: Map<UUID, Long> = emptyMap(),
        renderMetadataMask: Int = 0,
        renderMetadataRangeMeters: Float = RenderDebugFilter.DEFAULT_RENDER_METADATA_RANGE_METERS,
        renderMetadataStrings: RenderMetadataOverlayStrings = RenderMetadataOverlayStrings.DEFAULT,
        maxAvatarDistanceMeters: Float? = null,
        isolatedLocalId: Long? = null,
        avatarVisibilityFilter: AvatarVisibilityFilter? = null,
        voiceParticipants: Map<UUID, VoiceParticipant> = emptyMap(),
    ): List<ProjectedWorldLabel> {
        val effectiveNameplateMode = if (!showAvatarNameplates) AvatarNameplateMode.OFF else avatarNameplateConfig.mode
        val includeNameplates = (effectiveNameplateMode.isEnabled && allowAvatarNames) || showComplexityXRay
        val includeChatBubbles = showChatBubbles &&
            allowChatBubbles &&
            overheadChatUtterances.isNotEmpty() &&
            chatBubbleFadeDurationMs > 0L
        val includeVoiceCaptionBubbles = showVoiceCaptionBubbles &&
            allowVoiceCaptionBubbles &&
            voiceCaptionInputs.isNotEmpty() &&
            maxVoiceCaptionBubbles > 0
        val includeSpatialPins = showSpatialPins &&
            spatialPins.isNotEmpty() &&
            maxSpatialPins > 0 &&
            spatialPinMaxDistanceMeters > 0f
        val includeObjectBudget = showObjectBudgetXRay && objectBudgetBadges.isNotEmpty()
        val renderMetadataLabelMask = renderMetadataMask and RenderMetadataOverlay.PROJECTED_LABEL_MASK
        val includeRenderMetadata = renderMetadataLabelMask != 0 && renderMetadataRangeMeters > 0f
        if (!showHoverText &&
            !includeNameplates &&
            !includeChatBubbles &&
            !includeVoiceCaptionBubbles &&
            !includeSpatialPins &&
            !includeObjectBudget &&
            !includeRenderMetadata
        ) {
            return emptyList()
        }
        val vpWidth = viewportWidth.coerceAtMost(width - viewportOffsetX).coerceAtLeast(0)
        if (width <= 0 || height <= 0 || vpWidth <= 0 || maxLabels <= 0) return emptyList()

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
        val avatarEffectiveFar = visibilityFilter.normalizedMaxAvatarDistanceMeters
            ?.let { minOf(farPlane, maxOf(maxDistanceMeters, it) + 8f) }
            ?: effectiveFar

        val candidates = ArrayList<ProjectedWorldLabel>(maxLabels.coerceAtMost(64))
        val voiceCandidates = if (includeVoiceCaptionBubbles) {
            ArrayList<VoiceCaptionBubbleCandidate>(voiceCaptionInputs.size.coerceAtMost(16))
        } else {
            null
        }

        if (includeNameplates || includeChatBubbles || includeVoiceCaptionBubbles) {
            for (avatar in scene.avatars()) {
                val isSelf = visibilityFilter.isSelfAvatar(avatar)
                val avatarNameAllowed = allowAvatarNames &&
                    avatarNameplateConfig.nameVisibilityResolver(avatar.fullId, isSelf)
                val showSelfNameplateNow = isSelf &&
                    includeNameplates &&
                    avatarNameAllowed &&
                    effectiveNameplateMode.isEnabled &&
                    avatarNameplateConfig.showOwnNameplate
                if (isSelf && !showSelfNameplateNow) continue
                if (avatar.fullId != null && avatar.fullId in derenderedIds) continue
                if (visibilityFilter.isHiddenByFriendsOnly(avatar)) continue
                val wt = scene.interpolatedWorldTransform(avatar, nowNanos) ?: continue
                val dx = wt.first.x - pose.eye.x
                val dy = wt.first.y - pose.eye.y
                val dz = wt.first.z - pose.eye.z
                val distSq = dx * dx + dy * dy + dz * dz
                val useAvatarLimit = !isSelf && visibilityFilter.hasMaxAvatarDistance
                if (useAvatarLimit && !visibilityFilter.isAvatarVisible(avatar, distSq)) continue
                if (!useAvatarLimit && distSq > maxDistSq) continue
                val avatarLabelFar = if (useAvatarLimit) avatarEffectiveFar else effectiveFar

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
                        farPlane = avatarLabelFar,
                        viewportOffsetX = viewportOffsetX,
                        vpWidth = vpWidth,
                        height = height,
                    )
                    if (projected != null) {
                        val complexityReport = if (showComplexityXRay && !isSelf) {
                            avatarComplexityProvider(avatar.localId)
                        } else {
                            null
                        }
                        val briefAlpha = if (effectiveNameplateMode == AvatarNameplateMode.BRIEFLY && complexityReport == null) {
                            val revealMs = avatar.fullId?.let { briefRevealTimestampsMs[it] }
                            if (revealMs == null) {
                                0f
                            } else {
                                computeBriefNameplateAlpha(
                                    elapsedMs = nowMs - revealMs,
                                    durationMs = avatarNameplateConfig.briefDurationMs,
                                )
                            }
                        } else {
                            1f
                        }
                        val showIdentity = avatarNameAllowed && effectiveNameplateMode.isEnabled && briefAlpha > 0f
                        if (showIdentity || complexityReport != null) {
                            val resolvedName = if (showIdentity) {
                                avatar.fullId?.let(knownNameProvider)?.trim()?.takeIf { it.isNotEmpty() }
                                    ?: "Resident"
                            } else {
                                ""
                            }
                            val resolvedGroupTitle = if (showIdentity) {
                                val rawTitle = avatar.avatarGroupTitle?.trim()?.takeIf { it.isNotEmpty() }
                                when (avatarNameplateConfig.groupTitleMode) {
                                    AvatarGroupTitleMode.OFF -> null
                                    AvatarGroupTitleMode.OWN_ONLY -> if (isSelf) rawTitle else null
                                    AvatarGroupTitleMode.ALL -> rawTitle
                                }
                            } else {
                                null
                            }
                            val resolvedAccent = if (showIdentity) {
                                avatarNameplateConfig.accentResolver(avatar.fullId, isSelf)
                            } else {
                                AvatarNameplateAccent.NONE
                            }
                            val severity = complexityReport?.let {
                                AvatarComplexity.classifySeverity(it, maxAvatarComplexity)
                            }
                            val distanceText = formatDistanceMeters(distMeters)
                            val isTyping = showIdentity &&
                                avatar.fullId != null &&
                                avatar.fullId in localTypingPeerIds
                            val voiceParticipant = if (showIdentity) {
                                avatar.fullId?.let { voiceParticipants[it] }
                            } else {
                                null
                            }
                            val voiceEnabled = voiceParticipant != null
                            val voiceMuted = voiceParticipant?.muted == true
                            val voiceSpeaking = voiceParticipant?.speaking == true && !voiceMuted
                            val voiceLevel = if (voiceParticipant != null) {
                                quantizeVoiceLevel(
                                    level = voiceParticipant.level,
                                    speaking = voiceSpeaking,
                                    muted = voiceMuted,
                                )
                            } else {
                                0f
                            }
                            val labelAlpha = if (complexityReport != null) 1f else briefAlpha
                            candidates += ProjectedWorldLabel(
                                localId = avatar.localId,
                                kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                                text = resolvedName,
                                secondaryText = distanceText,
                                textColorArgb = SimObject.DEFAULT_TEXT_COLOR,
                                screenX = projected.x,
                                screenY = projected.y,
                                distanceMeters = distMeters,
                                alpha = labelAlpha,
                                avatarFullId = avatar.fullId,
                                arcScore = complexityReport?.score,
                                complexitySeverity = severity,
                                isJellyDoll = complexityReport?.isJellyDoll == true,
                                isTyping = isTyping,
                                groupTitle = resolvedGroupTitle,
                                nameplateAccentKind = resolvedAccent.kind,
                                nameplateAccentColorArgb = resolvedAccent.colorArgb,
                                voiceEnabled = voiceEnabled,
                                voiceSpeaking = voiceSpeaking,
                                voiceLevel = voiceLevel,
                                voiceMuted = voiceMuted,
                            )
                        }
                    }
                }

                if (!isSelf && includeChatBubbles) {
                    val rawUtterances = avatar.fullId?.let { overheadChatUtterances[it] }
                    val bubble = buildActiveChatBubble(
                        utterances = rawUtterances,
                        expectObject = false,
                        nowMs = nowMs,
                        durationMs = chatBubbleFadeDurationMs,
                    )
                    if (bubble != null) {
                        val chatDistLimit = visibilityFilter.normalizedMaxAvatarDistanceMeters
                            ?.takeIf { useAvatarLimit && !visibilityFilter.isAvatarOrAttachmentIsolated(avatar.localId, scene) }
                            ?: maxDistanceMeters
                        val maxChatDist = maxChatBubbleDistanceMeters(bubble.chatType, chatDistLimit)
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
                                farPlane = avatarLabelFar,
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

                if (!isSelf && voiceCandidates != null) {
                    val speakerId = avatar.fullId
                    val voiceInput = speakerId?.let { voiceCaptionInputs[it] }
                    val voiceText = voiceInput?.text?.trim()?.takeIf { it.isNotEmpty() }
                    if (speakerId != null && voiceInput != null && voiceText != null) {
                        val voiceAlpha = computeVoiceCaptionAlpha(
                            input = voiceInput,
                            nowMs = nowMs,
                            fadeDurationMs = voiceCaptionFadeDurationMs,
                        )
                        if (voiceAlpha > 0.01f) {
                            val voiceAnchor = Vec3(
                                wt.first.x,
                                wt.first.y,
                                baseHeadZ + VOICE_CAPTION_BUBBLE_HEAD_EXTRA_Z,
                            )
                            val projectedVoice = projectPointWithBasis(
                                worldPoint = voiceAnchor,
                                eye = pose.eye,
                                fwd = fwd,
                                right = right,
                                camUp = camUp,
                                tanHalfFov = tanHalfFov,
                                safeAspect = safeAspect,
                                nearPlane = nearPlane,
                                farPlane = avatarLabelFar,
                                viewportOffsetX = viewportOffsetX,
                                vpWidth = vpWidth,
                                height = height,
                            )
                            if (projectedVoice != null) {
                                voiceCandidates += VoiceCaptionBubbleCandidate(
                                    label = ProjectedWorldLabel(
                                        localId = avatar.localId,
                                        kind = ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE,
                                        text = voiceText,
                                        secondaryText = null,
                                        textColorArgb = SimObject.DEFAULT_TEXT_COLOR,
                                        screenX = projectedVoice.x,
                                        screenY = projectedVoice.y,
                                        distanceMeters = distMeters,
                                        alpha = voiceAlpha,
                                        avatarFullId = speakerId,
                                        isLiveVoice = !voiceInput.isFinal,
                                    ),
                                    isLive = !voiceInput.isFinal,
                                    intensity = voiceInput.intensity.coerceIn(0f, 1f),
                                    timestampMs = voiceInput.timestampMs,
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
                val maxChatDist = maxChatBubbleDistanceMeters(bubble.chatType, maxDistanceMeters)
                if (distSq > maxChatDist * maxChatDist) continue

                val anchor = Vec3(
                    worldPos.x,
                    worldPos.y,
                    worldPos.z + resolved.halfHeight + HOVER_TEXT_Z_OFFSET + CHAT_BUBBLE_OBJECT_EXTRA_Z,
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
                    worldPos.z + resolved.halfHeight + HOVER_TEXT_Z_OFFSET,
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

        if (includeObjectBudget) {
            for ((localId, badge) in objectBudgetBadges) {
                val obj = scene.get(localId) ?: continue
                val fullId = badge.fullId ?: continue
                if (badge.localId != localId || obj.fullId != fullId || obj.parentId != 0L) continue
                if (obj.isAvatar) continue
                if (obj.localId == selfLocalId) continue
                if (AssetBlacklistStore.isObjectDerendered(obj, scene, derenderedIds, selfAvatarId)) continue
                val attachRoot = scene.attachmentRoot(obj)
                if (attachRoot != null) continue

                val resolved = resolveObjectLabelAnchor(
                    obj = obj,
                    attachRoot = null,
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
                    worldPos.z + resolved.halfHeight + HOVER_TEXT_Z_OFFSET,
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
                    kind = ProjectedWorldLabelKind.OBJECT_BUDGET,
                    text = badge.objectName,
                    secondaryText = badge.metricValueText,
                    textColorArgb = badge.severity.badgeArgb,
                    screenX = projected.x,
                    screenY = projected.y,
                    distanceMeters = sqrt(distSq),
                    objectFullId = fullId,
                    budgetSeverity = badge.severity,
                    budgetMetric = badge.metric,
                    budgetMetricLabel = badge.metricValueText,
                )
            }
        }

        val selectedVoiceLabels = if (voiceCandidates != null && voiceCandidates.isNotEmpty()) {
            voiceCandidates.sortWith(
                compareByDescending<VoiceCaptionBubbleCandidate> { it.isLive }
                    .thenByDescending { it.intensity }
                    .thenByDescending { it.timestampMs }
                    .thenBy { it.label.distanceMeters },
            )
            val cap = maxVoiceCaptionBubbles.coerceAtMost(maxLabels).coerceAtLeast(0)
            voiceCandidates.take(cap).map { it.label }
        } else {
            emptyList()
        }

        val selectedSpatialPinLabels = if (includeSpatialPins) {
            val pinMaxDistSq = spatialPinMaxDistanceMeters * spatialPinMaxDistanceMeters
            val pinFar = minOf(farPlane, spatialPinMaxDistanceMeters + 8f)
            val pinCandidates = ArrayList<ProjectedWorldLabel>(minOf(spatialPins.size, maxSpatialPins))
            for (pin in spatialPins) {
                if (!pin.x.isFinite() || !pin.y.isFinite() || !pin.z.isFinite()) continue
                val dx = pin.x - pose.eye.x
                val dy = pin.y - pose.eye.y
                val dz = pin.z - pose.eye.z
                val distSq = dx * dx + dy * dy + dz * dz
                if (distSq > pinMaxDistSq) continue
                val projected = projectPointWithBasis(
                    worldPoint = Vec3(pin.x, pin.y, pin.z),
                    eye = pose.eye,
                    fwd = fwd,
                    right = right,
                    camUp = camUp,
                    tanHalfFov = tanHalfFov,
                    safeAspect = safeAspect,
                    nearPlane = nearPlane,
                    farPlane = pinFar,
                    viewportOffsetX = viewportOffsetX,
                    vpWidth = vpWidth,
                    height = height,
                ) ?: continue
                val distMeters = sqrt(distSq)
                val stableLocalId = (pin.id.mostSignificantBits xor pin.id.leastSignificantBits) or Long.MIN_VALUE
                pinCandidates += ProjectedWorldLabel(
                    localId = stableLocalId,
                    kind = ProjectedWorldLabelKind.SPATIAL_PIN,
                    text = pin.title,
                    secondaryText = formatDistanceMeters(distMeters),
                    textColorArgb = pin.color.argb,
                    screenX = projected.x,
                    screenY = projected.y,
                    distanceMeters = distMeters,
                    pinId = pin.id,
                    pinCategory = pin.category,
                    pinColorArgb = pin.color.argb,
                )
            }
            if (pinCandidates.size > 1) {
                pinCandidates.sortBy { it.distanceMeters }
            }
            val pinCap = maxSpatialPins.coerceAtMost((maxLabels - selectedVoiceLabels.size).coerceAtLeast(0))
            if (pinCandidates.size > pinCap) {
                ArrayList(pinCandidates.subList(0, pinCap))
            } else {
                pinCandidates
            }
        } else {
            emptyList()
        }

        val selectedRenderMetadataLabels = if (includeRenderMetadata) {
            val metaRange = renderMetadataRangeMeters.coerceIn(
                RenderDebugFilter.MIN_RENDER_METADATA_RANGE_METERS,
                RenderDebugFilter.MAX_RENDER_METADATA_RANGE_METERS,
            )
            val metaRangeSq = metaRange * metaRange
            val metaFar = minOf(farPlane, metaRange + 8f)
            val metaCandidates = ArrayList<ProjectedWorldLabel>(RenderMetadataOverlayCollector.DEFAULT_MAX_METADATA_LABELS)
            val nearby = ArrayList<SimObject>()
            scene.queryVisibleWorldObjects(
                camX = pose.eye.x,
                camY = pose.eye.y,
                camZ = pose.eye.z,
                maxDistanceMeters = metaRange,
                culler = null,
                outObjects = nearby,
            )
            for (obj in nearby) {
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
                if (distSq > metaRangeSq) continue
                val distMeters = sqrt(distSq)
                val metricText = RenderMetadataOverlayCollector.formatProjectedMetadataText(
                    obj = obj,
                    effectiveMask = renderMetadataLabelMask,
                    distanceMeters = distMeters,
                    strings = renderMetadataStrings,
                ) ?: continue
                val anchorX = worldPos.x
                val anchorY = worldPos.y
                val anchor = Vec3(anchorX, anchorY, worldPos.z + resolved.halfHeight + HOVER_TEXT_Z_OFFSET)
                val projected = projectPointWithBasis(
                    worldPoint = anchor,
                    eye = pose.eye,
                    fwd = fwd,
                    right = right,
                    camUp = camUp,
                    tanHalfFov = tanHalfFov,
                    safeAspect = safeAspect,
                    nearPlane = nearPlane,
                    farPlane = metaFar,
                    viewportOffsetX = viewportOffsetX,
                    vpWidth = vpWidth,
                    height = height,
                ) ?: continue
                metaCandidates += ProjectedWorldLabel(
                    localId = obj.localId xor 0x524D_4554_0000_0000L,
                    kind = ProjectedWorldLabelKind.RENDER_METADATA,
                    text = metricText,
                    secondaryText = null,
                    textColorArgb = 0xFF7DD3FC.toInt(),
                    screenX = projected.x,
                    screenY = projected.y,
                    distanceMeters = distMeters,
                    objectFullId = obj.fullId,
                )
            }
            if (metaCandidates.size > 1) {
                metaCandidates.sortBy { it.distanceMeters }
            }
            val metaCap = RenderMetadataOverlayCollector.DEFAULT_MAX_METADATA_LABELS
                .coerceAtMost((maxLabels - selectedVoiceLabels.size - selectedSpatialPinLabels.size).coerceAtLeast(0))
            if (metaCandidates.size > metaCap) {
                ArrayList(metaCandidates.subList(0, metaCap))
            } else {
                metaCandidates
            }
        } else {
            emptyList()
        }

        if (selectedVoiceLabels.isEmpty() && selectedSpatialPinLabels.isEmpty() && selectedRenderMetadataLabels.isEmpty()) {
            if (candidates.size <= 1) return candidates
            candidates.sortBy { it.distanceMeters }
            return if (candidates.size > maxLabels) {
                ArrayList(candidates.subList(0, maxLabels))
            } else {
                candidates
            }
        }

        val reservedCount = selectedVoiceLabels.size + selectedSpatialPinLabels.size + selectedRenderMetadataLabels.size
        val remainingSlots = (maxLabels - reservedCount).coerceAtLeast(0)
        candidates.sortBy { it.distanceMeters }
        val combined = ArrayList<ProjectedWorldLabel>(minOf(candidates.size, remainingSlots) + reservedCount)
        for (i in 0 until minOf(candidates.size, remainingSlots)) {
            combined += candidates[i]
        }
        combined.addAll(selectedVoiceLabels)
        combined.addAll(selectedSpatialPinLabels)
        combined.addAll(selectedRenderMetadataLabels)
        combined.sortBy { it.distanceMeters }
        return combined
    }

    private data class VoiceCaptionBubbleCandidate(
        val label: ProjectedWorldLabel,
        val isLive: Boolean,
        val intensity: Float,
        val timestampMs: Long,
    )

    private fun computeVoiceCaptionAlpha(
        input: ProjectedVoiceCaptionInput,
        nowMs: Long,
        fadeDurationMs: Long,
    ): Float {
        if (!input.isFinal) return 1f
        if (nowMs <= 0L || fadeDurationMs <= 0L) return FINALIZED_VOICE_BUBBLE_BASE_ALPHA
        val ageMs = (nowMs - input.timestampMs).coerceAtLeast(0L)
        if (ageMs >= fadeDurationMs) return 0f
        val remainingMs = fadeDurationMs - ageMs
        val fadeWindowMs = minOf(MAX_VOICE_CAPTION_FADE_WINDOW_MS, fadeDurationMs / 2L).coerceAtLeast(1L)
        val fadeFactor = if (remainingMs < fadeWindowMs) {
            (remainingMs.toFloat() / fadeWindowMs.toFloat()).coerceIn(0f, 1f)
        } else {
            1f
        }
        return (FINALIZED_VOICE_BUBBLE_BASE_ALPHA * fadeFactor).coerceIn(0f, 1f)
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
                a.secondaryText != b.secondaryText ||
                a.avatarFullId != b.avatarFullId ||
                a.arcScore != b.arcScore ||
                a.complexitySeverity != b.complexitySeverity ||
                a.isJellyDoll != b.isJellyDoll ||
                a.isLiveVoice != b.isLiveVoice ||
                a.isTyping != b.isTyping ||
                a.pinId != b.pinId ||
                a.pinCategory != b.pinCategory ||
                a.pinColorArgb != b.pinColorArgb ||
                a.objectFullId != b.objectFullId ||
                a.budgetSeverity != b.budgetSeverity ||
                a.budgetMetric != b.budgetMetric ||
                a.budgetMetricLabel != b.budgetMetricLabel ||
                a.groupTitle != b.groupTitle ||
                a.nameplateAccentKind != b.nameplateAccentKind ||
                a.nameplateAccentColorArgb != b.nameplateAccentColorArgb ||
                a.voiceEnabled != b.voiceEnabled ||
                a.voiceSpeaking != b.voiceSpeaking ||
                a.voiceMuted != b.voiceMuted ||
                voiceLevelBand(a.voiceLevel, a.voiceSpeaking, a.voiceMuted) !=
                voiceLevelBand(b.voiceLevel, b.voiceSpeaking, b.voiceMuted)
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
        mouselookSelfVisibility: MouselookSelfVisibilitySnapshot? = null,
        isRiggedProvider: (SimObject) -> Boolean = { false },
        riggedHalfExtentsProvider: (SimObject) -> Vec3? = { null },
        maxAvatarDistanceMeters: Float? = null,
        isolatedLocalId: Long? = null,
        avatarVisibilityFilter: AvatarVisibilityFilter? = null,
    ): List<ProjectedScriptErrorBadge> = projectScriptErrorBadgesImpl(
        scene = scene,
        groups = groups,
        selfAvatarId = selfAvatarId,
        pose = pose,
        fovDegrees = fovDegrees,
        nearPlane = nearPlane,
        farPlane = farPlane,
        selfLocalId = selfLocalId,
        width = width,
        height = height,
        nowNanos = nowNanos,
        derenderedIds = derenderedIds,
        maxBadges = maxBadges,
        maxDistanceMeters = maxDistanceMeters,
        viewportOffsetX = viewportOffsetX,
        viewportWidth = viewportWidth,
        avatarPoseProvider = avatarPoseProvider,
        hideSelfAttachments = hideSelfAttachments,
        hideSelfHeadOnly = hideSelfHeadOnly,
        mouselookSelfVisibility = mouselookSelfVisibility,
        isRiggedProvider = isRiggedProvider,
        riggedHalfExtentsProvider = riggedHalfExtentsProvider,
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        avatarVisibilityFilter = avatarVisibilityFilter,
    )

    /** Returns true when [next] differs visually from [previous] script error badges. */
    fun scriptErrorBadgesChanged(
        previous: List<ProjectedScriptErrorBadge>,
        next: List<ProjectedScriptErrorBadge>,
        positionChangeThresholdPx: Float = POSITION_CHANGE_THRESHOLD_PX,
    ): Boolean = scriptErrorBadgesChangedImpl(previous, next, positionChangeThresholdPx)

    /**
     * Project active incoming `EffectLookAt` [targets] into a bounded list of closest in-frustum
     * [ProjectedLookAtCrosshair] markers. Honors [hideOwnCrosshair], omits `displayName` whenever
     * `!showNames || !allowAvatarNames`, and optionally projects source avatar eye anchors when
     * [showTargetLines] is enabled.
     */
    fun projectLookAtCrosshairs(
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
        nowNanos: Long = System.nanoTime(),
        maxCrosshairs: Int = MAX_VISIBLE_LOOKAT_CROSSHAIRS,
        maxDistanceMeters: Float = MAX_DISTANCE_METERS,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
        selfLocalId: Long? = null,
        maxAvatarDistanceMeters: Float? = null,
        isolatedLocalId: Long? = null,
        avatarVisibilityFilter: AvatarVisibilityFilter? = null,
    ): List<ProjectedLookAtCrosshair> = projectLookAtCrosshairsImpl(
        scene = scene,
        targets = targets,
        selfAvatarId = selfAvatarId,
        regionHandle = regionHandle,
        knownNameProvider = knownNameProvider,
        pose = pose,
        fovDegrees = fovDegrees,
        nearPlane = nearPlane,
        farPlane = farPlane,
        width = width,
        height = height,
        showNames = showNames,
        allowAvatarNames = allowAvatarNames,
        hideOwnCrosshair = hideOwnCrosshair,
        showTargetLines = showTargetLines,
        nowNanos = nowNanos,
        maxCrosshairs = maxCrosshairs,
        maxDistanceMeters = maxDistanceMeters,
        viewportOffsetX = viewportOffsetX,
        viewportWidth = viewportWidth,
        selfLocalId = selfLocalId,
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        avatarVisibilityFilter = avatarVisibilityFilter,
    )

    /** Returns true when [next] differs visually from [previous] LookAt crosshairs. */
    fun lookAtCrosshairsChanged(
        previous: List<ProjectedLookAtCrosshair>,
        next: List<ProjectedLookAtCrosshair>,
    ): Boolean = lookAtCrosshairsChangedImpl(previous, next)

    internal fun resolveLookAtColorArgb(
        sourceId: UUID,
        packetColorArgb: Int,
    ): Int = resolveLookAtColorArgbImpl(sourceId, packetColorArgb)

    /**
     * Project active `EffectPointAt` [targets] into a bounded list of closest in-frustum
     * [ProjectedPointAtBeam] segments. Uses the source avatar's hand/torso anchor when visible
     * and falls back to a lower-center viewport anchor for self when the local avatar is behind
     * the camera (e.g. mouselook or close-up Build Studio editing).
     */
    fun projectPointAtBeams(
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
        nowNanos: Long = System.nanoTime(),
        maxBeams: Int = MAX_VISIBLE_POINTAT_BEAMS,
        maxDistanceMeters: Float = MAX_DISTANCE_METERS,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
        selfLocalId: Long? = null,
        maxAvatarDistanceMeters: Float? = null,
        isolatedLocalId: Long? = null,
        avatarVisibilityFilter: AvatarVisibilityFilter? = null,
    ): List<ProjectedPointAtBeam> = projectPointAtBeamsImpl(
        scene = scene,
        targets = targets,
        selfAvatarId = selfAvatarId,
        regionHandle = regionHandle,
        pose = pose,
        fovDegrees = fovDegrees,
        nearPlane = nearPlane,
        farPlane = farPlane,
        width = width,
        height = height,
        nowNanos = nowNanos,
        maxBeams = maxBeams,
        maxDistanceMeters = maxDistanceMeters,
        viewportOffsetX = viewportOffsetX,
        viewportWidth = viewportWidth,
        selfLocalId = selfLocalId,
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        avatarVisibilityFilter = avatarVisibilityFilter,
    )

    /** Returns true when [next] differs visually from [previous] PointAt selection beams. */
    fun pointAtBeamsChanged(
        previous: List<ProjectedPointAtBeam>,
        next: List<ProjectedPointAtBeam>,
    ): Boolean = pointAtBeamsChangedImpl(previous, next)

    /**
     * Computes the normalized fade alpha (`0f..1f`) for an overhead chat bubble of age [ageMs]
     * under configured display duration [durationMs]. Bubbles stay opaque during the hold period
     * and fade linearly to `0f` over the final fade window (`min(2s, duration / 3)`).
     */
    fun computeChatBubbleAlpha(
        ageMs: Long,
        durationMs: Long,
    ): Float = computeChatBubbleAlphaImpl(ageMs, durationMs)

    /** Returns the effective maximum culling distance in meters for [chatType]. */
    fun maxChatBubbleDistanceMeters(
        chatType: Int,
        maxDistanceMeters: Float = MAX_DISTANCE_METERS,
    ): Float = maxChatBubbleDistanceMetersImpl(chatType, maxDistanceMeters)

    internal fun sanitizeHoverText(raw: String?): String? = sanitizeHoverTextImpl(raw)

    fun formatDistanceMeters(
        distanceMeters: Float,
        locale: Locale = Locale.getDefault(),
    ): String = formatDistanceMetersImpl(distanceMeters, locale)
}

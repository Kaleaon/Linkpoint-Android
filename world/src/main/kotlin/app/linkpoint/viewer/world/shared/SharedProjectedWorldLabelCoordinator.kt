package app.linkpoint.viewer.world.shared

import app.linkpoint.core.LookAtTargetState
import app.linkpoint.core.PointAtTargetState
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.model.OverheadChatUtterance
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarNameplateMode
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.NameplateAccentKind
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Shared, backend-agnostic coordinator for 2D projected world labels (object hover text and avatar
 * nameplates) composed by both Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 *
 * Owns the [projectedWorldLabels] flow, visibility/policy toggles, immediate pruning on flag
 * disable, update throttling, stereo left-eye viewport selection, and stop-time cleanup.
 */
class SharedProjectedWorldLabelCoordinator {
    private val _projectedWorldLabels = MutableStateFlow<List<ProjectedWorldLabel>>(emptyList())
    val projectedWorldLabels: StateFlow<List<ProjectedWorldLabel>> = _projectedWorldLabels.asStateFlow()

    private val _projectedScriptErrorBadges = MutableStateFlow<List<ProjectedScriptErrorBadge>>(emptyList())
    val projectedScriptErrorBadges: StateFlow<List<ProjectedScriptErrorBadge>> = _projectedScriptErrorBadges.asStateFlow()

    private val _projectedLookAtCrosshairs = MutableStateFlow<List<ProjectedLookAtCrosshair>>(emptyList())
    val projectedLookAtCrosshairs: StateFlow<List<ProjectedLookAtCrosshair>> = _projectedLookAtCrosshairs.asStateFlow()

    private val _projectedPointAtBeams = MutableStateFlow<List<ProjectedPointAtBeam>>(emptyList())
    val projectedPointAtBeams: StateFlow<List<ProjectedPointAtBeam>> = _projectedPointAtBeams.asStateFlow()

    @Volatile private var lastProjectedLabelsNanos = 0L

    @Volatile private var lastMaxAvatarDistanceMeters: Float? = null

    @Volatile private var lastIsolatedLocalId: Long? = null

    @Volatile private var lastRenderFriendsOnly: Boolean = false

    @Volatile private var lastFriendAvatarIds: Set<UUID> = emptySet()

    @Volatile private var lastAvatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap()

    @Volatile var renderMetadataStringsProvider: (() -> RenderMetadataOverlayStrings)? = null

    @Volatile var showWorldHoverTextLabels: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var showHudHoverTextLabels: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    var showHoverTextLabels: Boolean
        get() = showWorldHoverTextLabels && showHudHoverTextLabels
        set(value) {
            showWorldHoverTextLabels = value
            showHudHoverTextLabels = value
        }

    @Volatile var showAvatarNameplateLabels: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var allowAvatarNameplateLabels: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                    pruneLookAtNamesImmediate()
                }
            }
        }

    @Volatile var avatarNameplateConfig: AvatarNameplateRenderConfig = AvatarNameplateRenderConfig.DEFAULT
        set(value) {
            if (field != value) {
                val enteringBrief = field.mode != AvatarNameplateMode.BRIEFLY && value.mode == AvatarNameplateMode.BRIEFLY
                field = value
                lastProjectedLabelsNanos = 0L
                if (enteringBrief) {
                    synchronized(briefRevealLock) {
                        seenAvatarIds.clear()
                    }
                }
                pruneProjectedLabelsImmediate()
            }
        }

    @Volatile private var lastSelfAvatarId: UUID? = null

    private val briefRevealLock = Any()
    private val briefRevealTimestampsMs = HashMap<UUID, Long>()
    private val seenAvatarIds = HashSet<UUID>()
    private val lastChatTimestampBySpeaker = HashMap<UUID, Long>()
    private val lastVoiceTimestampBySpeaker = HashMap<UUID, Long>()

    fun revealAvatarNameplate(avatarId: UUID, nowMs: Long = System.currentTimeMillis()) {
        synchronized(briefRevealLock) {
            briefRevealTimestampsMs[avatarId] = nowMs
            seenAvatarIds.add(avatarId)
        }
        lastProjectedLabelsNanos = 0L
    }

    @Volatile var showComplexityXRay: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var showObjectBudgetXRay: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var objectBudgetBadges: Map<Long, ObjectBudgetBadgeData> = emptyMap()
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (value.isEmpty()) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var showLookAtCrosshairs: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value && _projectedLookAtCrosshairs.value.isNotEmpty()) {
                    _projectedLookAtCrosshairs.value = emptyList()
                }
            }
        }

    @Volatile var showSelectionBeam: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value && _projectedPointAtBeams.value.isNotEmpty()) {
                    _projectedPointAtBeams.value = emptyList()
                }
            }
        }

    @Volatile var showLookAtNames: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneLookAtNamesImmediate()
                }
            }
        }

    @Volatile var hideOwnLookAtCrosshair: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (value && _projectedLookAtCrosshairs.value.any { it.isSelf }) {
                    _projectedLookAtCrosshairs.value = _projectedLookAtCrosshairs.value.filterNot { it.isSelf }
                }
            }
        }

    @Volatile var showLookAtLines: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
            }
        }

    @Volatile var showChatBubbleLabels: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var allowChatBubbleLabels: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var showObjectChatBubbleLabels: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
            }
        }

    @Volatile var chatBubbleOpacity: Float = WorldLabelProjector.DEFAULT_CHAT_BUBBLE_OPACITY
        set(value) {
            field = value.coerceIn(
                WorldLabelProjector.MIN_CHAT_BUBBLE_OPACITY,
                WorldLabelProjector.MAX_CHAT_BUBBLE_OPACITY,
            )
        }

    @Volatile var chatBubbleFadeDurationMs: Long = WorldLabelProjector.DEFAULT_CHAT_BUBBLE_FADE_DURATION_MS
        set(value) {
            val clamped = value.coerceAtLeast(1_000L)
            if (field != clamped) {
                field = clamped
                lastProjectedLabelsNanos = 0L
            }
        }

    @Volatile var showVoiceCaptionBubbles: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var allowVoiceCaptionBubbles: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var voiceCaptionInputs: Map<UUID, ProjectedVoiceCaptionInput> = emptyMap()
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (value.isEmpty()) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var voiceCaptionFadeDurationMs: Long = WorldLabelProjector.DEFAULT_VOICE_CAPTION_FADE_DURATION_MS
        set(value) {
            val clamped = value.coerceAtLeast(1_000L)
            if (field != clamped) {
                field = clamped
                lastProjectedLabelsNanos = 0L
            }
        }

    @Volatile var showSpatialPinLabels: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (!value) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var spatialPins: List<SpatialPin> = emptyList()
        set(value) {
            if (field != value) {
                field = value
                lastProjectedLabelsNanos = 0L
                if (value.isEmpty()) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var renderMetadataMask: Int = 0
        set(value) {
            val sanitized = value and RenderMetadataOverlay.PROJECTED_LABEL_MASK
            if (field != sanitized) {
                field = sanitized
                lastProjectedLabelsNanos = 0L
                if (sanitized == 0) {
                    pruneProjectedLabelsImmediate()
                }
            }
        }

    @Volatile var renderMetadataRangeMeters: Float = RenderDebugFilter.DEFAULT_RENDER_METADATA_RANGE_METERS
        set(value) {
            val clamped = value.coerceIn(
                RenderDebugFilter.MIN_RENDER_METADATA_RANGE_METERS,
                RenderDebugFilter.MAX_RENDER_METADATA_RANGE_METERS,
            )
            if (field != clamped) {
                field = clamped
                lastProjectedLabelsNanos = 0L
            }
        }

    /** Reset throttle state and clear any published projected labels (called when rendering stops). */
    fun reset() {
        lastProjectedLabelsNanos = 0L
        lastMaxAvatarDistanceMeters = null
        lastIsolatedLocalId = null
        lastRenderFriendsOnly = false
        lastFriendAvatarIds = emptySet()
        lastAvatarOverrides = emptyMap()
        if (_projectedWorldLabels.value.isNotEmpty()) {
            _projectedWorldLabels.value = emptyList()
        }
        if (_projectedScriptErrorBadges.value.isNotEmpty()) {
            _projectedScriptErrorBadges.value = emptyList()
        }
        if (_projectedLookAtCrosshairs.value.isNotEmpty()) {
            _projectedLookAtCrosshairs.value = emptyList()
        }
        if (_projectedPointAtBeams.value.isNotEmpty()) {
            _projectedPointAtBeams.value = emptyList()
        }
    }

    /**
     * Project and publish nearby world labels from [session], honoring throttle intervals, stereo
     * left-eye viewport half-width, cubemap suppression, and visibility flags.
     */
    fun update(
        session: ViewerSession,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        selfLocalId: Long?,
        viewportWidth: Int,
        viewportHeight: Int,
        nowNanos: Long,
        destroyed: Boolean,
        cubemapPoseOverride: CameraPose?,
        stereoPreviewEnabled: Boolean,
        lastStereoEyes: Pair<CameraPose, CameraPose>?,
        derenderedIds: Set<UUID> = emptySet(),
        hudHoverLabelsProvider: (() -> List<ProjectedWorldLabel>)? = null,
        avatarPoseProvider: (Long) -> AvatarPose? = { null },
        hideSelfAttachments: Boolean = false,
        hideSelfHeadOnly: Boolean = false,
        minUpdateIntervalNanos: Long = WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS,
        maxLabels: Int = WorldLabelProjector.MAX_VISIBLE_LABELS,
        maxScriptErrorBadges: Int = WorldLabelProjector.MAX_VISIBLE_SCRIPT_ERROR_BADGES,
        maxDistanceMeters: Float = WorldLabelProjector.MAX_DISTANCE_METERS,
        positionChangeThresholdPx: Float = WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX,
        nowMs: Long = System.currentTimeMillis(),
        mouselookSelfVisibility: MouselookSelfVisibilitySnapshot? = null,
        avatarComplexityProvider: (Long) -> AvatarComplexityReport? = { null },
        maxAvatarComplexity: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
        isRiggedProvider: (SimObject) -> Boolean = { false },
        riggedHalfExtentsProvider: (SimObject) -> Vec3? = { null },
        maxAvatarDistanceMeters: Float? = null,
        isolatedLocalId: Long? = null,
        avatarVisibilityFilter: AvatarVisibilityFilter? = null,
        renderMetadataStrings: RenderMetadataOverlayStrings? = null,
    ) {
        val includeBubbles = showChatBubbleLabels && allowChatBubbleLabels
        val activeUtterances = if (includeBubbles) {
            session.activeOverheadChatUtterances(
                nowMs = nowMs,
                maxAgeMs = chatBubbleFadeDurationMs,
                includeObjects = showObjectChatBubbleLabels,
            )
        } else {
            emptyMap()
        }
        val activeVoiceParticipants = if (session.voice.state.value == VoiceSessionState.CONNECTED) {
            session.voice.participants.value
        } else {
            emptyMap()
        }
        update(
            scene = session.scene,
            selfAvatarId = session.selfId,
            knownNameProvider = { id -> session.knownName(id) },
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = nearPlane,
            farPlane = farPlane,
            selfLocalId = selfLocalId,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            nowNanos = nowNanos,
            destroyed = destroyed,
            cubemapPoseOverride = cubemapPoseOverride,
            stereoPreviewEnabled = stereoPreviewEnabled,
            lastStereoEyes = lastStereoEyes,
            derenderedIds = derenderedIds,
            hudHoverLabelsProvider = hudHoverLabelsProvider,
            avatarPoseProvider = avatarPoseProvider,
            hideSelfAttachments = hideSelfAttachments,
            hideSelfHeadOnly = hideSelfHeadOnly,
            scriptDebugGroups = session.scriptDebugState.value.groups,
            lookAtTargets = session.lookAtTargets.value,
            pointAtTargets = session.pointAtTargets.value,
            regionHandle = session.region.value?.handle ?: 0L,
            minUpdateIntervalNanos = minUpdateIntervalNanos,
            maxLabels = maxLabels,
            maxScriptErrorBadges = maxScriptErrorBadges,
            maxDistanceMeters = maxDistanceMeters,
            positionChangeThresholdPx = positionChangeThresholdPx,
            overheadChatUtterances = activeUtterances,
            nowMs = nowMs,
            mouselookSelfVisibility = mouselookSelfVisibility,
            avatarComplexityProvider = avatarComplexityProvider,
            maxAvatarComplexity = maxAvatarComplexity,
            localTypingPeerIds = session.localTypingPeers.value.keys,
            isRiggedProvider = isRiggedProvider,
            riggedHalfExtentsProvider = riggedHalfExtentsProvider,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            isolatedLocalId = isolatedLocalId,
            avatarVisibilityFilter = avatarVisibilityFilter,
            voiceParticipants = activeVoiceParticipants,
            renderMetadataStrings = renderMetadataStrings,
        )
    }

    /**
     * Pure [SceneStore] overload of [update] for deterministic JVM testing without a live
     * [ViewerSession].
     */
    fun update(
        scene: SceneStore,
        selfAvatarId: UUID?,
        knownNameProvider: (UUID) -> String?,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        selfLocalId: Long?,
        viewportWidth: Int,
        viewportHeight: Int,
        nowNanos: Long,
        destroyed: Boolean,
        cubemapPoseOverride: CameraPose?,
        stereoPreviewEnabled: Boolean,
        lastStereoEyes: Pair<CameraPose, CameraPose>?,
        derenderedIds: Set<UUID> = emptySet(),
        hudHoverLabelsProvider: (() -> List<ProjectedWorldLabel>)? = null,
        avatarPoseProvider: (Long) -> AvatarPose? = { null },
        hideSelfAttachments: Boolean = false,
        hideSelfHeadOnly: Boolean = false,
        scriptDebugGroups: List<ScriptDebugObjectGroup> = emptyList(),
        lookAtTargets: List<LookAtTargetState> = emptyList(),
        pointAtTargets: List<PointAtTargetState> = emptyList(),
        regionHandle: Long = 0L,
        minUpdateIntervalNanos: Long = WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS,
        maxLabels: Int = WorldLabelProjector.MAX_VISIBLE_LABELS,
        maxScriptErrorBadges: Int = WorldLabelProjector.MAX_VISIBLE_SCRIPT_ERROR_BADGES,
        maxDistanceMeters: Float = WorldLabelProjector.MAX_DISTANCE_METERS,
        positionChangeThresholdPx: Float = WorldLabelProjector.POSITION_CHANGE_THRESHOLD_PX,
        overheadChatUtterances: Map<UUID, List<OverheadChatUtterance>> = emptyMap(),
        nowMs: Long = 0L,
        mouselookSelfVisibility: MouselookSelfVisibilitySnapshot? = null,
        avatarComplexityProvider: (Long) -> AvatarComplexityReport? = { null },
        maxAvatarComplexity: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
        localTypingPeerIds: Set<UUID> = emptySet(),
        isRiggedProvider: (SimObject) -> Boolean = { false },
        riggedHalfExtentsProvider: (SimObject) -> Vec3? = { null },
        maxAvatarDistanceMeters: Float? = null,
        isolatedLocalId: Long? = null,
        avatarVisibilityFilter: AvatarVisibilityFilter? = null,
        voiceParticipants: Map<UUID, VoiceParticipant> = emptyMap(),
        renderMetadataStrings: RenderMetadataOverlayStrings? = null,
    ) {
        val allowWorldHover = showWorldHoverTextLabels
        val allowHudHover = showHudHoverTextLabels
        val allowAnyHover = allowWorldHover || allowHudHover
        lastSelfAvatarId = selfAvatarId
        val nameplateConfig = avatarNameplateConfig
        val showAvatars = showAvatarNameplateLabels && nameplateConfig.mode.isEnabled
        val allowAvatarNames = allowAvatarNameplateLabels
        val xrayEnabled = showComplexityXRay
        val allowAvatars = (showAvatars && allowAvatarNames) || xrayEnabled
        val showBubbles = showChatBubbleLabels
        val allowBubbles = allowChatBubbleLabels
        val includeBubbles = showBubbles && allowBubbles
        val showVoiceBubbles = showVoiceCaptionBubbles
        val allowVoiceBubbles = allowVoiceCaptionBubbles
        val activeVoiceInputs = voiceCaptionInputs
        val includeVoiceBubbles = showVoiceBubbles && allowVoiceBubbles && activeVoiceInputs.isNotEmpty()
        val activeSpatialPins = spatialPins
        val includeSpatialPins = showSpatialPinLabels && activeSpatialPins.isNotEmpty()
        val activeObjectBudgetBadges = objectBudgetBadges
        val includeObjectBudget = showObjectBudgetXRay && activeObjectBudgetBadges.isNotEmpty()
        val activeRenderMetadataMask = renderMetadataMask
        val activeRenderMetadataRange = renderMetadataRangeMeters
        val includeRenderMetadata = (activeRenderMetadataMask and RenderMetadataOverlay.PROJECTED_LABEL_MASK) != 0 &&
            activeRenderMetadataRange > 0f
        val hasScriptErrors = scriptDebugGroups.any { it.errorCount > 0 }
        val wantLookAt = showLookAtCrosshairs && lookAtTargets.isNotEmpty()
        val wantPointAt = showSelectionBeam && pointAtTargets.isNotEmpty()
        if (destroyed || cubemapPoseOverride != null || viewportWidth <= 0 || viewportHeight <= 0) {
            if (_projectedWorldLabels.value.isNotEmpty()) {
                _projectedWorldLabels.value = emptyList()
            }
            if (_projectedScriptErrorBadges.value.isNotEmpty()) {
                _projectedScriptErrorBadges.value = emptyList()
            }
            if (_projectedLookAtCrosshairs.value.isNotEmpty()) {
                _projectedLookAtCrosshairs.value = emptyList()
            }
            if (_projectedPointAtBeams.value.isNotEmpty()) {
                _projectedPointAtBeams.value = emptyList()
            }
            return
        }
        if (!allowAnyHover &&
            !allowAvatars &&
            !includeBubbles &&
            !includeVoiceBubbles &&
            !includeSpatialPins &&
            !includeObjectBudget &&
            !includeRenderMetadata
        ) {
            if (_projectedWorldLabels.value.isNotEmpty()) {
                _projectedWorldLabels.value = emptyList()
            }
            if (!hasScriptErrors && !wantLookAt && !wantPointAt) {
                if (_projectedScriptErrorBadges.value.isNotEmpty()) {
                    _projectedScriptErrorBadges.value = emptyList()
                }
                if (_projectedLookAtCrosshairs.value.isNotEmpty()) {
                    _projectedLookAtCrosshairs.value = emptyList()
                }
                if (_projectedPointAtBeams.value.isNotEmpty()) {
                    _projectedPointAtBeams.value = emptyList()
                }
                return
            }
        }
        val effectiveVisibilityFilter = avatarVisibilityFilter ?: AvatarVisibilityFilter(
            renderFriendsOnly = false,
            friendAvatarIds = emptySet(),
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            isolatedLocalId = isolatedLocalId,
            selfLocalId = selfLocalId,
            ownAvatarId = selfAvatarId,
        )
        val normalizedMaxAvatarDistanceMeters = effectiveVisibilityFilter.normalizedMaxAvatarDistanceMeters
        val effectiveIsolatedLocalId = effectiveVisibilityFilter.isolatedLocalId
        if (normalizedMaxAvatarDistanceMeters != lastMaxAvatarDistanceMeters ||
            effectiveIsolatedLocalId != lastIsolatedLocalId ||
            effectiveVisibilityFilter.renderFriendsOnly != lastRenderFriendsOnly ||
            effectiveVisibilityFilter.friendAvatarIds != lastFriendAvatarIds ||
            effectiveVisibilityFilter.avatarOverrides != lastAvatarOverrides
        ) {
            lastMaxAvatarDistanceMeters = normalizedMaxAvatarDistanceMeters
            lastIsolatedLocalId = effectiveIsolatedLocalId
            lastRenderFriendsOnly = effectiveVisibilityFilter.renderFriendsOnly
            lastFriendAvatarIds = effectiveVisibilityFilter.friendAvatarIds
            lastAvatarOverrides = effectiveVisibilityFilter.avatarOverrides
            lastProjectedLabelsNanos = 0L
        }
        val effectiveUpdateIntervalNanos = minUpdateIntervalNanos.coerceAtLeast(0L)
        if (lastProjectedLabelsNanos != 0L &&
            nowNanos - lastProjectedLabelsNanos < effectiveUpdateIntervalNanos
        ) {
            return
        }
        lastProjectedLabelsNanos = nowNanos
        val isStereo = stereoPreviewEnabled && viewportWidth >= 2
        val activePose = if (isStereo) lastStereoEyes?.first ?: pose else pose
        val vpWidth = if (isStereo) (viewportWidth / 2).coerceAtLeast(1) else viewportWidth
        if (allowAnyHover ||
            allowAvatars ||
            includeBubbles ||
            includeVoiceBubbles ||
            includeSpatialPins ||
            includeObjectBudget ||
            includeRenderMetadata
        ) {
            val briefRevealSnapshot = if (showAvatars && allowAvatarNames && nameplateConfig.mode == AvatarNameplateMode.BRIEFLY) {
                updateBriefRevealTimestamps(
                    scene = scene,
                    nowMs = nowMs,
                    localTypingPeerIds = localTypingPeerIds,
                    overheadChatUtterances = overheadChatUtterances,
                    voiceCaptionInputs = activeVoiceInputs,
                    voiceParticipants = voiceParticipants,
                )
            } else {
                emptyMap()
            }
            val worldLabels = WorldLabelProjector.projectLabels(
                scene = scene,
                selfAvatarId = selfAvatarId,
                knownNameProvider = knownNameProvider,
                pose = activePose,
                fovDegrees = fovDegrees,
                nearPlane = nearPlane,
                farPlane = farPlane,
                selfLocalId = selfLocalId,
                width = viewportWidth,
                height = viewportHeight,
                showHoverText = allowWorldHover,
                showAvatarNameplates = showAvatars,
                allowAvatarNames = allowAvatarNames,
                nowNanos = nowNanos,
                derenderedIds = derenderedIds,
                maxLabels = maxLabels,
                maxDistanceMeters = maxDistanceMeters,
                viewportOffsetX = 0,
                viewportWidth = vpWidth,
                avatarPoseProvider = avatarPoseProvider,
                hideSelfAttachments = hideSelfAttachments,
                hideSelfHeadOnly = hideSelfHeadOnly,
                showChatBubbles = showBubbles,
                allowChatBubbles = allowBubbles,
                showObjectChatBubbles = showObjectChatBubbleLabels,
                chatBubbleFadeDurationMs = chatBubbleFadeDurationMs,
                nowMs = nowMs,
                overheadChatUtterances = overheadChatUtterances,
                mouselookSelfVisibility = mouselookSelfVisibility,
                showComplexityXRay = xrayEnabled,
                avatarComplexityProvider = avatarComplexityProvider,
                maxAvatarComplexity = maxAvatarComplexity,
                localTypingPeerIds = localTypingPeerIds,
                showVoiceCaptionBubbles = showVoiceBubbles,
                allowVoiceCaptionBubbles = allowVoiceBubbles,
                voiceCaptionInputs = activeVoiceInputs,
                voiceCaptionFadeDurationMs = voiceCaptionFadeDurationMs,
                isRiggedProvider = isRiggedProvider,
                riggedHalfExtentsProvider = riggedHalfExtentsProvider,
                showSpatialPins = showSpatialPinLabels,
                spatialPins = activeSpatialPins,
                showObjectBudgetXRay = showObjectBudgetXRay,
                objectBudgetBadges = activeObjectBudgetBadges,
                avatarNameplateConfig = nameplateConfig,
                briefRevealTimestampsMs = briefRevealSnapshot,
                renderMetadataMask = activeRenderMetadataMask,
                renderMetadataRangeMeters = activeRenderMetadataRange,
                renderMetadataStrings = renderMetadataStrings
                    ?: if (includeRenderMetadata) {
                        renderMetadataStringsProvider?.invoke() ?: RenderMetadataOverlayStrings.DEFAULT
                    } else {
                        RenderMetadataOverlayStrings.DEFAULT
                    },
                maxAvatarDistanceMeters = normalizedMaxAvatarDistanceMeters,
                isolatedLocalId = effectiveIsolatedLocalId,
                avatarVisibilityFilter = effectiveVisibilityFilter,
                voiceParticipants = voiceParticipants,
            )
            val hudLabels = if (allowHudHover && !stereoPreviewEnabled && hudHoverLabelsProvider != null) {
                hudHoverLabelsProvider()
            } else {
                emptyList()
            }
            val next = when {
                hudLabels.isEmpty() -> worldLabels

                worldLabels.isEmpty() -> hudLabels

                else -> ArrayList<ProjectedWorldLabel>(hudLabels.size + worldLabels.size).apply {
                    addAll(hudLabels)
                    addAll(worldLabels)
                }
            }
            if (WorldLabelProjector.labelsChanged(
                    previous = _projectedWorldLabels.value,
                    next = next,
                    positionChangeThresholdPx = positionChangeThresholdPx,
                )
            ) {
                _projectedWorldLabels.value = next
            }
        }
        val nextBadges = if (hasScriptErrors) {
            WorldLabelProjector.projectScriptErrorBadges(
                scene = scene,
                groups = scriptDebugGroups,
                selfAvatarId = selfAvatarId,
                pose = activePose,
                fovDegrees = fovDegrees,
                nearPlane = nearPlane,
                farPlane = farPlane,
                selfLocalId = selfLocalId,
                width = viewportWidth,
                height = viewportHeight,
                nowNanos = nowNanos,
                derenderedIds = derenderedIds,
                maxBadges = maxScriptErrorBadges,
                maxDistanceMeters = maxDistanceMeters,
                viewportOffsetX = 0,
                viewportWidth = vpWidth,
                avatarPoseProvider = avatarPoseProvider,
                hideSelfAttachments = hideSelfAttachments,
                hideSelfHeadOnly = hideSelfHeadOnly,
                mouselookSelfVisibility = mouselookSelfVisibility,
                isRiggedProvider = isRiggedProvider,
                riggedHalfExtentsProvider = riggedHalfExtentsProvider,
                maxAvatarDistanceMeters = normalizedMaxAvatarDistanceMeters,
                isolatedLocalId = effectiveIsolatedLocalId,
                avatarVisibilityFilter = effectiveVisibilityFilter,
            )
        } else {
            emptyList()
        }
        if (WorldLabelProjector.scriptErrorBadgesChanged(
                previous = _projectedScriptErrorBadges.value,
                next = nextBadges,
                positionChangeThresholdPx = positionChangeThresholdPx,
            )
        ) {
            _projectedScriptErrorBadges.value = nextBadges
        }
        val nextCrosshairs = if (wantLookAt) {
            WorldLabelProjector.projectLookAtCrosshairs(
                scene = scene,
                targets = lookAtTargets,
                selfAvatarId = selfAvatarId,
                regionHandle = regionHandle,
                knownNameProvider = knownNameProvider,
                pose = activePose,
                fovDegrees = fovDegrees,
                nearPlane = nearPlane,
                farPlane = farPlane,
                width = viewportWidth,
                height = viewportHeight,
                showNames = showLookAtNames,
                allowAvatarNames = allowAvatarNames,
                hideOwnCrosshair = hideOwnLookAtCrosshair,
                showTargetLines = showLookAtLines,
                nowNanos = nowNanos,
                viewportOffsetX = 0,
                viewportWidth = vpWidth,
                selfLocalId = selfLocalId,
                maxAvatarDistanceMeters = normalizedMaxAvatarDistanceMeters,
                isolatedLocalId = effectiveIsolatedLocalId,
                avatarVisibilityFilter = effectiveVisibilityFilter,
            )
        } else {
            emptyList()
        }
        if (WorldLabelProjector.lookAtCrosshairsChanged(_projectedLookAtCrosshairs.value, nextCrosshairs)) {
            _projectedLookAtCrosshairs.value = nextCrosshairs
        }
        val nextBeams = if (wantPointAt) {
            WorldLabelProjector.projectPointAtBeams(
                scene = scene,
                targets = pointAtTargets,
                selfAvatarId = selfAvatarId,
                regionHandle = regionHandle,
                pose = activePose,
                fovDegrees = fovDegrees,
                nearPlane = nearPlane,
                farPlane = farPlane,
                width = viewportWidth,
                height = viewportHeight,
                nowNanos = nowNanos,
                viewportOffsetX = 0,
                viewportWidth = vpWidth,
                selfLocalId = selfLocalId,
                maxAvatarDistanceMeters = normalizedMaxAvatarDistanceMeters,
                isolatedLocalId = effectiveIsolatedLocalId,
                avatarVisibilityFilter = effectiveVisibilityFilter,
            )
        } else {
            emptyList()
        }
        if (WorldLabelProjector.pointAtBeamsChanged(_projectedPointAtBeams.value, nextBeams)) {
            _projectedPointAtBeams.value = nextBeams
        }
    }

    private fun updateBriefRevealTimestamps(
        scene: SceneStore,
        nowMs: Long,
        localTypingPeerIds: Set<UUID>,
        overheadChatUtterances: Map<UUID, List<OverheadChatUtterance>>,
        voiceCaptionInputs: Map<UUID, ProjectedVoiceCaptionInput>,
        voiceParticipants: Map<UUID, VoiceParticipant>,
    ): Map<UUID, Long> = synchronized(briefRevealLock) {
        val presentIds = HashSet<UUID>()
        for (avatar in scene.avatars()) {
            val id = avatar.fullId ?: continue
            presentIds.add(id)
            if (seenAvatarIds.add(id)) {
                briefRevealTimestampsMs[id] = nowMs
            }
            if (id in localTypingPeerIds) {
                briefRevealTimestampsMs[id] = nowMs
            }
            val voiceParticipant = voiceParticipants[id]
            if (voiceParticipant != null && voiceParticipant.speaking && !voiceParticipant.muted) {
                briefRevealTimestampsMs[id] = nowMs
            }
            val latestChatTs = overheadChatUtterances[id]?.maxOfOrNull { it.timestampMs }
            if (latestChatTs != null) {
                val prevChatTs = lastChatTimestampBySpeaker[id]
                if (prevChatTs == null || latestChatTs > prevChatTs) {
                    lastChatTimestampBySpeaker[id] = latestChatTs
                    briefRevealTimestampsMs[id] = maxOf(briefRevealTimestampsMs[id] ?: 0L, latestChatTs)
                }
            }
            val voiceTs = voiceCaptionInputs[id]?.timestampMs
            if (voiceTs != null) {
                val prevVoiceTs = lastVoiceTimestampBySpeaker[id]
                if (prevVoiceTs == null || voiceTs > prevVoiceTs) {
                    lastVoiceTimestampBySpeaker[id] = voiceTs
                    briefRevealTimestampsMs[id] = maxOf(briefRevealTimestampsMs[id] ?: 0L, voiceTs)
                }
            }
        }
        seenAvatarIds.retainAll(presentIds)
        briefRevealTimestampsMs.keys.retainAll(presentIds)
        lastChatTimestampBySpeaker.keys.retainAll(presentIds)
        lastVoiceTimestampBySpeaker.keys.retainAll(presentIds)
        HashMap(briefRevealTimestampsMs)
    }

    private fun pruneLookAtNamesImmediate() {
        val current = _projectedLookAtCrosshairs.value
        if (current.isEmpty() || current.none { it.displayName != null }) return
        _projectedLookAtCrosshairs.value = current.map { it.copy(displayName = null) }
    }

    private fun pruneProjectedLabelsImmediate() {
        val current = _projectedWorldLabels.value
        if (current.isEmpty()) return
        val allowWorldHover = showWorldHoverTextLabels
        val allowHudHover = showHudHoverTextLabels
        val allowAnyHover = allowWorldHover || allowHudHover
        val allowAvatars = (showAvatarNameplateLabels && avatarNameplateConfig.mode.isEnabled && allowAvatarNameplateLabels) || showComplexityXRay
        val allowBubbles = showChatBubbleLabels && allowChatBubbleLabels
        val allowVoiceBubbles = showVoiceCaptionBubbles && allowVoiceCaptionBubbles && voiceCaptionInputs.isNotEmpty()
        val allowSpatialPins = showSpatialPinLabels && spatialPins.isNotEmpty()
        val allowObjectBudget = showObjectBudgetXRay && objectBudgetBadges.isNotEmpty()
        val allowRenderMetadata = (renderMetadataMask and RenderMetadataOverlay.PROJECTED_LABEL_MASK) != 0
        val filtered = if (
            !allowAnyHover &&
            !allowAvatars &&
            !allowBubbles &&
            !allowVoiceBubbles &&
            !allowSpatialPins &&
            !allowObjectBudget &&
            !allowRenderMetadata
        ) {
            emptyList()
        } else {
            current.mapNotNull { label ->
                when (label.kind) {
                    ProjectedWorldLabelKind.HOVER_TEXT -> label.takeIf { if (label.isHud) allowHudHover else allowWorldHover }

                    ProjectedWorldLabelKind.AVATAR_NAMEPLATE -> {
                        val isSelf = label.avatarFullId != null && label.avatarFullId == lastSelfAvatarId
                        val avatarNameAllowed = allowAvatarNameplateLabels &&
                            avatarNameplateConfig.nameVisibilityResolver(label.avatarFullId, isSelf)
                        if (!allowAvatars) {
                            null
                        } else if (!avatarNameAllowed && label.arcScore == null) {
                            null
                        } else {
                            val stripped = if (!showComplexityXRay && label.arcScore != null) {
                                label.copy(arcScore = null, complexitySeverity = null, isJellyDoll = false)
                            } else {
                                label
                            }
                            if (!avatarNameAllowed &&
                                (stripped.text.isNotEmpty() || stripped.isTyping || stripped.groupTitle != null || stripped.voiceEnabled)
                            ) {
                                stripped.copy(
                                    text = "",
                                    isTyping = false,
                                    groupTitle = null,
                                    nameplateAccentKind = NameplateAccentKind.NONE,
                                    nameplateAccentColorArgb = null,
                                    voiceEnabled = false,
                                    voiceSpeaking = false,
                                    voiceLevel = 0f,
                                    voiceMuted = false,
                                )
                            } else {
                                stripped
                            }
                        }
                    }

                    ProjectedWorldLabelKind.CHAT_BUBBLE -> label.takeIf { allowBubbles }

                    ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE -> label.takeIf { allowVoiceBubbles }

                    ProjectedWorldLabelKind.SPATIAL_PIN -> label.takeIf { allowSpatialPins }

                    ProjectedWorldLabelKind.OBJECT_BUDGET -> label.takeIf { allowObjectBudget }

                    ProjectedWorldLabelKind.RENDER_METADATA -> label.takeIf { allowRenderMetadata }
                }
            }
        }
        if (filtered != current) {
            _projectedWorldLabels.value = filtered
        }
    }
}

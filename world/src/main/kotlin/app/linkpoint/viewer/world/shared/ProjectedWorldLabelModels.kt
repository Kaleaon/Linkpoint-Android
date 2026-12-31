package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.NameplateAccentKind
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPinCategory
import java.util.UUID

/** Visual category for a 2D projected world label. */
enum class ProjectedWorldLabelKind {
    HOVER_TEXT,
    AVATAR_NAMEPLATE,
    CHAT_BUBBLE,
    VOICE_CAPTION_BUBBLE,
    SPATIAL_PIN,
    OBJECT_BUDGET,
    RENDER_METADATA,
}

/**
 * Budget badge input for one parcel root object projected as a
 * [ProjectedWorldLabelKind.OBJECT_BUDGET] heatmap marker during Object Budget X-Ray mode.
 */
data class ObjectBudgetBadgeData(
    val localId: Long,
    val fullId: UUID?,
    val objectName: String,
    val metric: ParcelBudgetMetric,
    val metricValueText: String,
    val severity: ParcelBudgetSeverity,
) {
    /** Accessible numeric + severity label pairing color with text (e.g. "18 LI · High"). */
    val badgeText: String
        get() = "$metricValueText · ${severity.shortLabel}"
}

/**
 * Active live or recent finalized voice caption input for a remote avatar, projected as a
 * [ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE] above the speaking avatar's nameplate.
 */
data class ProjectedVoiceCaptionInput(
    val speakerId: UUID,
    val text: String,
    val timestampMs: Long,
    val isFinal: Boolean,
    val intensity: Float = 1f,
)

/**
 * Screen-space projection of an in-world object hover text (`llSetText`), avatar nameplate,
 * fading overhead chat bubble, or live spatial voice caption bubble, produced by
 * [WorldLabelProjector] for both Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`)
 * and rendered by `ProjectedWorldLabelOverlay`.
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
    val avatarFullId: UUID? = null,
    val arcScore: Int? = null,
    val complexitySeverity: AvatarComplexitySeverity? = null,
    val isJellyDoll: Boolean = false,
    val isLiveVoice: Boolean = false,
    val isTyping: Boolean = false,
    val pinId: UUID? = null,
    val pinCategory: SpatialPinCategory? = null,
    val pinColorArgb: Int? = null,
    val objectFullId: UUID? = null,
    val budgetSeverity: ParcelBudgetSeverity? = null,
    val budgetMetric: ParcelBudgetMetric? = null,
    val budgetMetricLabel: String? = null,
    val groupTitle: String? = null,
    val nameplateAccentKind: NameplateAccentKind = NameplateAccentKind.NONE,
    val nameplateAccentColorArgb: Int? = null,
    val isHud: Boolean = false,
    val voiceEnabled: Boolean = false,
    val voiceSpeaking: Boolean = false,
    val voiceLevel: Float = 0f,
    val voiceMuted: Boolean = false,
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
 * Screen-space projection of an avatar's active `ViewerEffect` `EffectLookAt` target, rendered
 * by `ProjectedLookAtCrosshairOverlay` as a color-coded 2D crosshair with optional resident name
 * pill and dashed sightline from the source avatar.
 */
data class ProjectedLookAtCrosshair(
    val sourceId: UUID,
    val displayName: String?,
    val colorArgb: Int,
    val screenX: Float,
    val screenY: Float,
    val sourceScreenX: Float? = null,
    val sourceScreenY: Float? = null,
    val distanceMeters: Float,
    val isSelf: Boolean = false,
)

/**
 * Screen-space projection of an avatar's active `ViewerEffect` `EffectPointAt` selection beam,
 * rendered by `ProjectedPointAtBeamOverlay` as a glowing segmented beam and concentric target ring.
 */
data class ProjectedPointAtBeam(
    val sourceId: UUID,
    val targetId: UUID,
    val colorArgb: Int,
    val sourceScreenX: Float,
    val sourceScreenY: Float,
    val targetScreenX: Float,
    val targetScreenY: Float,
    val distanceMeters: Float,
    val pointAtType: Int,
    val isSelf: Boolean = false,
)

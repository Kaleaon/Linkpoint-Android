package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.SoundSourceOverrides
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.audio.SoundRadarMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.FrutigerAeroAccessibilityPolicy
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ViewportDualToneStrokeColors
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.theme.viewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.LiquidGlassCanvasFrameCache
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ScopedSoundPreviewEffect
import app.linkpoint.viewer.ui.components.SegmentedMeter
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.consumeModalSurfaceTaps
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.UUID
import kotlin.math.PI
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

internal const val SOUND_RADAR_OVERLAY_TEST_TAG = "world_sound_radar_overlay"
internal const val SOUND_RADAR_HINGE_PANE_TEST_TAG = "world_sound_radar_hinge_pane"
internal const val SOUND_RADAR_CANVAS_TEST_TAG = "world_sound_radar_canvas"
internal const val SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG = "world_sound_radar_caption_pills_canvas"
internal const val SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG = "world_sound_radar_edit_preview_lanes"
internal const val SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG = "world_sound_radar_quick_mute_popover"
internal const val SOUND_RADAR_QUICK_MUTE_DISMISS_TEST_TAG = "world_sound_radar_quick_mute_dismiss"
internal const val SOUND_RADAR_QUICK_MUTE_SLIDER_TEST_TAG = "world_sound_radar_quick_mute_slider"
internal const val SOUND_RADAR_QUICK_MUTE_BUTTON_TEST_TAG = "world_sound_radar_quick_mute_button"
internal const val SOUND_RADAR_QUICK_MUTE_OPEN_MIXER_TEST_TAG = "world_sound_radar_quick_mute_open_mixer"
internal const val SOUND_RADAR_QUICK_MUTE_CLOSE_TEST_TAG = "world_sound_radar_quick_mute_close"
internal const val SOUND_RADAR_BLIP_HIT_TARGET_DP: Float = 48f
internal const val SOUND_RADAR_RING_INSET_DP: Float = 14f
internal const val MAX_SOUND_RADAR_CAPTION_PILLS: Int = 3

/** Elevation threshold (`30°` in radians) above which vertical offset chevrons are rendered. */
internal const val SOUND_RADAR_ELEVATION_THRESHOLD_RAD: Float = (PI / 6.0).toFloat()

/** Minimum foreground and halo alpha floors maintaining >= 3.0:1 non-text contrast over any 3D backdrop. */
internal const val SOUND_RADAR_GUIDE_IDLE_ALPHA: Float = 0.84f
internal const val SOUND_RADAR_GUIDE_ACTIVE_ALPHA: Float = 0.94f
internal const val SOUND_RADAR_FRONT_TICK_ALPHA: Float = 1.0f
internal const val SOUND_RADAR_SIDE_TICK_ALPHA: Float = 0.88f
internal const val SOUND_RADAR_BLIP_MIN_ALPHA: Float = 0.88f
internal const val SOUND_RADAR_BLIP_MAX_ALPHA: Float = 1.0f
internal const val SOUND_RADAR_HALO_ALPHA: Float = 0.94f
internal const val SOUND_RADAR_EDIT_PREVIEW_LANE_ALPHA: Float = 0.72f

/**
 * Resolves contrast-verified dual-tone stroke and halo colors for [SoundRadarOverlay] edit-preview
 * safe lanes via [ColorScheme.viewportDualToneStrokeColors].
 */
internal fun resolveSoundRadarEditPreviewLaneStrokeColors(
    colorScheme: ColorScheme,
    guideRingActive: Color,
    look: ResolvedLook,
    extra: LinkpointColors,
): ViewportDualToneStrokeColors = colorScheme.viewportDualToneStrokeColors(
    strokeColor = guideRingActive,
    look = look,
    extra = extra,
    preferredStrokeAlpha = SOUND_RADAR_EDIT_PREVIEW_LANE_ALPHA,
)

/**
 * Lightweight, touch-passthrough peripheral 3D HUD sound and voice radar ring with optional
 * interactive per-blip quick-mute popover and off-screen directional voice caption pills.
 *
 * Collects [blipsFlow] locally so 10 Hz sound/voice ticks only redraw the Canvas without
 * recomposing the surrounding 3D world HUD.
 */
@Composable
internal fun SoundRadarOverlay(
    blipsFlow: StateFlow<List<SoundRadarBlip>>,
    visible: Boolean,
    hudTopClearance: Dp,
    hudBottomClearance: Dp,
    modifier: Modifier = Modifier,
    extraHudPadH: Dp = 0.dp,
    trailingDrawerClearance: Dp = 0.dp,
    projectedWorldLabelsFlow: StateFlow<List<ProjectedWorldLabel>>? = null,
    showRadarRing: Boolean = true,
    showEdgeVoiceCaptionPills: Boolean = false,
    allowVoiceSpeakerNames: Boolean = true,
    allowVoiceCaptions: Boolean = true,
    obstacleRects: List<HudRect> = emptyList(),
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    editPreviewMode: Boolean = false,
    sourceOverridesFlow: StateFlow<SoundSourceOverrides>? = null,
    onSetSourceGain: ((UUID, Float) -> Unit)? = null,
    onToggleSessionMute: ((UUID) -> Unit)? = null,
    onOpenMixer: (() -> Unit)? = null,
) {
    if (!visible) return
    LocalRecompositionObserver.current?.invoke("SoundRadarOverlay")
    val blips by blipsFlow.collectAsStateWithLifecycle()
    val sourceOverrides = sourceOverridesFlow?.collectAsStateWithLifecycle()?.value ?: SoundSourceOverrides()
    val onScreenVoiceSpeakerIds = if (showEdgeVoiceCaptionPills && projectedWorldLabelsFlow != null) {
        val initialSpeakerIds = remember(projectedWorldLabelsFlow) {
            SpeakerIdSet.of(extractOnScreenVoiceSpeakerIds(projectedWorldLabelsFlow.value))
        }
        val onScreenVoiceSpeakerIdsFlow = remember(projectedWorldLabelsFlow) {
            projectedWorldLabelsFlow
                .map { labels -> SpeakerIdSet.of(extractOnScreenVoiceSpeakerIds(labels)) }
                .distinctUntilChanged()
        }
        onScreenVoiceSpeakerIdsFlow.collectAsStateWithLifecycle(initialValue = initialSpeakerIds).value
    } else {
        SpeakerIdSet.EMPTY
    }
    SoundRadarOverlayContent(
        blips = blips,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = hudBottomClearance,
        extraHudPadH = extraHudPadH,
        trailingDrawerClearance = trailingDrawerClearance,
        onScreenVoiceSpeakerIds = onScreenVoiceSpeakerIds,
        showRadarRing = showRadarRing,
        showEdgeVoiceCaptionPills = showEdgeVoiceCaptionPills,
        allowVoiceSpeakerNames = allowVoiceSpeakerNames,
        allowVoiceCaptions = allowVoiceCaptions,
        obstacleRects = obstacleRects,
        scale = scale,
        editPreviewMode = editPreviewMode,
        sourceOverrides = sourceOverrides,
        onSetSourceGain = onSetSourceGain,
        onToggleSessionMute = onToggleSessionMute,
        onOpenMixer = onOpenMixer,
        modifier = modifier,
    )
}

@Composable
internal fun SoundRadarOverlayContent(
    blips: List<SoundRadarBlip>,
    hudTopClearance: Dp,
    hudBottomClearance: Dp,
    modifier: Modifier = Modifier,
    extraHudPadH: Dp = 0.dp,
    trailingDrawerClearance: Dp = 0.dp,
    onScreenVoiceSpeakerIds: SpeakerIdSet = SpeakerIdSet.EMPTY,
    showRadarRing: Boolean = true,
    showEdgeVoiceCaptionPills: Boolean = false,
    allowVoiceSpeakerNames: Boolean = true,
    allowVoiceCaptions: Boolean = true,
    obstacleRects: List<HudRect> = emptyList(),
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    editPreviewMode: Boolean = false,
    sourceOverrides: SoundSourceOverrides = SoundSourceOverrides(),
    onSetSourceGain: ((UUID, Float) -> Unit)? = null,
    onToggleSessionMute: ((UUID) -> Unit)? = null,
    onOpenMixer: (() -> Unit)? = null,
) {
    LocalRecompositionObserver.current?.invoke("SoundRadarOverlayContent")
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val minMetadataDp = remember(pack.key) { LpLayoutModel.geometryFor(pack.key).minMetadataDp }
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val aeroPolicy = remember(look, glassEnabled, highContrast) {
        FrutigerAeroAccessibilityPolicy.from(
            look = look,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    }
    val colors = remember(cs, lp, reducedMotion, highContrast) {
        resolveSoundRadarContrastColors(
            colorScheme = cs,
            extra = lp,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
        )
    }
    val aeroGlossColors = remember(cs, lp) { resolveFrutigerAeroGlossColors(cs, lp) }
    val aeroRingBase = remember(cs, look, aeroPolicy) {
        resolveSoundRadarAeroRingBase(
            colorScheme = cs,
            look = look,
            policy = aeroPolicy,
        )
    }
    val pillColors = remember(cs, lp, look, glassEnabled, highContrast) {
        resolveSoundRadarCaptionPillContrastColors(
            colorScheme = cs,
            extra = lp,
            look = look,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
        )
    }
    val pillFrameStyle = remember(pack, look, cs, lp, glassEnabled) {
        resolveViewportHoverTooltipFrameStyle(
            layout = pack,
            look = look,
            colorScheme = cs,
            extraColors = lp,
            glassEnabled = glassEnabled,
        )
    }
    val redactedSpeakerLabel = stringResource(R.string.social_voice_captions_speaker_redacted)
    val captionPills = remember(
        blips,
        onScreenVoiceSpeakerIds,
        showEdgeVoiceCaptionPills,
        allowVoiceSpeakerNames,
        allowVoiceCaptions,
        redactedSpeakerLabel,
    ) {
        if (!showEdgeVoiceCaptionPills) {
            emptyList()
        } else {
            selectOffScreenVoiceCaptionPills(
                blips = blips,
                onScreenVoiceSpeakerIds = onScreenVoiceSpeakerIds.ids,
                allowSpeakerNames = allowVoiceSpeakerNames,
                allowVoiceCaptions = allowVoiceCaptions,
                redactedSpeakerLabel = redactedSpeakerLabel,
            )
        }
    }
    val textMeasurer = rememberTextMeasurer(cacheSize = 24)
    val typography = MaterialTheme.typography
    val captionTextStyles = remember(typography, clampedScale, minMetadataDp) {
        resolveSoundRadarCaptionTextStyles(
            typography = typography,
            scale = clampedScale,
            minMetadataDp = minMetadataDp,
        )
    }
    val speakerStyle = captionTextStyles.speaker
    val distanceStyle = captionTextStyles.distance
    val captionStyle = captionTextStyles.caption
    val chevronPath = remember { Path() }
    val pillPath = remember { Path() }
    val liquidGlassFrameCache = remember { LiquidGlassCanvasFrameCache() }
    val interactiveBlipsEnabled = !editPreviewMode &&
        (onSetSourceGain != null || onToggleSessionMute != null || onOpenMixer != null)
    var selectedBlipSnapshot by remember { mutableStateOf<SoundRadarBlip?>(null) }
    var focusedBlipId by remember { mutableStateOf<String?>(null) }
    var restoreBlipFocusRequester by remember { mutableStateOf<FocusRequester?>(null) }
    val activeSelectedBlip = selectedBlipSnapshot?.let { snapshot ->
        val selectedKey = snapshot.mixerSourceKey ?: snapshot.sourceId
        blips.firstOrNull {
            it.kind != SoundRadarBlipKind.VOICE &&
                selectedKey != null &&
                (it.mixerSourceKey ?: it.sourceId) == selectedKey
        }
    }
    // Disconnect and region change clear published radar sources. Do not keep prior
    // source labels or permit a reused display identifier to inherit selection.
    LaunchedEffect(activeSelectedBlip == null, interactiveBlipsEnabled) {
        if (activeSelectedBlip == null || !interactiveBlipsEnabled) {
            selectedBlipSnapshot = null
        }
    }

    // Fixed outer inset (pack-invariant footprint): do not derive from the
    // density-varying textButtonHorizontalPadding button-interior token.
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val startPad = 8.dp + extraHudPadH
    val endPad = maxOf(8.dp + extraHudPadH, trailingDrawerClearance)
    HingeSafeOverlayFrame(
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        paneContentAlignment = Alignment.Center,
        paneTestTag = SOUND_RADAR_HINGE_PANE_TEST_TAG,
        modifier = modifier.fillMaxSize(),
    ) { overlayMetrics ->
        val isBookConstrained = overlayMetrics.isConstrained &&
            overlayMetrics.postureKind == DevicePostureKind.BOOK
        val isTabletopConstrained = overlayMetrics.isConstrained &&
            overlayMetrics.postureKind == DevicePostureKind.TABLETOP
        val effectiveEndPad = if (isBookConstrained) startPad else endPad
        val effectiveBottomPad = if (isTabletopConstrained) 0.dp else hudBottomClearance
        val paneOriginXdp = if (overlayMetrics.isConstrained) {
            with(density) { overlayMetrics.safePanePx.leftPx.toDp().value }
        } else {
            0f
        }
        val paneOriginYdp = if (overlayMetrics.isConstrained) {
            with(density) { overlayMetrics.safePanePx.topPx.toDp().value }
        } else {
            0f
        }
        val physicalLeftPad = if (isRtl) effectiveEndPad else startPad
        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = startPad,
                    end = effectiveEndPad,
                    top = hudTopClearance,
                    bottom = effectiveBottomPad,
                )
                .testTag(SOUND_RADAR_OVERLAY_TEST_TAG),
        ) {
            val obstacleLayout = remember(
                maxWidth,
                maxHeight,
                paneOriginXdp,
                paneOriginYdp,
                physicalLeftPad,
                hudTopClearance,
                showRadarRing,
                obstacleRects,
                clampedScale,
            ) {
                computeSoundRadarObstacleAwareLayout(
                    overlayWidthDp = maxWidth.value,
                    overlayHeightDp = maxHeight.value,
                    overlayOriginXdp = paneOriginXdp + physicalLeftPad.value,
                    overlayOriginYdp = paneOriginYdp + hudTopClearance.value,
                    showRadarRing = showRadarRing,
                    obstacleRects = obstacleRects,
                    scale = clampedScale,
                )
            }
            val ringDiameter = obstacleLayout.ringDiameterDp.dp
            if (showRadarRing && ringDiameter > 0.dp) {
                PhysicalCanvasOverlayBox(
                    modifier = Modifier
                        .absolutePadding(
                            left = obstacleLayout.ringStartInsetDp.dp,
                            right = obstacleLayout.ringEndInsetDp.dp,
                            top = obstacleLayout.ringTopInsetDp.dp,
                            bottom = obstacleLayout.ringBottomInsetDp.dp,
                        )
                        .size(ringDiameter),
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag(SOUND_RADAR_CANVAS_TEST_TAG),
                    ) {
                        drawSoundRadarRing(
                            blips = blips,
                            colors = colors,
                            navChrome = pack.navChrome,
                            aeroGlossColors = aeroGlossColors,
                            aeroRingBase = aeroRingBase,
                            glassEnabled = glassEnabled,
                            aeroPolicy = aeroPolicy,
                            selectedBlipId = activeSelectedBlip?.id,
                            focusedBlipId = focusedBlipId,
                            highContrast = highContrast,
                        )
                    }
                    if (interactiveBlipsEnabled) {
                        val ringCenterDp = obstacleLayout.ringDiameterDp * 0.5f
                        val ringRadiusDp = (ringCenterDp - SOUND_RADAR_RING_INSET_DP).coerceAtLeast(16f)
                        val halfTargetDp = SOUND_RADAR_BLIP_HIT_TARGET_DP * 0.5f
                        for (blip in blips) {
                            if (blip.kind == SoundRadarBlipKind.VOICE) continue
                            val sourceKey = blip.mixerSourceKey ?: blip.sourceId ?: continue
                            key(blip.id) {
                                val centerDp = computeSoundRadarBlipCenterPx(
                                    azimuthRad = blip.azimuthRad,
                                    ringCenter = Offset(ringCenterDp, ringCenterDp),
                                    ringRadiusPx = ringRadiusDp,
                                )
                                val distanceText = LocaleFormatters.formatMeters(blip.distanceMeters.coerceAtLeast(0f))
                                val blipContentDesc = stringResource(
                                    R.string.world_sound_radar_blip_cd,
                                    blip.label,
                                    distanceText,
                                )
                                val blipInteractionSource = remember { MutableInteractionSource() }
                                val blipFocusRequester = remember { FocusRequester() }
                                Box(
                                    modifier = Modifier
                                        .absoluteOffset(
                                            x = (centerDp.x - halfTargetDp).dp,
                                            y = (centerDp.y - halfTargetDp).dp,
                                        )
                                        .size(SOUND_RADAR_BLIP_HIT_TARGET_DP.dp)
                                        .focusRequester(blipFocusRequester)
                                        .onFocusChanged { focusState ->
                                            if (focusState.isFocused) {
                                                focusedBlipId = blip.id
                                            } else if (focusedBlipId == blip.id) {
                                                focusedBlipId = null
                                            }
                                        }
                                        .semantics {
                                            contentDescription = blipContentDesc
                                        }
                                        .linkpointFocusRing(
                                            interactionSource = blipInteractionSource,
                                            shape = LocalLinkpointLook.current.badgeShape,
                                        )
                                        .themedAudioClickable(
                                            shape = LocalLinkpointLook.current.badgeShape,
                                            drawBorder = false,
                                            interactionSource = blipInteractionSource,
                                            indication = null,
                                            role = Role.Button,
                                            // ui-audio-quiet: tapping radar blip opens quick-mute popover with transition audio
                                            sound = null,
                                        ) {
                                            restoreBlipFocusRequester = blipFocusRequester
                                            selectedBlipSnapshot = blip
                                        }
                                        .testTag("sound_radar_blip_hit_$sourceKey"),
                                )
                            }
                        }
                    }
                }
            }
            if (editPreviewMode && maxWidth > 0.dp && maxHeight > 0.dp) {
                val previewLaneStyle = remember(look) { resolveSoundRadarEditPreviewLaneStyle(look) }
                val previewLaneStrokeColors = remember(cs, colors.guideRingActive, look, lp) {
                    resolveSoundRadarEditPreviewLaneStrokeColors(
                        colorScheme = cs,
                        guideRingActive = colors.guideRingActive,
                        look = look,
                        extra = lp,
                    )
                }
                val previewLaneFill = cs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.08f)
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(SOUND_RADAR_EDIT_PREVIEW_LANES_TEST_TAG),
                ) {
                    val laneDash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                    val laneStrokeWidthPx = previewLaneStyle.strokeWidth.toPx()
                    val laneHaloPadPx = (if (look.highContrast) 2.5.dp else 2.dp).toPx()
                    val laneHaloStroke = Stroke(
                        width = laneStrokeWidthPx + laneHaloPadPx,
                        pathEffect = laneDash,
                    )
                    val laneStroke = Stroke(
                        width = laneStrokeWidthPx,
                        pathEffect = laneDash,
                    )
                    val edgeMarginPx = SOUND_RADAR_PILL_EDGE_MARGIN_DP.dp.toPx()
                    val laneFill = previewLaneFill
                    val laneHalo = previewLaneStrokeColors.halo
                    val laneBorder = previewLaneStrokeColors.stroke
                    val cornerPx = previewLaneStyle.cornerRadius.toPx()
                    val corner = CornerRadius(cornerPx, cornerPx)
                    val chamferCutPx = pillFrameStyle.cornerSizeDp.toPx()
                    val drawPreviewLane: (Float, Float, Float, Float) -> Unit = { leftPx, topPx, wPx, hPx ->
                        if (pillFrameStyle.cornerStyle == HudOverlayCornerStyle.CHAMFER) {
                            buildChamferedRectPath(
                                path = pillPath,
                                left = leftPx,
                                top = topPx,
                                width = wPx,
                                height = hPx,
                                cutPx = chamferCutPx,
                                chamferMode = pillFrameStyle.chamferMode,
                                layoutDirection = layoutDirection,
                            )
                            drawPath(path = pillPath, color = laneFill)
                            drawPath(path = pillPath, color = laneHalo, style = laneHaloStroke)
                            drawPath(path = pillPath, color = laneBorder, style = laneStroke)
                        } else {
                            val topLeft = Offset(leftPx, topPx)
                            val rectSize = Size(wPx, hPx)
                            drawLaneRoundRect(color = laneFill, topLeft = topLeft, size = rectSize, cornerRadius = corner)
                            drawLaneRoundRect(
                                color = laneHalo,
                                topLeft = topLeft,
                                size = rectSize,
                                cornerRadius = corner,
                                style = laneHaloStroke,
                            )
                            drawLaneRoundRect(
                                color = laneBorder,
                                topLeft = topLeft,
                                size = rectSize,
                                cornerRadius = corner,
                                style = laneStroke,
                            )
                        }
                    }
                    if (obstacleLayout.leftEdgeMaxPillWidthDp >= SOUND_RADAR_PILL_MIN_READABLE_WIDTH_DP) {
                        val wPx = obstacleLayout.leftEdgeMaxPillWidthDp.dp.toPx()
                        for (interval in obstacleLayout.leftEdgeSafeIntervals) {
                            val hPx = interval.heightDp.dp.toPx()
                            if (hPx < 24.dp.toPx()) continue
                            drawPreviewLane(edgeMarginPx, interval.topDp.dp.toPx(), wPx, hPx)
                        }
                    }
                    if (obstacleLayout.rightEdgeMaxPillWidthDp >= SOUND_RADAR_PILL_MIN_READABLE_WIDTH_DP) {
                        val wPx = obstacleLayout.rightEdgeMaxPillWidthDp.dp.toPx()
                        val leftPx = (size.width - edgeMarginPx - wPx).coerceAtLeast(edgeMarginPx)
                        for (interval in obstacleLayout.rightEdgeSafeIntervals) {
                            val hPx = interval.heightDp.dp.toPx()
                            if (hPx < 24.dp.toPx()) continue
                            drawPreviewLane(leftPx, interval.topDp.dp.toPx(), wPx, hPx)
                        }
                    }
                }
            }
            if (captionPills.isNotEmpty() && maxWidth > 0.dp && maxHeight > 0.dp) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG),
                ) {
                    drawOffScreenVoiceCaptionPills(
                        pills = captionPills,
                        colors = pillColors,
                        textMeasurer = textMeasurer,
                        speakerStyle = speakerStyle,
                        distanceStyle = distanceStyle,
                        captionStyle = captionStyle,
                        chevronPath = chevronPath,
                        pillPath = pillPath,
                        cornerStyle = pillFrameStyle.cornerStyle,
                        chamferCutDp = pillFrameStyle.cornerSizeDp,
                        obstacleLayout = obstacleLayout,
                        scale = clampedScale,
                        chamferMode = pillFrameStyle.chamferMode,
                        useAeroGloss = pillFrameStyle.useAeroGloss,
                        aeroAccent = pillFrameStyle.aeroAccent,
                        aeroHighlight = pillFrameStyle.aeroHighlight,
                        useFrostedGlass = pillFrameStyle.useFrostedGlass,
                        frostedHighlight = pillFrameStyle.frostedHighlight,
                        frostedIsLight = pillFrameStyle.frostedIsLight,
                        useAquaPorcelain = pillFrameStyle.useAquaPorcelain,
                        aquaHighlight = pillFrameStyle.aquaHighlight,
                        aquaShadow = pillFrameStyle.aquaShadow,
                        aquaIsLight = pillFrameStyle.aquaIsLight,
                        glassEnabled = glassEnabled,
                        liquidGlassFrameCache = liquidGlassFrameCache,
                    )
                }
            }
            if (activeSelectedBlip != null && interactiveBlipsEnabled) {
                val sourceKey = activeSelectedBlip.mixerSourceKey ?: activeSelectedBlip.sourceId
                if (sourceKey != null) {
                    AccessibleModalOverlayHost(
                        paneTitle = activeSelectedBlip.label,
                        onDismiss = { selectedBlipSnapshot = null },
                        scrimColor = Color.Transparent,
                        contentAlignment = Alignment.BottomCenter,
                        scrimTestTag = SOUND_RADAR_QUICK_MUTE_DISMISS_TEST_TAG,
                        restoreFocusRequester = restoreBlipFocusRequester,
                        focusKey = activeSelectedBlip.id,
                        applySafeAreaPadding = true,
                    ) { headerFocusRequester, dismissOverlay ->
                        SoundRadarQuickMutePopover(
                            blip = activeSelectedBlip,
                            sourceKey = sourceKey,
                            overrides = sourceOverrides,
                            headerFocusRequester = headerFocusRequester,
                            onSetSourceGain = { gain -> onSetSourceGain?.invoke(sourceKey, gain) },
                            onToggleSessionMute = { onToggleSessionMute?.invoke(sourceKey) },
                            onOpenMixer = {
                                if (onOpenMixer != null) {
                                    selectedBlipSnapshot = null
                                    onOpenMixer()
                                } else {
                                    dismissOverlay()
                                }
                            },
                            onDismiss = dismissOverlay,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(
                                    start = startPad,
                                    end = startPad,
                                    bottom = LocalLinkpointLook.current.densityTokens.listSpacing,
                                )
                                .widthIn(max = 360.dp)
                                .fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SoundRadarQuickMutePopover(
    blip: SoundRadarBlip,
    sourceKey: UUID,
    overrides: SoundSourceOverrides,
    headerFocusRequester: FocusRequester,
    onSetSourceGain: (Float) -> Unit,
    onToggleSessionMute: () -> Unit,
    onOpenMixer: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val performUiAudio = rememberUiAudioPerformer()
    val isMuted = overrides.isMuted(sourceKey)
    val effectiveGain = if (isMuted) 0f else overrides.gainFor(sourceKey).coerceIn(0f, 1f)
    val gainPercent = (effectiveGain * 100f).roundToInt().coerceIn(0, 100)
    val categoryLabel = when (blip.kind) {
        SoundRadarBlipKind.AVATAR_SOUND -> stringResource(FeatureWorldToolsR.string.world_sound_explorer_category_avatar)
        SoundRadarBlipKind.OBJECT_SOUND -> stringResource(R.string.world_sound_explorer_category_object)
        SoundRadarBlipKind.VOICE -> stringResource(FeatureWorldToolsR.string.world_sound_explorer_category_avatar)
    }
    val modeLabel = stringResource(
        if (blip.looping) R.string.world_sound_explorer_looping else R.string.world_sound_explorer_one_shot,
    )
    val distanceLabel = LocaleFormatters.formatMeters(blip.distanceMeters.coerceAtLeast(0f))
    val activityLabel = when {
        isMuted -> stringResource(R.string.world_sound_live_mixer_activity_muted)
        blip.intensity >= 0.6f -> stringResource(R.string.world_sound_live_mixer_activity_high)
        blip.intensity >= 0.25f -> stringResource(R.string.world_sound_live_mixer_activity_moderate)
        else -> stringResource(R.string.world_sound_live_mixer_activity_quiet)
    }
    val loudnessLabel = stringResource(R.string.world_sound_live_mixer_loudness_label)
    val sliderContentDesc = stringResource(R.string.world_sound_live_mixer_source_volume_cd, blip.label)
    val sliderStateDesc =
        if (isMuted) stringResource(R.string.world_sound_live_mixer_muted_badge) else "$gainPercent%"

    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        modifier = modifier
            .consumeModalSurfaceTaps()
            .testTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG),
    ) {
        val cs = MaterialTheme.colorScheme
        ThemedToolPanel(
            title = blip.label,
            subtitle = "$categoryLabel · $modeLabel · $distanceLabel",
            onClose = onDismiss,
            closeTestTag = SOUND_RADAR_QUICK_MUTE_CLOSE_TEST_TAG,
            closeContentDescription = stringResource(R.string.world_sound_radar_popover_close_cd),
            headerFocusRequester = headerFocusRequester,
            scrollableBody = true,
            compactHeightScrollAdaptive = true,
            embeddedInSheet = true,
            playCloseSound = false,
            bodyPaddingOverride = PaddingValues(density.cardPadding),
            bodySpacingOverride = density.listSpacing,
            applyReadingMeasure = false,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.5f,
                    valueWeight = 0.5f,
                    rowVerticalAlignment = Alignment.CenterVertically,
                    label = { labelModifier ->
                        Text(
                            text = loudnessLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = activityLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isMuted) cs.error else cs.primary,
                            modifier = valueModifier,
                        )
                    },
                )
                SegmentedMeter(
                    value = if (isMuted) 0f else blip.intensity.coerceIn(0f, 1f) * 100f,
                    min = 0f,
                    max = 100f,
                    segments = 12,
                    isLive = !isMuted,
                    contentDescription = "$loudnessLabel: $activityLabel",
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Icon(
                    imageVector = if (isMuted) LinkpointIcons.Media.VolumeMuted else LinkpointIcons.Media.VolumeOn,
                    contentDescription = null,
                    tint = if (isMuted) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                ThemedSlider(
                    value = effectiveGain,
                    onValueChange = onSetSourceGain,
                    valueRange = 0f..1f,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = sliderContentDesc
                            stateDescription = sliderStateDesc
                        }
                        .testTag(SOUND_RADAR_QUICK_MUTE_SLIDER_TEST_TAG),
                )
                Text(
                    text = "$gainPercent%",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = if (isMuted) cs.error else cs.onSurface,
                    modifier = Modifier.defaultMinSize(minWidth = 44.dp),
                )
            }

            val muteStateDescription = stringResource(
                if (isMuted) {
                    R.string.world_sound_live_mixer_unmute_session
                } else {
                    R.string.world_sound_live_mixer_mute_session
                },
            )
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = muteStateDescription,
                        onClick = {
                            LinkpointUiAudio.performToggle(performUiAudio, checked = isMuted)
                            onToggleSessionMute()
                        },
                        variant = if (isMuted) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.TONAL,
                        icon = if (isMuted) LinkpointIcons.Media.VolumeOn else LinkpointIcons.Media.VolumeMuted,
                        stateDescription = muteStateDescription,
                        playInteractionSound = false,
                        testTag = SOUND_RADAR_QUICK_MUTE_BUTTON_TEST_TAG,
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.world_sound_radar_open_mixer),
                        onClick = onOpenMixer,
                        variant = ThemedButtonVariant.OUTLINED,
                        // ui-audio-quiet: opening sound mixer emits modal transition audio
                        playInteractionSound = false,
                        testTag = SOUND_RADAR_QUICK_MUTE_OPEN_MIXER_TEST_TAG,
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
            )

            Text(
                text = stringResource(R.string.world_sound_radar_popover_hint),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

/** Shared mode selector chips for [SoundRadarMode] used in Quick Prefs and Sound settings. */
@Composable
internal fun SoundRadarModeSelector(
    selectedMode: SoundRadarMode,
    onSelectMode: (SoundRadarMode) -> Unit,
    tagPrefix: String,
    showSummary: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = stringResource(R.string.world_quick_prefs_audio_radar_title),
            style = if (showSummary) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge,
            color = if (showSummary) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (showSummary) {
            Text(
                text = stringResource(R.string.world_quick_prefs_audio_radar_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ThemedFlowActionRow(horizontalSpacing = if (showSummary) density.listSpacing else density.listSpacing / 2) {
            val radarModes = listOf(
                Triple(SoundRadarMode.OFF, R.string.world_quick_prefs_audio_radar_off, "off"),
                Triple(SoundRadarMode.AUTO_WHEN_MUTED, R.string.world_quick_prefs_audio_radar_auto, "auto"),
                Triple(SoundRadarMode.ALWAYS_ON, R.string.world_quick_prefs_audio_radar_always, "always"),
            )
            for ((mode, labelRes, tagSuffix) in radarModes) {
                ThemedChip(
                    selected = selectedMode == mode,
                    onClick = { onSelectMode(mode) },
                    label = { Text(stringResource(labelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_$tagSuffix"),
                )
            }
        }
    }
}

@Composable
internal fun ScopedSoundScreenAudioEffects(host: ViewerHost) {
    ScopedSoundPreviewEffect(previewController = host.inventorySoundPreview)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(host.soundController, host.uiSounds, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                host.soundController.cancelStereoPanTest()
                host.uiSounds.stop()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            host.soundController.cancelStereoPanTest()
            host.uiSounds.stop()
        }
    }
}

internal data class SoundRadarCaptionTextStyles(
    val speaker: TextStyle,
    val distance: TextStyle,
    val caption: TextStyle,
)

/**
 * Resolves the scaled Sound Radar voice caption pill text styles, enforcing [minMetadataDp]
 * on both `sp` font sizes and proportional `sp` line heights via [TextStyle.scaledForHudOverlay].
 */
internal fun resolveSoundRadarCaptionTextStyles(
    typography: Typography,
    scale: Float,
    minMetadataDp: Int,
): SoundRadarCaptionTextStyles {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    return SoundRadarCaptionTextStyles(
        speaker = typography.labelSmall
            .copy(fontWeight = FontWeight.SemiBold)
            .scaledForHudOverlay(scale = clampedScale, minMetadataDp = minMetadataDp),
        distance = typography.labelSmall
            .copy(fontFeatureSettings = "tnum")
            .scaledForHudOverlay(scale = clampedScale, minMetadataDp = minMetadataDp),
        caption = typography.bodySmall
            .scaledForHudOverlay(scale = clampedScale, minMetadataDp = minMetadataDp),
    )
}

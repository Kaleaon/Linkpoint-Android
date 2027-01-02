package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.LiquidGlassCanvasFrameCache
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

data class ProjectedWorldLabelCompositionMetrics(
    var overlayCompositions: Int = 0,
    var hitTargetScopeCompositions: Int = 0,
)

val LocalProjectedWorldLabelCompositionMetrics =
    staticCompositionLocalOf<ProjectedWorldLabelCompositionMetrics?> { null }

/**
 * Non-interactive 2D Compose [Canvas] overlay that renders projected in-world object hover text
 * (`llSetText` with decoded RGBA color) and nearby avatar nameplates (with distance) above
 * `WorldSurfaceView` and strictly beneath the RLVa vision-sphere scrim, center reticle, and HUD.
 *
 * Isolates [labelsFlow] collection inside this leaf composable so camera movement never triggers
 * recomposition of `WorldScreen`, intercepts zero pointer events, and adds zero TalkBack nodes
 * (preventing duplication with `WorldSurfaceView`'s virtual accessibility tree).
 */
@Composable
fun ProjectedWorldLabelOverlay(
    labelsFlow: StateFlow<List<ProjectedWorldLabel>>,
    visible: Boolean,
    allowAvatarNames: Boolean,
    modifier: Modifier = Modifier,
    safeDrawingInsets: WindowInsets = WindowInsets.safeDrawing,
    allowChatBubbles: Boolean = true,
    allowVoiceCaptionBubbles: Boolean = true,
    chatBubbleOpacity: Float = WorldLabelProjector.DEFAULT_CHAT_BUBBLE_OPACITY,
    bottomHudClearance: Dp = 0.dp,
    complexityXRayEnabled: Boolean = false,
    onSelectXRayAvatar: ((ProjectedWorldLabel) -> Unit)? = null,
    objectBudgetXRayEnabled: Boolean = false,
    onSelectBudgetObject: ((ProjectedWorldLabel) -> Unit)? = null,
    showSpatialPins: Boolean = true,
    selectedSpatialPinId: UUID? = null,
    onSelectSpatialPin: ((UUID) -> Unit)? = null,
) {
    if (!visible) return

    val compositionMetrics = LocalProjectedWorldLabelCompositionMetrics.current
    if (compositionMetrics != null) {
        compositionMetrics.overlayCompositions++
    }

    val labelsState = labelsFlow.collectAsStateWithLifecycle()

    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeLeftPx = safeDrawingInsets.getLeft(density, layoutDirection).toFloat()
    val safeTopPx = safeDrawingInsets.getTop(density).toFloat()
    val safeRightPx = safeDrawingInsets.getRight(density, layoutDirection).toFloat()
    val safeBottomPx = safeDrawingInsets.getBottom(density).toFloat()
    val textMeasurer = rememberTextMeasurer(cacheSize = PROJECTED_LABEL_TEXT_CACHE_SIZE)
    val arcPillFormat = stringResource(ViewerResourceBridge.stringResByName("world_xray_pill_arc", "ARC %1\$s"))
    val arcPillJellyDollFormat = stringResource(ViewerResourceBridge.stringResByName("world_xray_pill_arc_jellydoll", "ARC %1\$s · JD"))
    val nameplateDistanceTypingFormat = stringResource(ViewerResourceBridge.stringResByName("world_nameplate_distance_typing", "%1\$s · typing…"))
    val budgetOverlayStrings = rememberParcelBudgetOverlayStrings()

    val nameplateTitleStyle = remember(typography) {
        typography.labelLarge.copy(
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
    val nameplateSubStyle = remember(typography) {
        typography.labelSmall.copy(
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
    val arcBadgeTextStyle = remember(typography) {
        typography.labelSmall.copy(
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            fontFeatureSettings = "tnum",
        )
    }
    val hoverTextStyle = remember(typography) {
        typography.labelMedium.copy(
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
    val chatBubbleTextStyle = remember(typography) {
        typography.bodySmall.copy(
            fontWeight = FontWeight.Normal,
            textAlign = TextAlign.Start,
        )
    }

    val clampedBubbleOpacity = chatBubbleOpacity.coerceIn(
        WorldLabelProjector.MIN_CHAT_BUBBLE_OPACITY,
        WorldLabelProjector.MAX_CHAT_BUBBLE_OPACITY,
    )
    val frameStyle = remember(layout, look, cs, lp, glassEnabled) {
        resolveProjectedWorldLabelFrameStyle(
            layout = layout,
            look = look,
            colorScheme = cs,
            extraColors = lp,
            glassEnabled = glassEnabled,
        )
    }
    val aeroHighlightOrNull = if (frameStyle.useAeroGloss) frameStyle.aeroHighlight else null
    val nameplateFill = frameStyle.nameplateFill
    val hoverFill = frameStyle.hoverFill
    val bubbleChrome = remember(frameStyle, cs, lp, look, clampedBubbleOpacity, glassEnabled) {
        resolveProjectedBubbleChromeColors(
            frameStyle = frameStyle,
            colorScheme = cs,
            extraColors = lp,
            look = look,
            clampedBubbleOpacity = clampedBubbleOpacity,
            glassEnabled = glassEnabled,
        )
    }
    val chatBubbleBaseFill = bubbleChrome.chatBubbleBaseFill
    val voiceBubbleBaseFill = bubbleChrome.voiceBubbleBaseFill
    val pillBorderColor = frameStyle.borderColor
    val chatBubbleBorderBaseColor = bubbleChrome.chatBubbleBorderBaseColor
    val voiceBubbleLiveBorderColor = bubbleChrome.voiceBubbleLiveBorderColor
    val voiceBubbleRecentBorderColor = bubbleChrome.voiceBubbleRecentBorderColor
    val nameplateTextColor = remember(cs.onSurface, look.liquidGlassForeground, nameplateFill, aeroHighlightOrNull, frameStyle, look.textFloor) {
        resolveNameplateTextColor(
            rawColor = if (frameStyle.useFrostedGlass) look.liquidGlassForeground else cs.onSurface,
            pillFill = nameplateFill,
            aeroHighlight = aeroHighlightOrNull,
            frostedEnvelope = frameStyle.nameplateEnvelope,
            minRatio = look.textFloor,
        )
    }
    val nameplateDistanceColor = remember(cs.onSurfaceVariant, nameplateFill, aeroHighlightOrNull, frameStyle, look.textFloor) {
        resolveNameplateTextColor(
            rawColor = cs.onSurfaceVariant,
            pillFill = nameplateFill,
            aeroHighlight = aeroHighlightOrNull,
            frostedEnvelope = frameStyle.nameplateEnvelope,
            minRatio = look.textFloor,
        )
    }
    val chatBubbleTextColor = bubbleChrome.chatBubbleTextColor
    val voiceBubbleTextColor = bubbleChrome.voiceBubbleTextColor
    val hoverColorCache = remember(hoverFill, aeroHighlightOrNull, frameStyle.hoverEnvelope, look.textFloor) {
        HoverTextColorCache(
            pillFill = hoverFill,
            aeroHighlight = aeroHighlightOrNull,
            frostedEnvelope = frameStyle.hoverEnvelope,
            minRatio = look.textFloor,
        )
    }
    val xraySeverityColors = remember(cs, lp, nameplateFill, look, glassEnabled) {
        AvatarComplexitySeverity.entries.associateWith { severity ->
            resolveOverlayArcBadgeColors(
                colorScheme = cs,
                lpColors = lp,
                severity = severity,
                pillFill = nameplateFill,
                look = look,
                glassEnabled = glassEnabled,
            )
        }
    }
    val budgetSeverityColors = remember(cs, lp, nameplateFill, nameplateTextColor, look, glassEnabled) {
        resolveProjectedBudgetBadgeColorMap(
            colorScheme = cs,
            lpColors = lp,
            pillFill = nameplateFill,
            defaultTextColor = nameplateTextColor,
            look = look,
            glassEnabled = glassEnabled,
        )
    }
    val voiceIndicatorColors = remember(cs, lp, nameplateFill, aeroHighlightOrNull, frameStyle, look) {
        resolveProjectedVoiceIndicatorColors(
            colorScheme = cs,
            extraColors = lp,
            pillFill = nameplateFill,
            look = look,
            aeroHighlight = aeroHighlightOrNull,
            frostedEnvelope = frameStyle.nameplateEnvelope,
        )
    }
    val framePath = remember { Path() }
    val pointerPath = remember { Path() }
    val pointerBorderPath = remember { Path() }
    val liquidGlassFrameCache = remember { LiquidGlassCanvasFrameCache() }
    val drawConfig = ProjectedWorldLabelDrawConfig(
        look = look,
        frameStyle = frameStyle,
        colorScheme = cs,
        safeLeftPx = safeLeftPx,
        safeTopPx = safeTopPx,
        safeRightPx = safeRightPx,
        safeBottomPx = safeBottomPx,
        bottomHudClearance = bottomHudClearance,
        allowAvatarNames = allowAvatarNames,
        allowChatBubbles = allowChatBubbles,
        allowVoiceCaptionBubbles = allowVoiceCaptionBubbles,
        complexityXRayEnabled = complexityXRayEnabled,
        objectBudgetXRayEnabled = objectBudgetXRayEnabled,
        showSpatialPins = showSpatialPins,
        selectedSpatialPinId = selectedSpatialPinId,
        glassEnabled = glassEnabled,
        textMeasurer = textMeasurer,
        nameplateTitleStyle = nameplateTitleStyle,
        nameplateSubStyle = nameplateSubStyle,
        arcBadgeTextStyle = arcBadgeTextStyle,
        hoverTextStyle = hoverTextStyle,
        chatBubbleTextStyle = chatBubbleTextStyle,
        nameplateDistanceTypingFormat = nameplateDistanceTypingFormat,
        arcPillFormat = arcPillFormat,
        arcPillJellyDollFormat = arcPillJellyDollFormat,
        budgetOverlayStrings = budgetOverlayStrings,
        nameplateFill = nameplateFill,
        hoverFill = hoverFill,
        chatBubbleBaseFill = chatBubbleBaseFill,
        voiceBubbleBaseFill = voiceBubbleBaseFill,
        pillBorderColor = pillBorderColor,
        chatBubbleBorderBaseColor = chatBubbleBorderBaseColor,
        voiceBubbleLiveBorderColor = voiceBubbleLiveBorderColor,
        voiceBubbleRecentBorderColor = voiceBubbleRecentBorderColor,
        nameplateTextColor = nameplateTextColor,
        nameplateDistanceColor = nameplateDistanceColor,
        chatBubbleTextColor = chatBubbleTextColor,
        voiceBubbleTextColor = voiceBubbleTextColor,
        aeroHighlightOrNull = aeroHighlightOrNull,
        hoverColorCache = hoverColorCache,
        xraySeverityColors = xraySeverityColors,
        budgetSeverityColors = budgetSeverityColors,
        voiceIndicatorColors = voiceIndicatorColors,
        framePath = framePath,
        pointerPath = pointerPath,
        pointerBorderPath = pointerBorderPath,
        liquidGlassFrameCache = liquidGlassFrameCache,
    )

    val canvasComposable: @Composable (Modifier) -> Unit = { canvasMod ->
        Canvas(
            modifier = canvasMod
                .fillMaxSize()
                .testTag("world_projected_label_overlay"),
        ) {
            drawProjectedWorldLabels(
                labels = labelsState.value,
                config = drawConfig,
            )
        }
    }

    val hasInteractiveXRay = complexityXRayEnabled && onSelectXRayAvatar != null
    val hasInteractiveBudgetBadges = objectBudgetXRayEnabled && onSelectBudgetObject != null
    val hasInteractiveSpatialPins = showSpatialPins && onSelectSpatialPin != null
    val interactiveTargets by remember(
        labelsState,
        hasInteractiveXRay,
        hasInteractiveBudgetBadges,
        hasInteractiveSpatialPins,
        allowAvatarNames,
    ) {
        derivedStateOf {
            if (!hasInteractiveXRay && !hasInteractiveBudgetBadges && !hasInteractiveSpatialPins) {
                emptyList()
            } else {
                buildInteractiveOverlayTargets(
                    labels = labelsState.value,
                    hasInteractiveXRay = hasInteractiveXRay,
                    hasInteractiveBudgetBadges = hasInteractiveBudgetBadges,
                    hasInteractiveSpatialPins = hasInteractiveSpatialPins,
                    allowAvatarNames = allowAvatarNames,
                )
            }
        }
    }

    if (interactiveTargets.isEmpty()) {
        canvasComposable(modifier)
    } else {
        ProjectedWorldLabelInteractiveTargetsOverlay(
            interactiveTargets = interactiveTargets,
            labelsState = labelsState,
            modifier = modifier,
            density = density,
            safeLeftPx = safeLeftPx,
            safeTopPx = safeTopPx,
            safeRightPx = safeRightPx,
            safeBottomPx = safeBottomPx,
            compositionMetrics = compositionMetrics,
            budgetOverlayStrings = budgetOverlayStrings,
            onSelectXRayAvatar = onSelectXRayAvatar,
            onSelectBudgetObject = onSelectBudgetObject,
            onSelectSpatialPin = onSelectSpatialPin,
            canvasComposable = canvasComposable,
        )
    }
}

private class ProjectedWorldLabelDrawConfig(
    val look: ResolvedLook,
    val frameStyle: ProjectedWorldLabelFrameStyle,
    val colorScheme: ColorScheme,
    val safeLeftPx: Float,
    val safeTopPx: Float,
    val safeRightPx: Float,
    val safeBottomPx: Float,
    val bottomHudClearance: Dp,
    val allowAvatarNames: Boolean,
    val allowChatBubbles: Boolean,
    val allowVoiceCaptionBubbles: Boolean,
    val complexityXRayEnabled: Boolean,
    val objectBudgetXRayEnabled: Boolean,
    val showSpatialPins: Boolean,
    val selectedSpatialPinId: UUID?,
    val glassEnabled: Boolean,
    val textMeasurer: TextMeasurer,
    val nameplateTitleStyle: TextStyle,
    val nameplateSubStyle: TextStyle,
    val arcBadgeTextStyle: TextStyle,
    val hoverTextStyle: TextStyle,
    val chatBubbleTextStyle: TextStyle,
    val nameplateDistanceTypingFormat: String,
    val arcPillFormat: String,
    val arcPillJellyDollFormat: String,
    val budgetOverlayStrings: ParcelBudgetOverlayStrings,
    val nameplateFill: Color,
    val hoverFill: Color,
    val chatBubbleBaseFill: Color,
    val voiceBubbleBaseFill: Color,
    val pillBorderColor: Color,
    val chatBubbleBorderBaseColor: Color,
    val voiceBubbleLiveBorderColor: Color,
    val voiceBubbleRecentBorderColor: Color,
    val nameplateTextColor: Color,
    val nameplateDistanceColor: Color,
    val chatBubbleTextColor: Color,
    val voiceBubbleTextColor: Color,
    val aeroHighlightOrNull: Color?,
    val hoverColorCache: HoverTextColorCache,
    val xraySeverityColors: Map<AvatarComplexitySeverity, AvatarComplexityColors>,
    val budgetSeverityColors: Map<ParcelBudgetSeverity, ProjectedBudgetBadgeColors>,
    val voiceIndicatorColors: ProjectedVoiceIndicatorColors,
    val framePath: Path,
    val pointerPath: Path,
    val pointerBorderPath: Path,
    val liquidGlassFrameCache: LiquidGlassCanvasFrameCache,
)

private fun DrawScope.drawProjectedWorldLabels(
    labels: List<ProjectedWorldLabel>,
    config: ProjectedWorldLabelDrawConfig,
) {
    if (labels.isEmpty() || size.width <= 1f || size.height <= 1f) return
    val look = config.look
    val frameStyle = config.frameStyle
    val cs = config.colorScheme
    val safeLeftPx = config.safeLeftPx
    val safeTopPx = config.safeTopPx
    val safeRightPx = config.safeRightPx
    val safeBottomPx = config.safeBottomPx
    val bottomHudClearance = config.bottomHudClearance
    val allowAvatarNames = config.allowAvatarNames
    val allowChatBubbles = config.allowChatBubbles
    val allowVoiceCaptionBubbles = config.allowVoiceCaptionBubbles
    val complexityXRayEnabled = config.complexityXRayEnabled
    val objectBudgetXRayEnabled = config.objectBudgetXRayEnabled
    val showSpatialPins = config.showSpatialPins
    val selectedSpatialPinId = config.selectedSpatialPinId
    val glassEnabled = config.glassEnabled
    val textMeasurer = config.textMeasurer
    val nameplateTitleStyle = config.nameplateTitleStyle
    val nameplateSubStyle = config.nameplateSubStyle
    val arcBadgeTextStyle = config.arcBadgeTextStyle
    val chatBubbleTextStyle = config.chatBubbleTextStyle
    val nameplateDistanceTypingFormat = config.nameplateDistanceTypingFormat
    val arcPillFormat = config.arcPillFormat
    val arcPillJellyDollFormat = config.arcPillJellyDollFormat
    val budgetOverlayStrings = config.budgetOverlayStrings
    val nameplateFill = config.nameplateFill
    val chatBubbleBaseFill = config.chatBubbleBaseFill
    val voiceBubbleBaseFill = config.voiceBubbleBaseFill
    val pillBorderColor = config.pillBorderColor
    val chatBubbleBorderBaseColor = config.chatBubbleBorderBaseColor
    val voiceBubbleLiveBorderColor = config.voiceBubbleLiveBorderColor
    val voiceBubbleRecentBorderColor = config.voiceBubbleRecentBorderColor
    val nameplateTextColor = config.nameplateTextColor
    val nameplateDistanceColor = config.nameplateDistanceColor
    val chatBubbleTextColor = config.chatBubbleTextColor
    val voiceBubbleTextColor = config.voiceBubbleTextColor
    val aeroHighlightOrNull = config.aeroHighlightOrNull
    val xraySeverityColors = config.xraySeverityColors
    val budgetSeverityColors = config.budgetSeverityColors
    val voiceIndicatorColors = config.voiceIndicatorColors
    val framePath = config.framePath
    val pointerPath = config.pointerPath
    val pointerBorderPath = config.pointerBorderPath
    val liquidGlassFrameCache = config.liquidGlassFrameCache

    val padH = 12.dp.toPx()
    val padV = 6.dp.toPx()
    val lineGap = 1.dp.toPx()
    val arcGap = 3.dp.toPx()
    val arcPadH = 6.dp.toPx()
    val arcPadV = 2.dp.toPx()
    val borderWidth = resolveProjectedEmphasisBorderWidth(look, 1.dp).toPx()
    val xrayBorderWidth = resolveProjectedEmphasisBorderWidth(look, 1.5.dp).toPx()
    val labelBorderWidth = frameStyle.borderWidthDp.toPx()
    val pinSelectedBorderWidthPx = resolveProjectedSpatialPinBorderWidth(look, isSelected = true).toPx()
    val pinUnselectedBorderWidthPx = resolveProjectedSpatialPinBorderWidth(look, isSelected = false).toPx()
    val pinUnselectedBorderAlpha = resolveProjectedSpatialPinBorderAlpha(look, isSelected = false)
    val pinSelectedStemAlpha = resolveProjectedSpatialPinStemAlpha(look, isSelected = true)
    val pinUnselectedStemAlpha = resolveProjectedSpatialPinStemAlpha(look, isSelected = false)
    val pinStemCap = resolveProjectedSpatialPinStemCap(look)
    val showPinShadowRing = shouldDrawProjectedSpatialPinShadowRing(look)
    val chamferCutPx = frameStyle.chamferCutDp.toPx()
    val edgeInset = 8.dp.toPx()
    val minLeftBound = safeLeftPx + edgeInset
    val minTopBound = safeTopPx + edgeInset
    val effectiveBottomInsetPx = maxOf(safeBottomPx, bottomHudClearance.toPx())
    val safeWidth = (size.width - safeLeftPx - safeRightPx - edgeInset * 2f).coerceAtLeast(48f)
    val maxPillWidthPx = minOf(260.dp.toPx(), safeWidth).coerceAtLeast(48f)
    val maxTextWidthPx = (maxPillWidthPx - padH * 2f).roundToInt().coerceAtLeast(16)
    val maxHoverCornerPx = frameStyle.hoverCornerDp.toPx()
    val maxNameplateCornerPx = frameStyle.nameplateCornerDp.toPx()
    val bubbleCornerPx = frameStyle.bubbleCornerDp.toPx()
    val bubblePadH = 12.dp.toPx()
    val bubblePadV = 8.dp.toPx()
    val pointerWidthPx = 10.dp.toPx()
    val pointerHeightPx = 6.dp.toPx()
    val bubbleNameplateGapPx = 8.dp.toPx()
    val voiceMicSizePx = 14.dp.toPx()
    val voiceMicGapPx = 6.dp.toPx()
    val nameplateVoiceSpeakingWidthPx = 24.dp.toPx()
    val nameplateVoiceCompactWidthPx = 14.dp.toPx()
    val nameplateVoiceHeightPx = 16.dp.toPx()
    val nameplateVoiceGapPx = 8.dp.toPx()
    val voiceBorderWidthPx = resolveProjectedEmphasisBorderWidth(look, 1.5.dp).toPx()
    val maxBubbleWidthPx = minOf(220.dp.toPx(), safeWidth).coerceAtLeast(48f)
    val maxBubbleTextWidthPx = (maxBubbleWidthPx - bubblePadH * 2f).roundToInt().coerceAtLeast(16)
    val maxVoiceBubbleTextWidthPx = (maxBubbleWidthPx - bubblePadH * 2f - voiceMicSizePx - voiceMicGapPx)
        .roundToInt()
        .coerceAtLeast(16)

    // Track rendered nameplate top Y per avatar localId so overhead chat bubbles and 3D
    // voice caption bubbles always clear the avatar's nameplate pill cleanly at every
    // distance and font scale.
    val hasChatBubbles = allowChatBubbles && labels.any { it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE }
    val hasVoiceBubbles = allowVoiceCaptionBubbles &&
        labels.any { it.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE }
    var nameplateTopByLocalId: HashMap<Long, Float>? = null
    if (allowAvatarNames && (hasChatBubbles || hasVoiceBubbles)) {
        for (j in labels.indices) {
            val candidate = labels[j]
            if (candidate.kind != ProjectedWorldLabelKind.AVATAR_NAMEPLATE) continue
            if (candidate.alpha.coerceIn(0f, 1f) <= 0.01f) continue
            val candidateVoiceBand = if (candidate.voiceEnabled) {
                WorldLabelProjector.voiceLevelBand(
                    level = candidate.voiceLevel,
                    speaking = candidate.voiceSpeaking,
                    muted = candidate.voiceMuted,
                )
            } else {
                0
            }
            val candidateVoiceWidthPx = when {
                !candidate.voiceEnabled -> 0f
                candidate.voiceSpeaking && !candidate.voiceMuted && candidateVoiceBand > 0 -> nameplateVoiceSpeakingWidthPx
                else -> nameplateVoiceCompactWidthPx
            }
            val measured = measureAvatarNameplateLayout(
                label = candidate,
                allowAvatarNames = allowAvatarNames,
                complexityXRayEnabled = complexityXRayEnabled,
                hasArcColors = candidate.complexitySeverity != null,
                textMeasurer = textMeasurer,
                groupTitleStyle = nameplateSubStyle,
                nameplateTitleStyle = nameplateTitleStyle,
                nameplateSubStyle = nameplateSubStyle,
                arcBadgeTextStyle = arcBadgeTextStyle,
                nameplateDistanceTypingFormat = nameplateDistanceTypingFormat,
                arcPillFormat = arcPillFormat,
                arcPillJellyDollFormat = arcPillJellyDollFormat,
                maxTextWidthPx = maxTextWidthPx,
                lineGap = lineGap,
                arcGap = arcGap,
                arcPadH = arcPadH,
                arcPadV = arcPadV,
                voiceIndicatorWidthPx = candidateVoiceWidthPx,
                voiceIndicatorHeightPx = nameplateVoiceHeightPx,
                voiceIndicatorGapPx = nameplateVoiceGapPx,
            )
            if (measured.contentW <= 0f || measured.contentH <= 0f) continue
            val pillH = measured.contentH + padV * 2f
            val top = (candidate.screenY - pillH)
                .coerceIn(minTopBound, (size.height - effectiveBottomInsetPx - edgeInset - pillH).coerceAtLeast(minTopBound))
            val map = nameplateTopByLocalId ?: HashMap<Long, Float>().also { nameplateTopByLocalId = it }
            map[candidate.localId] = top
        }
    }

    // Track rendered CHAT_BUBBLE top Y per avatar localId so VOICE_CAPTION_BUBBLE stacks
    // cleanly above both the nameplate and any active text chat bubble.
    var chatBubbleTopByLocalId: HashMap<Long, Float>? = null
    if (hasChatBubbles && hasVoiceBubbles) {
        for (j in labels.indices) {
            val candidate = labels[j]
            if (candidate.kind != ProjectedWorldLabelKind.CHAT_BUBBLE) continue
            if (candidate.alpha.coerceIn(0f, 1f) <= 0.01f) continue
            val bubbleLayout = textMeasurer.measure(
                text = AnnotatedString(candidate.text),
                style = chatBubbleTextStyle,
                overflow = TextOverflow.Ellipsis,
                maxLines = 4,
                constraints = Constraints(maxWidth = maxBubbleTextWidthPx),
            )
            val bubbleH = bubbleLayout.size.height.toFloat() + bubblePadV * 2f
            val desiredBottom = nameplateTopByLocalId?.get(candidate.localId)?.let { nameplateTop ->
                minOf(candidate.screenY, nameplateTop - bubbleNameplateGapPx)
            } ?: candidate.screenY
            val maxBubbleTop = (size.height - effectiveBottomInsetPx - edgeInset - bubbleH - pointerHeightPx)
                .coerceAtLeast(minTopBound)
            val top = (desiredBottom - pointerHeightPx - bubbleH).coerceIn(minTopBound, maxBubbleTop)
            val map = chatBubbleTopByLocalId ?: HashMap<Long, Float>().also { chatBubbleTopByLocalId = it }
            map[candidate.localId] = top
        }
    }

    // Draw far-to-near so closer labels remain cleanly readable on top of farther ones.
    for (i in labels.lastIndex downTo 0) {
        val label = labels[i]
        if (label.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE) {
            val hasArcBadge = complexityXRayEnabled && label.arcScore != null && label.complexitySeverity != null
            if (!allowAvatarNames && !hasArcBadge) continue
        }
        if (label.kind == ProjectedWorldLabelKind.CHAT_BUBBLE && !allowChatBubbles) continue
        if (label.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE && !allowVoiceCaptionBubbles) continue
        if (label.kind == ProjectedWorldLabelKind.SPATIAL_PIN && !showSpatialPins) continue

        if (label.kind == ProjectedWorldLabelKind.SPATIAL_PIN) {
            val accentColor = Color(label.pinColorArgb ?: label.textColorArgb)
            val isSelected = selectedSpatialPinId != null && label.pinId == selectedSpatialPinId
            val badgeText = if (!label.secondaryText.isNullOrEmpty()) {
                "${label.text} · ${label.secondaryText}"
            } else {
                label.text
            }
            val iconSizePx = 14.dp.toPx()
            val iconGapPx = 6.dp.toPx()
            val stemHeightPx = 16.dp.toPx()
            val dotRadiusPx = 4.dp.toPx()
            val pinPadH = 10.dp.toPx()
            val pinPadV = 6.dp.toPx()
            val maxPinTextWidthPx = (maxPillWidthPx - pinPadH * 2f - iconSizePx - iconGapPx)
                .roundToInt()
                .coerceAtLeast(16)
            val pinLayout = textMeasurer.measure(
                text = AnnotatedString(badgeText),
                style = nameplateTitleStyle.copy(textAlign = TextAlign.Start),
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                constraints = Constraints(maxWidth = maxPinTextWidthPx),
            )
            val pillW = pinLayout.size.width.toFloat() + iconSizePx + iconGapPx + pinPadH * 2f
            val pillH = maxOf(pinLayout.size.height.toFloat(), iconSizePx) + pinPadV * 2f
            val left = (label.screenX - pillW * 0.5f)
                .coerceIn(minLeftBound, (size.width - safeRightPx - edgeInset - pillW).coerceAtLeast(minLeftBound))
            val maxPinTop = (size.height - effectiveBottomInsetPx - edgeInset - pillH - stemHeightPx - dotRadiusPx)
                .coerceAtLeast(minTopBound)
            val top = (label.screenY - stemHeightPx - pillH).coerceIn(minTopBound, maxPinTop)
            val pillBottom = top + pillH
            val anchorX = label.screenX.coerceIn(left + 8.dp.toPx(), left + pillW - 8.dp.toPx())
            val anchorY = (pillBottom + stemHeightPx).coerceAtMost(size.height - effectiveBottomInsetPx - dotRadiusPx)

            // Vertical anchor stem & colored dot
            drawLine(
                color = accentColor.copy(alpha = if (isSelected) pinSelectedStemAlpha else pinUnselectedStemAlpha),
                start = Offset(anchorX, pillBottom),
                end = Offset(anchorX, anchorY),
                strokeWidth = if (isSelected) 2.dp.toPx() else 1.5.dp.toPx(),
                cap = pinStemCap,
            )
            if (showPinShadowRing) {
                drawCircle(
                    color = ColorContrast.BLACK.copy(alpha = 0.55f),
                    radius = dotRadiusPx + 1.5.dp.toPx(),
                    center = Offset(anchorX, anchorY),
                )
            }
            drawCircle(
                color = accentColor,
                radius = dotRadiusPx,
                center = Offset(anchorX, anchorY),
            )

            // Pill frame
            val pinBorderWidth = if (isSelected) pinSelectedBorderWidthPx else pinUnselectedBorderWidthPx
            drawProjectedLabelFrame(
                frameStyle = frameStyle,
                framePath = framePath,
                left = left,
                top = top,
                width = pillW,
                height = pillH,
                chamferCutPx = chamferCutPx,
                cornerRadiusPx = pillH * 0.5f,
                fillColor = nameplateFill,
                borderColor = accentColor.copy(alpha = if (isSelected) 1f else pinUnselectedBorderAlpha),
                borderWidthPx = pinBorderWidth,
                useAeroGloss = frameStyle.useAeroGloss,
                useAquaPorcelain = frameStyle.useAquaPorcelain,
                glassEnabled = glassEnabled,
                aeroBaseColor = nameplateFill,
                aeroBorderColor = accentColor,
            )
            drawSpatialPinCategoryGlyph(
                category = label.pinCategory ?: SpatialPinCategory.GENERAL,
                topLeft = Offset(
                    x = left + pinPadH,
                    y = top + (pillH - iconSizePx) * 0.5f,
                ),
                sizePx = iconSizePx,
                color = accentColor,
            )
            drawText(
                textLayoutResult = pinLayout,
                color = nameplateTextColor,
                topLeft = Offset(
                    x = left + pinPadH + iconSizePx + iconGapPx,
                    y = top + (pillH - pinLayout.size.height) * 0.5f,
                ),
            )
            continue
        }

        if (label.kind == ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE) {
            val fadeAlpha = label.alpha.coerceIn(0f, 1f)
            if (fadeAlpha <= 0.01f) continue
            val voiceLayout = textMeasurer.measure(
                text = AnnotatedString(label.text),
                style = chatBubbleTextStyle,
                overflow = TextOverflow.Ellipsis,
                maxLines = 3,
                constraints = Constraints(maxWidth = maxVoiceBubbleTextWidthPx),
            )
            val bubbleEdgeInsetPx = when (frameStyle.cornerStyle) {
                HudOverlayCornerStyle.CHAMFER -> chamferCutPx
                HudOverlayCornerStyle.SHARP -> 0f
                HudOverlayCornerStyle.ROUNDED -> bubbleCornerPx
            }
            val bubbleW = (voiceLayout.size.width.toFloat() + voiceMicSizePx + voiceMicGapPx + bubblePadH * 2f)
                .coerceAtLeast(pointerWidthPx + bubbleEdgeInsetPx * 2f)
            val bubbleH = maxOf(voiceLayout.size.height.toFloat(), voiceMicSizePx) + bubblePadV * 2f
            val left = (label.screenX - bubbleW * 0.5f)
                .coerceIn(minLeftBound, (size.width - safeRightPx - edgeInset - bubbleW).coerceAtLeast(minLeftBound))
            val maxBubbleTop = (size.height - effectiveBottomInsetPx - edgeInset - bubbleH - pointerHeightPx)
                .coerceAtLeast(minTopBound)
            val top = computeVoiceBubbleStackedTop(
                anchorScreenY = label.screenY,
                nameplateTop = nameplateTopByLocalId?.get(label.localId),
                chatBubbleTop = chatBubbleTopByLocalId?.get(label.localId),
                bubbleHeightPx = bubbleH,
                pointerHeightPx = pointerHeightPx,
                stackGapPx = bubbleNameplateGapPx,
                minTopPx = minTopBound,
                maxTopPx = maxBubbleTop,
            )
            val fillColor = voiceBubbleBaseFill.copy(alpha = voiceBubbleBaseFill.alpha * fadeAlpha)
            val baseBorder = if (label.isLiveVoice) {
                voiceBubbleLiveBorderColor
            } else {
                voiceBubbleRecentBorderColor
            }
            val borderColor = baseBorder.copy(alpha = baseBorder.alpha * fadeAlpha)
            val textColor = voiceBubbleTextColor.copy(alpha = voiceBubbleTextColor.alpha * fadeAlpha)
            val micColor = voiceBubbleLiveBorderColor.copy(alpha = voiceBubbleLiveBorderColor.alpha * fadeAlpha)
            val bubbleBorderWidth = if (label.isLiveVoice) voiceBorderWidthPx else borderWidth

            drawProjectedLabelFrame(
                frameStyle = frameStyle,
                framePath = framePath,
                left = left,
                top = top,
                width = bubbleW,
                height = bubbleH,
                chamferCutPx = chamferCutPx,
                cornerRadiusPx = bubbleCornerPx,
                fillColor = fillColor,
                borderColor = borderColor,
                borderWidthPx = bubbleBorderWidth,
                useAeroGloss = frameStyle.useAeroGloss,
                useFrostedGlass = frameStyle.useFrostedGlass,
                useAquaPorcelain = frameStyle.useAquaPorcelain,
                glassEnabled = glassEnabled,
                aeroBaseColor = voiceBubbleBaseFill,
                aeroBorderColor = baseBorder,
                alphaScale = fadeAlpha,
                liquidGlassFrameCache = liquidGlassFrameCache,
            )

            drawSpeechBubblePointer(
                pointerPath = pointerPath,
                pointerBorderPath = pointerBorderPath,
                bubbleLeft = left,
                bubbleTop = top,
                bubbleWidth = bubbleW,
                bubbleHeight = bubbleH,
                anchorScreenX = label.screenX,
                edgeInsetPx = bubbleEdgeInsetPx,
                pointerWidthPx = pointerWidthPx,
                pointerHeightPx = pointerHeightPx,
                fillColor = fillColor,
                borderColor = borderColor,
                borderWidthPx = bubbleBorderWidth,
            )

            drawVoiceBubbleMicrophoneGlyph(
                topLeft = Offset(
                    x = left + bubblePadH,
                    y = top + bubblePadV + 1.dp.toPx(),
                ),
                sizePx = voiceMicSizePx,
                color = micColor,
            )

            drawText(
                textLayoutResult = voiceLayout,
                color = textColor,
                topLeft = Offset(
                    x = left + bubblePadH + voiceMicSizePx + voiceMicGapPx,
                    y = top + bubblePadV,
                ),
            )
        } else if (label.kind == ProjectedWorldLabelKind.CHAT_BUBBLE) {
            val fadeAlpha = label.alpha.coerceIn(0f, 1f)
            if (fadeAlpha <= 0.01f) continue
            val bubbleLayout = textMeasurer.measure(
                text = AnnotatedString(label.text),
                style = chatBubbleTextStyle,
                overflow = TextOverflow.Ellipsis,
                maxLines = 4,
                constraints = Constraints(maxWidth = maxBubbleTextWidthPx),
            )
            val bubbleEdgeInsetPx = when (frameStyle.cornerStyle) {
                HudOverlayCornerStyle.CHAMFER -> chamferCutPx
                HudOverlayCornerStyle.SHARP -> 0f
                HudOverlayCornerStyle.ROUNDED -> bubbleCornerPx
            }
            val bubbleW = (bubbleLayout.size.width.toFloat() + bubblePadH * 2f)
                .coerceAtLeast(pointerWidthPx + bubbleEdgeInsetPx * 2f)
            val bubbleH = bubbleLayout.size.height.toFloat() + bubblePadV * 2f
            val left = (label.screenX - bubbleW * 0.5f)
                .coerceIn(minLeftBound, (size.width - safeRightPx - edgeInset - bubbleW).coerceAtLeast(minLeftBound))
            val desiredBottom = nameplateTopByLocalId?.get(label.localId)?.let { nameplateTop ->
                minOf(label.screenY, nameplateTop - bubbleNameplateGapPx)
            } ?: label.screenY
            val maxBubbleTop = (size.height - safeBottomPx - edgeInset - bubbleH - pointerHeightPx)
                .coerceAtLeast(minTopBound)
            val top = (desiredBottom - pointerHeightPx - bubbleH).coerceIn(minTopBound, maxBubbleTop)
            val fillColor = chatBubbleBaseFill.copy(alpha = chatBubbleBaseFill.alpha * fadeAlpha)
            val borderColor = chatBubbleBorderBaseColor.copy(alpha = chatBubbleBorderBaseColor.alpha * fadeAlpha)
            val textColor = chatBubbleTextColor.copy(alpha = chatBubbleTextColor.alpha * fadeAlpha)
            val bubbleBorderWidth = if (frameStyle.cornerStyle == HudOverlayCornerStyle.CHAMFER) {
                labelBorderWidth
            } else {
                borderWidth
            }

            drawProjectedLabelFrame(
                frameStyle = frameStyle,
                framePath = framePath,
                left = left,
                top = top,
                width = bubbleW,
                height = bubbleH,
                chamferCutPx = chamferCutPx,
                cornerRadiusPx = bubbleCornerPx,
                fillColor = fillColor,
                borderColor = borderColor,
                borderWidthPx = bubbleBorderWidth,
                useAeroGloss = frameStyle.useAeroGloss,
                useFrostedGlass = frameStyle.useFrostedGlass,
                useAquaPorcelain = frameStyle.useAquaPorcelain,
                glassEnabled = glassEnabled,
                aeroBaseColor = chatBubbleBaseFill,
                aeroBorderColor = chatBubbleBorderBaseColor,
                alphaScale = fadeAlpha,
                liquidGlassFrameCache = liquidGlassFrameCache,
            )

            drawSpeechBubblePointer(
                pointerPath = pointerPath,
                pointerBorderPath = pointerBorderPath,
                bubbleLeft = left,
                bubbleTop = top,
                bubbleWidth = bubbleW,
                bubbleHeight = bubbleH,
                anchorScreenX = label.screenX,
                edgeInsetPx = bubbleEdgeInsetPx,
                pointerWidthPx = pointerWidthPx,
                pointerHeightPx = pointerHeightPx,
                fillColor = fillColor,
                borderColor = borderColor,
                borderWidthPx = bubbleBorderWidth,
            )

            drawText(
                textLayoutResult = bubbleLayout,
                color = textColor,
                topLeft = Offset(
                    x = left + bubblePadH,
                    y = top + bubblePadV,
                ),
            )
        } else if (label.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE) {
            val labelAlpha = label.alpha.coerceIn(0f, 1f)
            if (labelAlpha <= 0.01f) continue
            val severity = if (complexityXRayEnabled) label.complexitySeverity else null
            val arcColors = severity?.let { xraySeverityColors[it] }
            val showVoiceIndicator = allowAvatarNames && label.voiceEnabled
            val voiceBand = if (showVoiceIndicator) {
                WorldLabelProjector.voiceLevelBand(
                    level = label.voiceLevel,
                    speaking = label.voiceSpeaking,
                    muted = label.voiceMuted,
                )
            } else {
                0
            }
            val isVoiceSpeakingActive = showVoiceIndicator && label.voiceSpeaking && !label.voiceMuted && voiceBand > 0
            val voiceIndicatorWidthPx = when {
                !showVoiceIndicator -> 0f
                isVoiceSpeakingActive -> nameplateVoiceSpeakingWidthPx
                else -> nameplateVoiceCompactWidthPx
            }
            val measured = measureAvatarNameplateLayout(
                label = label,
                allowAvatarNames = allowAvatarNames,
                complexityXRayEnabled = complexityXRayEnabled,
                hasArcColors = arcColors != null,
                textMeasurer = textMeasurer,
                groupTitleStyle = nameplateSubStyle,
                nameplateTitleStyle = nameplateTitleStyle,
                nameplateSubStyle = nameplateSubStyle,
                arcBadgeTextStyle = arcBadgeTextStyle,
                nameplateDistanceTypingFormat = nameplateDistanceTypingFormat,
                arcPillFormat = arcPillFormat,
                arcPillJellyDollFormat = arcPillJellyDollFormat,
                maxTextWidthPx = maxTextWidthPx,
                lineGap = lineGap,
                arcGap = arcGap,
                arcPadH = arcPadH,
                arcPadV = arcPadV,
                voiceIndicatorWidthPx = voiceIndicatorWidthPx,
                voiceIndicatorHeightPx = nameplateVoiceHeightPx,
                voiceIndicatorGapPx = nameplateVoiceGapPx,
            )
            if (measured.contentW <= 0f || measured.contentH <= 0f) continue
            val groupTitleLayout = measured.groupTitleLayout
            val titleLayout = measured.titleLayout
            val subLayout = measured.subLayout
            val arcLayout = measured.arcLayout
            val arcBadgeW = measured.arcBadgeW
            val arcBadgeH = measured.arcBadgeH

            val pillW = measured.contentW + padH * 2f
            val pillH = measured.contentH + padV * 2f
            val left = (label.screenX - pillW * 0.5f)
                .coerceIn(minLeftBound, (size.width - safeRightPx - edgeInset - pillW).coerceAtLeast(minLeftBound))
            val top = (label.screenY - pillH)
                .coerceIn(minTopBound, (size.height - safeBottomPx - edgeInset - pillH).coerceAtLeast(minTopBound))
            val accent = resolveAvatarNameplateAccentColors(
                accentKind = label.nameplateAccentKind,
                accentColorArgb = label.nameplateAccentColorArgb,
                defaultTextColor = nameplateTextColor,
                defaultBorderColor = pillBorderColor,
                colorScheme = cs,
                pillFill = nameplateFill,
                aeroHighlight = aeroHighlightOrNull,
                frostedEnvelope = frameStyle.nameplateEnvelope,
            )
            val voiceGlyphColor = voiceIndicatorColors.colorForBand(if (isVoiceSpeakingActive) voiceBand else 0)
            val baseBorderColor = when {
                arcColors != null -> arcColors.badgeBorderColor
                isVoiceSpeakingActive -> voiceGlyphColor
                else -> accent.borderColor
            }
            val activeBorderColor = baseBorderColor.copy(alpha = baseBorderColor.alpha * labelAlpha)
            val activeBorderWidth = when {
                arcColors != null -> maxOf(xrayBorderWidth, labelBorderWidth)
                isVoiceSpeakingActive -> maxOf(voiceBorderWidthPx, labelBorderWidth)
                else -> labelBorderWidth
            }
            val activeFillColor = nameplateFill.copy(alpha = nameplateFill.alpha * labelAlpha)

            drawProjectedLabelFrame(
                frameStyle = frameStyle,
                framePath = framePath,
                left = left,
                top = top,
                width = pillW,
                height = pillH,
                chamferCutPx = chamferCutPx,
                cornerRadiusPx = minOf(pillH * 0.5f, maxNameplateCornerPx),
                fillColor = activeFillColor,
                borderColor = activeBorderColor,
                borderWidthPx = activeBorderWidth,
                useAeroGloss = frameStyle.useAeroGloss,
                useFrostedGlass = frameStyle.useFrostedGlass,
                useAquaPorcelain = frameStyle.useAquaPorcelain,
                glassEnabled = glassEnabled,
                aeroBaseColor = nameplateFill,
                aeroBorderColor = baseBorderColor,
                alphaScale = labelAlpha,
                liquidGlassFrameCache = liquidGlassFrameCache,
            )
            val textAreaLeft = left + padH + measured.voiceLeadingWidth
            val textAreaWidth = (pillW - padH * 2f - measured.voiceLeadingWidth).coerceAtLeast(0f)
            if (showVoiceIndicator && measured.voiceLeadingWidth > 0f) {
                drawNameplateVoiceIndicator(
                    topLeft = Offset(
                        x = left + padH,
                        y = top + (pillH - nameplateVoiceHeightPx) * 0.5f,
                    ),
                    widthPx = voiceIndicatorWidthPx,
                    heightPx = nameplateVoiceHeightPx,
                    voiceSpeaking = isVoiceSpeakingActive,
                    voiceMuted = label.voiceMuted,
                    voiceBand = voiceBand,
                    color = voiceGlyphColor.copy(alpha = voiceGlyphColor.alpha * labelAlpha),
                )
            }
            var cursorY = top + padV
            if (groupTitleLayout != null) {
                val lineX = if (measured.voiceLeadingWidth > 0f) {
                    textAreaLeft
                } else {
                    textAreaLeft + (textAreaWidth - groupTitleLayout.size.width) * 0.5f
                }
                drawText(
                    textLayoutResult = groupTitleLayout,
                    color = nameplateDistanceColor.copy(alpha = nameplateDistanceColor.alpha * labelAlpha),
                    topLeft = Offset(
                        x = lineX,
                        y = cursorY,
                    ),
                )
                cursorY += groupTitleLayout.size.height.toFloat()
            }
            if (titleLayout != null) {
                if (groupTitleLayout != null) cursorY += lineGap
                val lineX = if (measured.voiceLeadingWidth > 0f) {
                    textAreaLeft
                } else {
                    textAreaLeft + (textAreaWidth - titleLayout.size.width) * 0.5f
                }
                drawText(
                    textLayoutResult = titleLayout,
                    color = accent.nameTextColor.copy(alpha = accent.nameTextColor.alpha * labelAlpha),
                    topLeft = Offset(
                        x = lineX,
                        y = cursorY,
                    ),
                )
                cursorY += titleLayout.size.height.toFloat()
            }
            if (subLayout != null) {
                if (groupTitleLayout != null || titleLayout != null) cursorY += lineGap
                val lineX = if (measured.voiceLeadingWidth > 0f) {
                    textAreaLeft
                } else {
                    textAreaLeft + (textAreaWidth - subLayout.size.width) * 0.5f
                }
                drawText(
                    textLayoutResult = subLayout,
                    color = nameplateDistanceColor.copy(alpha = nameplateDistanceColor.alpha * labelAlpha),
                    topLeft = Offset(
                        x = lineX,
                        y = cursorY,
                    ),
                )
                cursorY += subLayout.size.height.toFloat()
            }
            if (arcLayout != null && arcColors != null) {
                if (groupTitleLayout != null || titleLayout != null || subLayout != null) cursorY += arcGap
                val badgeLeft = if (measured.voiceLeadingWidth > 0f) {
                    textAreaLeft
                } else {
                    textAreaLeft + (textAreaWidth - arcBadgeW) * 0.5f
                }
                drawProjectedLabelFrame(
                    frameStyle = frameStyle,
                    framePath = framePath,
                    left = badgeLeft,
                    top = cursorY,
                    width = arcBadgeW,
                    height = arcBadgeH,
                    chamferCutPx = chamferCutPx,
                    cornerRadiusPx = arcBadgeH * 0.5f,
                    fillColor = arcColors.badgeContainerColor,
                    borderColor = arcColors.badgeBorderColor,
                    borderWidthPx = borderWidth,
                    useAeroGloss = false,
                    useFrostedGlass = false,
                    glassEnabled = glassEnabled,
                )
                drawText(
                    textLayoutResult = arcLayout,
                    color = arcColors.badgeTextColor,
                    topLeft = Offset(
                        x = badgeLeft + arcPadH,
                        y = cursorY + arcPadV,
                    ),
                )
            }
        } else if (label.kind == ProjectedWorldLabelKind.OBJECT_BUDGET) {
            if (!objectBudgetXRayEnabled) continue
            val severity = label.budgetSeverity ?: ParcelBudgetSeverity.LOW
            val metricText = label.budgetMetricLabel ?: label.secondaryText ?: continue
            val badgeText = budgetOverlayStrings.formatBadgeText(metricText, severity)
            val titleLayout = budgetOverlayStrings.resolveTitle(label.text).takeIf { it.isNotEmpty() }?.let { titleText ->
                textMeasurer.measure(
                    text = AnnotatedString(titleText),
                    style = nameplateSubStyle,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = maxTextWidthPx),
                )
            }
            val badgeLayout = textMeasurer.measure(
                text = AnnotatedString(badgeText),
                style = arcBadgeTextStyle,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                constraints = Constraints(maxWidth = (maxTextWidthPx - arcPadH * 2f).roundToInt().coerceAtLeast(16)),
            )
            val badgeW = badgeLayout.size.width.toFloat() + arcPadH * 2f
            val badgeH = badgeLayout.size.height.toFloat() + arcPadV * 2f
            val contentW = maxOf(titleLayout?.size?.width?.toFloat() ?: 0f, badgeW)
            val contentH = (titleLayout?.size?.height?.toFloat()?.plus(arcGap) ?: 0f) + badgeH
            val pillW = contentW + padH * 2f
            val pillH = contentH + padV * 2f
            val left = (label.screenX - pillW * 0.5f)
                .coerceIn(minLeftBound, (size.width - safeRightPx - edgeInset - pillW).coerceAtLeast(minLeftBound))
            val top = (label.screenY - pillH)
                .coerceIn(minTopBound, (size.height - safeBottomPx - edgeInset - pillH).coerceAtLeast(minTopBound))
            val budgetColors = budgetSeverityColors.getValue(severity)
            val severityColor = budgetColors.borderColor
            val badgeContainer = budgetColors.containerColor
            val badgeTextColor = budgetColors.textColor
            drawProjectedLabelFrame(
                frameStyle = frameStyle,
                framePath = framePath,
                left = left,
                top = top,
                width = pillW,
                height = pillH,
                chamferCutPx = chamferCutPx,
                cornerRadiusPx = minOf(pillH * 0.5f, maxNameplateCornerPx),
                fillColor = nameplateFill,
                borderColor = severityColor,
                borderWidthPx = maxOf(xrayBorderWidth, labelBorderWidth),
                useAeroGloss = frameStyle.useAeroGloss,
                useFrostedGlass = frameStyle.useFrostedGlass,
                glassEnabled = glassEnabled,
                liquidGlassFrameCache = liquidGlassFrameCache,
            )
            var cursorY = top + padV
            if (titleLayout != null) {
                drawText(
                    textLayoutResult = titleLayout,
                    color = nameplateTextColor,
                    topLeft = Offset(
                        x = left + (pillW - titleLayout.size.width) * 0.5f,
                        y = cursorY,
                    ),
                )
                cursorY += titleLayout.size.height.toFloat() + arcGap
            }
            val badgeLeft = left + (pillW - badgeW) * 0.5f
            drawProjectedLabelFrame(
                frameStyle = frameStyle,
                framePath = framePath,
                left = badgeLeft,
                top = cursorY,
                width = badgeW,
                height = badgeH,
                chamferCutPx = chamferCutPx,
                cornerRadiusPx = badgeH * 0.5f,
                fillColor = badgeContainer,
                borderColor = severityColor,
                borderWidthPx = borderWidth,
                useAeroGloss = false,
                useFrostedGlass = false,
                glassEnabled = glassEnabled,
            )
            drawText(
                textLayoutResult = badgeLayout,
                color = badgeTextColor,
                topLeft = Offset(
                    x = badgeLeft + arcPadH,
                    y = cursorY + arcPadV,
                ),
            )
        } else if (label.kind == ProjectedWorldLabelKind.RENDER_METADATA) {
            drawProjectedRenderMetadataLabel(
                label = label,
                config = config,
                maxTextWidthPx = maxTextWidthPx,
                minLeftBound = minLeftBound,
                minTopBound = minTopBound,
                edgeInset = edgeInset,
                chamferCutPx = chamferCutPx,
                maxNameplateCornerPx = maxNameplateCornerPx,
                borderWidth = borderWidth,
                labelBorderWidth = labelBorderWidth,
            )
        } else {
            drawProjectedHoverTextLabel(
                label = label,
                config = config,
                padH = padH,
                padV = padV,
                maxTextWidthPx = maxTextWidthPx,
                minLeftBound = minLeftBound,
                minTopBound = minTopBound,
                edgeInset = edgeInset,
                chamferCutPx = chamferCutPx,
                maxHoverCornerPx = maxHoverCornerPx,
                labelBorderWidth = labelBorderWidth,
            )
        }
    }
}

private fun DrawScope.drawProjectedHoverTextLabel(
    label: ProjectedWorldLabel,
    config: ProjectedWorldLabelDrawConfig,
    padH: Float,
    padV: Float,
    maxTextWidthPx: Int,
    minLeftBound: Float,
    minTopBound: Float,
    edgeInset: Float,
    chamferCutPx: Float,
    maxHoverCornerPx: Float,
    labelBorderWidth: Float,
) {
    val alphaByte = (label.textColorArgb ushr 24) and 0xFF
    if (alphaByte == 0) return
    val frameStyle = config.frameStyle
    val textColor = config.hoverColorCache.resolve(label.textColorArgb)
    val hoverLayout = config.textMeasurer.measure(
        text = AnnotatedString(label.text),
        style = config.hoverTextStyle,
        overflow = TextOverflow.Ellipsis,
        maxLines = 6,
        constraints = Constraints(maxWidth = maxTextWidthPx),
    )
    val pillW = hoverLayout.size.width.toFloat() + padH * 2f
    val pillH = hoverLayout.size.height.toFloat() + padV * 2f
    val left = (label.screenX - pillW * 0.5f)
        .coerceIn(minLeftBound, (size.width - config.safeRightPx - edgeInset - pillW).coerceAtLeast(minLeftBound))
    val top = (label.screenY - pillH)
        .coerceIn(minTopBound, (size.height - config.safeBottomPx - edgeInset - pillH).coerceAtLeast(minTopBound))
    val hoverCornerRadiusPx = if (hoverLayout.lineCount <= 2) {
        minOf(pillH * 0.5f, maxHoverCornerPx * 1.5f)
    } else {
        minOf(pillH * 0.5f, maxHoverCornerPx)
    }
    drawProjectedLabelFrame(
        frameStyle = frameStyle,
        framePath = config.framePath,
        left = left,
        top = top,
        width = pillW,
        height = pillH,
        chamferCutPx = chamferCutPx,
        cornerRadiusPx = hoverCornerRadiusPx,
        fillColor = config.hoverFill,
        borderColor = config.pillBorderColor,
        borderWidthPx = labelBorderWidth,
        useAeroGloss = frameStyle.useAeroGloss,
        useFrostedGlass = frameStyle.useFrostedGlass,
        useAquaPorcelain = frameStyle.useAquaPorcelain,
        glassEnabled = config.glassEnabled,
        liquidGlassFrameCache = config.liquidGlassFrameCache,
    )
    drawText(
        textLayoutResult = hoverLayout,
        color = textColor,
        topLeft = Offset(
            x = left + (pillW - hoverLayout.size.width) * 0.5f,
            y = top + padV,
        ),
    )
}

private fun DrawScope.drawProjectedRenderMetadataLabel(
    label: ProjectedWorldLabel,
    config: ProjectedWorldLabelDrawConfig,
    maxTextWidthPx: Int,
    minLeftBound: Float,
    minTopBound: Float,
    edgeInset: Float,
    chamferCutPx: Float,
    maxNameplateCornerPx: Float,
    borderWidth: Float,
    labelBorderWidth: Float,
) {
    if (label.text.isBlank()) return
    val frameStyle = config.frameStyle
    val metaLayout = config.textMeasurer.measure(
        text = AnnotatedString(label.text),
        style = config.arcBadgeTextStyle,
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
        constraints = Constraints(maxWidth = maxTextWidthPx),
    )
    val metaPadH = 8.dp.toPx()
    val metaPadV = 4.dp.toPx()
    val pillW = metaLayout.size.width.toFloat() + metaPadH * 2f
    val pillH = metaLayout.size.height.toFloat() + metaPadV * 2f
    val left = (label.screenX - pillW * 0.5f)
        .coerceIn(minLeftBound, (size.width - config.safeRightPx - edgeInset - pillW).coerceAtLeast(minLeftBound))
    val top = (label.screenY - pillH)
        .coerceIn(minTopBound, (size.height - config.safeBottomPx - edgeInset - pillH).coerceAtLeast(minTopBound))
    val metaAccentColor = Color(label.textColorArgb)
    drawProjectedLabelFrame(
        frameStyle = frameStyle,
        framePath = config.framePath,
        left = left,
        top = top,
        width = pillW,
        height = pillH,
        chamferCutPx = chamferCutPx,
        cornerRadiusPx = minOf(pillH * 0.5f, maxNameplateCornerPx),
        fillColor = config.nameplateFill,
        borderColor = resolveProjectedMetadataBorderColor(metaAccentColor, config.look),
        borderWidthPx = maxOf(borderWidth, labelBorderWidth),
        useAeroGloss = frameStyle.useAeroGloss,
        useFrostedGlass = frameStyle.useFrostedGlass,
        useAquaPorcelain = frameStyle.useAquaPorcelain,
        glassEnabled = config.glassEnabled,
        liquidGlassFrameCache = config.liquidGlassFrameCache,
    )
    drawText(
        textLayoutResult = metaLayout,
        color = config.nameplateTextColor,
        topLeft = Offset(
            x = left + metaPadH,
            y = top + metaPadV,
        ),
    )
}

@Composable
private fun ProjectedWorldLabelInteractiveTargetsOverlay(
    interactiveTargets: List<InteractiveOverlayTarget>,
    labelsState: State<List<ProjectedWorldLabel>>,
    modifier: Modifier,
    density: Density,
    safeLeftPx: Float,
    safeTopPx: Float,
    safeRightPx: Float,
    safeBottomPx: Float,
    compositionMetrics: ProjectedWorldLabelCompositionMetrics?,
    budgetOverlayStrings: ParcelBudgetOverlayStrings,
    onSelectXRayAvatar: ((ProjectedWorldLabel) -> Unit)?,
    onSelectBudgetObject: ((ProjectedWorldLabel) -> Unit)?,
    onSelectSpatialPin: ((UUID) -> Unit)?,
    canvasComposable: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (compositionMetrics != null) {
            compositionMetrics.hitTargetScopeCompositions++
        }
        canvasComposable(Modifier)
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val touchSizePx = with(density) { 48.dp.toPx() }
        val halfTouchPx = touchSizePx * 0.5f
        val edgeInsetPx = with(density) { 8.dp.toPx() }
        val stemHeightPx = with(density) { 16.dp.toPx() }
        val minLeft = safeLeftPx + edgeInsetPx
        val maxLeft = (maxWidthPx - safeRightPx - edgeInsetPx - touchSizePx).coerceAtLeast(minLeft)
        val minTop = safeTopPx + edgeInsetPx
        val maxTop = (maxHeightPx - safeBottomPx - edgeInsetPx - touchSizePx).coerceAtLeast(minTop)

        PhysicalCanvasOverlayBox(modifier = Modifier.fillMaxSize()) {
            for (target in interactiveTargets) {
                key(target.stableKey) {
                    when (target) {
                        is InteractiveOverlayTarget.XRayAvatar -> {
                            val badgeCd = when {
                                target.displayName.isNotEmpty() && target.isJellyDoll ->
                                    stringResource(
                                        FeatureWorldToolsR.string.world_xray_badge_arc_jellydoll_cd,
                                        target.displayName,
                                        target.compactArcScore,
                                    )

                                target.displayName.isNotEmpty() ->
                                    stringResource(
                                        FeatureWorldToolsR.string.world_xray_badge_arc_cd,
                                        target.displayName,
                                        target.compactArcScore,
                                    )

                                target.isJellyDoll ->
                                    stringResource(
                                        FeatureWorldToolsR.string.world_xray_badge_arc_anon_jellydoll_cd,
                                        target.compactArcScore,
                                    )

                                else ->
                                    stringResource(
                                        FeatureWorldToolsR.string.world_xray_badge_arc_anon_cd,
                                        target.compactArcScore,
                                    )
                            }
                            Box(
                                modifier = Modifier
                                    .absoluteOffset {
                                        val label = findProjectedLabelForTarget(labelsState.value, target)
                                        if (label == null) {
                                            IntOffset(minLeft.roundToInt(), minTop.roundToInt())
                                        } else {
                                            val targetX = (label.screenX - halfTouchPx).coerceIn(minLeft, maxLeft)
                                            val targetY = (label.screenY - touchSizePx).coerceIn(minTop, maxTop)
                                            IntOffset(targetX.roundToInt(), targetY.roundToInt())
                                        }
                                    }
                                    .size(48.dp)
                                    .semantics { contentDescription = badgeCd }
                                    .themedAudioClickable(shape = LocalLinkpointLook.current.badgeShape, drawBorder = false, role = Role.Button) {
                                        findProjectedLabelForTarget(labelsState.value, target)?.let { currentLabel ->
                                            onSelectXRayAvatar?.invoke(currentLabel)
                                        }
                                    }
                                    .testTag(target.testTag),
                            )
                        }

                        is InteractiveOverlayTarget.ObjectBudget -> {
                            val displayName = target.displayName.ifBlank { budgetOverlayStrings.unnamedObjectLabel }
                            val budgetCd = stringResource(
                                ViewerResourceBridge.stringResByName("world_parcel_budget_badge_cd"),
                                displayName,
                                target.metricText,
                                stringResource(target.severity.labelRes()),
                            )
                            Box(
                                modifier = Modifier
                                    .absoluteOffset {
                                        val label = findProjectedLabelForTarget(labelsState.value, target)
                                        if (label == null) {
                                            IntOffset(minLeft.roundToInt(), minTop.roundToInt())
                                        } else {
                                            val targetX = (label.screenX - halfTouchPx).coerceIn(minLeft, maxLeft)
                                            val targetY = (label.screenY - touchSizePx).coerceIn(minTop, maxTop)
                                            IntOffset(targetX.roundToInt(), targetY.roundToInt())
                                        }
                                    }
                                    .size(48.dp)
                                    .semantics { contentDescription = budgetCd }
                                    .themedAudioClickable(shape = LocalLinkpointLook.current.badgeShape, drawBorder = false, role = Role.Button) {
                                        findProjectedLabelForTarget(labelsState.value, target)?.let { currentLabel ->
                                            onSelectBudgetObject?.invoke(currentLabel)
                                        }
                                    }
                                    .testTag(target.testTag),
                            )
                        }

                        is InteractiveOverlayTarget.SpatialPin -> {
                            val categoryName = spatialPinCategoryLabel(target.category)
                            val pinCd = stringResource(
                                FeatureWorldToolsR.string.spatial_pin_badge_cd,
                                target.title,
                                categoryName,
                                target.distanceText,
                            )
                            Box(
                                modifier = Modifier
                                    .absoluteOffset {
                                        val label = findProjectedLabelForTarget(labelsState.value, target)
                                        if (label == null) {
                                            IntOffset(minLeft.roundToInt(), minTop.roundToInt())
                                        } else {
                                            val targetX = (label.screenX - halfTouchPx).coerceIn(minLeft, maxLeft)
                                            val targetY = (label.screenY - stemHeightPx - touchSizePx * 0.75f)
                                                .coerceIn(minTop, maxTop)
                                            IntOffset(targetX.roundToInt(), targetY.roundToInt())
                                        }
                                    }
                                    .size(48.dp)
                                    .semantics { contentDescription = pinCd }
                                    .themedAudioClickable(shape = LocalLinkpointLook.current.badgeShape, drawBorder = false, role = Role.Button) {
                                        onSelectSpatialPin?.invoke(target.pinId)
                                    }
                                    .testTag(target.testTag),
                            )
                        }
                    }
                }
            }
        }
    }
}

private sealed interface InteractiveOverlayTarget {
    val stableKey: String
    val testTag: String

    data class XRayAvatar(
        val avatarFullId: UUID?,
        val localId: Long,
        val displayName: String,
        val compactArcScore: String,
        val isJellyDoll: Boolean,
    ) : InteractiveOverlayTarget {
        override val stableKey: String = "xray:${avatarFullId ?: localId}"
        override val testTag: String = "world_xray_arc_badge_${avatarFullId ?: localId}"
    }

    data class ObjectBudget(
        val localId: Long,
        val displayName: String,
        val metricText: String,
        val severity: ParcelBudgetSeverity,
    ) : InteractiveOverlayTarget {
        override val stableKey: String = "budget:$localId"
        override val testTag: String = "world_budget_badge_$localId"
    }

    data class SpatialPin(
        val pinId: UUID,
        val title: String,
        val category: SpatialPinCategory,
        val distanceText: String,
    ) : InteractiveOverlayTarget {
        override val stableKey: String = "pin:$pinId"
        override val testTag: String = "world_spatial_pin_badge_$pinId"
    }
}

private fun buildInteractiveOverlayTargets(
    labels: List<ProjectedWorldLabel>,
    hasInteractiveXRay: Boolean,
    hasInteractiveBudgetBadges: Boolean,
    hasInteractiveSpatialPins: Boolean,
    allowAvatarNames: Boolean,
): List<InteractiveOverlayTarget> {
    if (labels.isEmpty()) return emptyList()
    val targets = ArrayList<InteractiveOverlayTarget>()
    if (hasInteractiveXRay) {
        for (label in labels) {
            if (label.kind != ProjectedWorldLabelKind.AVATAR_NAMEPLATE) continue
            val score = label.arcScore ?: continue
            targets.add(
                InteractiveOverlayTarget.XRayAvatar(
                    avatarFullId = label.avatarFullId,
                    localId = label.localId,
                    displayName = if (allowAvatarNames) label.text else "",
                    compactArcScore = formatCompactArcScore(score),
                    isJellyDoll = label.isJellyDoll,
                ),
            )
        }
    }
    if (hasInteractiveBudgetBadges) {
        for (label in labels) {
            if (label.kind != ProjectedWorldLabelKind.OBJECT_BUDGET) continue
            val metricText = label.budgetMetricLabel ?: label.secondaryText ?: continue
            targets.add(
                InteractiveOverlayTarget.ObjectBudget(
                    localId = label.localId,
                    displayName = label.text,
                    metricText = metricText,
                    severity = label.budgetSeverity ?: ParcelBudgetSeverity.LOW,
                ),
            )
        }
    }
    if (hasInteractiveSpatialPins) {
        for (label in labels) {
            if (label.kind != ProjectedWorldLabelKind.SPATIAL_PIN) continue
            val pinId = label.pinId ?: continue
            targets.add(
                InteractiveOverlayTarget.SpatialPin(
                    pinId = pinId,
                    title = label.text,
                    category = label.pinCategory ?: SpatialPinCategory.GENERAL,
                    distanceText = label.secondaryText.orEmpty(),
                ),
            )
        }
    }
    return targets
}

private fun findProjectedLabelForTarget(
    labels: List<ProjectedWorldLabel>,
    target: InteractiveOverlayTarget,
): ProjectedWorldLabel? = when (target) {
    is InteractiveOverlayTarget.XRayAvatar -> labels.firstOrNull { label ->
        label.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE &&
            label.arcScore != null &&
            label.avatarFullId == target.avatarFullId &&
            label.localId == target.localId
    }

    is InteractiveOverlayTarget.ObjectBudget -> labels.firstOrNull { label ->
        label.kind == ProjectedWorldLabelKind.OBJECT_BUDGET &&
            label.localId == target.localId
    }

    is InteractiveOverlayTarget.SpatialPin -> labels.firstOrNull { label ->
        label.kind == ProjectedWorldLabelKind.SPATIAL_PIN &&
            label.pinId == target.pinId
    }
}

@Composable
fun spatialPinCategoryLabel(category: SpatialPinCategory): String = when (category) {
    SpatialPinCategory.PHOTO_SPOT -> stringResource(ViewerResourceBridge.stringResByName("spatial_pin_category_photo", "Photo"))
    SpatialPinCategory.BUILD_NOTE -> stringResource(FeatureWorldToolsR.string.spatial_pin_category_build)
    SpatialPinCategory.LANDMARK -> stringResource(FeatureWorldToolsR.string.spatial_pin_category_explore)
    SpatialPinCategory.GENERAL -> stringResource(ViewerResourceBridge.stringResByName("spatial_pin_category_note", "Note"))
}

fun formatAvatarNameplateSubtitle(
    secondaryText: String?,
    isTyping: Boolean,
    distanceTypingFormat: String,
): String? {
    val distText = secondaryText?.takeIf { it.isNotEmpty() } ?: return null
    return if (isTyping) distanceTypingFormat.format(distText) else distText
}

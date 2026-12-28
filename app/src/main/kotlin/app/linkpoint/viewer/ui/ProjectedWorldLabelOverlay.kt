package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.drawFrutigerAeroCanvasGloss
import app.linkpoint.viewer.ui.components.drawLiquidGlassCanvasFrame
import app.linkpoint.viewer.ui.components.drawMacAquaPorcelainCanvasFrame
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossBase
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroOuterRimColor
import app.linkpoint.viewer.ui.components.resolveLiquidGlassCanvasTokens
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainEnvelope
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.roundToInt

internal data class ProjectedWorldLabelCompositionMetrics(
    var overlayCompositions: Int = 0,
    var hitTargetScopeCompositions: Int = 0,
)

internal val LocalProjectedWorldLabelCompositionMetrics =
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
    val arcPillFormat = stringResource(R.string.world_xray_pill_arc)
    val arcPillJellyDollFormat = stringResource(R.string.world_xray_pill_arc_jellydoll)
    val nameplateDistanceTypingFormat = stringResource(R.string.world_nameplate_distance_typing)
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
    val framePath = remember { Path() }
    val pointerPath = remember { Path() }
    val pointerBorderPath = remember { Path() }

    val canvasComposable: @Composable (Modifier) -> Unit = { canvasMod ->
        Canvas(
            modifier = canvasMod
                .fillMaxSize()
                .testTag("world_projected_label_overlay"),
        ) {
            val labels = labelsState.value
            if (labels.isEmpty() || size.width <= 1f || size.height <= 1f) return@Canvas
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
                        color = accentColor.copy(alpha = if (isSelected) 0.95f else 0.72f),
                        start = Offset(anchorX, pillBottom),
                        end = Offset(anchorX, anchorY),
                        strokeWidth = if (isSelected) 2.dp.toPx() else 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = ColorContrast.BLACK.copy(alpha = 0.55f),
                        radius = dotRadiusPx + 1.5.dp.toPx(),
                        center = Offset(anchorX, anchorY),
                    )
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
                    val borderColor = baseBorder.copy(alpha = fadeAlpha)
                    val textColor = voiceBubbleTextColor.copy(alpha = fadeAlpha)
                    val micColor = voiceBubbleLiveBorderColor.copy(alpha = fadeAlpha)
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
                    val activeBorderColor = (arcColors?.badgeBorderColor ?: accent.borderColor).let {
                        it.copy(alpha = it.alpha * labelAlpha)
                    }
                    val activeBorderWidth = if (arcColors != null) maxOf(xrayBorderWidth, labelBorderWidth) else labelBorderWidth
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
                    )
                    var cursorY = top + padV
                    if (groupTitleLayout != null) {
                        drawText(
                            textLayoutResult = groupTitleLayout,
                            color = nameplateDistanceColor.copy(alpha = nameplateDistanceColor.alpha * labelAlpha),
                            topLeft = Offset(
                                x = left + (pillW - groupTitleLayout.size.width) * 0.5f,
                                y = cursorY,
                            ),
                        )
                        cursorY += groupTitleLayout.size.height.toFloat()
                    }
                    if (titleLayout != null) {
                        if (groupTitleLayout != null) cursorY += lineGap
                        drawText(
                            textLayoutResult = titleLayout,
                            color = accent.nameTextColor.copy(alpha = accent.nameTextColor.alpha * labelAlpha),
                            topLeft = Offset(
                                x = left + (pillW - titleLayout.size.width) * 0.5f,
                                y = cursorY,
                            ),
                        )
                        cursorY += titleLayout.size.height.toFloat()
                    }
                    if (subLayout != null) {
                        if (groupTitleLayout != null || titleLayout != null) cursorY += lineGap
                        drawText(
                            textLayoutResult = subLayout,
                            color = nameplateDistanceColor.copy(alpha = nameplateDistanceColor.alpha * labelAlpha),
                            topLeft = Offset(
                                x = left + (pillW - subLayout.size.width) * 0.5f,
                                y = cursorY,
                            ),
                        )
                        cursorY += subLayout.size.height.toFloat()
                    }
                    if (arcLayout != null && arcColors != null) {
                        if (groupTitleLayout != null || titleLayout != null || subLayout != null) cursorY += arcGap
                        val badgeLeft = left + (pillW - arcBadgeW) * 0.5f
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
                } else {
                    val alphaByte = (label.textColorArgb ushr 24) and 0xFF
                    if (alphaByte == 0) continue
                    val textColor = hoverColorCache.resolve(label.textColorArgb)
                    val hoverLayout = textMeasurer.measure(
                        text = AnnotatedString(label.text),
                        style = hoverTextStyle,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 6,
                        constraints = Constraints(maxWidth = maxTextWidthPx),
                    )
                    val pillW = hoverLayout.size.width.toFloat() + padH * 2f
                    val pillH = hoverLayout.size.height.toFloat() + padV * 2f
                    val left = (label.screenX - pillW * 0.5f)
                        .coerceIn(minLeftBound, (size.width - safeRightPx - edgeInset - pillW).coerceAtLeast(minLeftBound))
                    val top = (label.screenY - pillH)
                        .coerceIn(minTopBound, (size.height - safeBottomPx - edgeInset - pillH).coerceAtLeast(minTopBound))
                    val hoverCornerRadiusPx = if (hoverLayout.lineCount <= 2) {
                        minOf(pillH * 0.5f, maxHoverCornerPx * 1.5f)
                    } else {
                        minOf(pillH * 0.5f, maxHoverCornerPx)
                    }
                    drawProjectedLabelFrame(
                        frameStyle = frameStyle,
                        framePath = framePath,
                        left = left,
                        top = top,
                        width = pillW,
                        height = pillH,
                        chamferCutPx = chamferCutPx,
                        cornerRadiusPx = hoverCornerRadiusPx,
                        fillColor = hoverFill,
                        borderColor = pillBorderColor,
                        borderWidthPx = labelBorderWidth,
                        useAeroGloss = frameStyle.useAeroGloss,
                        useFrostedGlass = frameStyle.useFrostedGlass,
                        useAquaPorcelain = frameStyle.useAquaPorcelain,
                        glassEnabled = glassEnabled,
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
            }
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

            for (target in interactiveTargets) {
                key(target.stableKey) {
                    when (target) {
                        is InteractiveOverlayTarget.XRayAvatar -> {
                            val badgeCd = when {
                                target.displayName.isNotEmpty() && target.isJellyDoll ->
                                    stringResource(
                                        R.string.world_xray_badge_arc_jellydoll_cd,
                                        target.displayName,
                                        target.compactArcScore,
                                    )

                                target.displayName.isNotEmpty() ->
                                    stringResource(
                                        R.string.world_xray_badge_arc_cd,
                                        target.displayName,
                                        target.compactArcScore,
                                    )

                                target.isJellyDoll ->
                                    stringResource(
                                        R.string.world_xray_badge_arc_anon_jellydoll_cd,
                                        target.compactArcScore,
                                    )

                                else ->
                                    stringResource(
                                        R.string.world_xray_badge_arc_anon_cd,
                                        target.compactArcScore,
                                    )
                            }
                            Box(
                                modifier = Modifier
                                    .offset {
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
                                    .audioClickable(role = Role.Button) {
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
                                R.string.world_parcel_budget_badge_cd,
                                displayName,
                                target.metricText,
                                stringResource(target.severity.labelRes()),
                            )
                            Box(
                                modifier = Modifier
                                    .offset {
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
                                    .audioClickable(role = Role.Button) {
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
                                R.string.spatial_pin_badge_cd,
                                target.title,
                                categoryName,
                                target.distanceText,
                            )
                            Box(
                                modifier = Modifier
                                    .offset {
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
                                    .audioClickable(role = Role.Button) {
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
internal fun spatialPinCategoryLabel(category: SpatialPinCategory): String = when (category) {
    SpatialPinCategory.PHOTO_SPOT -> stringResource(R.string.spatial_pin_category_photo)
    SpatialPinCategory.BUILD_NOTE -> stringResource(R.string.spatial_pin_category_build)
    SpatialPinCategory.LANDMARK -> stringResource(R.string.spatial_pin_category_explore)
    SpatialPinCategory.GENERAL -> stringResource(R.string.spatial_pin_category_note)
}

internal fun formatAvatarNameplateSubtitle(
    secondaryText: String?,
    isTyping: Boolean,
    distanceTypingFormat: String,
): String? {
    val distText = secondaryText?.takeIf { it.isNotEmpty() } ?: return null
    return if (isTyping) distanceTypingFormat.format(distText) else distText
}

private fun DrawScope.drawGlyphRoundRect(
    color: Color,
    topLeft: Offset,
    size: Size,
    cornerRadius: CornerRadius,
    style: DrawStyle = Fill,
) {
    val path = Path().apply {
        addRoundRect(RoundRect(rect = Rect(topLeft, size), cornerRadius = cornerRadius))
    }
    drawPath(path = path, color = color, style = style)
}

private fun DrawScope.drawSpatialPinCategoryGlyph(
    category: SpatialPinCategory,
    topLeft: Offset,
    sizePx: Float,
    color: Color,
) {
    val cx = topLeft.x + sizePx * 0.5f
    val cy = topLeft.y + sizePx * 0.5f
    val stroke = Stroke(width = (sizePx * 0.12f).coerceAtLeast(1.2f), cap = StrokeCap.Round)
    when (category) {
        SpatialPinCategory.PHOTO_SPOT -> {
            drawGlyphRoundRect(
                color = color,
                topLeft = Offset(topLeft.x + sizePx * 0.1f, topLeft.y + sizePx * 0.24f),
                size = Size(sizePx * 0.8f, sizePx * 0.58f),
                cornerRadius = CornerRadius(sizePx * 0.14f, sizePx * 0.14f),
                style = stroke,
            )
            drawCircle(
                color = color,
                radius = sizePx * 0.16f,
                center = Offset(cx, cy + sizePx * 0.04f),
                style = stroke,
            )
        }

        SpatialPinCategory.BUILD_NOTE -> {
            drawLine(
                color = color,
                start = Offset(topLeft.x + sizePx * 0.2f, topLeft.y + sizePx * 0.8f),
                end = Offset(topLeft.x + sizePx * 0.8f, topLeft.y + sizePx * 0.2f),
                strokeWidth = stroke.width * 1.2f,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = color,
                radius = sizePx * 0.18f,
                center = Offset(topLeft.x + sizePx * 0.72f, topLeft.y + sizePx * 0.28f),
                style = stroke,
            )
        }

        SpatialPinCategory.LANDMARK -> {
            drawCircle(
                color = color,
                radius = sizePx * 0.38f,
                center = Offset(cx, cy),
                style = stroke,
            )
            drawLine(
                color = color,
                start = Offset(cx - sizePx * 0.16f, cy + sizePx * 0.16f),
                end = Offset(cx + sizePx * 0.18f, cy - sizePx * 0.18f),
                strokeWidth = stroke.width * 1.2f,
                cap = StrokeCap.Round,
            )
        }

        SpatialPinCategory.GENERAL -> {
            drawGlyphRoundRect(
                color = color,
                topLeft = Offset(topLeft.x + sizePx * 0.18f, topLeft.y + sizePx * 0.14f),
                size = Size(sizePx * 0.64f, sizePx * 0.72f),
                cornerRadius = CornerRadius(sizePx * 0.12f, sizePx * 0.12f),
                style = stroke,
            )
            drawLine(
                color = color,
                start = Offset(topLeft.x + sizePx * 0.32f, topLeft.y + sizePx * 0.42f),
                end = Offset(topLeft.x + sizePx * 0.68f, topLeft.y + sizePx * 0.42f),
                strokeWidth = stroke.width,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = Offset(topLeft.x + sizePx * 0.32f, topLeft.y + sizePx * 0.62f),
                end = Offset(topLeft.x + sizePx * 0.58f, topLeft.y + sizePx * 0.62f),
                strokeWidth = stroke.width,
                cap = StrokeCap.Round,
            )
        }
    }
}

internal const val HOVER_TEXT_PILL_ALPHA: Float = 0.82f
internal const val NAMEPLATE_PILL_ALPHA: Float = 0.86f
internal const val PROJECTED_LABEL_TEXT_CACHE_SIZE: Int = 128
internal const val HOVER_TEXT_COLOR_CACHE_MAX_ENTRIES: Int = 128

internal data class ProjectedWorldLabelFrameStyle(
    val cornerStyle: HudOverlayCornerStyle,
    val nameplateFill: Color,
    val hoverFill: Color,
    val borderColor: Color,
    val borderWidthDp: Dp,
    val chamferCutDp: Dp,
    val bubbleCornerDp: Dp = 0.dp,
    val nameplateCornerDp: Dp = 0.dp,
    val hoverCornerDp: Dp = 0.dp,
    val useAeroGloss: Boolean = false,
    val aeroAccent: Color = Color.Unspecified,
    val aeroHighlight: Color = Color.Unspecified,
    val useFrostedGlass: Boolean = false,
    val frostedHighlight: Color = Color.Unspecified,
    val frostedIsLight: Boolean = false,
    val useAquaPorcelain: Boolean = false,
    val aquaHighlight: Color = Color.Unspecified,
    val aquaShadow: Color = Color.Unspecified,
    val aquaIsLight: Boolean = false,
    val nameplateEnvelope: List<Color> = emptyList(),
    val hoverEnvelope: List<Color> = emptyList(),
)

internal fun resolveProjectedWorldLabelFrameStyle(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors,
    glassEnabled: Boolean = true,
): ProjectedWorldLabelFrameStyle {
    val effectiveGlassEnabled = glassEnabled && !look.highContrast
    val nameplateAlpha = resolveProjectedOverlaySurfaceAlpha(look, glassEnabled, NAMEPLATE_PILL_ALPHA)
    val hoverAlpha = resolveProjectedOverlaySurfaceAlpha(look, glassEnabled, HOVER_TEXT_PILL_ALPHA)
    return when {
        layout.look.card == CardStyle.CHAMFER || look.look.card == CardStyle.CHAMFER -> {
            val nameplateFill = resolveProjectedOverlaySurfaceColor(
                baseColor = look.panelSurface,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = NAMEPLATE_PILL_ALPHA,
            )
            val hoverFill = resolveProjectedOverlaySurfaceColor(
                baseColor = look.panelSurface,
                look = look,
                glassEnabled = glassEnabled,
                translucentAlpha = HOVER_TEXT_PILL_ALPHA,
            )
            val rawBorder = (look.panelBorder?.brush as? SolidColor)?.value ?: look.controlBorder
            val borderBackgrounds = resolveProjectedOverlayBackdropEnvelope(nameplateFill) +
                resolveProjectedOverlayBackdropEnvelope(hoverFill)
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.CHAMFER,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = resolveProjectedOverlayBorderColor(
                    rawBorder = rawBorder,
                    backgrounds = borderBackgrounds,
                    minRatio = look.chromeFloor,
                ),
                borderWidthDp = look.panelBorder?.width ?: look.controlBorderWidth,
                chamferCutDp = layout.cornerSmall.coerceAtLeast(4.dp),
                bubbleCornerDp = 0.dp,
                nameplateCornerDp = 0.dp,
                hoverCornerDp = 0.dp,
            )
        }

        layout.collapsesToZeroCornerRadius -> {
            val nameplateFill = colorScheme.surfaceContainer.copy(alpha = nameplateAlpha)
            val hoverFill = colorScheme.surfaceContainer.copy(alpha = hoverAlpha)
            val borderAlpha = if (effectiveGlassEnabled) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f
            val borderColor = if (look.highContrast || look.hudOverlaySurfaceAlpha >= 1f) {
                resolveProjectedOverlayBorderColor(
                    rawBorder = extraColors.trackOutline,
                    backgrounds = resolveProjectedOverlayBackdropEnvelope(nameplateFill) +
                        resolveProjectedOverlayBackdropEnvelope(hoverFill),
                    minRatio = look.chromeFloor,
                ).copy(alpha = borderAlpha)
            } else {
                extraColors.trackOutline.copy(alpha = borderAlpha)
            }
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.SHARP,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = borderColor,
                borderWidthDp = look.controlBorderWidth,
                chamferCutDp = 0.dp,
                bubbleCornerDp = 0.dp,
                nameplateCornerDp = 0.dp,
                hoverCornerDp = 0.dp,
            )
        }

        layout.isSharpCorners -> {
            val nameplateFill = colorScheme.surfaceContainer.copy(alpha = nameplateAlpha)
            val hoverFill = colorScheme.surfaceContainer.copy(alpha = hoverAlpha)
            val borderColor = if (look.highContrast) {
                resolveProjectedOverlayBorderColor(
                    rawBorder = extraColors.trackOutline,
                    backgrounds = resolveProjectedOverlayBackdropEnvelope(nameplateFill) +
                        resolveProjectedOverlayBackdropEnvelope(hoverFill),
                    minRatio = look.chromeFloor,
                )
            } else {
                extraColors.trackOutline.copy(alpha = if (effectiveGlassEnabled) 0.90f else 1f)
            }
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = borderColor,
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                bubbleCornerDp = resolveHud2dEditorCornerRadius(layout.cornerMedium, 12.dp),
                nameplateCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 18.dp),
                hoverCornerDp = resolveHud2dEditorCornerRadius(layout.cornerSmall, 16.dp),
            )
        }

        look.surfaceTreatment == SurfaceTreatment.GLOSS -> {
            val aeroColors = resolveFrutigerAeroGlossColors(colorScheme, extraColors)
            val nameplateBase = resolveFrutigerAeroGlossBase(
                base = colorScheme.surfaceContainer.copy(alpha = NAMEPLATE_PILL_ALPHA),
                glassEnabled = effectiveGlassEnabled,
            )
            val hoverBase = resolveFrutigerAeroGlossBase(
                base = colorScheme.surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA),
                glassEnabled = effectiveGlassEnabled,
            )
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateBase,
                hoverFill = hoverBase,
                borderColor = resolveFrutigerAeroOuterRimColor(nameplateBase, aeroColors.accent),
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                bubbleCornerDp = 12.dp,
                nameplateCornerDp = 18.dp,
                hoverCornerDp = 16.dp,
                useAeroGloss = true,
                aeroAccent = aeroColors.accent,
                aeroHighlight = aeroColors.highlight,
            )
        }

        look.surfaceTreatment == SurfaceTreatment.FROSTED -> {
            val nameplateTokens = resolveLiquidGlassCanvasTokens(
                baseTint = colorScheme.surfaceContainer,
                look = look,
                colorScheme = colorScheme,
                extraColors = extraColors,
                glassEnabled = effectiveGlassEnabled,
                alpha = NAMEPLATE_PILL_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                rimBorderBaseColor = look.liquidGlassRimBorder,
            )
            val hoverTokens = resolveLiquidGlassCanvasTokens(
                baseTint = colorScheme.surfaceContainer,
                look = look,
                colorScheme = colorScheme,
                extraColors = extraColors,
                glassEnabled = effectiveGlassEnabled,
                alpha = HOVER_TEXT_PILL_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                rimBorderBaseColor = look.liquidGlassRimBorder,
            )
            val combinedBorder = resolveProjectedOverlayBorderColor(
                rawBorder = look.liquidGlassRimBorder,
                backgrounds = nameplateTokens.compositeEnvelope + hoverTokens.compositeEnvelope,
                minRatio = look.chromeFloor,
            )
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateTokens.fillTint,
                hoverFill = hoverTokens.fillTint,
                borderColor = combinedBorder,
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                bubbleCornerDp = 12.dp,
                nameplateCornerDp = 18.dp,
                hoverCornerDp = 16.dp,
                useFrostedGlass = effectiveGlassEnabled,
                frostedHighlight = nameplateTokens.highlight,
                frostedIsLight = nameplateTokens.isLight,
                nameplateEnvelope = nameplateTokens.compositeEnvelope,
                hoverEnvelope = hoverTokens.compositeEnvelope,
            )
        }

        look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> {
            val porcelainHighlight = if (extraColors.isLight) colorScheme.surfaceContainerLowest else extraColors.specularHighlight
            val nameplateGel = resolveMacAquaGelStyle(
                containerColor = colorScheme.surfaceContainer.copy(alpha = nameplateAlpha),
                primary = colorScheme.primary,
                scrim = colorScheme.scrim,
                specularHighlight = extraColors.specularHighlight,
                foreground = colorScheme.onSurface,
                alternateForeground = colorScheme.onPrimaryContainer,
                minContrastRatio = look.textFloor,
            )
            val aquaHoverAlpha = if (effectiveGlassEnabled) maxOf(hoverAlpha, NAMEPLATE_PILL_ALPHA) else 1f
            val hoverGel = resolveMacAquaGelStyle(
                containerColor = colorScheme.surfaceContainer.copy(alpha = aquaHoverAlpha),
                primary = colorScheme.primary,
                scrim = colorScheme.scrim,
                specularHighlight = extraColors.specularHighlight,
                foreground = colorScheme.onSurface,
                alternateForeground = colorScheme.onPrimaryContainer,
                minContrastRatio = look.textFloor,
            )
            val nameplateFill = if (effectiveGlassEnabled) nameplateGel.base else nameplateGel.base.copy(alpha = 1f)
            val hoverFill = if (effectiveGlassEnabled) hoverGel.base else hoverGel.base.copy(alpha = 1f)
            val nameplateEnvelope = resolveMacAquaPorcelainEnvelope(
                fill = nameplateFill,
                highlight = porcelainHighlight,
                shadow = colorScheme.scrim,
                specularPeak = nameplateGel.specularPeakSurface,
                isLight = extraColors.isLight,
                glassEnabled = effectiveGlassEnabled,
            )
            val hoverEnvelope = resolveMacAquaPorcelainEnvelope(
                fill = hoverFill,
                highlight = porcelainHighlight,
                shadow = colorScheme.scrim,
                specularPeak = hoverGel.specularPeakSurface,
                isLight = extraColors.isLight,
                glassEnabled = effectiveGlassEnabled,
            )
            val combinedBorder = resolveProjectedOverlayBorderColor(
                rawBorder = colorScheme.outline,
                backgrounds = nameplateEnvelope + hoverEnvelope,
                minRatio = look.chromeFloor,
            )
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = combinedBorder,
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                bubbleCornerDp = 12.dp,
                nameplateCornerDp = 18.dp,
                hoverCornerDp = 16.dp,
                useAquaPorcelain = true,
                aquaHighlight = porcelainHighlight,
                aquaShadow = colorScheme.scrim,
                aquaIsLight = extraColors.isLight,
                nameplateEnvelope = nameplateEnvelope,
                hoverEnvelope = hoverEnvelope,
            )
        }

        else -> {
            val nameplateFill = colorScheme.surfaceContainer.copy(alpha = nameplateAlpha)
            val hoverFill = colorScheme.surfaceContainer.copy(alpha = hoverAlpha)
            val borderColor = if (look.highContrast) {
                resolveProjectedOverlayBorderColor(
                    rawBorder = extraColors.trackOutline,
                    backgrounds = resolveProjectedOverlayBackdropEnvelope(nameplateFill) +
                        resolveProjectedOverlayBackdropEnvelope(hoverFill),
                    minRatio = look.chromeFloor,
                )
            } else {
                extraColors.trackOutline.copy(alpha = if (effectiveGlassEnabled) 0.90f else 1f)
            }
            ProjectedWorldLabelFrameStyle(
                cornerStyle = HudOverlayCornerStyle.ROUNDED,
                nameplateFill = nameplateFill,
                hoverFill = hoverFill,
                borderColor = borderColor,
                borderWidthDp = 1.dp,
                chamferCutDp = 0.dp,
                bubbleCornerDp = 12.dp,
                nameplateCornerDp = 18.dp,
                hoverCornerDp = 16.dp,
            )
        }
    }
}

/**
 * Pure, JVM-testable resolved fill, border, and text colors for overhead chat bubbles and
 * 3D voice caption bubbles in [ProjectedWorldLabelOverlay].
 */
internal data class ProjectedBubbleChromeColors(
    val chatBubbleBaseFill: Color,
    val voiceBubbleBaseFill: Color,
    val chatBubbleBorderBaseColor: Color,
    val voiceBubbleLiveBorderColor: Color,
    val voiceBubbleRecentBorderColor: Color,
    val chatBubbleTextColor: Color,
    val voiceBubbleTextColor: Color,
    val chatBubbleEnvelope: List<Color> = emptyList(),
    val voiceBubbleEnvelope: List<Color> = emptyList(),
)

internal fun resolveProjectedBubbleChromeColors(
    frameStyle: ProjectedWorldLabelFrameStyle,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors,
    look: ResolvedLook,
    clampedBubbleOpacity: Float,
    glassEnabled: Boolean = true,
): ProjectedBubbleChromeColors {
    val effectiveGlassEnabled = glassEnabled && !look.highContrast
    val aeroHighlightOrNull = if (frameStyle.useAeroGloss) frameStyle.aeroHighlight else null
    val voiceOpacity = maxOf(clampedBubbleOpacity, 0.88f)
    val effectiveChatOpacity = resolveProjectedOverlaySurfaceAlpha(look, glassEnabled, clampedBubbleOpacity)
    val effectiveVoiceOpacity = resolveProjectedOverlaySurfaceAlpha(look, glassEnabled, voiceOpacity)
    val chatTokens = if (frameStyle.useFrostedGlass && effectiveGlassEnabled) {
        resolveLiquidGlassCanvasTokens(
            baseTint = colorScheme.surfaceContainer,
            look = look,
            colorScheme = colorScheme,
            extraColors = extraColors,
            glassEnabled = true,
            alpha = clampedBubbleOpacity,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rimBorderBaseColor = look.liquidGlassRimBorder,
        )
    } else {
        null
    }
    val voiceTokens = if (frameStyle.useFrostedGlass && effectiveGlassEnabled) {
        resolveLiquidGlassCanvasTokens(
            baseTint = colorScheme.surfaceContainer,
            look = look,
            colorScheme = colorScheme,
            extraColors = extraColors,
            glassEnabled = true,
            alpha = voiceOpacity,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rimBorderBaseColor = look.liquidGlassRimBorder,
        )
    } else {
        null
    }

    val chatAquaGel = if (frameStyle.useAquaPorcelain) {
        resolveMacAquaGelStyle(
            containerColor = colorScheme.surfaceContainer.copy(alpha = effectiveChatOpacity),
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extraColors.specularHighlight,
            foreground = colorScheme.onSurface,
            alternateForeground = colorScheme.onPrimaryContainer,
            minContrastRatio = look.textFloor,
        )
    } else {
        null
    }
    val voiceAquaGel = if (frameStyle.useAquaPorcelain) {
        resolveMacAquaGelStyle(
            containerColor = colorScheme.surfaceContainer.copy(alpha = effectiveVoiceOpacity),
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extraColors.specularHighlight,
            foreground = colorScheme.onSurface,
            alternateForeground = colorScheme.onPrimaryContainer,
            minContrastRatio = look.textFloor,
        )
    } else {
        null
    }

    val chatBubbleBaseFill = when {
        chatAquaGel != null -> if (effectiveGlassEnabled) chatAquaGel.base else chatAquaGel.base.copy(alpha = 1f)

        !effectiveGlassEnabled -> colorScheme.surfaceContainer.copy(alpha = 1f)

        frameStyle.useAeroGloss -> resolveFrutigerAeroGlossBase(
            colorScheme.surfaceContainer.copy(alpha = clampedBubbleOpacity),
            glassEnabled = true,
        )

        chatTokens != null -> chatTokens.fillTint

        else -> colorScheme.surfaceContainer.copy(alpha = effectiveChatOpacity)
    }
    val voiceBubbleBaseFill = when {
        voiceAquaGel != null -> if (effectiveGlassEnabled) voiceAquaGel.base else voiceAquaGel.base.copy(alpha = 1f)

        !effectiveGlassEnabled -> colorScheme.surfaceContainer.copy(alpha = 1f)

        frameStyle.useAeroGloss -> resolveFrutigerAeroGlossBase(
            colorScheme.surfaceContainer.copy(alpha = voiceOpacity),
            glassEnabled = true,
        )

        voiceTokens != null -> voiceTokens.fillTint

        else -> colorScheme.surfaceContainer.copy(alpha = effectiveVoiceOpacity)
    }

    val chatAquaEnvelope = if (chatAquaGel != null) {
        resolveMacAquaPorcelainEnvelope(
            fill = chatBubbleBaseFill,
            highlight = frameStyle.aquaHighlight,
            shadow = frameStyle.aquaShadow,
            specularPeak = chatAquaGel.specularPeakSurface,
            isLight = frameStyle.aquaIsLight,
            glassEnabled = effectiveGlassEnabled,
        )
    } else {
        emptyList()
    }
    val voiceAquaEnvelope = if (voiceAquaGel != null) {
        resolveMacAquaPorcelainEnvelope(
            fill = voiceBubbleBaseFill,
            highlight = frameStyle.aquaHighlight,
            shadow = frameStyle.aquaShadow,
            specularPeak = voiceAquaGel.specularPeakSurface,
            isLight = frameStyle.aquaIsLight,
            glassEnabled = effectiveGlassEnabled,
        )
    } else {
        emptyList()
    }

    val chatBubbleBorderBaseColor = when {
        frameStyle.cornerStyle == HudOverlayCornerStyle.CHAMFER -> resolveProjectedOverlayBorderColor(
            rawBorder = frameStyle.borderColor,
            fillColor = chatBubbleBaseFill,
            minRatio = look.chromeFloor,
        )

        frameStyle.useAeroGloss -> frameStyle.borderColor

        chatTokens != null -> chatTokens.rimBorderColor

        chatAquaEnvelope.isNotEmpty() -> resolveProjectedOverlayBorderColor(
            rawBorder = colorScheme.outline,
            backgrounds = chatAquaEnvelope,
            minRatio = look.chromeFloor,
        )

        look.highContrast || look.hudOverlaySurfaceAlpha >= 1f -> resolveProjectedOverlayBorderColor(
            rawBorder = extraColors.trackOutline,
            fillColor = chatBubbleBaseFill,
            minRatio = look.chromeFloor,
        ).copy(alpha = if (effectiveGlassEnabled) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f)

        else -> extraColors.trackOutline.copy(
            alpha = if (effectiveGlassEnabled) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f,
        )
    }

    val resolvedChatEnvelope = when {
        chatTokens != null -> chatTokens.compositeEnvelope
        chatAquaEnvelope.isNotEmpty() -> chatAquaEnvelope
        else -> emptyList()
    }
    val resolvedVoiceEnvelope = when {
        voiceTokens != null -> voiceTokens.compositeEnvelope
        voiceAquaEnvelope.isNotEmpty() -> voiceAquaEnvelope
        else -> emptyList()
    }

    val voiceBorderBackgrounds = resolveProjectedOverlayBackdropEnvelope(
        fillColor = voiceBubbleBaseFill,
        aeroHighlight = aeroHighlightOrNull,
        overrideEnvelope = resolvedVoiceEnvelope,
    )
    val voiceBubbleLiveBorderColor = resolveProjectedOverlayBorderColor(
        rawBorder = colorScheme.primary,
        backgrounds = voiceBorderBackgrounds,
        minRatio = look.chromeFloor,
    )
    val voiceBubbleRecentBorderColor = resolveProjectedOverlayBorderColor(
        rawBorder = when {
            voiceTokens != null -> look.liquidGlassRimBorder
            voiceAquaEnvelope.isNotEmpty() -> colorScheme.outline
            else -> extraColors.trackOutline
        },
        backgrounds = voiceBorderBackgrounds,
        minRatio = look.chromeFloor,
    )

    val textBase = if (frameStyle.useFrostedGlass && effectiveGlassEnabled) look.liquidGlassForeground else colorScheme.onSurface
    val chatBubbleTextColor = resolveNameplateTextColor(
        rawColor = textBase,
        pillFill = chatBubbleBaseFill,
        aeroHighlight = aeroHighlightOrNull,
        frostedEnvelope = resolvedChatEnvelope,
        minRatio = look.textFloor,
    )
    val voiceBubbleTextColor = resolveNameplateTextColor(
        rawColor = textBase,
        pillFill = voiceBubbleBaseFill,
        aeroHighlight = aeroHighlightOrNull,
        frostedEnvelope = resolvedVoiceEnvelope,
        minRatio = look.textFloor,
    )
    return ProjectedBubbleChromeColors(
        chatBubbleBaseFill = chatBubbleBaseFill,
        voiceBubbleBaseFill = voiceBubbleBaseFill,
        chatBubbleBorderBaseColor = chatBubbleBorderBaseColor,
        voiceBubbleLiveBorderColor = voiceBubbleLiveBorderColor,
        voiceBubbleRecentBorderColor = voiceBubbleRecentBorderColor,
        chatBubbleTextColor = chatBubbleTextColor,
        voiceBubbleTextColor = voiceBubbleTextColor,
        chatBubbleEnvelope = resolvedChatEnvelope,
        voiceBubbleEnvelope = resolvedVoiceEnvelope,
    )
}

/**
 * Bounded LRU cache mapping raw LSL/HUD hover text ARGB ints to contrast-resolved
 * Compose [Color] values for a fixed ([pillFill], [minRatio]) pair.
 *
 * Keyed per `(hoverFill, look.textFloor)` via `remember(...)` so theme, palette, or High Contrast
 * switches immediately start with a fresh cache, while animated `llSetText` scripts cycling
 * through many colors stay bounded to [maxEntries] entries.
 */
internal class HoverTextColorCache(
    private val pillFill: Color,
    private val maxEntries: Int = HOVER_TEXT_COLOR_CACHE_MAX_ENTRIES,
    private val aeroHighlight: Color? = null,
    private val frostedEnvelope: List<Color> = emptyList(),
    private val minRatio: Double = ColorContrast.WCAG_AA_TEXT,
    private val resolver: (Int, Color) -> Color = { argb, fill ->
        resolveHoverTextColor(argb, fill, aeroHighlight, frostedEnvelope, minRatio)
    },
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive, got $maxEntries" }
    }

    private val entries = object : LinkedHashMap<Int, Color>(
        minOf(maxEntries, 32),
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Color>?): Boolean = size > maxEntries
    }

    val size: Int
        get() = entries.size

    fun resolve(textColorArgb: Int): Color {
        val alphaByte = (textColorArgb ushr 24) and 0xFF
        if (alphaByte == 0) return Color.Transparent
        entries[textColorArgb]?.let { return it }
        val resolved = resolver(textColorArgb, pillFill)
        entries[textColorArgb] = resolved
        return resolved
    }
}

/**
 * Resolves an avatar nameplate text color so it achieves at least [minRatio]
 * (`4.5:1` standard, `7.0:1` High Contrast) contrast against [pillFill] under worst-case
 * pure-black and pure-white 3D scene bleed-through (plus peak Frutiger Aero gloss compositing
 * when [aeroHighlight] is non-null, or the full Liquid Glass [frostedEnvelope] when non-empty).
 */
internal fun resolveNameplateTextColor(
    rawColor: Color,
    pillFill: Color,
    aeroHighlight: Color? = null,
    frostedEnvelope: List<Color> = emptyList(),
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color = resolveProjectedOverlayTextColor(
    rawColor = rawColor,
    fillColor = pillFill,
    minRatio = minRatio,
    aeroHighlight = aeroHighlight,
    overrideEnvelope = frostedEnvelope,
)

/**
 * Resolves an LSL/HUD hover text ARGB color so that it achieves at least [minRatio]
 * (`4.5:1` standard, `7.0:1` High Contrast) contrast against [pillFill] even under
 * worst-case 3D scene bleed-through (pure black or pure white behind the pill,
 * plus peak Frutiger Aero gloss compositing when [aeroHighlight] is non-null or
 * the full Liquid Glass [frostedEnvelope] when non-empty),
 * preserving the original hue and translucency whenever legible.
 *
 * Zero-alpha inputs remain [Color.Transparent] so scripts that hide hover text
 * via `alpha == 0` stay hidden.
 */
internal fun resolveHoverTextColor(
    textColorArgb: Int,
    pillFill: Color,
    aeroHighlight: Color? = null,
    frostedEnvelope: List<Color> = emptyList(),
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color {
    val alphaByte = (textColorArgb ushr 24) and 0xFF
    if (alphaByte == 0) return Color.Transparent

    val raw = Color(textColorArgb)
    val backgrounds = resolveProjectedOverlayBackdropEnvelope(
        fillColor = pillFill,
        aeroHighlight = aeroHighlight,
        overrideEnvelope = frostedEnvelope,
    )

    val adjustedOpaque = ColorContrast.ensureMinContrastAgainstAll(
        fg = raw,
        backgrounds = backgrounds,
        minRatio = minRatio,
    )

    fun meetsContrastAt(alpha: Float): Boolean = backgrounds.all { bg ->
        val composited = compositeProjectedOverlayOverOpaque(adjustedOpaque, bg, alpha)
        ColorContrast.contrastRatio(composited, bg) >= minRatio
    }

    val rawAlpha = raw.alpha.coerceIn(0f, 1f)
    if (meetsContrastAt(rawAlpha)) {
        return adjustedOpaque.copy(alpha = rawAlpha)
    }
    if (!meetsContrastAt(1f)) {
        return adjustedOpaque.copy(alpha = 1f)
    }

    var lo = rawAlpha
    var hi = 1f
    repeat(16) {
        val mid = (lo + hi) * 0.5f
        if (meetsContrastAt(mid)) hi = mid else lo = mid
    }
    val quantizedAlpha = (ceil(hi * 255f) / 255f).coerceIn(rawAlpha, 1f)
    return adjustedOpaque.copy(alpha = quantizedAlpha)
}

/**
 * Pure vertical stacking calculation for [ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE].
 * Stacks above the avatar's nameplate and any active text [ProjectedWorldLabelKind.CHAT_BUBBLE]
 * so voice captions never overlap either element while remaining clamped inside viewport bounds.
 */
internal fun computeVoiceBubbleStackedTop(
    anchorScreenY: Float,
    nameplateTop: Float?,
    chatBubbleTop: Float?,
    bubbleHeightPx: Float,
    pointerHeightPx: Float,
    stackGapPx: Float,
    minTopPx: Float,
    maxTopPx: Float,
): Float {
    var desiredBottom = anchorScreenY
    if (nameplateTop != null) {
        desiredBottom = minOf(desiredBottom, nameplateTop - stackGapPx)
    }
    if (chatBubbleTop != null) {
        desiredBottom = minOf(desiredBottom, chatBubbleTop - stackGapPx)
    }
    return (desiredBottom - pointerHeightPx - bubbleHeightPx)
        .coerceIn(minTopPx, maxTopPx.coerceAtLeast(minTopPx))
}

/**
 * Draws a projected world label frame matching [frameStyle]'s corner style (`CHAMFER`, `SHARP`,
 * or `ROUNDED` with optional Frutiger Aero gloss), reusing [framePath] in place with zero
 * per-frame path allocations.
 */
private fun DrawScope.drawProjectedLabelFrame(
    frameStyle: ProjectedWorldLabelFrameStyle,
    framePath: Path,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    chamferCutPx: Float,
    cornerRadiusPx: Float,
    fillColor: Color,
    borderColor: Color,
    borderWidthPx: Float,
    useAeroGloss: Boolean,
    useFrostedGlass: Boolean = false,
    useAquaPorcelain: Boolean = false,
    glassEnabled: Boolean,
    aeroBaseColor: Color = fillColor,
    aeroBorderColor: Color = borderColor,
    alphaScale: Float = 1f,
) {
    when (frameStyle.cornerStyle) {
        HudOverlayCornerStyle.SHARP -> {
            val topLeft = Offset(left, top)
            val frameSize = Size(width, height)
            drawRect(color = fillColor, topLeft = topLeft, size = frameSize)
            drawRect(
                color = borderColor,
                topLeft = topLeft,
                size = frameSize,
                style = Stroke(width = borderWidthPx),
            )
        }

        HudOverlayCornerStyle.CHAMFER -> {
            buildChamferedRectPath(
                path = framePath,
                left = left,
                top = top,
                width = width,
                height = height,
                cutPx = chamferCutPx,
            )
            drawPath(path = framePath, color = fillColor)
            drawPath(
                path = framePath,
                color = borderColor,
                style = Stroke(width = borderWidthPx),
            )
        }

        HudOverlayCornerStyle.ROUNDED -> {
            val topLeft = Offset(left, top)
            val frameSize = Size(width, height)
            if (!useAeroGloss && !useFrostedGlass && !useAquaPorcelain) {
                val corner = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                drawRoundRect(
                    color = fillColor,
                    topLeft = topLeft,
                    size = frameSize,
                    cornerRadius = corner,
                )
                drawRoundRect(
                    color = borderColor,
                    topLeft = topLeft,
                    size = frameSize,
                    cornerRadius = corner,
                    style = Stroke(width = borderWidthPx),
                )
            } else if (useAeroGloss) {
                drawFrutigerAeroCanvasGloss(
                    topLeft = topLeft,
                    size = frameSize,
                    cornerRadiusPx = cornerRadiusPx,
                    base = aeroBaseColor,
                    accent = frameStyle.aeroAccent,
                    highlight = frameStyle.aeroHighlight,
                    glassEnabled = glassEnabled,
                    borderColor = aeroBorderColor,
                    borderWidthPx = borderWidthPx,
                    alphaScale = alphaScale,
                )
            } else if (useFrostedGlass) {
                drawLiquidGlassCanvasFrame(
                    topLeft = topLeft,
                    size = frameSize,
                    cornerRadiusPx = cornerRadiusPx,
                    fillTint = aeroBaseColor,
                    highlight = frameStyle.frostedHighlight,
                    borderColor = aeroBorderColor,
                    isLight = frameStyle.frostedIsLight,
                    glassEnabled = glassEnabled,
                    borderWidthPx = borderWidthPx,
                    alphaScale = alphaScale,
                )
            } else {
                drawMacAquaPorcelainCanvasFrame(
                    topLeft = topLeft,
                    size = frameSize,
                    cornerRadiusPx = cornerRadiusPx,
                    fillColor = aeroBaseColor,
                    highlight = frameStyle.aquaHighlight,
                    shadow = frameStyle.aquaShadow,
                    borderColor = aeroBorderColor,
                    isLight = frameStyle.aquaIsLight,
                    glassEnabled = glassEnabled,
                    borderWidthPx = borderWidthPx,
                    alphaScale = alphaScale,
                )
            }
        }
    }
}

/**
 * Draws the triangular speech-bubble pointer fill and border beneath a chat or voice caption
 * bubble, resetting and reusing [pointerPath] and [pointerBorderPath] in place.
 */
private fun DrawScope.drawSpeechBubblePointer(
    pointerPath: Path,
    pointerBorderPath: Path,
    bubbleLeft: Float,
    bubbleTop: Float,
    bubbleWidth: Float,
    bubbleHeight: Float,
    anchorScreenX: Float,
    edgeInsetPx: Float,
    pointerWidthPx: Float,
    pointerHeightPx: Float,
    fillColor: Color,
    borderColor: Color,
    borderWidthPx: Float,
) {
    val minPointerCenter = bubbleLeft + edgeInsetPx + pointerWidthPx * 0.5f
    val maxPointerCenter = (bubbleLeft + bubbleWidth - edgeInsetPx - pointerWidthPx * 0.5f)
        .coerceAtLeast(minPointerCenter)
    val pointerCenterX = anchorScreenX.coerceIn(minPointerCenter, maxPointerCenter)
    val pointerBaseY = bubbleTop + bubbleHeight - borderWidthPx * 0.5f
    val pointerTipY = bubbleTop + bubbleHeight + pointerHeightPx
    pointerPath.reset()
    pointerPath.moveTo(pointerCenterX - pointerWidthPx * 0.5f, pointerBaseY)
    pointerPath.lineTo(pointerCenterX, pointerTipY)
    pointerPath.lineTo(pointerCenterX + pointerWidthPx * 0.5f, pointerBaseY)
    pointerPath.close()
    drawPath(path = pointerPath, color = fillColor)

    pointerBorderPath.reset()
    pointerBorderPath.moveTo(pointerCenterX - pointerWidthPx * 0.5f, pointerBaseY)
    pointerBorderPath.lineTo(pointerCenterX, pointerTipY)
    pointerBorderPath.lineTo(pointerCenterX + pointerWidthPx * 0.5f, pointerBaseY)
    drawPath(
        path = pointerBorderPath,
        color = borderColor,
        style = Stroke(width = borderWidthPx),
    )
}

/**
 * Draws a crisp vector microphone indicator inside a 3D voice caption bubble with zero
 * allocation overhead and full Canvas contrast control.
 */
private fun DrawScope.drawVoiceBubbleMicrophoneGlyph(
    topLeft: Offset,
    sizePx: Float,
    color: Color,
) {
    if (sizePx <= 0f) return
    val centerX = topLeft.x + sizePx * 0.5f
    val strokePx = (sizePx * 0.11f).coerceAtLeast(1.25f)

    // Capsule body
    val capsuleW = sizePx * 0.36f
    val capsuleH = sizePx * 0.52f
    val capsuleLeft = centerX - capsuleW * 0.5f
    val capsuleTop = topLeft.y + sizePx * 0.06f
    drawGlyphRoundRect(
        color = color,
        topLeft = Offset(capsuleLeft, capsuleTop),
        size = Size(capsuleW, capsuleH),
        cornerRadius = CornerRadius(capsuleW * 0.5f, capsuleW * 0.5f),
    )

    // Cradle arc
    val arcW = sizePx * 0.66f
    val arcH = sizePx * 0.44f
    val arcLeft = centerX - arcW * 0.5f
    val arcTop = topLeft.y + sizePx * 0.28f
    drawArc(
        color = color,
        startAngle = 0f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(arcLeft, arcTop),
        size = Size(arcW, arcH),
        style = Stroke(width = strokePx, cap = StrokeCap.Round),
    )

    // Stem & base
    val stemTop = arcTop + arcH
    val stemBottom = topLeft.y + sizePx * 0.92f
    drawLine(
        color = color,
        start = Offset(centerX, stemTop),
        end = Offset(centerX, stemBottom),
        strokeWidth = strokePx,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(centerX - sizePx * 0.20f, stemBottom),
        end = Offset(centerX + sizePx * 0.20f, stemBottom),
        strokeWidth = strokePx,
        cap = StrokeCap.Round,
    )
}

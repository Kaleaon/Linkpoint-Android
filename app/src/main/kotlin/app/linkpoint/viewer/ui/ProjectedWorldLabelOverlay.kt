package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.ceil
import kotlin.math.roundToInt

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
    chatBubbleOpacity: Float = WorldLabelProjector.DEFAULT_CHAT_BUBBLE_OPACITY,
) {
    if (!visible) return

    val labelsState = labelsFlow.collectAsState()

    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeLeftPx = safeDrawingInsets.getLeft(density, layoutDirection).toFloat()
    val safeTopPx = safeDrawingInsets.getTop(density).toFloat()
    val safeRightPx = safeDrawingInsets.getRight(density, layoutDirection).toFloat()
    val safeBottomPx = safeDrawingInsets.getBottom(density).toFloat()
    val textMeasurer = rememberTextMeasurer(cacheSize = PROJECTED_LABEL_TEXT_CACHE_SIZE)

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
    val frameStyle = remember(layout, look, cs, lp) {
        resolveProjectedWorldLabelFrameStyle(
            layout = layout,
            look = look,
            colorScheme = cs,
            extraColors = lp,
        )
    }
    val nameplateFill = frameStyle.nameplateFill
    val hoverFill = frameStyle.hoverFill
    val chatBubbleBaseFill = remember(cs, clampedBubbleOpacity) {
        cs.surfaceContainer.copy(alpha = clampedBubbleOpacity)
    }
    val pillBorderColor = frameStyle.borderColor
    val chatBubbleBorderBaseColor = remember(lp, frameStyle) {
        when (frameStyle.cornerStyle) {
            HudOverlayCornerStyle.CHAMFER -> frameStyle.borderColor

            HudOverlayCornerStyle.SHARP,
            HudOverlayCornerStyle.ROUNDED,
            -> lp.trackOutline.copy(alpha = 0.55f)
        }
    }
    val nameplateTextColor = remember(cs.onSurface, nameplateFill) {
        resolveNameplateTextColor(cs.onSurface, nameplateFill)
    }
    val nameplateDistanceColor = remember(cs.onSurfaceVariant, nameplateFill) {
        resolveNameplateTextColor(cs.onSurfaceVariant, nameplateFill)
    }
    val chatBubbleTextColor = remember(cs.onSurface, chatBubbleBaseFill) {
        resolveNameplateTextColor(cs.onSurface, chatBubbleBaseFill)
    }
    val hoverColorCache = remember(hoverFill) { HoverTextColorCache(hoverFill) }
    val framePath = remember { Path() }
    val pointerPath = remember { Path() }
    val pointerBorderPath = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_projected_label_overlay"),
    ) {
        val labels = labelsState.value
        if (labels.isEmpty() || size.width <= 1f || size.height <= 1f) return@Canvas
        val padH = 12.dp.toPx()
        val padV = 6.dp.toPx()
        val lineGap = 1.dp.toPx()
        val borderWidth = 1.dp.toPx()
        val labelBorderWidth = frameStyle.borderWidthDp.toPx()
        val chamferCutPx = frameStyle.chamferCutDp.toPx()
        val edgeInset = 8.dp.toPx()
        val minLeftBound = safeLeftPx + edgeInset
        val minTopBound = safeTopPx + edgeInset
        val safeWidth = (size.width - safeLeftPx - safeRightPx - edgeInset * 2f).coerceAtLeast(48f)
        val maxPillWidthPx = minOf(260.dp.toPx(), safeWidth).coerceAtLeast(48f)
        val maxTextWidthPx = (maxPillWidthPx - padH * 2f).roundToInt().coerceAtLeast(16)
        val maxHoverCornerPx = 16.dp.toPx()
        val bubbleCornerPx = 12.dp.toPx()
        val bubblePadH = 12.dp.toPx()
        val bubblePadV = 8.dp.toPx()
        val pointerWidthPx = 10.dp.toPx()
        val pointerHeightPx = 6.dp.toPx()
        val bubbleNameplateGapPx = 8.dp.toPx()
        val maxBubbleWidthPx = minOf(220.dp.toPx(), safeWidth).coerceAtLeast(48f)
        val maxBubbleTextWidthPx = (maxBubbleWidthPx - bubblePadH * 2f).roundToInt().coerceAtLeast(16)

        // Track rendered nameplate top Y per avatar localId so overhead chat bubbles always clear
        // the avatar's nameplate pill cleanly at every distance and font scale.
        var nameplateTopByLocalId: HashMap<Long, Float>? = null
        if (allowAvatarNames && allowChatBubbles && labels.any { it.kind == ProjectedWorldLabelKind.CHAT_BUBBLE }) {
            for (j in labels.indices) {
                val candidate = labels[j]
                if (candidate.kind != ProjectedWorldLabelKind.AVATAR_NAMEPLATE) continue
                val titleLayout = textMeasurer.measure(
                    text = AnnotatedString(candidate.text),
                    style = nameplateTitleStyle,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = maxTextWidthPx),
                )
                val distText = candidate.secondaryText
                val subHeight = if (!distText.isNullOrEmpty()) {
                    lineGap + textMeasurer.measure(
                        text = AnnotatedString(distText),
                        style = nameplateSubStyle,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        constraints = Constraints(maxWidth = maxTextWidthPx),
                    ).size.height.toFloat()
                } else {
                    0f
                }
                val pillH = titleLayout.size.height.toFloat() + subHeight + padV * 2f
                val top = (candidate.screenY - pillH)
                    .coerceIn(minTopBound, (size.height - safeBottomPx - edgeInset - pillH).coerceAtLeast(minTopBound))
                val map = nameplateTopByLocalId ?: HashMap<Long, Float>().also { nameplateTopByLocalId = it }
                map[candidate.localId] = top
            }
        }

        // Draw far-to-near so closer labels remain cleanly readable on top of farther ones.
        for (i in labels.lastIndex downTo 0) {
            val label = labels[i]
            if (label.kind == ProjectedWorldLabelKind.AVATAR_NAMEPLATE && !allowAvatarNames) continue
            if (label.kind == ProjectedWorldLabelKind.CHAT_BUBBLE && !allowChatBubbles) continue

            if (label.kind == ProjectedWorldLabelKind.CHAT_BUBBLE) {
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

                when (frameStyle.cornerStyle) {
                    HudOverlayCornerStyle.CHAMFER -> {
                        buildChamferedRectPath(
                            path = framePath,
                            left = left,
                            top = top,
                            width = bubbleW,
                            height = bubbleH,
                            cutPx = chamferCutPx,
                        )
                        drawPath(path = framePath, color = fillColor)
                        drawPath(
                            path = framePath,
                            color = borderColor,
                            style = Stroke(width = bubbleBorderWidth),
                        )
                    }

                    HudOverlayCornerStyle.SHARP -> {
                        drawRect(
                            color = fillColor,
                            topLeft = Offset(left, top),
                            size = Size(bubbleW, bubbleH),
                        )
                        drawRect(
                            color = borderColor,
                            topLeft = Offset(left, top),
                            size = Size(bubbleW, bubbleH),
                            style = Stroke(width = bubbleBorderWidth),
                        )
                    }

                    HudOverlayCornerStyle.ROUNDED -> {
                        val corner = CornerRadius(bubbleCornerPx, bubbleCornerPx)
                        drawRoundRect(
                            color = fillColor,
                            topLeft = Offset(left, top),
                            size = Size(bubbleW, bubbleH),
                            cornerRadius = corner,
                        )
                        drawRoundRect(
                            color = borderColor,
                            topLeft = Offset(left, top),
                            size = Size(bubbleW, bubbleH),
                            cornerRadius = corner,
                            style = Stroke(width = bubbleBorderWidth),
                        )
                    }
                }

                val minPointerCenter = left + bubbleEdgeInsetPx + pointerWidthPx * 0.5f
                val maxPointerCenter = (left + bubbleW - bubbleEdgeInsetPx - pointerWidthPx * 0.5f)
                    .coerceAtLeast(minPointerCenter)
                val pointerCenterX = label.screenX.coerceIn(minPointerCenter, maxPointerCenter)
                val pointerBaseY = top + bubbleH - bubbleBorderWidth * 0.5f
                val pointerTipY = top + bubbleH + pointerHeightPx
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
                    style = Stroke(width = bubbleBorderWidth),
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
                val titleLayout = textMeasurer.measure(
                    text = AnnotatedString(label.text),
                    style = nameplateTitleStyle,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = maxTextWidthPx),
                )
                val distText = label.secondaryText
                val subLayout = if (!distText.isNullOrEmpty()) {
                    textMeasurer.measure(
                        text = AnnotatedString(distText),
                        style = nameplateSubStyle,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        constraints = Constraints(maxWidth = maxTextWidthPx),
                    )
                } else {
                    null
                }
                val contentW = maxOf(titleLayout.size.width, subLayout?.size?.width ?: 0).toFloat()
                val contentH = titleLayout.size.height.toFloat() +
                    if (subLayout != null) lineGap + subLayout.size.height.toFloat() else 0f
                val pillW = contentW + padH * 2f
                val pillH = contentH + padV * 2f
                val left = (label.screenX - pillW * 0.5f)
                    .coerceIn(minLeftBound, (size.width - safeRightPx - edgeInset - pillW).coerceAtLeast(minLeftBound))
                val top = (label.screenY - pillH)
                    .coerceIn(minTopBound, (size.height - safeBottomPx - edgeInset - pillH).coerceAtLeast(minTopBound))
                val topLeft = Offset(left, top)
                val pillSize = Size(pillW, pillH)
                when (frameStyle.cornerStyle) {
                    HudOverlayCornerStyle.CHAMFER -> {
                        buildChamferedRectPath(
                            path = framePath,
                            left = left,
                            top = top,
                            width = pillW,
                            height = pillH,
                            cutPx = chamferCutPx,
                        )
                        drawPath(path = framePath, color = nameplateFill)
                        drawPath(
                            path = framePath,
                            color = pillBorderColor,
                            style = Stroke(width = labelBorderWidth),
                        )
                    }

                    HudOverlayCornerStyle.SHARP -> {
                        drawRect(color = nameplateFill, topLeft = topLeft, size = pillSize)
                        drawRect(
                            color = pillBorderColor,
                            topLeft = topLeft,
                            size = pillSize,
                            style = Stroke(width = labelBorderWidth),
                        )
                    }

                    HudOverlayCornerStyle.ROUNDED -> {
                        val corner = CornerRadius(pillH * 0.5f, pillH * 0.5f)
                        drawRoundRect(
                            color = nameplateFill,
                            topLeft = topLeft,
                            size = pillSize,
                            cornerRadius = corner,
                        )
                        drawRoundRect(
                            color = pillBorderColor,
                            topLeft = topLeft,
                            size = pillSize,
                            cornerRadius = corner,
                            style = Stroke(width = labelBorderWidth),
                        )
                    }
                }
                drawText(
                    textLayoutResult = titleLayout,
                    color = nameplateTextColor,
                    topLeft = Offset(
                        x = left + (pillW - titleLayout.size.width) * 0.5f,
                        y = top + padV,
                    ),
                )
                if (subLayout != null) {
                    drawText(
                        textLayoutResult = subLayout,
                        color = nameplateDistanceColor,
                        topLeft = Offset(
                            x = left + (pillW - subLayout.size.width) * 0.5f,
                            y = top + padV + titleLayout.size.height + lineGap,
                        ),
                    )
                }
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
                val topLeft = Offset(left, top)
                val pillSize = Size(pillW, pillH)
                when (frameStyle.cornerStyle) {
                    HudOverlayCornerStyle.CHAMFER -> {
                        buildChamferedRectPath(
                            path = framePath,
                            left = left,
                            top = top,
                            width = pillW,
                            height = pillH,
                            cutPx = chamferCutPx,
                        )
                        drawPath(path = framePath, color = hoverFill)
                        drawPath(
                            path = framePath,
                            color = pillBorderColor,
                            style = Stroke(width = labelBorderWidth),
                        )
                    }

                    HudOverlayCornerStyle.SHARP -> {
                        drawRect(color = hoverFill, topLeft = topLeft, size = pillSize)
                        drawRect(
                            color = pillBorderColor,
                            topLeft = topLeft,
                            size = pillSize,
                            style = Stroke(width = labelBorderWidth),
                        )
                    }

                    HudOverlayCornerStyle.ROUNDED -> {
                        val radius = if (hoverLayout.lineCount <= 2) {
                            minOf(pillH * 0.5f, maxHoverCornerPx * 1.5f)
                        } else {
                            maxHoverCornerPx
                        }
                        val corner = CornerRadius(radius, radius)
                        drawRoundRect(
                            color = hoverFill,
                            topLeft = topLeft,
                            size = pillSize,
                            cornerRadius = corner,
                        )
                        drawRoundRect(
                            color = pillBorderColor,
                            topLeft = topLeft,
                            size = pillSize,
                            cornerRadius = corner,
                            style = Stroke(width = labelBorderWidth),
                        )
                    }
                }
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
)

internal fun resolveProjectedWorldLabelFrameStyle(
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors,
): ProjectedWorldLabelFrameStyle = when {
    layout.look.card == CardStyle.CHAMFER -> ProjectedWorldLabelFrameStyle(
        cornerStyle = HudOverlayCornerStyle.CHAMFER,
        nameplateFill = look.panelSurface.copy(alpha = NAMEPLATE_PILL_ALPHA),
        hoverFill = look.panelSurface.copy(alpha = HOVER_TEXT_PILL_ALPHA),
        borderColor = (look.panelBorder?.brush as? SolidColor)?.value ?: look.controlBorder,
        borderWidthDp = look.panelBorder?.width ?: look.controlBorderWidth,
        chamferCutDp = layout.cornerSmall.coerceAtLeast(4.dp),
    )

    layout.isSharpCorners -> ProjectedWorldLabelFrameStyle(
        cornerStyle = HudOverlayCornerStyle.SHARP,
        nameplateFill = colorScheme.surfaceContainer.copy(alpha = NAMEPLATE_PILL_ALPHA),
        hoverFill = colorScheme.surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA),
        borderColor = extraColors.trackOutline.copy(alpha = 0.90f),
        borderWidthDp = 1.dp,
        chamferCutDp = 0.dp,
    )

    else -> ProjectedWorldLabelFrameStyle(
        cornerStyle = HudOverlayCornerStyle.ROUNDED,
        nameplateFill = colorScheme.surfaceContainer.copy(alpha = NAMEPLATE_PILL_ALPHA),
        hoverFill = colorScheme.surfaceContainer.copy(alpha = HOVER_TEXT_PILL_ALPHA),
        borderColor = extraColors.trackOutline.copy(alpha = 0.90f),
        borderWidthDp = 1.dp,
        chamferCutDp = 0.dp,
    )
}

/**
 * Bounded LRU cache mapping raw LSL/HUD hover text ARGB ints to WCAG AA contrast-resolved
 * Compose [Color] values for a fixed [pillFill].
 *
 * Keyed per `hoverFill` via `remember(hoverFill)` so theme or palette switches immediately start
 * with a fresh cache, while animated `llSetText` scripts cycling through many colors stay bounded
 * to [maxEntries] entries.
 */
internal class HoverTextColorCache(
    private val pillFill: Color,
    private val maxEntries: Int = HOVER_TEXT_COLOR_CACHE_MAX_ENTRIES,
    private val resolver: (Int, Color) -> Color = ::resolveHoverTextColor,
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
 * Resolves an avatar nameplate text color so it achieves at least [ColorContrast.WCAG_AA_TEXT]
 * (4.5:1) contrast against [pillFill] under worst-case pure-black and pure-white 3D scene
 * bleed-through.
 */
internal fun resolveNameplateTextColor(
    rawColor: Color,
    pillFill: Color,
): Color {
    val darkBackdrop = Color(red = 0f, green = 0f, blue = 0f, alpha = 1f)
    val brightBackdrop = Color(red = 1f, green = 1f, blue = 1f, alpha = 1f)
    val bgOverBlack = compositeOverOpaque(pillFill, darkBackdrop)
    val bgOverWhite = compositeOverOpaque(pillFill, brightBackdrop)
    return ColorContrast.ensureMinContrastAgainstBoth(
        fg = rawColor,
        bg1 = bgOverBlack,
        bg2 = bgOverWhite,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
}

/**
 * Resolves an LSL/HUD hover text ARGB color so that it achieves at least
 * [ColorContrast.WCAG_AA_TEXT] (4.5:1) contrast against [pillFill] even under
 * worst-case 3D scene bleed-through (pure black or pure white behind the pill),
 * preserving the original hue and translucency whenever legible.
 *
 * Zero-alpha inputs remain [Color.Transparent] so scripts that hide hover text
 * via `alpha == 0` stay hidden.
 */
internal fun resolveHoverTextColor(
    textColorArgb: Int,
    pillFill: Color,
): Color {
    val alphaByte = (textColorArgb ushr 24) and 0xFF
    if (alphaByte == 0) return Color.Transparent

    val raw = Color(textColorArgb)
    val darkBackdrop = Color(red = 0f, green = 0f, blue = 0f, alpha = 1f)
    val brightBackdrop = Color(red = 1f, green = 1f, blue = 1f, alpha = 1f)
    val bgOverBlack = compositeOverOpaque(pillFill, darkBackdrop)
    val bgOverWhite = compositeOverOpaque(pillFill, brightBackdrop)

    val adjustedOpaque = ColorContrast.ensureMinContrastAgainstBoth(
        fg = raw,
        bg1 = bgOverBlack,
        bg2 = bgOverWhite,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )

    fun meetsContrastAt(alpha: Float): Boolean {
        val overBlack = compositeOverOpaque(adjustedOpaque, bgOverBlack, alpha)
        val overWhite = compositeOverOpaque(adjustedOpaque, bgOverWhite, alpha)
        return ColorContrast.contrastRatio(overBlack, bgOverBlack) >= ColorContrast.WCAG_AA_TEXT &&
            ColorContrast.contrastRatio(overWhite, bgOverWhite) >= ColorContrast.WCAG_AA_TEXT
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

private fun compositeOverOpaque(
    fg: Color,
    bg: Color,
    alpha: Float = fg.alpha,
): Color {
    val a = alpha.coerceIn(0f, 1f)
    val inv = 1f - a
    return Color(
        red = fg.red * a + bg.red * inv,
        green = fg.green * a + bg.green * inv,
        blue = fg.blue * a + bg.blue * inv,
        alpha = 1f,
    )
}

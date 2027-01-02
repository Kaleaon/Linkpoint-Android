package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.FrutigerAeroAccessibilityPolicy
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.SoundRadarReticleStyle
import app.linkpoint.viewer.theme.resolveTacticalStrokeTokens
import app.linkpoint.viewer.ui.components.FrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.LiquidGlassCanvasFrameCache
import app.linkpoint.viewer.ui.components.drawFrutigerAeroCanvasGloss
import app.linkpoint.viewer.ui.components.drawFrutigerAeroOrbGloss
import app.linkpoint.viewer.ui.components.drawLiquidGlassCanvasFrame
import app.linkpoint.viewer.ui.components.drawMacAquaPorcelainCanvasFrame
import app.linkpoint.viewer.ui.components.drawPipBoyPeripheralCompassReticle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun DrawScope.drawLaneRoundRect(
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

internal fun DrawScope.drawOffScreenVoiceCaptionPills(
    pills: List<SoundRadarCaptionPill>,
    colors: SoundRadarCaptionPillContrastColors,
    textMeasurer: TextMeasurer,
    speakerStyle: TextStyle,
    distanceStyle: TextStyle,
    captionStyle: TextStyle,
    chevronPath: Path,
    pillPath: Path,
    cornerStyle: HudOverlayCornerStyle,
    chamferCutDp: Dp,
    obstacleLayout: SoundRadarObstacleAwareLayout,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
    useAeroGloss: Boolean = false,
    aeroAccent: Color = Color.Unspecified,
    aeroHighlight: Color = Color.Unspecified,
    useFrostedGlass: Boolean = false,
    frostedHighlight: Color = Color.Unspecified,
    frostedIsLight: Boolean = false,
    useAquaPorcelain: Boolean = false,
    aquaHighlight: Color = Color.Unspecified,
    aquaShadow: Color = Color.Unspecified,
    aquaIsLight: Boolean = false,
    glassEnabled: Boolean = true,
    liquidGlassFrameCache: LiquidGlassCanvasFrameCache? = null,
) {
    if (pills.isEmpty() || size.width <= 0f || size.height <= 0f) return
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val padHPx = (10.dp * clampedScale).toPx()
    val padVPx = (6.dp * clampedScale).toPx()
    val headerGapPx = (6.dp * clampedScale).toPx()
    val lineGapPx = (3.dp * clampedScale).toPx()
    val chevronSizePx = (10.dp * clampedScale).toPx()
    val borderWidthPx = 1.25.dp.toPx()
    val cornerRadiusPx = (12.dp * clampedScale).toPx()
    val chamferCutPx = (chamferCutDp * clampedScale).toPx()
    val overlayWidthDp = size.width.toDp().value
    val overlayHeightDp = size.height.toDp().value

    data class MeasuredPill(
        val pill: SoundRadarCaptionPill,
        val widthDp: Float,
        val heightDp: Float,
        val desiredCenterYDp: Float,
        val speakerLayout: androidx.compose.ui.text.TextLayoutResult,
        val distanceLayout: androidx.compose.ui.text.TextLayoutResult,
        val captionLayout: androidx.compose.ui.text.TextLayoutResult,
    )

    fun measurePillForEdge(pill: SoundRadarCaptionPill, maxPillWidthDp: Float): MeasuredPill? {
        if (maxPillWidthDp < SOUND_RADAR_PILL_MIN_READABLE_WIDTH_DP) return null
        val maxPillWidthPx = maxPillWidthDp.dp.toPx()
        val maxContentWidthPx = (maxPillWidthPx - padHPx * 2f).roundToInt().coerceAtLeast(64)
        val distanceText = "${pill.distanceMeters.roundToInt()}m"
        val distanceLayout = textMeasurer.measure(
            text = AnnotatedString(distanceText),
            style = distanceStyle,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            constraints = Constraints(maxWidth = maxContentWidthPx),
        )
        val speakerMaxWidth = (maxContentWidthPx - distanceLayout.size.width - chevronSizePx - headerGapPx * 2f)
            .roundToInt()
            .coerceAtLeast(32)
        val speakerLayout = textMeasurer.measure(
            text = AnnotatedString(pill.speakerName),
            style = speakerStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = speakerMaxWidth),
        )
        val captionLayout = textMeasurer.measure(
            text = AnnotatedString(pill.captionText),
            style = captionStyle,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            constraints = Constraints(maxWidth = maxContentWidthPx),
        )
        val headerW = speakerLayout.size.width.toFloat() +
            headerGapPx +
            distanceLayout.size.width.toFloat() +
            headerGapPx +
            chevronSizePx
        val contentW = maxOf(headerW, captionLayout.size.width.toFloat())
        val headerH = maxOf(
            speakerLayout.size.height.toFloat(),
            distanceLayout.size.height.toFloat(),
            chevronSizePx,
        )
        val pillW = (contentW + padHPx * 2f).coerceAtMost(maxPillWidthPx)
        val pillH = padVPx * 2f + headerH + lineGapPx + captionLayout.size.height.toFloat()
        // Map front/side/back azimuth + vertical elevation into a comfortable vertical anchor.
        val azimuthFraction = ((abs(pill.azimuthRad) / PI.toFloat()).coerceIn(0f, 1f) - 0.5f) * 0.42f
        val elevationFraction = (-sin(pill.elevationRad.toDouble()).toFloat()).coerceIn(-0.4f, 0.4f) * 0.35f
        val desiredCenterYDp = overlayHeightDp * (0.5f + azimuthFraction + elevationFraction).coerceIn(0.18f, 0.82f)
        return MeasuredPill(
            pill = pill,
            widthDp = pillW.toDp().value,
            heightDp = pillH.toDp().value,
            desiredCenterYDp = desiredCenterYDp,
            speakerLayout = speakerLayout,
            distanceLayout = distanceLayout,
            captionLayout = captionLayout,
        )
    }

    val leftMeasured = ArrayList<MeasuredPill>(pills.size)
    val rightMeasured = ArrayList<MeasuredPill>(pills.size)
    for (pill in pills) {
        if (pill.edge == SoundRadarPillEdge.LEFT) {
            measurePillForEdge(pill, obstacleLayout.leftEdgeMaxPillWidthDp)?.let {
                val _ = leftMeasured.add(it)
            }
        } else {
            measurePillForEdge(pill, obstacleLayout.rightEdgeMaxPillWidthDp)?.let {
                val _ = rightMeasured.add(it)
            }
        }
    }

    fun layoutAndDrawEdge(
        items: List<MeasuredPill>,
        safeIntervals: List<SoundRadarVerticalInterval>,
        isLeft: Boolean,
    ) {
        if (items.isEmpty() || safeIntervals.isEmpty()) return
        val requests = items.mapIndexed { idx, item ->
            SoundRadarPillLayoutRequest(
                index = idx,
                widthDp = item.widthDp,
                heightDp = item.heightDp,
                desiredCenterYDp = item.desiredCenterYDp,
            )
        }
        val placedPills = placeSoundRadarEdgePills(
            requests = requests,
            safeIntervals = safeIntervals,
            isLeft = isLeft,
            overlayWidthDp = overlayWidthDp,
        )

        for (placed in placedPills) {
            val item = items[placed.index]
            val left = placed.boundsLocal.left.dp.toPx()
            val top = placed.boundsLocal.top.dp.toPx()
            val widthPx = placed.boundsLocal.width.dp.toPx()
            val heightPx = placed.boundsLocal.height.dp.toPx()
            val borderColor = if (item.pill.isLive) colors.borderLive else colors.borderRecent
            val pillTopLeft = Offset(left, top)
            val pillSize = Size(widthPx, heightPx)
            when (cornerStyle) {
                HudOverlayCornerStyle.CHAMFER -> {
                    buildChamferedRectPath(
                        path = pillPath,
                        left = left,
                        top = top,
                        width = widthPx,
                        height = heightPx,
                        cutPx = chamferCutPx,
                        chamferMode = chamferMode,
                        layoutDirection = layoutDirection,
                    )
                    drawPath(path = pillPath, color = colors.fill)
                    drawPath(
                        path = pillPath,
                        color = borderColor,
                        style = Stroke(width = borderWidthPx),
                    )
                }

                HudOverlayCornerStyle.SHARP -> {
                    drawRect(
                        color = colors.fill,
                        topLeft = pillTopLeft,
                        size = pillSize,
                    )
                    drawRect(
                        color = borderColor,
                        topLeft = pillTopLeft,
                        size = pillSize,
                        style = Stroke(width = borderWidthPx),
                    )
                }

                HudOverlayCornerStyle.ROUNDED -> {
                    if (!useAeroGloss && !useFrostedGlass && !useAquaPorcelain) {
                        val corner = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                        drawRoundRect(
                            color = colors.fill,
                            topLeft = pillTopLeft,
                            size = pillSize,
                            cornerRadius = corner,
                        )
                        drawRoundRect(
                            color = borderColor,
                            topLeft = pillTopLeft,
                            size = pillSize,
                            cornerRadius = corner,
                            style = Stroke(width = borderWidthPx),
                        )
                    } else if (useAeroGloss) {
                        drawFrutigerAeroCanvasGloss(
                            topLeft = pillTopLeft,
                            size = pillSize,
                            cornerRadiusPx = cornerRadiusPx,
                            base = colors.fill,
                            accent = aeroAccent,
                            highlight = aeroHighlight,
                            glassEnabled = glassEnabled,
                            borderColor = borderColor,
                            borderWidthPx = borderWidthPx,
                        )
                    } else if (useFrostedGlass) {
                        drawLiquidGlassCanvasFrame(
                            topLeft = pillTopLeft,
                            size = pillSize,
                            cornerRadiusPx = cornerRadiusPx,
                            fillTint = colors.fill,
                            highlight = frostedHighlight,
                            borderColor = borderColor,
                            isLight = frostedIsLight,
                            glassEnabled = glassEnabled,
                            borderWidthPx = borderWidthPx,
                            drawCache = liquidGlassFrameCache,
                        )
                    } else {
                        drawMacAquaPorcelainCanvasFrame(
                            topLeft = pillTopLeft,
                            size = pillSize,
                            cornerRadiusPx = cornerRadiusPx,
                            fillColor = colors.fill,
                            highlight = aquaHighlight,
                            shadow = aquaShadow,
                            borderColor = borderColor,
                            isLight = aquaIsLight,
                            glassEnabled = glassEnabled,
                            borderWidthPx = borderWidthPx,
                        )
                    }
                }
            }

            val headerTop = top + padVPx
            val headerH = maxOf(
                item.speakerLayout.size.height.toFloat(),
                item.distanceLayout.size.height.toFloat(),
                chevronSizePx,
            )
            val chevronCenterY = headerTop + headerH * 0.5f
            val chevronCenterX = if (isLeft) {
                left + padHPx + chevronSizePx * 0.5f
            } else {
                left + widthPx - padHPx - chevronSizePx * 0.5f
            }
            val dirX = if (isLeft) -1f else 1f
            val halfW = chevronSizePx * 0.36f
            val halfH = chevronSizePx * 0.42f
            chevronPath.reset()
            chevronPath.moveTo(chevronCenterX - dirX * halfW, chevronCenterY - halfH)
            chevronPath.lineTo(chevronCenterX + dirX * halfW, chevronCenterY)
            chevronPath.lineTo(chevronCenterX - dirX * halfW, chevronCenterY + halfH)
            drawPath(
                path = chevronPath,
                color = colors.chevron,
                style = Stroke(
                    width = 1.75.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )

            val speakerX = if (isLeft) {
                left + padHPx + chevronSizePx + headerGapPx
            } else {
                left + padHPx
            }
            val distanceX = speakerX + item.speakerLayout.size.width.toFloat() + headerGapPx
            drawText(
                textLayoutResult = item.speakerLayout,
                color = colors.speakerText,
                topLeft = Offset(
                    x = speakerX,
                    y = headerTop + (headerH - item.speakerLayout.size.height) * 0.5f,
                ),
            )
            drawText(
                textLayoutResult = item.distanceLayout,
                color = colors.distanceText,
                topLeft = Offset(
                    x = distanceX,
                    y = headerTop + (headerH - item.distanceLayout.size.height) * 0.5f,
                ),
            )
            drawText(
                textLayoutResult = item.captionLayout,
                color = colors.captionText,
                topLeft = Offset(
                    x = left + padHPx,
                    y = headerTop + headerH + lineGapPx,
                ),
            )
        }
    }

    layoutAndDrawEdge(leftMeasured, obstacleLayout.leftEdgeSafeIntervals, isLeft = true)
    layoutAndDrawEdge(rightMeasured, obstacleLayout.rightEdgeSafeIntervals, isLeft = false)
}

internal fun DrawScope.drawSoundRadarRing(
    blips: List<SoundRadarBlip>,
    colors: SoundRadarContrastColors,
    navChrome: NavChrome = NavChrome.BOTTOM_DOCK,
    aeroGlossColors: FrutigerAeroGlossColors? = null,
    aeroRingBase: Color = Color.Transparent,
    glassEnabled: Boolean = true,
    aeroPolicy: FrutigerAeroAccessibilityPolicy? = null,
    selectedBlipId: String? = null,
    focusedBlipId: String? = null,
    highContrast: Boolean = false,
) {
    val center = Offset(size.width * 0.5f, size.height * 0.5f)
    val paddingPx = 14.dp.toPx()
    val radius = (minOf(size.width, size.height) * 0.5f - paddingPx).coerceAtLeast(16f)
    val arcTopLeft = Offset(center.x - radius, center.y - radius)
    val arcSize = Size(radius * 2f, radius * 2f)

    // Dual-layer peripheral guide ring + pack-adapted perimeter ticks
    val guideStrokePx = 1.25.dp.toPx()
    val guideHaloPadPx = 2.dp.toPx()
    val guideColor = if (blips.isEmpty()) colors.guideRingIdle else colors.guideRingActive
    drawCircle(
        color = colors.guideRingHalo,
        radius = radius,
        center = center,
        style = Stroke(width = guideStrokePx + guideHaloPadPx),
    )
    drawCircle(
        color = guideColor,
        radius = radius,
        center = center,
        style = Stroke(width = guideStrokePx),
    )

    val tickHaloPadPx = 2.dp.toPx()
    when (LookResolver.radarChromeProfileFor(navChrome).soundRadarReticleStyle) {
        SoundRadarReticleStyle.STARGATE_CHEVRONS -> {
            // 7 radial chevron ticks around the peripheral ring matching PeopleScreens radar reticle
            val innerOffset = 6.dp.toPx()
            val outerOffset = 4.dp.toPx()
            for (i in 0 until 7) {
                val angleRad = (-90.0 + i * (360.0 / 7.0)) * PI / 180.0
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()
                val tickInner = (radius - innerOffset).coerceAtLeast(4f)
                val tickOuter = radius + outerOffset
                val tickStart = Offset(center.x + cosA * tickInner, center.y + sinA * tickInner)
                val tickEnd = Offset(center.x + cosA * tickOuter, center.y + sinA * tickOuter)
                val tickStrokePx = if (i == 0) 2.5.dp.toPx() else 1.75.dp.toPx()
                drawLine(
                    color = colors.stargateChevronHalo,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx + tickHaloPadPx,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = if (i == 0) colors.stargatePrimaryChevron else colors.stargateSecondaryChevron,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx,
                    cap = StrokeCap.Round,
                )
            }
        }

        SoundRadarReticleStyle.PIP_BOY_COMPASS -> {
            drawPipBoyPeripheralCompassReticle(
                center = center,
                radius = radius,
                primaryTickColor = colors.pipBoyCardinalTick,
                secondaryTickColor = colors.pipBoyMinorTick,
                haloColor = colors.pipBoyTickHalo,
                tickHaloPadPx = tickHaloPadPx,
            )
        }

        SoundRadarReticleStyle.CYBERPUNK_OCTAGON -> {
            // Octagonal chamfered wireframe perimeter aligned to radius (zero Path allocations)
            val tacticalStrokes = resolveTacticalStrokeTokens(highContrast)
            val octStrokePx = tacticalStrokes.radarPerimeter.toPx()
            for (i in 0 until 8) {
                val a0 = (22.5 + i * 45.0) * PI / 180.0
                val a1 = (22.5 + ((i + 1) % 8) * 45.0) * PI / 180.0
                val p0 = Offset(
                    center.x + cos(a0).toFloat() * radius,
                    center.y + sin(a0).toFloat() * radius,
                )
                val p1 = Offset(
                    center.x + cos(a1).toFloat() * radius,
                    center.y + sin(a1).toFloat() * radius,
                )
                drawLine(
                    color = colors.cyberpunkPerimeterHalo,
                    start = p0,
                    end = p1,
                    strokeWidth = octStrokePx + guideHaloPadPx,
                    cap = StrokeCap.Square,
                )
                drawLine(
                    color = colors.cyberpunkPerimeter,
                    start = p0,
                    end = p1,
                    strokeWidth = octStrokePx,
                    cap = StrokeCap.Square,
                )
            }
            // 8 radial ticks at cardinal and diagonal angles with dual-layer halos
            val cardinalInnerOffset = 6.dp.toPx()
            val cardinalOuterOffset = 4.dp.toPx()
            val diagonalInnerOffset = 3.5.dp.toPx()
            val diagonalOuterOffset = 2.dp.toPx()
            val cardinalStrokePx = tacticalStrokes.radarCardinalTick.toPx()
            val diagonalStrokePx = tacticalStrokes.radarDiagonalTick.toPx()
            for (i in 0 until 8) {
                val angleRad = (-90.0 + i * 45.0) * PI / 180.0
                val isCardinal = i % 2 == 0
                val innerR = (radius - if (isCardinal) cardinalInnerOffset else diagonalInnerOffset)
                    .coerceAtLeast(4f)
                val outerR = radius + if (isCardinal) cardinalOuterOffset else diagonalOuterOffset
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()
                val tickStart = Offset(center.x + cosA * innerR, center.y + sinA * innerR)
                val tickEnd = Offset(center.x + cosA * outerR, center.y + sinA * outerR)
                val tickStrokePx = if (isCardinal) cardinalStrokePx else diagonalStrokePx
                drawLine(
                    color = colors.cyberpunkTickHalo,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx + tickHaloPadPx,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = if (isCardinal) colors.cyberpunkCardinalTick else colors.cyberpunkDiagonalTick,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx,
                    cap = StrokeCap.Round,
                )
            }
        }

        SoundRadarReticleStyle.FRUTIGER_AERO_ORB -> {
            val allowAeroOrbGloss = aeroPolicy?.allowOrbGloss ?: glassEnabled
            val aeroMinRimRatio = aeroPolicy?.chromeFloor ?: ColorContrast.WCAG_AA_CHROME
            val bandHalfWidth = 3.5.dp.toPx()
            val outerBandRadius = radius + bandHalfWidth
            val innerBandRadius = (radius - bandHalfWidth).coerceAtLeast(4f)
            if (allowAeroOrbGloss && aeroGlossColors != null) {
                drawFrutigerAeroOrbGloss(
                    center = center,
                    radius = outerBandRadius,
                    innerRadius = innerBandRadius,
                    base = aeroRingBase,
                    accent = aeroGlossColors.accent,
                    highlight = aeroGlossColors.highlight,
                    glassEnabled = true,
                    borderColor = colors.aeroRingRim,
                    borderWidthPx = guideStrokePx,
                    drawBase = false,
                    drawRim = true,
                    drawOuterRim = true,
                    minRimRatio = aeroMinRimRatio,
                )
            } else {
                val ringWidth = outerBandRadius - innerBandRadius
                val midRadius = (outerBandRadius + innerBandRadius) * 0.5f
                drawCircle(
                    color = aeroRingBase.copy(alpha = 1f),
                    radius = midRadius,
                    center = center,
                    style = Stroke(width = ringWidth),
                )
                drawCircle(
                    color = colors.aeroTickHalo,
                    radius = outerBandRadius,
                    center = center,
                    style = Stroke(width = guideStrokePx + guideHaloPadPx),
                )
                drawCircle(
                    color = colors.aeroRingRim,
                    radius = outerBandRadius,
                    center = center,
                    style = Stroke(width = guideStrokePx),
                )
                drawCircle(
                    color = colors.aeroTickHalo,
                    radius = innerBandRadius,
                    center = center,
                    style = Stroke(width = guideStrokePx + guideHaloPadPx),
                )
                drawCircle(
                    color = colors.aeroRingRim,
                    radius = innerBandRadius,
                    center = center,
                    style = Stroke(width = guideStrokePx),
                )
            }
            val cardinalAnglesDeg = floatArrayOf(-90f, 0f, 90f, 180f)
            for (deg in cardinalAnglesDeg) {
                val isFront = deg == -90f
                val rad = Math.toRadians(deg.toDouble())
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                val tickInner = (radius - (if (isFront) 6.dp.toPx() else 4.dp.toPx())).coerceAtLeast(4f)
                val tickOuter = radius + (if (isFront) 5.5.dp.toPx() else 3.5.dp.toPx())
                val tickStart = Offset(center.x + cosA * tickInner, center.y + sinA * tickInner)
                val tickEnd = Offset(center.x + cosA * tickOuter, center.y + sinA * tickOuter)
                val tickStrokePx = if (isFront) 2.4.dp.toPx() else 1.6.dp.toPx()
                drawLine(
                    color = colors.aeroTickHalo,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx + tickHaloPadPx,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = if (isFront) colors.aeroFrontTick else colors.aeroSideTick,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx,
                    cap = StrokeCap.Round,
                )
                if (isFront) {
                    val beadRadius = 2.dp.toPx()
                    drawCircle(
                        color = colors.aeroTickHalo,
                        radius = beadRadius + 1.25.dp.toPx(),
                        center = tickEnd,
                    )
                    drawCircle(
                        color = colors.aeroFrontTick,
                        radius = beadRadius,
                        center = tickEnd,
                    )
                }
            }
        }

        SoundRadarReticleStyle.ART_DECO_PERIMETER -> {
            drawArtDecoSoundRadarPerimeter(
                center = center,
                radius = radius,
                outerPerimeterColor = colors.artDecoOuterPerimeter,
                innerPerimeterColor = colors.artDecoInnerPerimeter,
                perimeterHaloColor = colors.artDecoPerimeterHalo,
                cardinalTickColor = colors.artDecoCardinalTick,
                diagonalTickColor = colors.artDecoDiagonalTick,
                tickHaloColor = colors.artDecoTickHalo,
                guideHaloPadPx = guideHaloPadPx,
                tickHaloPadPx = tickHaloPadPx,
            )
        }

        SoundRadarReticleStyle.CARDINAL_TICKS -> {
            val cardinalAnglesDeg = floatArrayOf(-90f, 0f, 90f, 180f)
            for (deg in cardinalAnglesDeg) {
                val isFront = deg == -90f
                val rad = Math.toRadians(deg.toDouble())
                val tickInner = radius - (if (isFront) 4.dp.toPx() else 2.5.dp.toPx())
                val tickOuter = radius + (if (isFront) 4.dp.toPx() else 2.5.dp.toPx())
                val tickStart = Offset(
                    x = center.x + (cos(rad) * tickInner).toFloat(),
                    y = center.y + (sin(rad) * tickInner).toFloat(),
                )
                val tickEnd = Offset(
                    x = center.x + (cos(rad) * tickOuter).toFloat(),
                    y = center.y + (sin(rad) * tickOuter).toFloat(),
                )
                val tickStrokePx = if (isFront) 2.dp.toPx() else 1.25.dp.toPx()
                drawLine(
                    color = colors.tickHalo,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx + tickHaloPadPx,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = if (isFront) colors.frontTick else colors.sideTick,
                    start = tickStart,
                    end = tickEnd,
                    strokeWidth = tickStrokePx,
                    cap = StrokeCap.Round,
                )
            }
        }
    }

    for (blip in blips) {
        val visual = sqrt(blip.intensity.coerceIn(0f, 1f)).coerceIn(0.22f, 1f)
        val centerDeg = soundRadarAzimuthToCanvasDeg(blip.azimuthRad)
        val (baseColor, haloColor) = when (blip.kind) {
            SoundRadarBlipKind.VOICE -> colors.voiceBlip to colors.voiceBlipHalo
            SoundRadarBlipKind.AVATAR_SOUND -> colors.avatarSoundBlip to colors.avatarSoundBlipHalo
            SoundRadarBlipKind.OBJECT_SOUND -> colors.objectSoundBlip to colors.objectSoundBlipHalo
        }
        val sweepDeg = when (blip.kind) {
            SoundRadarBlipKind.VOICE -> 22f + visual * 24f
            SoundRadarBlipKind.AVATAR_SOUND -> 18f + visual * 20f
            SoundRadarBlipKind.OBJECT_SOUND -> 14f + visual * 18f
        }
        val strokePx = when (blip.kind) {
            SoundRadarBlipKind.VOICE -> (3.5f + visual * 2.5f).dp.toPx()
            SoundRadarBlipKind.AVATAR_SOUND -> (2.8f + visual * 2.0f).dp.toPx()
            SoundRadarBlipKind.OBJECT_SOUND -> (2.2f + visual * 1.8f).dp.toPx()
        }
        val alpha = soundRadarBlipAlpha(blip.intensity)
        val startDeg = centerDeg - sweepDeg * 0.5f

        // Contrasting reticle halo under-stroke for legibility over bright or dark 3D scenes
        drawArc(
            color = haloColor,
            startAngle = startDeg,
            sweepAngle = sweepDeg,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = strokePx + 3.dp.toPx(), cap = StrokeCap.Round),
        )

        // Primary directional arc
        drawArc(
            color = baseColor.copy(alpha = alpha),
            startAngle = startDeg,
            sweepAngle = sweepDeg,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )

        val midRad = Math.toRadians(centerDeg.toDouble())
        val dirX = cos(midRad).toFloat()
        val dirY = sin(midRad).toFloat()
        val midPoint = Offset(center.x + dirX * radius, center.y + dirY * radius)

        if (focusedBlipId != null && blip.id == focusedBlipId) {
            drawCircle(
                color = haloColor,
                radius = 12.dp.toPx(),
                center = midPoint,
                style = Stroke(width = 4.dp.toPx()),
            )
            drawCircle(
                color = colors.guideRingActive,
                radius = 12.dp.toPx(),
                center = midPoint,
                style = Stroke(width = 2.dp.toPx()),
            )
        }

        if (selectedBlipId != null && blip.id == selectedBlipId) {
            drawCircle(
                color = haloColor,
                radius = 9.dp.toPx(),
                center = midPoint,
                style = Stroke(width = 3.dp.toPx()),
            )
            drawCircle(
                color = baseColor,
                radius = 6.dp.toPx(),
                center = midPoint,
            )
        }

        // Distinct shape accent at arc midpoint for colorblind accessibility, backed by contrasting halo
        when (blip.kind) {
            SoundRadarBlipKind.VOICE -> {
                val dotRadiusPx = 3.2.dp.toPx()
                drawCircle(
                    color = colors.voiceMidpointHalo,
                    radius = dotRadiusPx + 1.5.dp.toPx(),
                    center = midPoint,
                )
                drawCircle(
                    color = colors.voiceMidpoint.copy(alpha = alpha),
                    radius = dotRadiusPx,
                    center = midPoint,
                )
            }

            SoundRadarBlipKind.AVATAR_SOUND -> {
                val r = 3.5.dp.toPx()
                val diamond = Path().apply {
                    moveTo(midPoint.x, midPoint.y - r)
                    lineTo(midPoint.x + r, midPoint.y)
                    lineTo(midPoint.x, midPoint.y + r)
                    lineTo(midPoint.x - r, midPoint.y)
                    close()
                }
                drawPath(
                    path = diamond,
                    color = colors.avatarMidpointHalo,
                    style = Stroke(width = 3.dp.toPx(), join = StrokeJoin.Round),
                )
                drawPath(
                    path = diamond,
                    color = colors.avatarMidpoint.copy(alpha = alpha),
                )
            }

            SoundRadarBlipKind.OBJECT_SOUND -> Unit
        }

        // Elevation chevron with contrasting halo when vertical offset exceeds 30 degrees
        if (abs(blip.elevationRad) > SOUND_RADAR_ELEVATION_THRESHOLD_RAD) {
            val isAbove = blip.elevationRad > 0f
            val radialOffset = if (isAbove) radius + 8.5.dp.toPx() else radius - 8.5.dp.toPx()
            val chevronCenter = Offset(center.x + dirX * radialOffset, center.y + dirY * radialOffset)
            val halfSpan = 3.5.dp.toPx()
            val tipDelta = if (isAbove) -3.dp.toPx() else 3.dp.toPx()
            val chevron = Path().apply {
                moveTo(chevronCenter.x - halfSpan, chevronCenter.y)
                lineTo(chevronCenter.x, chevronCenter.y + tipDelta)
                lineTo(chevronCenter.x + halfSpan, chevronCenter.y)
            }
            val (chevronColor, chevronHalo) = when (blip.kind) {
                SoundRadarBlipKind.VOICE -> colors.voiceChevron to colors.voiceChevronHalo
                SoundRadarBlipKind.AVATAR_SOUND -> colors.avatarChevron to colors.avatarChevronHalo
                SoundRadarBlipKind.OBJECT_SOUND -> colors.objectChevron to colors.objectChevronHalo
            }
            val chevronStrokePx = 1.8.dp.toPx()
            drawPath(
                path = chevron,
                color = chevronHalo,
                style = Stroke(
                    width = chevronStrokePx + 2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
            drawPath(
                path = chevron,
                color = chevronColor.copy(alpha = alpha),
                style = Stroke(
                    width = chevronStrokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

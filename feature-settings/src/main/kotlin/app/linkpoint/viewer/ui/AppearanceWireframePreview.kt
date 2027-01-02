package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.buildLcarsElbowPath
import app.linkpoint.viewer.ui.components.stargateTacticalColors

private fun DrawScope.drawChamferedRect(
    path: Path,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cut: Float,
    fillColor: Color,
    strokeColor: Color,
    strokeWidth: Float,
    chamferMode: ChamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
) {
    path.setChamferedRect(
        left = left,
        top = top,
        width = width,
        height = height,
        cut = cut,
        chamferMode = chamferMode,
        layoutDirection = layoutDirection,
    )
    drawPath(path = path, color = fillColor)
    drawPath(path = path, color = strokeColor, style = Stroke(width = strokeWidth))
}

private fun DrawScope.drawSkeuomorphBevelAccents(
    highlightColor: Color,
    shadowColor: Color,
    topLeft: Offset,
    barSize: Size,
    cornerRadius: CornerRadius,
    bevelStrokeWidth: Float,
) {
    if (bevelStrokeWidth <= 0f || barSize.width <= 0f || barSize.height < bevelStrokeWidth * 2f) return
    val insetX = cornerRadius.x.coerceAtMost(barSize.width * 0.5f)
    if (barSize.width <= insetX * 2f) return
    val halfStroke = bevelStrokeWidth * 0.5f
    drawLine(
        color = highlightColor,
        start = Offset(topLeft.x + insetX, topLeft.y + halfStroke),
        end = Offset(topLeft.x + barSize.width - insetX, topLeft.y + halfStroke),
        strokeWidth = bevelStrokeWidth,
    )
    drawLine(
        color = shadowColor,
        start = Offset(topLeft.x + insetX, topLeft.y + barSize.height - halfStroke),
        end = Offset(topLeft.x + barSize.width - insetX, topLeft.y + barSize.height - halfStroke),
        strokeWidth = bevelStrokeWidth,
    )
}

/** Miniature schematic showing where navigation & chrome live for each layout pack. */
@Composable
fun LayoutWireframePreview(
    chrome: NavChrome,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    val crtEnabled = LocalCrtEffectsEnabled.current
    val frameBg = if (chrome == NavChrome.LCARS_SPLIT_FRAME) cs.scrim else cs.background
    val accent = if (selected) cs.primary else cs.secondary
    val muted = cs.outlineVariant
    val surface = cs.surfaceVariant
    val aquaTrafficLights = macAquaWireframeTrafficLightColors(cs, lp)
    val reusablePath = remember { Path() }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val r = wireframeOuterCornerRadius(chrome, density)
        when {
            chrome == NavChrome.CYBERPUNK -> {
                reusablePath.setChamferedRect(
                    left = 0f,
                    top = 0f,
                    width = w,
                    height = h,
                    cut = 3.5f,
                    chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
                    layoutDirection = layoutDirection,
                )
                drawPath(path = reusablePath, color = frameBg)
            }

            chrome == NavChrome.STARGATE_COMMAND -> {
                reusablePath.setChamferedRect(
                    left = 0f,
                    top = 0f,
                    width = w,
                    height = h,
                    cut = 3.5f,
                    chamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
                    layoutDirection = layoutDirection,
                )
                drawPath(path = reusablePath, color = frameBg)
            }

            r == CornerRadius.Zero -> {
                drawRect(color = frameBg)
            }

            else -> {
                drawRoundRect(color = frameBg, cornerRadius = r)
            }
        }
        when (chrome) {
            NavChrome.BOTTOM_DOCK -> {
                drawRoundRect(color = surface, topLeft = Offset(3f, 3f), size = Size(w - 6f, h - 13f), cornerRadius = CornerRadius(4f, 4f))
                drawRoundRect(color = accent, topLeft = Offset(6f, h - 8f), size = Size(w - 12f, 5f), cornerRadius = CornerRadius(4f, 4f))
            }

            NavChrome.ORBITAL_HUD -> {
                val layout = computeOrbitalHudWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                )
                if (layout.canopySize.width > 0f && layout.canopySize.height > 0f) {
                    drawRoundRect(
                        color = muted,
                        topLeft = layout.canopyTopLeft,
                        size = layout.canopySize,
                        cornerRadius = layout.canopyCornerRadius,
                    )
                }
                if (layout.viewportSize.width > 0f && layout.viewportSize.height > 0f) {
                    drawRoundRect(
                        color = surface,
                        topLeft = layout.viewportTopLeft,
                        size = layout.viewportSize,
                        cornerRadius = layout.viewportCornerRadius,
                    )
                }
                if (layout.dockSize.width > 0f && layout.dockSize.height > 0f) {
                    drawRoundRect(
                        color = accent,
                        topLeft = layout.dockTopLeft,
                        size = layout.dockSize,
                        cornerRadius = layout.dockCornerRadius,
                    )
                }
            }

            NavChrome.COMPACT_DOCK -> {
                // Ultra-slim start rail + contrast-checked hairline divider + compact top header + maximized viewport
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computeCompactDockWireframeRects(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                    highContrast = highContrast,
                )
                val dividerColor = compactDockWireframeDividerColor(
                    colorScheme = cs,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                val innerCornerPx = 2.dp.toPx()
                val innerCorner = CornerRadius(innerCornerPx, innerCornerPx)
                drawRoundRect(
                    color = accent,
                    topLeft = layout.railTopLeft,
                    size = layout.railSize,
                    cornerRadius = innerCorner,
                )
                if (layout.contentSize.width > 0f) {
                    drawLine(
                        color = dividerColor,
                        start = Offset(layout.dividerX, layout.railTopLeft.y),
                        end = Offset(layout.dividerX, layout.railTopLeft.y + layout.railSize.height),
                        strokeWidth = layout.dividerStrokeWidth,
                    )
                    drawRect(
                        color = muted,
                        topLeft = layout.topBarTopLeft,
                        size = layout.topBarSize,
                    )
                    drawRoundRect(
                        color = surface,
                        topLeft = layout.contentTopLeft,
                        size = layout.contentSize,
                        cornerRadius = innerCorner,
                    )
                }
            }

            NavChrome.BOTTOM_TERMINAL -> {
                val layout = computeTerminalWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    highContrast = highContrast,
                )
                val colors = terminalWireframeColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                val stroke = Stroke(width = layout.strokePx)

                if (layout.headerSize.width > 0f && layout.headerSize.height > 0f) {
                    drawRect(
                        color = colors.frameStrokeColor,
                        topLeft = layout.headerTopLeft,
                        size = layout.headerSize,
                        style = stroke,
                    )
                }
                if (layout.bodySize.width > 0f && layout.bodySize.height > 0f) {
                    drawRect(
                        color = colors.frameStrokeColor,
                        topLeft = layout.bodyTopLeft,
                        size = layout.bodySize,
                        style = stroke,
                    )
                    drawLine(
                        color = colors.gridLineColor,
                        start = layout.bodyVerticalDividerStart,
                        end = layout.bodyVerticalDividerEnd,
                        strokeWidth = layout.strokePx,
                    )
                    drawLine(
                        color = colors.gridLineColor,
                        start = layout.bodyHorizontalDividerStart,
                        end = layout.bodyHorizontalDividerEnd,
                        strokeWidth = layout.strokePx,
                    )
                }
                if (layout.footerSize.width > 0f && layout.footerSize.height > 0f) {
                    drawRect(
                        color = colors.frameStrokeColor,
                        topLeft = layout.footerTopLeft,
                        size = layout.footerSize,
                        style = stroke,
                    )
                    if (layout.footerPromptEnd.x > layout.footerPromptStart.x) {
                        drawLine(
                            color = colors.frameStrokeColor,
                            start = layout.footerPromptStart,
                            end = layout.footerPromptEnd,
                            strokeWidth = layout.strokePx,
                        )
                    }
                }
            }

            NavChrome.LCARS_SPLIT_FRAME -> {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val elbowColors = lcarsWireframeElbowColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                val pad = 2f
                val elbowW = (w - pad * 2f).coerceAtLeast(0f)
                val elbowH = (h * 0.48f).coerceAtLeast(0f)
                val spineW = (w * 0.22f).coerceAtLeast(8f)
                val barH = (h * 0.16f).coerceAtLeast(4f)
                val outerR = (barH * 1.1f).coerceAtMost(elbowH * 0.5f)
                val innerR = (barH * 0.7f).coerceAtMost((elbowH - barH).coerceAtLeast(0f))
                val topElbow = buildLcarsElbowPath(
                    widthPx = elbowW,
                    heightPx = elbowH,
                    spineWidthPx = spineW,
                    barHeightPx = barH,
                    outerRadiusPx = outerR,
                    innerRadiusPx = innerR,
                    mirrorHorizontal = isRtl,
                )
                translate(left = pad, top = pad) {
                    drawPath(topElbow, color = elbowColors.topElbow)
                }
                val lowerTop = pad + elbowH + 2f
                val lowerH = (h - lowerTop - pad).coerceAtLeast(0f)
                if (lowerH > 0f) {
                    val lowerW = (spineW + innerR).coerceAtMost(elbowW)
                    val lowerElbow = buildLcarsElbowPath(
                        widthPx = lowerW,
                        heightPx = lowerH,
                        spineWidthPx = spineW,
                        barHeightPx = barH * 0.65f,
                        outerRadiusPx = outerR * 0.7f,
                        innerRadiusPx = innerR * 0.6f,
                        flipVertical = true,
                        mirrorHorizontal = isRtl,
                    )
                    val lowerLeft = if (isRtl) (w - pad - lowerW).coerceAtLeast(pad) else pad
                    translate(left = lowerLeft, top = lowerTop) {
                        drawPath(lowerElbow, color = elbowColors.lowerElbow)
                    }
                }
                val surfaceWidth = (w - pad * 2f - spineW - 3f).coerceAtLeast(0f)
                val surfaceLeft = if (isRtl) pad else pad + spineW + 3f
                drawRect(
                    color = surface,
                    topLeft = Offset(surfaceLeft, pad + barH + 3f),
                    size = Size(
                        surfaceWidth,
                        (h - pad * 2f - barH - 3f).coerceAtLeast(0f),
                    ),
                )
            }

            NavChrome.TOP_PIVOT -> {
                drawRect(color = accent, topLeft = Offset(2f, 3f), size = Size(w * 0.45f, 4f))
                drawRect(color = muted, topLeft = Offset(w * 0.52f, 3f), size = Size(w * 0.35f, 4f))
                drawRect(color = accent, topLeft = Offset(2f, 9f), size = Size(w * 0.35f, 2f))
                drawRect(color = surface, topLeft = Offset(2f, 13f), size = Size(w - 4f, h - 15f))
            }

            NavChrome.LEFT_RAIL -> {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computeLeftRailWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                    highContrast = highContrast,
                )
                val colors = leftRailWireframeColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                if (layout.railSize.width > 0f && layout.railSize.height > 0f) {
                    drawRect(
                        color = colors.rail,
                        topLeft = layout.railTopLeft,
                        size = layout.railSize,
                    )
                }
                if (layout.contentSize.width > 0f && layout.contentSize.height > 0f) {
                    drawLine(
                        color = colors.divider,
                        start = Offset(layout.dividerX, layout.dividerTopY),
                        end = Offset(layout.dividerX, layout.dividerBottomY),
                        strokeWidth = layout.dividerStrokeWidth,
                    )
                    drawRect(
                        color = surface,
                        topLeft = layout.contentTopLeft,
                        size = layout.contentSize,
                    )
                }
            }

            NavChrome.BOTTOM_EDITORIAL -> {
                drawLine(color = accent, start = Offset(3f, 7f), end = Offset(w - 3f, 7f), strokeWidth = 1.5f)
                drawRect(color = surface, topLeft = Offset(3f, 10f), size = Size(w - 6f, h - 18f))
                drawLine(color = accent, start = Offset(3f, h - 6f), end = Offset(w - 3f, h - 6f), strokeWidth = 2f)
            }

            NavChrome.PIP_BOY -> {
                // Top segmented telemetry strip + CRT phosphor viewport + bottom notched tab bar opening upward
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computePipBoyWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                    highContrast = highContrast,
                )
                val colors = pipBoyWireframeColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                for (segment in layout.telemetrySegments) {
                    if (segment.size.width > 0f && segment.size.height > 0f) {
                        drawRect(
                            color = if (segment.isActive) colors.accent else colors.muted,
                            topLeft = segment.topLeft,
                            size = segment.size,
                        )
                    }
                }
                if (layout.screenSize.width > 0f && layout.screenSize.height > 0f) {
                    drawRect(
                        color = surface,
                        topLeft = layout.screenTopLeft,
                        size = layout.screenSize,
                    )
                    if (
                        shouldDrawPipBoyWireframeScanlines(
                            crtEnabled = crtEnabled,
                            highContrast = highContrast,
                        ) &&
                        layout.scanlineStrokeWidth > 0f &&
                        layout.scanlineEndX > layout.scanlineStartX
                    ) {
                        for (scanlineY in layout.scanlineYs) {
                            drawLine(
                                color = colors.scanline,
                                start = Offset(layout.scanlineStartX, scanlineY),
                                end = Offset(layout.scanlineEndX, scanlineY),
                                strokeWidth = layout.scanlineStrokeWidth,
                            )
                        }
                    }
                }
                val activeTabLeft = layout.activeTabTopLeft.x
                val activeTabRight = activeTabLeft + layout.activeTabSize.width
                val activeTabBottom = layout.activeTabTopLeft.y + layout.activeTabSize.height
                if (layout.activeTabSize.width > 0f && layout.activeTabSize.height > 0f) {
                    drawRect(
                        color = colors.accent.copy(alpha = 0.2f),
                        topLeft = layout.activeTabTopLeft,
                        size = layout.activeTabSize,
                    )
                }
                if (layout.strokeWidth > 0f) {
                    if (activeTabLeft > layout.tabBarLeft) {
                        drawLine(
                            color = colors.muted,
                            start = Offset(layout.tabBarLeft, layout.tabBarRuleY),
                            end = Offset(activeTabLeft, layout.tabBarRuleY),
                            strokeWidth = layout.strokeWidth,
                        )
                    }
                    if (layout.tabBarRight > activeTabRight) {
                        drawLine(
                            color = colors.muted,
                            start = Offset(activeTabRight, layout.tabBarRuleY),
                            end = Offset(layout.tabBarRight, layout.tabBarRuleY),
                            strokeWidth = layout.strokeWidth,
                        )
                    }
                    if (layout.activeTabSize.width > 0f && layout.activeTabSize.height > 0f) {
                        drawLine(
                            color = colors.accent,
                            start = Offset(activeTabLeft, layout.tabBarRuleY),
                            end = Offset(activeTabLeft, activeTabBottom),
                            strokeWidth = layout.strokeWidth,
                        )
                        drawLine(
                            color = colors.accent,
                            start = Offset(activeTabLeft, activeTabBottom),
                            end = Offset(activeTabRight, activeTabBottom),
                            strokeWidth = layout.strokeWidth,
                        )
                        drawLine(
                            color = colors.accent,
                            start = Offset(activeTabRight, layout.tabBarRuleY),
                            end = Offset(activeTabRight, activeTabBottom),
                            strokeWidth = layout.strokeWidth,
                        )
                    }
                }
            }

            NavChrome.STARGATE_COMMAND -> {
                // 7-chevron angled trapezoid strip at top (RTL-aware) + chamfered angular viewport + chamfered tactical bottom dock
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val trapezoids = computeStargateWireframeChevronTrapezoids(
                    widthPx = w,
                    heightPx = h,
                    isRtl = isRtl,
                )
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = accent,
                    surfaceBackground = frameBg,
                    highContrast = highContrast,
                )
                val activeIndex = 2
                for (trapezoid in trapezoids) {
                    val color = when {
                        trapezoid.logicalIndex == activeIndex -> tactical.chevronActive
                        trapezoid.logicalIndex < activeIndex -> tactical.chevronIdle
                        else -> tactical.chevronUnengaged
                    }
                    val left = trapezoid.left
                    val right = trapezoid.right
                    val top = trapezoid.top
                    val bottom = top + trapezoid.height
                    val tip = trapezoid.tipInset
                    reusablePath.rewind()
                    reusablePath.moveTo(left + tip, top)
                    reusablePath.lineTo(right - tip, top)
                    reusablePath.lineTo(right, bottom)
                    reusablePath.lineTo(left, bottom)
                    reusablePath.close()
                    drawPath(path = reusablePath, color = color)
                }
                drawChamferedRect(
                    path = reusablePath,
                    left = 2f,
                    top = 7f,
                    width = w - 4f,
                    height = h - 14f,
                    cut = 3f,
                    fillColor = surface,
                    strokeColor = muted,
                    strokeWidth = 1f,
                )
                drawChamferedRect(
                    path = reusablePath,
                    left = 2f,
                    top = h - 5f,
                    width = w - 4f,
                    height = 3f,
                    cut = 1.5f,
                    fillColor = accent,
                    strokeColor = accent,
                    strokeWidth = 0.8f,
                )
            }

            NavChrome.LIQUID_GLASS -> {
                // Floating translucent capsule canopy + floating capsule dock island
                drawRoundRect(color = accent.copy(alpha = 0.45f), topLeft = Offset(5f, 2f), size = Size(w - 10f, 5f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = surface, topLeft = Offset(3f, 9f), size = Size(w - 6f, h - 17f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = accent, topLeft = Offset(6f, h - 7f), size = Size(w - 12f, 5f), cornerRadius = CornerRadius(8f, 8f))
            }

            NavChrome.M3_EXPRESSIVE -> {
                val (layout, colors) = m3ExpressiveWireframeSpec(w, h, density, layoutDirection == LayoutDirection.Rtl, cs, selected, frameBg, highContrast)
                if (layout.viewportSize.width > 0f && layout.viewportSize.height > 0f) drawRoundRect(color = colors.viewport, topLeft = layout.viewportTopLeft, size = layout.viewportSize, cornerRadius = layout.viewportCornerRadius)
                if (layout.bottomBarSize.width > 0f && layout.bottomBarSize.height > 0f) drawRect(color = colors.bottomBar, topLeft = layout.bottomBarTopLeft, size = layout.bottomBarSize)
                if (layout.activePillSize.width > 0f && layout.activePillSize.height > 0f) drawRoundRect(color = colors.activePill, topLeft = layout.activePillTopLeft, size = layout.activePillSize, cornerRadius = layout.activePillCornerRadius)
            }

            NavChrome.WINAMP_CLASSIC -> {
                // Beveled dark player deck + glowing green LCD EQ spectrum + bottom transport keys
                drawRect(color = muted, topLeft = Offset(2f, 2f), size = Size(w - 4f, 4f))
                drawRect(color = cs.scrim, topLeft = Offset(3f, 7f), size = Size(w - 6f, h - 15f))
                val barW = (w - 14f) / 6f
                val heights = floatArrayOf(0.55f, 0.85f, 0.65f, 0.95f, 0.50f, 0.72f)
                for (i in 0..5) {
                    val bh = (h - 19f) * heights[i]
                    drawRect(color = accent, topLeft = Offset(5f + i * (barW + 1f), h - 9f - bh), size = Size(barW, bh))
                }
                drawRect(color = muted, topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 4f))
            }

            NavChrome.WIN95_CLASSIC -> {
                // Classic blue titlebar + beveled 3D window + bottom Start taskbar
                drawRect(color = accent, topLeft = Offset(2f, 2f), size = Size(w - 4f, 5f))
                drawRect(color = surface, topLeft = Offset(2f, 8f), size = Size(w - 4f, h - 15f))
                drawRect(color = muted, topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 5f))
                drawRect(color = accent, topLeft = Offset(3f, h - 5f), size = Size(w * 0.26f, 3f))
            }

            NavChrome.FRUTIGER_AERO -> {
                // Wet-glass Aurora reflection band + glossy orb bottom taskbar
                drawRoundRect(color = accent.copy(alpha = 0.55f), topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f), cornerRadius = CornerRadius(6f, 6f))
                drawRoundRect(color = surface, topLeft = Offset(3f, 9f), size = Size(w - 6f, h - 16f), cornerRadius = CornerRadius(5f, 5f))
                drawRoundRect(color = accent.copy(alpha = 0.45f), topLeft = Offset(2f, h - 6f), size = Size(w - 4f, 5f), cornerRadius = CornerRadius(4f, 4f))
                drawCircle(color = accent, radius = 3.2f, center = Offset(8f, h - 3.5f))
            }

            NavChrome.PSP_XMB -> {
                // Flowing sine ribbon backdrop + top 5-dot pivot axis + bottom thumb crossbar dock
                val layout = computePspXmbWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    highContrast = highContrast,
                )
                val colors = pspXmbWireframeColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                if (w > 0f && h > 0f && layout.waveStrokeWidth > 0f && layout.waveEnd.x > layout.waveStart.x) {
                    reusablePath.rewind()
                    reusablePath.moveTo(layout.waveStart.x, layout.waveStart.y)
                    reusablePath.cubicTo(
                        layout.waveControl1.x,
                        layout.waveControl1.y,
                        layout.waveControl2.x,
                        layout.waveControl2.y,
                        layout.waveEnd.x,
                        layout.waveEnd.y,
                    )
                    drawPath(
                        path = reusablePath,
                        color = colors.wave,
                        style = Stroke(width = layout.waveStrokeWidth),
                    )
                }
                for (dot in layout.pivotDots) {
                    if (dot.radius > 0f && w > 0f && h > 0f) {
                        drawCircle(
                            color = if (dot.isActive) colors.activeDot else colors.inactiveDot,
                            radius = dot.radius,
                            center = dot.center,
                        )
                    }
                }
                if (layout.dockSize.width > 0f && layout.dockSize.height > 0f) {
                    drawRoundRect(
                        color = colors.dock,
                        topLeft = layout.dockTopLeft,
                        size = layout.dockSize,
                        cornerRadius = layout.dockCornerRadius,
                    )
                }
                if (layout.activePillSize.width > 0f && layout.activePillSize.height > 0f) {
                    drawRoundRect(
                        color = colors.activePill,
                        topLeft = layout.activePillTopLeft,
                        size = layout.activePillSize,
                        cornerRadius = layout.activePillCornerRadius,
                    )
                }
            }

            NavChrome.MAC_AQUA -> {
                // Brushed pinstripe header with 3 traffic lights + floating bottom Aqua dock
                drawRoundRect(color = muted.copy(alpha = 0.7f), topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f), cornerRadius = CornerRadius(4f, 4f))
                drawCircle(color = aquaTrafficLights[0], radius = 1.6f, center = Offset(6f, 5f))
                drawCircle(color = aquaTrafficLights[1], radius = 1.6f, center = Offset(10.5f, 5f))
                drawCircle(color = aquaTrafficLights[2], radius = 1.6f, center = Offset(15f, 5f))
                val viewportTop = 10f
                val viewportHeight = h - 17f
                drawRoundRect(color = surface, topLeft = Offset(3f, viewportTop), size = Size(w - 6f, viewportHeight), cornerRadius = CornerRadius(4f, 4f))
                val pinstripeColor = muted.copy(alpha = 0.28f)
                for (fraction in floatArrayOf(0.28f, 0.52f, 0.76f)) {
                    val y = viewportTop + viewportHeight * fraction
                    drawLine(
                        color = pinstripeColor,
                        start = Offset(4f, y),
                        end = Offset(w - 4f, y),
                        strokeWidth = 0.8f,
                    )
                }
                drawRoundRect(color = accent.copy(alpha = 0.7f), topLeft = Offset(7f, h - 6f), size = Size(w - 14f, 4.5f), cornerRadius = CornerRadius(4f, 4f))
            }

            NavChrome.SWISS_GRID -> {
                // Strict start rail + contrast-checked hairline divider + sharp 2-column grid
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computeSwissGridWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                    highContrast = highContrast,
                )
                val dividerColor = swissGridWireframeDividerColor(
                    colorScheme = cs,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                if (layout.railSize.width > 0f && layout.railSize.height > 0f) {
                    drawRect(
                        color = accent,
                        topLeft = layout.railTopLeft,
                        size = layout.railSize,
                    )
                }
                if (layout.bottomCellSize.width > 0f) {
                    drawLine(
                        color = dividerColor,
                        start = Offset(layout.dividerX, layout.railTopLeft.y),
                        end = Offset(layout.dividerX, layout.railTopLeft.y + layout.railSize.height),
                        strokeWidth = layout.dividerStrokeWidth,
                    )
                    if (layout.topStartCellSize.width > 0f && layout.topStartCellSize.height > 0f) {
                        drawRect(
                            color = surface,
                            topLeft = layout.topStartCellTopLeft,
                            size = layout.topStartCellSize,
                        )
                    }
                    if (layout.topEndCellSize.width > 0f && layout.topEndCellSize.height > 0f) {
                        drawRect(
                            color = surface,
                            topLeft = layout.topEndCellTopLeft,
                            size = layout.topEndCellSize,
                        )
                    }
                    if (layout.bottomCellSize.height > 0f) {
                        drawRect(
                            color = muted.copy(alpha = 0.65f),
                            topLeft = layout.bottomCellTopLeft,
                            size = layout.bottomCellSize,
                        )
                    }
                }
            }

            NavChrome.BRUTALIST -> {
                // Raw 1px sharp boxes: exposed top header + 3-column hard-bordered grid
                drawRect(color = muted.copy(alpha = 0.7f), topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f))
                drawRect(color = accent, topLeft = Offset(2f, 2f), size = Size(w - 4f, 6f), style = Stroke(width = 1f))
                val colW = (w - 8f) / 3f
                val rowY = 10f
                val rowH = h - 12f
                for (i in 0..2) {
                    val x = 2f + i * (colW + 2f)
                    drawRect(color = surface, topLeft = Offset(x, rowY), size = Size(colW, rowH))
                    drawRect(color = accent, topLeft = Offset(x, rowY), size = Size(colW, rowH), style = Stroke(width = 1f))
                }
            }

            NavChrome.SKEUOMORPH -> {
                // Tactile beveled rounded top header + content surface + rounded filled segmented bottom dock
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val layout = computeSkeuomorphWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    density = density,
                    isRtl = isRtl,
                    highContrast = highContrast,
                )
                val colors = skeuomorphWireframeColors(
                    colorScheme = cs,
                    selected = selected,
                    frameBg = frameBg,
                    highContrast = highContrast,
                )
                if (layout.headerSize.width > 0f && layout.headerSize.height > 0f) {
                    drawRoundRect(
                        color = colors.header,
                        topLeft = layout.headerTopLeft,
                        size = layout.headerSize,
                        cornerRadius = layout.headerCornerRadius,
                    )
                    drawSkeuomorphBevelAccents(
                        highlightColor = colors.bevelHighlight,
                        shadowColor = colors.bevelShadow,
                        topLeft = layout.headerTopLeft,
                        barSize = layout.headerSize,
                        cornerRadius = layout.headerCornerRadius,
                        bevelStrokeWidth = layout.bevelStrokeWidth,
                    )
                }
                if (layout.contentSize.width > 0f && layout.contentSize.height > 0f) {
                    drawRoundRect(
                        color = colors.contentSurface,
                        topLeft = layout.contentTopLeft,
                        size = layout.contentSize,
                        cornerRadius = layout.contentCornerRadius,
                    )
                    drawSkeuomorphBevelAccents(
                        highlightColor = colors.bevelHighlight,
                        shadowColor = colors.bevelShadow,
                        topLeft = layout.contentTopLeft,
                        barSize = layout.contentSize,
                        cornerRadius = layout.contentCornerRadius,
                        bevelStrokeWidth = layout.bevelStrokeWidth,
                    )
                }
                if (layout.dockSize.width > 0f && layout.dockSize.height > 0f) {
                    drawRoundRect(
                        color = colors.dock,
                        topLeft = layout.dockTopLeft,
                        size = layout.dockSize,
                        cornerRadius = layout.dockCornerRadius,
                    )
                    drawSkeuomorphBevelAccents(
                        highlightColor = colors.bevelHighlight,
                        shadowColor = colors.bevelShadow,
                        topLeft = layout.dockTopLeft,
                        barSize = layout.dockSize,
                        cornerRadius = layout.dockCornerRadius,
                        bevelStrokeWidth = layout.bevelStrokeWidth,
                    )
                }
                if (layout.segmentWidth > 0f && layout.segmentHeight > 0f) {
                    val segSize = Size(layout.segmentWidth, layout.segmentHeight)
                    for (i in 0..2) {
                        drawRoundRect(
                            color = if (i == layout.activeSegmentIndex) colors.activeSegment else colors.inactiveSegment,
                            topLeft = layout.segmentTopLeft(i),
                            size = segSize,
                            cornerRadius = layout.segmentCornerRadius,
                        )
                    }
                }
            }

            NavChrome.CYBERPUNK -> {
                // Asymmetric 2-corner chamfered telemetry start rail + top HUD bar + main viewport (RTL-mirrored)
                val geometry = computeCyberpunkWireframeGeometry(
                    widthPx = w,
                    heightPx = h,
                    layoutDirection = layoutDirection,
                )
                drawChamferedRect(
                    path = reusablePath,
                    left = geometry.rail.left,
                    top = geometry.rail.top,
                    width = geometry.rail.width,
                    height = geometry.rail.height,
                    cut = geometry.rail.cut,
                    fillColor = accent.copy(alpha = 0.25f),
                    strokeColor = accent,
                    strokeWidth = 1.2f,
                    chamferMode = geometry.chamferMode,
                    layoutDirection = geometry.layoutDirection,
                )
                drawChamferedRect(
                    path = reusablePath,
                    left = geometry.header.left,
                    top = geometry.header.top,
                    width = geometry.header.width,
                    height = geometry.header.height,
                    cut = geometry.header.cut,
                    fillColor = cs.secondary.copy(alpha = 0.22f),
                    strokeColor = cs.secondary,
                    strokeWidth = 1f,
                    chamferMode = geometry.chamferMode,
                    layoutDirection = geometry.layoutDirection,
                )
                drawChamferedRect(
                    path = reusablePath,
                    left = geometry.viewport.left,
                    top = geometry.viewport.top,
                    width = geometry.viewport.width,
                    height = geometry.viewport.height,
                    cut = geometry.viewport.cut,
                    fillColor = surface,
                    strokeColor = muted,
                    strokeWidth = 1f,
                    chamferMode = geometry.chamferMode,
                    layoutDirection = geometry.layoutDirection,
                )
            }
        }
    }
}

package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook

val DESKTOP_DOCK_OVERFLOW_EDGE_FADE_WIDTH: Dp = 16.dp
private const val TERMINAL_OVERFLOW_DIVIDER_PRIMARY_BLEND = 0.65f

/**
 * Returns `true` when navigation and dock overflow boundaries should render flat opaque fills
 * with hard 1dp edge dividers instead of soft alpha gradients or `BlendMode.DstIn` fade masks.
 */
fun ResolvedLook.usesFlatWireframeOverflowChrome(): Boolean = usesWireframeHudChrome || chromeProfile == ChromeProfile.BRUTALIST

/**
 * Resolves the contrast-clamped edge divider color for flat wireframe overflow chrome
 * (`adaptiveNavBarOverflowGutterDecoration`, `adaptiveRailOverflowButtonDecoration`, and
 * `desktopDockFlatOverflowEdgeDividers`) against [containerColor].
 *
 * - For [ChromeProfile.TERMINAL_CRT], blends [ColorScheme.primary] against the opaque
 *   [containerColor] (matching `resolveTerminalShellChromeTokens`) and clamps contrast to
 *   [ResolvedLook.chromeFloor] (`3.0:1` standard, `4.5:1` High Contrast).
 * - For non-Terminal flat wireframe packs (such as [ChromeProfile.BRUTALIST]), clamps
 *   [ColorScheme.outline] against [containerColor] via [ResolvedLook.resolveInteractiveBorderColor]
 *   so High Contrast enforces `4.5:1`.
 */
fun resolveFlatWireframeOverflowDividerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    containerColor: Color,
): Color {
    val opaqueContainer = when {
        containerColor == Color.Transparent || containerColor == Color.Unspecified -> {
            colorScheme.surface.copy(alpha = 1f)
        }

        containerColor.alpha < 1f -> {
            ColorContrast.compositeOver(containerColor, colorScheme.surface)
        }

        else -> {
            containerColor.copy(alpha = 1f)
        }
    }
    if (look.chromeProfile == ChromeProfile.TERMINAL_CRT) {
        return ColorContrast.ensureMinContrast(
            fg = ColorContrast.blend(
                opaqueContainer,
                colorScheme.primary,
                TERMINAL_OVERFLOW_DIVIDER_PRIMARY_BLEND,
            ),
            bg = opaqueContainer,
            minRatio = look.chromeFloor,
        )
    }
    return look.resolveInteractiveBorderColor(
        color = colorScheme.outline,
        containerColor = opaqueContainer,
    )
}

/**
 * Applies the overflow gutter background and optional 1dp inner edge divider for
 * `AdaptiveNavBarOverflowGutter`, preserving frosted and standard gradient behavior while
 * rendering an opaque fill plus hard vertical rule when [useFlatWireframeChrome] is active.
 */
fun Modifier.adaptiveNavBarOverflowGutterDecoration(
    isStart: Boolean,
    fadeColor: Color,
    useFrostedMask: Boolean,
    useFlatWireframeChrome: Boolean,
    isRtl: Boolean,
    dividerColor: Color,
    dividerWidth: Dp,
): Modifier {
    if (useFrostedMask) return this
    if (useFlatWireframeChrome) {
        val ruleWidth = resolveShellRuleWidth(dividerWidth)
        return this
            .background(fadeColor.copy(alpha = 1f))
            .drawWithContent {
                drawContent()
                val strokePx = ruleWidth.toPx()
                if (strokePx > 0f) {
                    val drawOnRightEdge = if (isStart) {
                        layoutDirection != LayoutDirection.Rtl
                    } else {
                        layoutDirection == LayoutDirection.Rtl
                    }
                    val x = if (drawOnRightEdge) {
                        (size.width - strokePx / 2f).coerceAtLeast(0f)
                    } else {
                        (strokePx / 2f).coerceAtMost(size.width)
                    }
                    drawLine(
                        color = dividerColor,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = strokePx,
                    )
                }
            }
    }
    val startColors = listOf(
        fadeColor.copy(alpha = 0.96f),
        fadeColor.copy(alpha = 0.72f),
        Color.Transparent,
    )
    val endColors = listOf(
        Color.Transparent,
        fadeColor.copy(alpha = 0.72f),
        fadeColor.copy(alpha = 0.96f),
    )
    val gradientColors = if (isStart) {
        if (isRtl) endColors else startColors
    } else {
        if (isRtl) startColors else endColors
    }
    return this.background(Brush.horizontalGradient(gradientColors))
}

/**
 * Applies the overflow button background and optional 1dp horizontal edge rule for
 * `AdaptiveRailOverflowButton`, preserving frosted and standard vertical gradients while
 * rendering an opaque fill plus hard horizontal boundary rule when [useFlatWireframeChrome]
 * is active on non-frosted chrome.
 */
fun Modifier.adaptiveRailOverflowButtonDecoration(
    isTop: Boolean,
    resolvedFadeBase: Color,
    isFrosted: Boolean,
    glassEnabled: Boolean,
    useFlatWireframeChrome: Boolean,
    dividerColor: Color,
    dividerWidth: Dp,
): Modifier {
    if (!isFrosted && useFlatWireframeChrome) {
        val ruleWidth = resolveShellRuleWidth(dividerWidth)
        return this
            .background(resolvedFadeBase.copy(alpha = 1f))
            .drawWithContent {
                drawContent()
                val strokePx = ruleWidth.toPx()
                if (strokePx > 0f) {
                    val y = if (isTop) {
                        (size.height - strokePx / 2f).coerceAtLeast(0f)
                    } else {
                        (strokePx / 2f).coerceAtMost(size.height)
                    }
                    drawLine(
                        color = dividerColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = strokePx,
                    )
                }
            }
    }
    val edgeAlpha = when {
        !isFrosted -> 0.94f
        glassEnabled -> 0.32f
        else -> 0.72f
    }
    val midAlpha = when {
        !isFrosted -> 0.58f
        glassEnabled -> 0.14f
        else -> 0.38f
    }
    val colors = if (isTop) {
        listOf(
            resolvedFadeBase.copy(alpha = edgeAlpha),
            resolvedFadeBase.copy(alpha = midAlpha),
            Color.Transparent,
        )
    } else {
        listOf(
            Color.Transparent,
            resolvedFadeBase.copy(alpha = midAlpha),
            resolvedFadeBase.copy(alpha = edgeAlpha),
        )
    }
    return this.background(Brush.verticalGradient(colors))
}

/**
 * Applies a horizontal `BlendMode.DstIn` offscreen edge fade mask to the desktop dock button strip
 * for standard and frosted packs, and skips offscreen masking completely when
 * [useFlatWireframeChrome] is active.
 */
fun Modifier.desktopDockEdgeFadeMask(
    showStart: Boolean,
    showEnd: Boolean,
    fadeWidth: Dp = DESKTOP_DOCK_OVERFLOW_EDGE_FADE_WIDTH,
    useFlatWireframeChrome: Boolean = false,
): Modifier {
    if (useFlatWireframeChrome || (!showStart && !showEnd)) return this
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fadeWidthPx = fadeWidth.toPx().coerceAtMost(size.width * 0.45f)
            if (fadeWidthPx > 0f) {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val fadeLeft = if (isRtl) showEnd else showStart
                val fadeRight = if (isRtl) showStart else showEnd
                if (fadeLeft) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, ColorContrast.BLACK),
                            startX = 0f,
                            endX = fadeWidthPx,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(fadeWidthPx, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
                if (fadeRight) {
                    val rightStartX = (size.width - fadeWidthPx).coerceAtLeast(0f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(ColorContrast.BLACK, Color.Transparent),
                            startX = rightStartX,
                            endX = size.width,
                        ),
                        topLeft = Offset(rightStartX, 0f),
                        size = Size(size.width - rightStartX, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }
}

/**
 * Draws a crisp 1dp vertical rule along each active desktop dock overflow edge when
 * [enabled] is `true`, honoring LTR/RTL layout direction without offscreen compositing.
 */
fun Modifier.desktopDockFlatOverflowEdgeDividers(
    showStart: Boolean,
    showEnd: Boolean,
    enabled: Boolean,
    dividerColor: Color,
    dividerWidth: Dp,
): Modifier {
    if (!enabled || (!showStart && !showEnd)) return this
    val ruleWidth = resolveShellRuleWidth(dividerWidth)
    return this.drawWithContent {
        drawContent()
        val strokePx = ruleWidth.toPx()
        if (strokePx > 0f) {
            val isRtl = layoutDirection == LayoutDirection.Rtl
            val drawLeft = if (isRtl) showEnd else showStart
            val drawRight = if (isRtl) showStart else showEnd
            if (drawLeft) {
                val x = (strokePx / 2f).coerceAtMost(size.width)
                drawLine(
                    color = dividerColor,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = strokePx,
                )
            }
            if (drawRight) {
                val x = (size.width - strokePx / 2f).coerceAtLeast(0f)
                drawLine(
                    color = dividerColor,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = strokePx,
                )
            }
        }
    }
}

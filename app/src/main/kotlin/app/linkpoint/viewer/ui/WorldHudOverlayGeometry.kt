package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Corner geometry mode for 2D Canvas World HUD overlays derived from the active [LayoutPack].
 */
internal enum class WorldHudCanvasCornerMode {
    CHAMFER,
    SHARP,
    ROUNDED,
}

/**
 * Resolves the Canvas corner geometry mode from [layout]:
 * - [CardStyle.CHAMFER] packs (e.g. Cyberpunk, Stargate) use chamfered wireframe paths.
 * - Zero-radius sharp packs (e.g. Metro, Win95, Terminal) use crisp 0dp rectangles.
 * - Rounded and pilled packs (e.g. Polished, Liquid Glass) use rounded/capsule geometry.
 */
internal fun resolveWorldHudCanvasCornerMode(layout: LayoutPack): WorldHudCanvasCornerMode = when {
    layout.look.card == CardStyle.CHAMFER -> WorldHudCanvasCornerMode.CHAMFER
    layout.isSharpCorners -> WorldHudCanvasCornerMode.SHARP
    else -> WorldHudCanvasCornerMode.ROUNDED
}

/**
 * Populates [this] reused [Path] with an 8-vertex 45-degree chamfered rectangle after calling
 * [Path.reset], avoiding per-frame allocations inside Canvas draw loops.
 */
internal fun Path.setWorldHudChamferedRect(
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    cutPx: Float,
) {
    val maxCut = (minOf(width, height) * 0.25f).coerceAtLeast(0f)
    val c = cutPx.coerceIn(0f, maxCut)
    val right = left + width
    val bottom = top + height
    reset()
    moveTo(left + c, top)
    lineTo(right - c, top)
    lineTo(right, top + c)
    lineTo(right, bottom - c)
    lineTo(right - c, bottom)
    lineTo(left + c, bottom)
    lineTo(left, bottom - c)
    lineTo(left, top + c)
    close()
}

/**
 * Resolves the Canvas stroke color from [ResolvedLook.panelBorder], falling back to [fallbackColor].
 */
internal fun resolvePanelBorderColor(
    look: ResolvedLook,
    fallbackColor: Color,
): Color = (look.panelBorder?.brush as? SolidColor)?.value ?: fallbackColor

/**
 * Resolves the Canvas stroke width from [ResolvedLook.panelBorder], falling back to [fallbackWidth].
 */
internal fun resolvePanelBorderWidth(
    look: ResolvedLook,
    fallbackWidth: Dp,
): Dp = look.panelBorder?.width ?: fallbackWidth

/**
 * Resolves the container surface for the minimap resident callout, using [ResolvedLook.panelSurface]
 * for chamfered packs so [ResolvedLook.panelBorder] retains its WCAG 2.2 AA chrome contrast.
 */
internal fun resolveMinimapCalloutSurface(
    look: ResolvedLook,
    defaultSurface: Color,
): Color = if (look.look.card == CardStyle.CHAMFER) look.panelSurface else defaultSurface

/**
 * Resolves the contrast-verified border stroke for the minimap resident callout.
 */
internal fun resolveMinimapCalloutBorder(
    look: ResolvedLook,
    fallbackOutline: Color,
): BorderStroke = look.panelBorder ?: look.borderStroke(color = fallbackOutline.copy(alpha = 0.65f))

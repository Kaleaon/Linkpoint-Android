package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.LayoutDirection
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.NavChrome

data class M3ExpressiveWireframeColors(
    val viewport: Color,
    val bottomBar: Color,
    val activePill: Color,
)

fun m3ExpressiveWireframeColors(
    colorScheme: ColorScheme,
    selected: Boolean,
    frameBg: Color = colorScheme.background,
    highContrast: Boolean = false,
): M3ExpressiveWireframeColors {
    val rawAccent = if (selected) colorScheme.primary else colorScheme.secondary
    val chromeFloor = ColorContrast.chromeFloor(highContrast)
    val opaqueFrameBg = frameBg.copy(alpha = 1f)
    val bottomBarBlend = if (highContrast) 0.85f else 0.50f
    val rawBottomBar = ColorContrast.blend(
        opaqueFrameBg,
        colorScheme.outlineVariant.copy(alpha = 1f),
        bottomBarBlend,
    )
    val resolvedViewport = ColorContrast.ensureMinContrast(
        colorScheme.surfaceVariant,
        frameBg,
        chromeFloor,
    )
    val resolvedBottomBar = ColorContrast.ensureMinContrast(
        rawBottomBar,
        frameBg,
        chromeFloor,
    )
    val resolvedActivePill = ColorContrast.ensureMinContrast(
        rawAccent,
        resolvedBottomBar,
        chromeFloor,
    )
    return M3ExpressiveWireframeColors(
        viewport = resolvedViewport,
        bottomBar = resolvedBottomBar,
        activePill = resolvedActivePill,
    )
}

data class M3ExpressiveWireframeGeometry(
    val viewportTopLeft: Offset,
    val viewportSize: Size,
    val viewportCornerRadius: CornerRadius,
    val bottomBarTopLeft: Offset,
    val bottomBarSize: Size,
    val activePillTopLeft: Offset,
    val activePillSize: Size,
    val activePillCornerRadius: CornerRadius,
)

/**
 * Computes density-scaled, RTL-aware sculpted viewport, bottom navigation bar, and active pill
 * wireframe geometry for [NavChrome.M3_EXPRESSIVE].
 */
fun computeM3ExpressiveWireframeGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Float = 1f,
    isRtl: Boolean = false,
): M3ExpressiveWireframeGeometry {
    val safeWidth = widthPx.coerceAtLeast(0f)
    val safeHeight = heightPx.coerceAtLeast(0f)
    val safeDensity = density.coerceAtLeast(0f)

    val insetX = (2f * safeDensity).coerceAtMost(safeWidth * 0.5f)
    val innerWidth = (safeWidth - insetX * 2f).coerceAtLeast(0f)

    val bottomInset = (2f * safeDensity).coerceAtMost(safeHeight)
    val barMaxBottom = (safeHeight - bottomInset).coerceAtLeast(0f)
    val barHeight = (5f * safeDensity).coerceAtMost(barMaxBottom)
    val barTop = (barMaxBottom - barHeight).coerceAtLeast(0f)

    val viewportTop = (3f * safeDensity).coerceAtMost(barTop)
    val viewportBarGap = (1f * safeDensity).coerceAtMost((barTop - viewportTop).coerceAtLeast(0f))
    val viewportHeight = (barTop - viewportBarGap - viewportTop).coerceAtLeast(0f)
    val viewportRadius = (6f * safeDensity)
        .coerceAtMost(minOf(innerWidth, viewportHeight) * 0.5f)
        .coerceAtLeast(0f)
    val viewportCornerRadius = CornerRadius(viewportRadius, viewportRadius)

    val pillWidth = (safeWidth * 0.28f).coerceAtMost(innerWidth).coerceAtLeast(0f)
    val pillHeight = (3.5f * safeDensity).coerceAtMost(barHeight).coerceAtLeast(0f)
    val maxPillLeft = (insetX + innerWidth - pillWidth).coerceAtLeast(insetX)
    val ltrPillLeft = (safeWidth * 0.16f).coerceIn(insetX, maxPillLeft)
    val pillLeft = if (isRtl) {
        (safeWidth - ltrPillLeft - pillWidth).coerceIn(insetX, maxPillLeft)
    } else {
        ltrPillLeft
    }
    val pillInsetY = (1f * safeDensity).coerceAtMost((barHeight - pillHeight).coerceAtLeast(0f))
    val pillTop = (barTop + pillInsetY).coerceIn(barTop, barTop + barHeight)
    val pillRadius = (4f * safeDensity)
        .coerceAtMost(minOf(pillWidth, pillHeight) * 0.5f)
        .coerceAtLeast(0f)
    val pillCornerRadius = CornerRadius(pillRadius, pillRadius)

    return M3ExpressiveWireframeGeometry(
        viewportTopLeft = Offset(insetX, viewportTop),
        viewportSize = Size(innerWidth, viewportHeight),
        viewportCornerRadius = viewportCornerRadius,
        bottomBarTopLeft = Offset(insetX, barTop),
        bottomBarSize = Size(innerWidth, barHeight),
        activePillTopLeft = Offset(pillLeft, pillTop),
        activePillSize = Size(pillWidth, pillHeight),
        activePillCornerRadius = pillCornerRadius,
    )
}

internal fun DrawScope.drawM3ExpressiveWireframe(
    colorScheme: ColorScheme,
    selected: Boolean,
    frameBg: Color,
    highContrast: Boolean,
) {
    // Sculpted rounded viewport + bold oversized pill indicator inside bottom NavigationBar
    val layout = computeM3ExpressiveWireframeGeometry(
        widthPx = size.width,
        heightPx = size.height,
        density = density,
        isRtl = layoutDirection == LayoutDirection.Rtl,
    )
    val colors = m3ExpressiveWireframeColors(
        colorScheme = colorScheme,
        selected = selected,
        frameBg = frameBg,
        highContrast = highContrast,
    )
    if (layout.viewportSize.width > 0f && layout.viewportSize.height > 0f) {
        drawRoundRect(
            color = colors.viewport,
            topLeft = layout.viewportTopLeft,
            size = layout.viewportSize,
            cornerRadius = layout.viewportCornerRadius,
        )
    }
    if (layout.bottomBarSize.width > 0f && layout.bottomBarSize.height > 0f) {
        drawRect(
            color = colors.bottomBar,
            topLeft = layout.bottomBarTopLeft,
            size = layout.bottomBarSize,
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

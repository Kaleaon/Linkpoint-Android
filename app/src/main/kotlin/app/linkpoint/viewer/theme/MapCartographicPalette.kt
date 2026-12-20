package app.linkpoint.viewer.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Alpha at which map label scrims (region name, north indicator) are drawn
 * over tiles. Single-sourced here so the palette derivation enforces ink
 * contrast against exactly the composite the labels render.
 */
const val MAP_LABEL_SCRIM_ALPHA: Float = 0.78f

/**
 * Alpha at which the minimap scrim wash is drawn over terrain tiles.
 * Single-sourced here so `WorldMinimapOverlay` and contrast tests share
 * the exact same wash composite.
 */
const val MINIMAP_OVERLAY_SCRIM_ALPHA: Float = 0.42f

/**
 * Cartographic colours shared by the world map and the minimap, derived once
 * from the active theme tokens instead of each surface picking its own
 * scrim/ink/badge combination.
 *
 * Every foreground/background pair here is contrast-enforced at derivation
 * time, so a palette change cannot silently make map chrome illegible:
 * [overlayInk] on [overlayScrim], [badgeForeground] on [badgeBackground],
 * and [waterChromeAccent] on [water] all meet WCAG AA for text.
 *
 * Map labels render [overlayScrim] translucently over arbitrary tiles, so
 * [overlayInk] is enforced against the rendered composite at
 * [MAP_LABEL_SCRIM_ALPHA] over both tile extremes (black and white), not
 * just the opaque scrim: AA against the stored pair alone can collapse
 * once a bright tile shows through. The derived scrim is deepened (or
 * lightened, for a light scrim) just enough that this is reachable; the
 * minimap's fainter wash carries no text and is not part of the guarantee.
 */
@Immutable
data class MapCartographicPalette(
    /** Offline/open-water tile fill, blended from the sky and info tokens. */
    val water: Color,
    /** Label/accent ink that stays legible on [water]. */
    val waterChromeAccent: Color,
    /** Translucent chrome backdrop drawn over map tiles (apply alpha at use). */
    val overlayScrim: Color,
    /** Ink for labels drawn on [overlayScrim]. */
    val overlayInk: Color,
    /** Badge fill (e.g. the world-map YOU badge). */
    val badgeBackground: Color,
    /** Badge label ink, legible on [badgeBackground]. */
    val badgeForeground: Color,
)

/**
 * Derives the shared map palette from this theme's tokens. Pure colour math
 * (no Android framework calls), so it is unit-tested across every palette.
 */
fun LinkpointColors.mapCartographicPalette(): MapCartographicPalette {
    val water = ColorContrast.blend(sky2, info, 0.35f)
    val scrim = labelScrim(overlayScrim)
    return MapCartographicPalette(
        water = water,
        waterChromeAccent = ColorContrast.ensureMinContrast(
            fg = onInfo,
            bg = water,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        ),
        overlayScrim = scrim,
        overlayInk = ColorContrast.ensureMinContrastAgainstAll(
            fg = onOverlayScrim,
            backgrounds = listOf(
                scrim,
                scrimComposite(scrim, Color.Black),
                scrimComposite(scrim, Color.White),
            ),
            minRatio = ColorContrast.WCAG_AA_TEXT,
        ),
        badgeBackground = badge.copy(alpha = 1f),
        badgeForeground = ColorContrast.ensureMinContrast(
            fg = onBadge,
            bg = badge,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        ),
    )
}

/** [scrim] at label alpha composited over an opaque [tile] colour. */
private fun scrimComposite(scrim: Color, tile: Color): Color = ColorContrast.blend(tile, scrim, MAP_LABEL_SCRIM_ALPHA)

/**
 * Returns [rawScrim] opaque, deepened toward black (lightened toward white
 * for a light scrim) only as far as needed for the extreme ink (white on a
 * dark scrim, black on a light one) to meet AA against the worst-case label
 * composite: a white tile showing through a dark scrim, or a black tile
 * through a light one. A mid-luminance scrim admits no ink that is AA
 * against both tile extremes at label alpha, so the scrim itself must move;
 * scrims that already admit it are returned untouched.
 */
private fun labelScrim(rawScrim: Color): Color {
    val scrim = rawScrim.copy(alpha = 1f)
    val darkScrim = ColorContrast.relativeLuminance(scrim) <= 0.35
    val extremeInk = if (darkScrim) Color.White else Color.Black
    val worstTile = if (darkScrim) Color.White else Color.Black
    fun passes(candidate: Color): Boolean = ColorContrast.contrastRatio(extremeInk, scrimComposite(candidate, worstTile)) >=
        ColorContrast.WCAG_AA_TEXT
    if (passes(scrim)) return scrim
    val target = if (darkScrim) Color.Black else Color.White
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) * 0.5f
        if (passes(ColorContrast.blend(scrim, target, mid))) hi = mid else lo = mid
    }
    return ColorContrast.blend(scrim, target, hi)
}

package app.linkpoint.viewer.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Cartographic colours shared by the world map and the minimap, derived once
 * from the active theme tokens instead of each surface picking its own
 * scrim/ink/badge combination.
 *
 * Every foreground/background pair here is contrast-enforced at derivation
 * time, so a palette change cannot silently make map chrome illegible:
 * [overlayInk] on [overlayScrim], [badgeForeground] on [badgeBackground],
 * and [waterChromeAccent] on [water] all meet WCAG AA for text.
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
    return MapCartographicPalette(
        water = water,
        waterChromeAccent = ColorContrast.ensureMinContrast(
            fg = onInfo,
            bg = water,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        ),
        overlayScrim = overlayScrim.copy(alpha = 1f),
        overlayInk = ColorContrast.ensureMinContrast(
            fg = onOverlayScrim,
            bg = overlayScrim,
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

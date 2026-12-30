package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedTintedBadge

/**
 * Pure-JVM contrast-safe color resolver for a [ContactSet] ARGB swatch on [surface].
 *
 * Sanitizes [colorArgb] via [ContactSets.sanitizeColorArgb] and adjusts lightness via
 * [ColorContrast.ensureMinContrast] so the hue stays recognizable while meeting [minRatio]
 * (defaults to WCAG AA 4.5:1 for text labels; pass [ColorContrast.WCAG_AA_CHROME] for
 * non-text graphical markers such as radar diamonds).
 */
internal fun contrastSafeContactColor(
    colorArgb: Long,
    surface: Color,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color = ColorContrast.ensureMinContrast(
    fg = Color(ContactSets.sanitizeColorArgb(colorArgb)),
    bg = surface,
    minRatio = minRatio,
)

/**
 * Composable memoized wrapper around [contrastSafeContactColor] for Contact Set sender labels
 * and markers across light, dark, and custom Linkpoint palettes.
 */
@Composable
internal fun rememberContrastSafeContactColor(
    colorArgb: Long,
    surface: Color,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color = remember(colorArgb, surface, minRatio) {
    contrastSafeContactColor(colorArgb = colorArgb, surface = surface, minRatio = minRatio)
}

/**
 * Compact color-coded badge pill for a [ContactSet].
 * Uses high-contrast `onSurface` text with a solid swatch dot and tinted border so legibility
 * is preserved across light and dark themes.
 */
@Composable
internal fun ContactSetBadge(set: ContactSet, modifier: Modifier = Modifier) {
    val swatch = Color(set.colorArgb)
    val look = LocalLinkpointLook.current
    ThemedTintedBadge(
        text = set.name,
        tintColor = swatch,
        tintAlpha = 0.16f,
        preferredContentColor = MaterialTheme.colorScheme.onSurface,
        showBorder = true,
        fontWeight = FontWeight.SemiBold,
        horizontalPadding = 7.dp,
        modifier = modifier,
        leadingContent = {
            Box(Modifier.size(7.dp).clip(look.swatchShape).background(swatch))
        },
    )
}
